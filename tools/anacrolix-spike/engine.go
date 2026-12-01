/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package spike

import (
	"context"
	"errors"
	"fmt"
	"io"
	stdlog "log"
	"log/slog"
	"os"
	"path/filepath"
	"runtime"
	"runtime/debug"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	alog "github.com/anacrolix/log"
	"github.com/anacrolix/torrent"
	"github.com/anacrolix/torrent/metainfo"
	"golang.org/x/sys/unix"
)

// gomobile only bridges basic types, string, []byte and structs of those, so the API is flat:
// Kotlin polls Status and calls Read in a loop with a short timeout.

// States, as Status.State.
const (
	StateIdle       = 0
	StateConnecting = 1
	StateReady      = 2
	StateFailed     = 3
)

const (
	mib            = 1 << 20
	windowSlack    = 64 * mib
	startTimeout   = 60 * time.Second
	windowTick     = 500 * time.Millisecond
	diskLogEvery   = 10 * time.Second
	rateSamples    = 5
	unknownRate    = -1
	largestFile    = -1
	logPrefix      = "TorrentSpike: "
	waitForRunStop = 5 * time.Second
)

// Config sets the window and the client's limits. Kotlin fills it from TorrentEngineConfig.
type Config struct {
	Dir            string // the torrent cache folder; each torrent gets <Dir>/<infohash>
	AheadBytes     int64  // fetched ahead of the read position, at normal priority
	BehindBytes    int64  // kept behind it, for a short skip back
	UrgentBytes    int64  // the reader's own readahead, fetched first
	MaxConns       int
	MemoryLimitMiB int // Go's soft memory limit (GOMEMLIMIT); 0 leaves Go's default
	ReadaheadOnly  bool
}

// Status is a snapshot for Kotlin's StateFlow and for the log.
type Status struct {
	State          int
	Peers          int
	FileSize       int64
	BytesPerSecond int64 // -1 until measured
	Failure        string
	Detail         string
	HeldBytes      int64
	GoHeapBytes    int64
	GoSysBytes     int64
	Evictions      int
	Refetches      int
}

// Engine runs one torrent at a time, like LibtorrentEngine.
type Engine struct {
	cfg Config
	mu  sync.Mutex
	run *run
}

func NewEngine(c *Config) *Engine {
	cfg := *c
	if cfg.MemoryLimitMiB > 0 {
		debug.SetMemoryLimit(int64(cfg.MemoryLimitMiB) * mib)
	}
	return &Engine{cfg: cfg}
}

func logf(format string, args ...any) {
	stdlog.Print(logPrefix + fmt.Sprintf(format, args...))
}

// Start begins fetching one file of a torrent; fileIndex -1 means the largest file. trackers is
// newline-separated. roomBytes is TorrentCache.room(): free space less what's kept back.
func (e *Engine) Start(infoHash string, fileIndex int, trackers string, roomBytes int64) error {
	var hash metainfo.Hash
	if err := hash.FromHexString(infoHash); err != nil {
		return fmt.Errorf("bad info hash: %w", err)
	}
	e.Stop()

	store := newPieceStore(filepath.Join(e.cfg.Dir, strings.ToLower(infoHash)))
	cc := torrent.NewDefaultClientConfig()
	cc.DataDir = store.dir
	cc.DefaultStorage = store
	cc.ListenPort = 0
	cc.NoDefaultPortForwarding = true
	// A peer asking for a piece we've evicted gets disconnected (anacrolix keeps the stale
	// "have"), so don't upload at all. What that costs is part of the spike's findings.
	cc.NoUpload = true
	cc.Seed = false
	cc.DisableWebtorrent = true
	cc.DisableWebseeds = true
	if e.cfg.MaxConns > 0 {
		cc.EstablishedConnsPerTorrent = e.cfg.MaxConns
	}
	cc.Logger = alog.Default.FilterLevel(alog.Warning)
	cc.Slogger = slog.New(slog.NewTextHandler(os.Stderr, &slog.HandlerOptions{Level: slog.LevelWarn}))

	cl, err := torrent.NewClient(cc)
	if err != nil {
		return fmt.Errorf("starting the client: %w", err)
	}
	t, _ := cl.AddTorrentInfoHashWithStorage(hash, store)
	var tiers [][]string
	var peers []torrent.PeerInfo
	for _, tr := range strings.Split(trackers, "\n") {
		tr = strings.TrimSpace(tr)
		switch {
		case strings.HasPrefix(tr, "peer:"):
			// "peer:host:port", a known peer: the emulator smoke check's seeder on the Mac.
			peers = append(peers, torrent.PeerInfo{Addr: ipPortAddr(strings.TrimPrefix(tr, "peer:")), Trusted: true})
		case tr != "":
			tiers = append(tiers, []string{tr})
		}
	}
	if len(peers) > 0 {
		t.AddPeers(peers)
	}
	if len(tiers) > 0 {
		t.AddTrackers(tiers)
	}

	ctx, cancel := context.WithCancel(context.Background())
	r := &run{
		cfg: e.cfg, cl: cl, t: t, store: store, ctx: ctx, cancel: cancel,
		state: StateConnecting, rate: unknownRate, banded: map[int]bool{}, done: make(chan struct{}),
	}
	r.readPiece.Store(-1)
	e.mu.Lock()
	e.run = r
	e.mu.Unlock()
	logf("Torrent starting, file %d, room %d MiB, window %d+%d MiB", fileIndex, roomBytes/mib,
		e.cfg.BehindBytes/mib, e.cfg.AheadBytes/mib)
	go r.watch(fileIndex, roomBytes)
	return nil
}

