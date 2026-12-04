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
	"log/slog"
	"runtime"
	"runtime/debug"
	"strings"
	"sync"
	"syscall"
	"time"

	alog "github.com/anacrolix/log"
	"github.com/anacrolix/torrent"
	"github.com/anacrolix/torrent/metainfo"

	"github.com/neutraltone/settee/torrentlib/window"
)

// gomobile carries only numbers, strings, []byte and structs of those, so the API is flat: Kotlin asks
// for Status now and then, and calls Read in a loop with a short timeout.

// Status.State.
const (
	StateIdle       = 0 // nothing running
	StateConnecting = 1 // waiting for the list of files
	StateFound      = 2 // the file is known: Kotlin now calls Play, or Stop if it doesn't fit
	StatePlaying    = 3
	StateFailed     = 4
)

// Status.Failure.
const (
	FailureNone     = 0
	FailureDiskFull = 1
	FailureOther    = 2
)

const (
	// LargestFile, as Start's fileIndex, is the biggest one.
	LargestFile = -1
	// UnknownRate is Status.BytesPerSecond before it has been measured.
	UnknownRate = -1

	tick        = 500 * time.Millisecond
	redialEvery = 5 * time.Second
	maxLeft     = 200
	rateSamples = 5
	// A read never takes more than this, whatever is asked for: each is copied twice on its way to Java.
	maxRead = 256 << 10
)

// Status is a snapshot of the torrent.
type Status struct {
	State          int
	Failure        int
	Detail         string // no names or paths, since it's shown and logged
	Peers          int
	FileSize       int64
	PieceLength    int64
	BytesPerSecond int64
	FetchingAgain  bool // the last read is for a piece that was deleted and isn't back yet
}

// Readings are for a test build's log. They cost more than Status.
type Readings struct {
	HeldBytes   int64
	Deleted     int
	Refetched   int
	GoHeapBytes int64
}

// Window is how much of the file to hold (TorrentEngineConfig); window.Rules says what each is.
type Window struct {
	KeepWhole         bool
	AheadBytes        int64
	BehindBytes       int64
	UrgentBytes       int64
	EndBytes          int64
	LimitBytes        int64
	PartialIdleMillis int64
}

// Engine runs one torrent at a time, with a client made for it and closed with it.
type Engine struct {
	op  sync.Mutex // one Start or Stop at a time
	mu  sync.Mutex
	run *run
}

func NewEngine() *Engine {
	// anacrolix logs file names, hashes and peers' addresses, and gomobile sends all of it to logcat.
	slog.SetDefault(slog.New(slog.DiscardHandler))
	alog.Default.SetHandlers(alog.DiscardHandler)
	return &Engine{}
}

func (e *Engine) current() *run {
	e.mu.Lock()
	defer e.mu.Unlock()
	return e.run
}

// Start begins looking for a torrent's file list. Pieces go in folder, which Stop deletes. trackers is
// one to a line.
func (e *Engine) Start(folder, infoHash string, fileIndex int, trackers string, maxPeers int) error {
	var hash metainfo.Hash
	if err := hash.FromHexString(infoHash); err != nil || hash.IsZero() {
		return errors.New("bad info hash")
	}
	e.op.Lock()
	defer e.op.Unlock()
	e.stop()
	store := newPieceStore(folder)
	config := clientConfig(store, maxPeers)
	left := &leftPeers{addrs: map[string]torrent.PeerRemoteAddr{}}
	config.Callbacks.PeerConnClosed = left.add
	client, err := newClient(config)
	if err != nil {
		return errors.New("the client didn't start")
	}
	t, _ := client.AddTorrentOpt(torrent.AddTorrentOpts{InfoHash: hash, Storage: store})
	ctx, cancel := context.WithCancel(context.Background())
	r := &run{
		client: client, t: t, store: store, left: left, ctx: ctx, cancel: cancel, fileIndex: fileIndex,
		done: make(chan struct{}), moved: make(chan struct{}, 1), begun: make(chan window.Rules, 1),
		state: StateConnecting, rate: UnknownRate,
	}
	t.SetOnWriteChunkError(r.writeFailed)
	var tiers [][]string
	for _, tracker := range strings.Split(trackers, "\n") {
		if tracker = strings.TrimSpace(tracker); tracker != "" {
			tiers = append(tiers, []string{tracker})
		}
	}
	t.AddTrackers(tiers)
	e.mu.Lock()
	e.run = r
	e.mu.Unlock()
	go r.watch()
	return nil
}

