/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package torrentlib

import (
	"context"
	"errors"
	"io"
	"os"
	"path/filepath"
	"strconv"
	"sync"
	"time"

	g "github.com/anacrolix/generics"
	"github.com/anacrolix/torrent/metainfo"
	"github.com/anacrolix/torrent/storage"

	"github.com/neutraltone/settee/torrentlib/window"
)

// blockSize is what anacrolix writes at a time (its default chunk). Only a piece's last is shorter.
const blockSize = 16 << 10

var (
	// Never io.EOF or a short read: anacrolix takes io.EOF to mean the peer's data was bad, and a hole
	// read as zeros would fail the hash and ban the peers who sent the rest of the piece.
	errNotHeld     = errors.New("piece not held")
	errStoreClosed = errors.New("storage closed")
)

// pieceStore keeps each piece in a file of its own, so one can be deleted. What is held lives in memory
// only, since everything is deleted when the torrent stops.
//
// It never calls into the client, which can call it with its own lock held. So whoever deletes a piece
// must then call Piece.UpdateCompletion, outside these locks.
type pieceStore struct {
	dir string

	mu     sync.Mutex
	pieces map[int]*heldPiece
	closed bool
}

// heldPiece is one piece. Its lock is held across each write and delete, so a delete never lands in the
// middle of a write. A read only opens the file under it: a file deleted after that can still be read.
type heldPiece struct {
	mu        sync.Mutex
	path      string
	length    int64
	written   []uint64 // a bit per block
	bytes     int64
	complete  bool
	lastWrite time.Time
	deleted   bool // deleted at least once, and not whole again since
	closed    bool
}

func newPieceStore(dir string) *pieceStore {
	return &pieceStore{dir: dir, pieces: map[int]*heldPiece{}}
}

func (s *pieceStore) OpenTorrent(context.Context, *metainfo.Info, metainfo.Hash) (storage.TorrentImpl, error) {
	if err := os.MkdirAll(s.dir, 0o700); err != nil {
		return storage.TorrentImpl{}, err
	}
	return storage.TorrentImpl{
		PieceWithHash: func(p metainfo.Piece, _ g.Option[[]byte]) storage.PieceImpl {
			return storePiece{s, p.Index(), p.Length()}
		},
		Close: func() error { return nil },
	}, nil
}

// piece finds or makes the piece, or returns nil when it isn't there and shouldn't be made, or the
// store has closed.
func (s *pieceStore) piece(index int, length int64, create bool) *heldPiece {
	s.mu.Lock()
	defer s.mu.Unlock()
	p := s.pieces[index]
	if s.closed || p != nil || !create {
		return p
	}
	p = &heldPiece{path: filepath.Join(s.dir, strconv.Itoa(index)), length: length}
	s.pieces[index] = p
	return p
}

func (s *pieceStore) all() map[int]*heldPiece {
	s.mu.Lock()
	defer s.mu.Unlock()
	all := make(map[int]*heldPiece, len(s.pieces))
	for i, p := range s.pieces {
		all[i] = p
	}
	return all
}

func (s *pieceStore) held() (held []window.Piece) {
	for i, p := range s.all() {
		p.mu.Lock()
		if p.bytes > 0 {
			held = append(held, window.Piece{
				Index: i, Bytes: p.bytes, Complete: p.complete, LastWrite: p.lastWrite,
			})
		}
		p.mu.Unlock()
	}
	return held
}