func (e *Engine) current() *run {
	e.mu.Lock()
	defer e.mu.Unlock()
	return e.run
}

// Status of the current torrent; State is StateIdle when none is running.
func (e *Engine) Status() *Status {
	r := e.current()
	if r == nil {
		return &Status{State: StateIdle, BytesPerSecond: unknownRate}
	}
	return r.status()
}

// Read reads up to max bytes of the file at position, waiting at most timeoutMillis. An empty
// result means nothing arrived in time, or the end of the file (Kotlin knows the size): Kotlin
// asks again, so Thread.interrupt and stop() are noticed between tries, which they can't be while
// a Java thread is inside Go. An error means the torrent failed or stopped.
func (e *Engine) Read(position int64, max int, timeoutMillis int) ([]byte, error) {
	r := e.current()
	if r == nil {
		return nil, errors.New("torrent stopped")
	}
	return r.read(position, max, time.Duration(timeoutMillis)*time.Millisecond)
}

// Stop stops the torrent and deletes its pieces. Safe when nothing is running.
func (e *Engine) Stop() {
	e.mu.Lock()
	r := e.run
	e.run = nil
	e.mu.Unlock()
	if r != nil {
		r.stop()
	}
}

type run struct {
	cfg    Config
	cl     *torrent.Client
	t      *torrent.Torrent
	store  *pieceStore
	ctx    context.Context
	cancel context.CancelFunc
	done   chan struct{} // closed when watch returns

	mu       sync.Mutex
	state    int
	failure  string
	detail   string
	peers    int
	fileSize int64
	rate     int64

	// Set once the file is chosen, before state becomes ready; read only after that.
	file     *torrent.File
	pieceLen int64

	readerMu  sync.Mutex
	reader    torrent.Reader
	readerPos int64

	readPiece atomic.Int64 // torrent piece under the last read, -1 before any

	banded map[int]bool // pieces we've given normal priority; watch goroutine only
}

func (r *run) status() *Status {
	var m runtime.MemStats
	runtime.ReadMemStats(&m)
	evictions, refetches := r.store.counts()
	r.mu.Lock()
	defer r.mu.Unlock()
	return &Status{
		State: r.state, Peers: r.peers, FileSize: r.fileSize, BytesPerSecond: r.rate,
		Failure: r.failure, Detail: r.detail, HeldBytes: r.store.heldBytes(),
		GoHeapBytes: int64(m.HeapInuse), GoSysBytes: int64(m.Sys),
		Evictions: evictions, Refetches: refetches,
	}
}

func (r *run) currentState() int {
	r.mu.Lock()
	defer r.mu.Unlock()
	return r.state
}

func (r *run) fail(reason, detail string) {
	r.mu.Lock()
	r.state, r.failure, r.detail = StateFailed, reason, detail
	r.mu.Unlock()
	logf("Torrent failed: %s (%s)", reason, detail)
}