func clientConfig(store *pieceStore, maxPeers int) *torrent.ClientConfig {
	c := torrent.NewDefaultClientConfig()
	c.DataDir = store.dir
	c.DefaultStorage = store
	c.ListenPort = 0
	// Settee doesn't ask the router to open a port to the box, or tell the local network about it.
	c.NoDefaultPortForwarding = true
	c.LocalServiceDiscovery = nil
	// anacrolix drops a peer that asks for a deleted piece, so none is offered (ADR 0014).
	c.NoUpload = true
	c.Seed = false
	c.DisableWebtorrent = true
	c.DisableWebseeds = true
	// Having every piece for now doesn't mean being done with the peers.
	c.DropMutuallyCompletePeers = false
	c.EstablishedConnsPerTorrent = maxPeers
	c.Slogger = slog.New(slog.DiscardHandler)
	c.Logger = alog.NewLogger()
	c.Logger.SetHandlers(alog.DiscardHandler)
	return c
}

// Play chooses how much to hold and lets reads begin. For StateFound only; ignored otherwise.
func (e *Engine) Play(w *Window) {
	if r := e.current(); r != nil && w != nil {
		r.play(*w)
	}
}

// Status of the torrent; StateIdle when there is none.
func (e *Engine) Status() *Status {
	if r := e.current(); r != nil {
		return r.status()
	}
	return &Status{State: StateIdle, BytesPerSecond: UnknownRate}
}

// Readings of the torrent, all zero when there is none.
func (e *Engine) Readings() *Readings {
	if r := e.current(); r != nil {
		return r.readings()
	}
	return &Readings{}
}

// Read reads up to max bytes of the file at position, waiting at most timeoutMillis. Nothing back means
// nothing arrived in time, or the end of the file. Kotlin then asks again: a Java thread inside Go can't
// be interrupted, so the wait has to be short. An error means the torrent failed or stopped.
func (e *Engine) Read(position int64, max int, timeoutMillis int) ([]byte, error) {
	r := e.current()
	if r == nil {
		return nil, errStopped
	}
	return r.read(position, max, time.Duration(timeoutMillis)*time.Millisecond)
}

// Stop stops the torrent and deletes its pieces, and returns once both are done. Safe when nothing is
// running.
func (e *Engine) Stop() {
	e.op.Lock()
	defer e.op.Unlock()
	e.stop()
}

func (e *Engine) stop() {
	e.mu.Lock()
	r := e.run
	e.run = nil
	e.mu.Unlock()
	if r == nil {
		return
	}
	r.stop()
	// Nothing should hold memory between plays, and the collector would take minutes to give it back.
	debug.FreeOSMemory()
}

var errStopped = errors.New("torrent stopped")

// leftPeers are those whose connection has closed. A seeder that has been told of every piece hangs up,
// as it has nothing more to give, and nothing tells it that some have been deleted since. Trackers may
// not name it again for minutes, so a viewer skipping back would wait that long.
type leftPeers struct {
	mu    sync.Mutex
	addrs map[string]torrent.PeerRemoteAddr
}

// add is called with the client's lock held, so it mustn't call into the client.
func (l *leftPeers) add(c *torrent.PeerConn) {
	if c.Discovery == torrent.PeerSourceIncoming || c.RemoteAddr == nil {
		return // its address isn't one it listens on
	}
	l.mu.Lock()
	defer l.mu.Unlock()
	if len(l.addrs) < maxLeft {
		l.addrs[c.RemoteAddr.String()] = c.RemoteAddr
	}
}

