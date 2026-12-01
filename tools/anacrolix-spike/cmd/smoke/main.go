/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */

// Command smoke is a throwaway (#701): runs the spike's Engine on a public torrent on the Mac,
// reading like a player would, then seeking back, and checks the window holds.
package main

import (
	"flag"
	"fmt"
	"log"
	"os"
	"strings"
	"time"

	"github.com/anacrolix/torrent/metainfo"
	spike "github.com/neutraltone/settee/tools/anacrolix-spike"
	"golang.org/x/sys/unix"
)

const mib = 1 << 20

func main() {
	torrentPath := flag.String("torrent", "", ".torrent file of a legal public torrent")
	dir := flag.String("dir", "", "cache folder (deleted pieces go here)")
	ahead := flag.Int64("ahead", 32, "window ahead, MiB")
	behind := flag.Int64("behind", 8, "window behind, MiB")
	urgent := flag.Int64("urgent", 4, "reader readahead, MiB")
	rate := flag.Int64("rate", 1, "read rate, MB/s, like a player")
	firstRead := flag.Int64("first", 400, "MiB to read before seeking back")
	seekBack := flag.Int64("seekback", 200, "MiB to seek back")
	thenRead := flag.Int64("then", 100, "MiB to read after seeking back")
	readaheadOnly := flag.Bool("readahead-only", false, "no normal-priority band, reader readahead only")
	flag.Parse()
	if *torrentPath == "" || *dir == "" {
		flag.Usage()
		os.Exit(2)
	}

	mi, err := metainfo.LoadFromFile(*torrentPath)
	must(err)
	var trackers []string
	for _, tier := range mi.UpvertedAnnounceList() {
		trackers = append(trackers, tier...)
	}

	e := spike.NewEngine(&spike.Config{
		Dir: *dir, AheadBytes: *ahead * mib, BehindBytes: *behind * mib, UrgentBytes: *urgent * mib,
		MaxConns: 50, ReadaheadOnly: *readaheadOnly,
	})
	must(e.Start(mi.HashInfoBytes().HexString(), -1, strings.Join(trackers, "\n"), room(*dir)))
	defer e.Stop()

	start := time.Now()
	for e.Status().State == spike.StateConnecting {
		time.Sleep(500 * time.Millisecond)
	}
	s := e.Status()
	if s.State != spike.StateReady {
		log.Fatalf("not ready: state %d, %s %s", s.State, s.Failure, s.Detail)
	}
	log.Printf("smoke: ready after %.1f s, file %d MiB", time.Since(start).Seconds(), s.FileSize/mib)

	budget := (*ahead + *behind + 64) * mib
	var maxHeld int64
	stopReport := make(chan struct{})
	go func() {
		t := time.NewTicker(5 * time.Second)
		defer t.Stop()
		for {
			select {
			case <-stopReport:
				return
			case <-t.C:
				s := e.Status()
				maxHeld = max(maxHeld, s.HeldBytes)
				log.Printf("smoke: held %d MiB (max %d, budget %d), evicted %d, refetched %d, peers %d, "+
					"rate %d KiB/s, go heap %d MiB",
					s.HeldBytes/mib, maxHeld/mib, budget/mib, s.Evictions, s.Refetches, s.Peers,
					s.BytesPerSecond/1024, s.GoHeapBytes/mib)
			}
		}
	}()

	pos := int64(0)
	wait1 := read(e, &pos, *firstRead*mib, *rate*1_000_000)
	log.Printf("smoke: read %d MiB, waited %.1f s; seeking back %d MiB", pos/mib, wait1.Seconds(), *seekBack)
	before := e.Status().Refetches
	pos -= *seekBack * mib
	from := pos
	wait2 := read(e, &pos, from+*thenRead*mib, *rate*1_000_000)
	close(stopReport)

	s = e.Status()
	maxHeld = max(maxHeld, s.HeldBytes)
	log.Printf("smoke: done; waited %.1f s before the seek, %.1f s after; max held %d MiB of budget %d; "+
		"evicted %d, refetched %d (%d after the seek)",
		wait1.Seconds(), wait2.Seconds(), maxHeld/mib, budget/mib, s.Evictions, s.Refetches, s.Refetches-before)

	failed := false
	check := func(ok bool, what string) {
		if !ok {
			failed = true
		}
		log.Printf("smoke: %v %s", map[bool]string{true: "PASS", false: "FAIL"}[ok], what)
	}
	// Eviction runs every 500 ms, so a burst of refetches after a seek can overshoot by a tick's worth.
	check(maxHeld <= budget+8*mib, "the store held no more than the budget, give or take one tick")
	check(s.Evictions > 0, "played pieces were evicted")
	check(s.Refetches-before > 0, "seeking back refetched evicted pieces")
	if failed {
		e.Stop()
		os.Exit(1)
	}
}

// read reads [*pos, to) at about bytesPerSecond, as a player would, and returns how long it
// waited on data that hadn't arrived.
func read(e *spike.Engine, pos *int64, to, bytesPerSecond int64) (waited time.Duration) {
	const chunk = 256 * 1024
	began, startPos := time.Now(), *pos
	for *pos < to {
		asked := time.Now()
		b, err := e.Read(*pos, int(min(chunk, to-*pos)), 1000)
		must(err)
		if len(b) == 0 {
			waited += time.Since(asked)
			continue
		}
		*pos += int64(len(b))
		// Pace: no faster than the player would consume.
		due := began.Add(time.Duration(float64(*pos-startPos) / float64(bytesPerSecond) * float64(time.Second)))
		if d := time.Until(due); d > 0 {
			time.Sleep(d)
		}
	}
	return waited
}

func room(dir string) int64 {
	must(os.MkdirAll(dir, 0o700))
	var st unix.Statfs_t
	must(unix.Statfs(dir, &st))
	return int64(st.Bavail) * int64(st.Bsize)
}

func must(err error) {
	if err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
}