func (r *run) read(position int64, max int, timeout time.Duration) ([]byte, error) {
	switch r.currentState() {
	case StateFailed:
		return nil, errors.New("torrent failed")
	case StateConnecting:
		time.Sleep(min(timeout, windowTick))
		return nil, nil
	}
	r.readerMu.Lock()
	defer r.readerMu.Unlock()
	if r.reader == nil {
		return nil, errors.New("torrent stopped")
	}
	if position >= r.fileSize {
		return nil, nil
	}
	if position != r.readerPos {
		if _, err := r.reader.Seek(position, io.SeekStart); err != nil {
			return nil, fmt.Errorf("seeking: %w", err)
		}
		r.readerPos = position
	}
	r.readPiece.Store((r.file.Offset() + position) / r.pieceLen)

	ctx, cancel := context.WithTimeout(r.ctx, timeout)
	defer cancel()
	buf := make([]byte, max)
	r.reader.SetContext(ctx)
	n, err := r.reader.Read(buf)
	r.readerPos += int64(n)
	switch {
	case n > 0:
		return buf[:n], nil
	case r.ctx.Err() != nil:
		return nil, errors.New("torrent stopped")
	case errors.Is(err, context.DeadlineExceeded), errors.Is(err, io.EOF):
		return nil, nil
	default:
		logf("Read failed at %d: %v", position, err)
		return nil, err
	}
}

func (r *run) stop() {
	logf("Torrent stopping")
	r.cancel()
	select {
	case <-r.done:
	case <-time.After(waitForRunStop):
	}
	r.readerMu.Lock()
	if r.reader != nil {
		_ = r.reader.Close()
		r.reader = nil
	}
	r.readerMu.Unlock()
	r.t.Drop()
	r.cl.Close()
	r.store.removeAll()
	r.mu.Lock()
	r.state = StateIdle
	r.mu.Unlock()
}

// watch waits for the torrent's info, chooses the file, then keeps the window moving until stopped.
func (r *run) watch(fileIndex int, roomBytes int64) {
	defer close(r.done)
	seenPeers := false
	deadline := time.After(startTimeout)
	tick := time.NewTicker(time.Second)
	defer tick.Stop()
waitInfo:
	for {
		select {
		case <-r.ctx.Done():
			return
		case <-r.t.GotInfo():
			break waitInfo
		case <-deadline:
			if seenPeers {
				r.fail("START_TIMED_OUT", "")
			} else {
				r.fail("NOBODY_SHARING", "")
			}
			return
		case <-tick.C:
			peers := r.t.Stats().ActivePeers
			seenPeers = seenPeers || peers > 0
			r.mu.Lock()
			r.peers = peers
			r.mu.Unlock()
		}
	}
	if !r.chooseFile(fileIndex, roomBytes) {
		return
	}
	r.keepWindow()
}

func (r *run) chooseFile(fileIndex int, roomBytes int64) bool {
	files := r.t.Files()
	var f *torrent.File
	switch {
	case fileIndex == largestFile:
		for _, c := range files {
			if f == nil || c.Length() > f.Length() {
				f = c
			}
		}
	case fileIndex < len(files):
		f = files[fileIndex]
	}
	if f == nil {
		r.fail("ENGINE_ERROR", fmt.Sprintf("no file %d among %d", fileIndex, len(files)))
		return false
	}
	// File size no longer decides whether it plays, only whether the room holds the window.
	need := r.cfg.AheadBytes + r.cfg.BehindBytes + windowSlack
	if roomBytes < need {
		r.fail("NOT_ENOUGH_SPACE", fmt.Sprintf("room %d MiB, window needs %d MiB", roomBytes/mib, need/mib))
		return false
	}
	reader := f.NewReader()
	reader.SetReadahead(r.cfg.UrgentBytes)
	r.readerMu.Lock()
	r.reader = reader
	r.readerMu.Unlock()

	r.mu.Lock()
	r.file = f
	r.pieceLen = r.t.Info().PieceLength
	r.fileSize = f.Length()
	r.state = StateReady
	r.mu.Unlock()
	logf("Ready: %s, %d MiB, pieces %d-%d of %d KiB", f.DisplayPath(), f.Length()/mib,
		f.BeginPieceIndex(), f.EndPieceIndex()-1, r.pieceLen/1024)
	return true
}