func (l *leftPeers) take() (peers []torrent.PeerInfo) {
	l.mu.Lock()
	defer l.mu.Unlock()
	for _, addr := range l.addrs {
		peers = append(peers, torrent.PeerInfo{Addr: addr})
	}
	clear(l.addrs)
	return peers
}

// run is one torrent, from Start to Stop.
type run struct {
	client    *torrent.Client
	t         *torrent.Torrent
	store     *pieceStore
	left      *leftPeers
	fileIndex int
	ctx       context.Context
	cancel    context.CancelFunc
	done      chan struct{}     // closed when watch returns
	moved     chan struct{}     // the read position reached another piece
	begun     chan window.Rules // play was called

	mu        sync.Mutex
	state     int
	failure   int
	detail    string
	peers     int
	rate      int64
	file      *torrent.File
	pieceLen  int64
	position  int64 // where the last read was
	deleted   int
	refetched int

	// Taken before mu. Its holder is the only one using reader, which isn't safe to share.
	readMu    sync.Mutex
	reader    torrent.Reader
	readerPos int64
}

func (r *run) status() *Status {
	r.mu.Lock()
	defer r.mu.Unlock()
	s := &Status{
		State: r.state, Failure: r.failure, Detail: r.detail, Peers: r.peers, BytesPerSecond: r.rate,
		PieceLength: r.pieceLen,
	}
	if r.file != nil {
		s.FileSize = r.file.Length()
		s.FetchingAgain = r.state == StatePlaying && r.store.missingAgain(r.pieceAt(r.position))
	}
	return s
}

func (r *run) readings() *Readings {
	held := int64(0)
	for _, p := range r.store.held() {
		held += p.Bytes
	}
	var m runtime.MemStats
	runtime.ReadMemStats(&m)
	r.mu.Lock()
	defer r.mu.Unlock()
	return &Readings{
		HeldBytes: held, Deleted: r.deleted, Refetched: r.refetched, GoHeapBytes: int64(m.HeapInuse),
	}
}

// pieceAt is the torrent's piece at a position in the file. For use once the file is known.
func (r *run) pieceAt(position int64) int { return int((r.file.Offset() + position) / r.pieceLen) }

func (r *run) fail(failure int, detail string) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.state != StateFailed {
		r.state, r.failure, r.detail = StateFailed, failure, detail
	}
}

func (r *run) writeFailed(err error) {
	switch {
	case r.ctx.Err() != nil || errors.Is(err, errStoreClosed):
	case errors.Is(err, syscall.ENOSPC):
		r.fail(FailureDiskFull, "")
	default:
		// The system's own name for it only: the error itself holds the file's path.
		var number syscall.Errno
		if errors.As(err, &number) {
			r.fail(FailureOther, "write: "+number.Error())
		} else {
			r.fail(FailureOther, "write")
		}
	}
}

// watch waits for the file list, then for play, then keeps the window moving, until stopped.
func (r *run) watch() {
	defer close(r.done)
	ticker := time.NewTicker(tick)
	defer ticker.Stop()
	gotInfo := r.t.GotInfo()
	var rules *window.Rules
	var lastRedial time.Time
	var speed speedSampler
	var order fetchOrder
	for {
		select {
		case <-r.ctx.Done():
			return
		case <-gotInfo:
			gotInfo = nil
			if !r.chooseFile() {
				return
			}
		case chosen := <-r.begun:
			rules = &chosen
			r.fetch(chosen, &order)
		case <-r.moved:
			if rules != nil {
				r.fetch(*rules, &order)
				r.delete(*rules, time.Now())
			}
		case now := <-ticker.C:
			if rules != nil {
				r.fetch(*rules, &order)
				r.delete(*rules, now)
			}
			if now.Sub(lastRedial) >= redialEvery && r.status().FetchingAgain {
				lastRedial = now
				r.t.AddPeers(r.left.take())
			}
			r.sample(&speed, now)
		}
	}
}