// delete drops a piece, whole or partly fetched, unless it changed since the rules saw it: a part that
// has been written to again, or become whole, is left alone. Says whether it went.
func (s *pieceStore) delete(seen window.Piece) bool {
	p := s.piece(seen.Index, 0, false)
	if p == nil {
		return false
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.closed || p.complete != seen.Complete || !p.lastWrite.Equal(seen.LastWrite) {
		return false
	}
	p.drop()
	return true
}

// missingAgain says whether the piece was deleted and hasn't come back yet.
func (s *pieceStore) missingAgain(index int) bool {
	p := s.piece(index, 0, false)
	if p == nil {
		return false
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	return p.deleted
}

// close makes every later write and read fail, waits for those writing now and deletes everything, so
// a late write can't leave a file behind.
func (s *pieceStore) close() error {
	s.mu.Lock()
	s.closed = true
	s.mu.Unlock()
	for _, p := range s.all() {
		p.mu.Lock()
		p.closed = true
		p.mu.Unlock()
	}
	return os.RemoveAll(s.dir)
}

// drop forgets and deletes the piece; its lock is held. Forgotten first, so even if the delete fails
// nothing reads it, and the next write starts over.
func (p *heldPiece) drop() {
	p.complete, p.deleted = false, true
	p.bytes, p.written = 0, nil
	_ = os.Remove(p.path)
}

func (p *heldPiece) has(from, to int64) bool {
	if from < 0 || to > p.length || len(p.written) == 0 {
		return false
	}
	for b := from / blockSize; b*blockSize < to; b++ {
		if p.written[b/64]&(1<<(b%64)) == 0 {
			return false
		}
	}
	return true
}

// storePiece is anacrolix's handle on one piece.
type storePiece struct {
	s      *pieceStore
	index  int
	length int64
}

// open opens the file when the bytes from from up to to are there.
func (sp storePiece) open(from, to int64) (*os.File, error) {
	p := sp.s.piece(sp.index, sp.length, false)
	if p == nil {
		return nil, errNotHeld
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.closed {
		return nil, errStoreClosed
	}
	if !p.has(from, to) {
		return nil, errNotHeld
	}
	return os.Open(p.path)
}

func (sp storePiece) ReadAt(b []byte, off int64) (int, error) {
	f, err := sp.open(off, off+int64(len(b)))
	if err != nil {
		return 0, err
	}
	defer f.Close()
	return readWhole(f, b, off)
}

// NewReader is for hashing a piece: one open file, rather than one for each read.
func (sp storePiece) NewReader() (storage.PieceReader, error) {
	f, err := sp.open(0, sp.length)
	if err != nil {
		return nil, err
	}
	return pieceFile{f}, nil
}

type pieceFile struct{ *os.File }

func (f pieceFile) ReadAt(b []byte, off int64) (int, error) { return readWhole(f.File, b, off) }

func readWhole(f *os.File, b []byte, off int64) (int, error) {
	n, err := f.ReadAt(b, off)
	if errors.Is(err, io.EOF) {
		err = errNotHeld
	}
	if n == len(b) {
		err = nil
	}
	return n, err
}

func (sp storePiece) WriteAt(b []byte, off int64) (int, error) {
	end := off + int64(len(b))
	if off%blockSize != 0 || (end%blockSize != 0 && end != sp.length) {
		return 0, errors.New("write isn't whole blocks")
	}
	p := sp.s.piece(sp.index, sp.length, true)
	if p == nil {
		return 0, errStoreClosed
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.closed {
		return 0, errStoreClosed
	}
	f, err := os.OpenFile(p.path, os.O_CREATE|os.O_WRONLY, 0o600)
	if err != nil {
		return 0, err
	}
	n, err := f.WriteAt(b, off)
	if cerr := f.Close(); err == nil {
		err = cerr
	}
	if err != nil {
		return n, err
	}
	if p.written == nil {
		p.written = make([]uint64, (sp.length+64*blockSize-1)/(64*blockSize))
	}
	for at := off; at < end; at += blockSize {
		bit := uint64(1) << (at / blockSize % 64)
		if word := &p.written[at/blockSize/64]; *word&bit == 0 {
			*word |= bit
			p.bytes += min(blockSize, end-at)
		}
	}
	p.lastWrite = time.Now()
	return n, nil
}

func (sp storePiece) MarkComplete() error {
	p := sp.s.piece(sp.index, sp.length, false)
	if p == nil {
		return errNotHeld
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.closed || !p.has(0, p.length) {
		return errNotHeld
	}
	p.complete, p.deleted = true, false
	return nil
}

// MarkNotComplete is called when a piece fails its hash, or can't be read for it. anacrolix then fetches
// all of it again.
func (sp storePiece) MarkNotComplete() error {
	if p := sp.s.piece(sp.index, sp.length, false); p != nil {
		p.mu.Lock()
		defer p.mu.Unlock()
		if !p.closed {
			again := p.deleted
			p.drop()
			p.deleted = again
		}
	}
	return nil
}

// Completion is always known, so anacrolix never hashes anything just because a torrent was opened.
func (sp storePiece) Completion() storage.Completion {
	c := storage.Completion{Ok: true}
	if p := sp.s.piece(sp.index, sp.length, false); p != nil {
		p.mu.Lock()
		defer p.mu.Unlock()
		c.Complete = p.complete && !p.closed
	}
	return c
}