func (r *run) keepWindow() {
	tick := time.NewTicker(windowTick)
	defer tick.Stop()
	lastRead := int64(-1)
	var samples []int64
	first := r.t.Stats()
	lastBytes := first.BytesReadUsefulData.Int64()
	lastSample, lastDiskLog := time.Now(), time.Now()
	for {
		select {
		case <-r.ctx.Done():
			return
		case now := <-tick.C:
			if read := r.readPiece.Load(); read >= 0 {
				if read != lastRead && !r.cfg.ReadaheadOnly {
					r.band(int(read))
				}
				lastRead = read
				r.evict(int(read))
			}
			if now.Sub(lastSample) >= time.Second {
				stats := r.t.Stats()
				bytes := stats.BytesReadUsefulData.Int64()
				samples = append(samples, bytes-lastBytes)
				if len(samples) > rateSamples {
					samples = samples[1:]
				}
				lastBytes, lastSample = bytes, now
				r.mu.Lock()
				r.peers = stats.ActivePeers
				if len(samples) == rateSamples {
					r.rate = sum(samples) / rateSamples
				}
				r.mu.Unlock()
			}
			if now.Sub(lastDiskLog) >= diskLogEvery {
				lastDiskLog = now
				r.logDisk()
			}
		}
	}
}

func (r *run) aheadPieces() int  { return int((r.cfg.AheadBytes + r.pieceLen - 1) / r.pieceLen) }
func (r *run) behindPieces() int { return int((r.cfg.BehindBytes + r.pieceLen - 1) / r.pieceLen) }

// band gives normal priority to the pieces from the read position to the window's far edge, and
// takes it back from those the window has left. The reader's own readahead (UrgentBytes) is
// raised above this by anacrolix: a piece's priority is the highest of file, reader and piece.
func (r *run) band(read int) {
	from, to := read, min(read+r.aheadPieces(), r.file.EndPieceIndex())
	for i := range r.banded {
		if i < from || i >= to {
			r.t.Piece(i).SetPriority(torrent.PiecePriorityNone)
			delete(r.banded, i)
		}
	}
	for i := from; i < to; i++ {
		if !r.banded[i] {
			r.t.Piece(i).SetPriority(torrent.PiecePriorityNormal)
			r.banded[i] = true
		}
	}
}

// evict deletes complete pieces outside the window, farthest from it first, while the store holds
// more than the budget. Nothing from Behind to the window's far edge is touched.
//
// Not "always delete what's behind": players look at the end of a file before playing it (an MP4
// with its index there, MKV cues), and on the emulator that deleted piece 0 the moment the reader
// jumped to the end, so the start was fetched twice. Deleting only under pressure keeps a probe's
// pieces until room is actually needed.
func (r *run) evict(read int) {
	keepFrom := read - r.behindPieces()
	keepTo := min(read+r.aheadPieces(), r.file.EndPieceIndex())
	budget := r.cfg.AheadBytes + r.cfg.BehindBytes + windowSlack
	for _, i := range r.store.completeOutside(keepFrom, keepTo) {
		if r.store.heldBytes() <= budget {
			break
		}
		if r.store.evict(i) > 0 {
			r.t.Piece(i).UpdateCompletion()
			logf("Evicted piece %d (read piece %d)", i, read)
		}
	}
}

func (r *run) logDisk() {
	s := r.status()
	var st unix.Statfs_t
	free := int64(-1)
	if err := unix.Statfs(r.store.dir, &st); err == nil {
		free = int64(st.Bavail) * int64(st.Bsize) //nolint:unconvert // Bsize's type differs by OS
	}
	logf("Disk: held %d MiB, free %d MiB, peers %d, rate %d KiB/s, read piece %d, "+
		"evicted %d, refetched %d, go heap %d MiB, go sys %d MiB",
		s.HeldBytes/mib, free/mib, s.Peers, s.BytesPerSecond/1024, r.readPiece.Load(),
		s.Evictions, s.Refetches, s.GoHeapBytes/mib, s.GoSysBytes/mib)
}

func sum(xs []int64) (total int64) {
	for _, x := range xs {
		total += x
	}
	return
}

// ipPortAddr is a peer address anacrolix dials by its String.
type ipPortAddr string

func (a ipPortAddr) Network() string { return "tcp" }
func (a ipPortAddr) String() string  { return string(a) }