// speedSampler measures how fast the torrent arrives, as the average of its last few seconds.
type speedSampler struct {
	bytes   int64
	at      time.Time
	samples []int64
}

// due says whether it's time for the next sample.
func (s *speedSampler) due(now time.Time) bool { return now.Sub(s.at) >= time.Second }

// add takes how many bytes have arrived in all, and returns the speed, or UnknownRate until there are
// enough samples.
func (s *speedSampler) add(bytes int64, now time.Time) int64 {
	if !s.at.IsZero() {
		s.samples = append(s.samples, int64(float64(bytes-s.bytes)/now.Sub(s.at).Seconds()))
		if len(s.samples) > rateSamples {
			s.samples = s.samples[1:]
		}
	}
	s.bytes, s.at = bytes, now
	if len(s.samples) < rateSamples {
		return UnknownRate
	}
	rate := int64(0)
	for _, sample := range s.samples {
		rate += sample / rateSamples
	}
	return rate
}

// sample brings the number of peers and the speed up to date.
func (r *run) sample(speed *speedSampler, now time.Time) {
	if !speed.due(now) {
		return
	}
	stats := r.t.Stats()
	rate := speed.add(stats.BytesReadUsefulData.Int64(), now)
	r.mu.Lock()
	defer r.mu.Unlock()
	r.peers, r.rate = stats.ActivePeers, rate
}

