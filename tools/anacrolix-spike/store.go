/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */

// Package spike is a throwaway (#701): anacrolix/torrent behind Settee's TorrentEngine, holding a
// bounded window of the file and deleting the pieces already played. Never merged.
package spike

import (
	"context"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"sort"
	"sync"
	"time"

	g "github.com/anacrolix/generics"
	"github.com/anacrolix/torrent/metainfo"
	"github.com/anacrolix/torrent/storage"
)

// pieceStore keeps one file per piece under dir. Which pieces are complete lives in memory only:
// everything is deleted when the torrent stops, so there's nothing to resume from.
//
// It never calls back into the client. Evicting a piece needs Piece.UpdateCompletion, which takes
// the client lock, and storage methods can be called with that lock held; the engine's own
// goroutine does the eviction instead (evict, then UpdateCompletion outside our lock).
type pieceStore struct {
	dir string

	mu     sync.Mutex
	pieces map[int]*pieceState
	held   int64 // bytes in piece files, complete or not

	evictions int
	refetches int
}

type pieceState struct {
	complete  bool
	size      int64     // furthest byte written, which is what the file takes
	evictedAt time.Time // zero unless this piece was evicted and not yet fetched again
}

func newPieceStore(dir string) *pieceStore {
	return &pieceStore{dir: dir, pieces: map[int]*pieceState{}}
}

func (s *pieceStore) OpenTorrent(_ context.Context, _ *metainfo.Info, _ metainfo.Hash) (storage.TorrentImpl, error) {
	if err := os.MkdirAll(s.dir, 0o700); err != nil {
		return storage.TorrentImpl{}, err
	}
	return storage.TorrentImpl{
		PieceWithHash: func(p metainfo.Piece, _ g.Option[[]byte]) storage.PieceImpl {
			return storePiece{s: s, index: p.Index()}
		},
		Close: func() error { return nil },
	}, nil
}

func (s *pieceStore) path(index int) string {
	return filepath.Join(s.dir, fmt.Sprint(index))
}

func (s *pieceStore) state(index int) *pieceState {
	ps := s.pieces[index]
	if ps == nil {
		ps = &pieceState{}
		s.pieces[index] = ps
	}
	return ps
}

func (s *pieceStore) heldBytes() int64 {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.held
}

func (s *pieceStore) counts() (evictions, refetches int) {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.evictions, s.refetches
}

// completeOutside lists the complete pieces outside [from, to), farthest from the window first.
func (s *pieceStore) completeOutside(from, to int) []int {
	s.mu.Lock()
	defer s.mu.Unlock()
	var out []int
	for i, ps := range s.pieces {
		if ps.complete && (i < from || i >= to) {
			out = append(out, i)
		}
	}
	distance := func(i int) int {
		if i < from {
			return from - i
		}
		return i - to + 1
	}
	sort.Slice(out, func(a, b int) bool { return distance(out[a]) > distance(out[b]) })
	return out
}

// evict deletes a complete piece's file and marks it not held. The caller must then call
// Piece.UpdateCompletion so the client wants it again. Returns the bytes freed.
func (s *pieceStore) evict(index int) int64 {
	s.mu.Lock()
	defer s.mu.Unlock()
	ps := s.pieces[index]
	if ps == nil || !ps.complete {
		return 0
	}
	// Mark it first: a read that races us then fails and the reader retries after a resync,
	// rather than reading a half-deleted file as good data.
	ps.complete = false
	if err := os.Remove(s.path(index)); err != nil && !errors.Is(err, os.ErrNotExist) {
		logf("Evicting piece %d: %v", index, err)
	}
	freed := ps.size
	s.held -= ps.size
	ps.size = 0
	ps.evictedAt = time.Now()
	s.evictions++
	return freed
}

func (s *pieceStore) removeAll() {
	s.mu.Lock()
	defer s.mu.Unlock()
	if err := os.RemoveAll(s.dir); err != nil {
		logf("Removing %s: %v", s.dir, err)
	}
	s.pieces = map[int]*pieceState{}
	s.held = 0
}

type storePiece struct {
	s     *pieceStore
	index int
}

func (p storePiece) ReadAt(b []byte, off int64) (int, error) {
	f, err := os.Open(p.s.path(p.index))
	if err != nil {
		return 0, err
	}
	defer f.Close()
	n, err := f.ReadAt(b, off)
	if errors.Is(err, io.EOF) && n == len(b) {
		err = nil
	}
	return n, err
}

func (p storePiece) WriteAt(b []byte, off int64) (int, error) {
	s := p.s
	// Opening per write (one 16 KiB chunk) is wasteful, but a handle cache isn't worth it in a
	// throwaway: at 1 MB/s it's about 60 opens a second.
	f, err := os.OpenFile(s.path(p.index), os.O_CREATE|os.O_WRONLY, 0o600)
	if err != nil {
		return 0, err
	}
	n, werr := f.WriteAt(b, off)
	if cerr := f.Close(); werr == nil {
		werr = cerr
	}
	s.mu.Lock()
	ps := s.state(p.index)
	if !ps.evictedAt.IsZero() {
		logf("Refetching piece %d, evicted %.0f s ago", p.index, time.Since(ps.evictedAt).Seconds())
		ps.evictedAt = time.Time{}
		s.refetches++
	}
	if end := off + int64(n); end > ps.size {
		s.held += end - ps.size
		ps.size = end
	}
	s.mu.Unlock()
	return n, werr
}

func (p storePiece) MarkComplete() error {
	p.s.mu.Lock()
	p.s.state(p.index).complete = true
	p.s.mu.Unlock()
	return nil
}

func (p storePiece) MarkNotComplete() error {
	p.s.mu.Lock()
	p.s.state(p.index).complete = false
	p.s.mu.Unlock()
	return nil
}

// Completion is always known (Ok): a piece we never wrote is simply not complete, so the client
// doesn't hash anything when the torrent opens.
func (p storePiece) Completion() storage.Completion {
	p.s.mu.Lock()
	defer p.s.mu.Unlock()
	ps := p.s.pieces[p.index]
	return storage.Completion{Ok: true, Complete: ps != nil && ps.complete}
}