func (r *run) chooseFile() bool {
	var file *torrent.File
	for i, f := range r.t.Files() {
		if i == r.fileIndex || (r.fileIndex == LargestFile && (file == nil || f.Length() > file.Length())) {
			file = f
		}
	}
	if file == nil || file.Length() == 0 {
		r.fail(FailureOther, "no such file")
		return false
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	r.file, r.pieceLen, r.state = file, r.t.Info().PieceLength, StateFound
	return true
}

func (r *run) play(w Window) {
	r.readMu.Lock()
	defer r.readMu.Unlock()
	r.mu.Lock()
	defer r.mu.Unlock()
	// With readMu held, stop either sees the reader made here or has already cancelled.
	if r.state != StateFound || r.ctx.Err() != nil {
		return
	}
	r.reader = r.file.NewReader()
	// Only the piece being read: fetch sets the rest of the order from the rules.
	r.reader.SetReadahead(0)
	r.state = StatePlaying
	r.begun <- window.Rules{
		FileOffset: r.file.Offset(), FileLength: r.file.Length(), PieceLength: r.pieceLen,
		AheadBytes: w.AheadBytes, BehindBytes: w.BehindBytes, UrgentBytes: w.UrgentBytes,
		EndBytes: w.EndBytes, LimitBytes: w.LimitBytes, KeepWhole: w.KeepWhole,
		PartialIdle: time.Duration(w.PartialIdleMillis) * time.Millisecond,
	}
}

func (r *run) readPosition() int64 {
	r.mu.Lock()
	defer r.mu.Unlock()
	return r.position
}

// fetchOrder is what fetch last told anacrolix.
type fetchOrder struct {
	set        bool
	order      window.Order
	priorities map[int]torrent.PiecePriority
}

// fetch gives each piece the rules want its place in the order, and takes it from those they no longer
// want.
func (r *run) fetch(rules window.Rules, last *fetchOrder) {
	order := rules.Fetch(r.readPosition())
	if last.set && order == last.order {
		return
	}
	want := func(i int) torrent.PiecePriority {
		switch {
		case order.First.Has(i):
			return torrent.PiecePriorityReadahead
		case order.Next.Has(i):
			return torrent.PiecePriorityHigh
		case order.Last.Has(i):
			return torrent.PiecePriorityNormal
		}
		return torrent.PiecePriorityNone
	}
	set := func(i int) bool {
		if r.ctx.Err() != nil {
			return false
		}
		if p := want(i); p != last.priorities[i] {
			r.t.Piece(i).SetPriority(p)
			last.priorities[i] = p
		}
		return true
	}
	if last.priorities == nil {
		last.priorities = map[int]torrent.PiecePriority{}
	}
	// The most urgent first: setting a whole film's takes a while, and fetching starts with the first set.
	for _, pieces := range []window.Range{order.First, order.Next, order.Last} {
		for i := pieces.From; i < pieces.To; i++ {
			if !set(i) {
				return
			}
		}
	}
	for i := range last.priorities {
		if !set(i) {
			return
		}
		if last.priorities[i] == torrent.PiecePriorityNone {
			delete(last.priorities, i)
		}
	}
	last.set, last.order = true, order
}

func (r *run) delete(rules window.Rules, now time.Time) {
	held := r.store.held()
	byIndex := make(map[int]window.Piece, len(held))
	for _, p := range held {
		byIndex[p.Index] = p
	}
	for _, i := range rules.Delete(r.readPosition(), held, now) {
		if r.ctx.Err() != nil {
			return
		}
		// A piece the store has just marked whole is, for a moment, not yet whole to anacrolix. Deleted
		// then, anacrolix would go on to believe it has it. So one counts as whole once anacrolix has
		// finished with it too, and any other waits for the next time round. anacrolix is asked outside
		// the store's locks, as it calls the store holding its own.
		if byIndex[i].Complete && !settled(r.t.PieceState(i)) {
			continue
		}
		if !r.store.delete(byIndex[i]) {
			continue
		}
		// Until this, anacrolix still believes it has the piece. A read in between fails in the store,
		// and anacrolix's reader then asks the store again and waits.
		r.t.Piece(i).UpdateCompletion()
		r.mu.Lock()
		r.deleted++
		r.mu.Unlock()
	}
}

// settled says whether anacrolix believes a piece is whole, and isn't part way through checking or marking it.
func settled(s torrent.PieceState) bool { return s.Complete && !s.Checking && !s.Marking }

func (r *run) read(position int64, max int, timeout time.Duration) ([]byte, error) {
	ctx, cancel := context.WithTimeout(r.ctx, timeout)
	defer cancel()
	r.readMu.Lock()
	defer r.readMu.Unlock()
	r.mu.Lock()
	state := r.state
	r.mu.Unlock()
	switch {
	case r.ctx.Err() != nil:
		return nil, errStopped
	case state == StateFailed:
		return nil, errors.New("torrent failed")
	case state != StatePlaying || position < 0 || max <= 0 || position >= r.file.Length():
		return nil, nil
	}
	if position != r.readerPos {
		if _, err := r.reader.Seek(position, io.SeekStart); err != nil {
			return nil, errors.New("seek")
		}
		r.readerPos = position
	}
	r.mu.Lock()
	before, again := r.pieceAt(r.position), r.store.missingAgain(r.pieceAt(position))
	moved := r.pieceAt(position) != before
	r.position = position
	r.mu.Unlock()
	if moved {
		select {
		case r.moved <- struct{}{}:
		default:
		}
	}
	r.reader.SetContext(ctx)
	b := make([]byte, min(max, maxRead))
	n, err := r.reader.Read(b)
	r.readerPos += int64(n)
	switch {
	case n > 0:
		if again {
			r.mu.Lock()
			r.refetched++
			r.mu.Unlock()
		}
		return b[:n], nil
	case r.ctx.Err() != nil:
		return nil, errStopped
	case errors.Is(err, context.DeadlineExceeded):
		return nil, nil
	default:
		return nil, errors.New("read")
	}
}

func (r *run) stop() {
	r.cancel()
	<-r.done
	r.readMu.Lock()
	if r.reader != nil {
		_ = r.reader.Close()
		r.reader = nil
	}
	r.readMu.Unlock()
	r.client.Close()
	_ = r.store.close()
}
