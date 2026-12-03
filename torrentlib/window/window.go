/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */

// Package window decides which pieces of a film to fetch first, keep and delete (ADR 0014). It knows
// nothing of BitTorrent, so it's tested without a network.
package window

import (
	"sort"
	"time"
)

// Rules for one film. Positions are bytes into the file; pieces are numbered across the whole torrent.
type Rules struct {
	FileOffset, FileLength int64 // where the file lies in the torrent
	PieceLength            int64

	AheadBytes, BehindBytes int64 // the window around the read position
	UrgentBytes             int64 // the part of the window fetched first
	EndBytes                int64 // the file's first and last bytes, which the player's index lives in
	LimitBytes              int64 // nothing is deleted until more than this is held

	PartialIdle time.Duration // how long a partly fetched piece goes unwritten before it counts as abandoned
	KeepWhole   bool          // the film fits, so nothing is deleted
}

// Range is the pieces from From up to but not including To.
type Range struct{ From, To int }

func (r Range) Has(piece int) bool { return piece >= r.From && piece < r.To }

// Piece is one held on disk, whole or in part.
type Piece struct {
	Index     int
	Bytes     int64
	Complete  bool // all there, and its hash has been checked
	LastWrite time.Time
}

// pieces holding any of the file's bytes [from, to), clipped to the file.
func (r Rules) pieces(from, to int64) Range {
	from, to = max(from, 0), min(to, r.FileLength)
	if from >= to {
		end := int((r.FileOffset + r.FileLength + r.PieceLength - 1) / r.PieceLength)
		return Range{end, end}
	}
	return Range{
		int((r.FileOffset + from) / r.PieceLength),
		int((r.FileOffset + to + r.PieceLength - 1) / r.PieceLength),
	}
}

// Order is which pieces to fetch, the most urgent first. A piece in more than one range belongs to the
// first of them.
type Order struct{ First, Next, Last Range }

// Fetch is what to fetch with the read position at position: what plays next, then the rest of the
// window. A film that's kept whole has the rest of it fetched last, so skipping about in it never waits
// once it has all arrived.
func (r Rules) Fetch(position int64) (o Order) {
	o.First = r.pieces(position, position+max(r.UrgentBytes, 1))
	ahead := r.pieces(position, position+r.AheadBytes)
	o.Next = Range{o.First.To, max(o.First.To, ahead.To)}
	if r.KeepWhole {
		o.Last = r.pieces(0, r.FileLength)
	}
	return o
}

// Delete lists the pieces to delete, in order. Abandoned parts go first: they can't be played. Then
// whole pieces, the farthest from the window first, until what's held is within the limit.
func (r Rules) Delete(position int64, held []Piece, now time.Time) (gone []int) {
	if r.KeepWhole {
		return nil
	}
	var total int64
	for _, p := range held {
		total += p.Bytes
	}
	if total <= r.LimitBytes {
		return nil
	}
	keep := r.pieces(position-r.BehindBytes, position+max(r.AheadBytes, 1))
	start := r.pieces(0, r.EndBytes)
	end := r.pieces(r.FileLength-r.EndBytes, r.FileLength)
	var spare []Piece
	for _, p := range held {
		// One that has all arrived is about to be checked, so it's left alone until it has been.
		abandoned := !p.Complete && p.Bytes < r.PieceLength && now.Sub(p.LastWrite) >= r.PartialIdle
		if (p.Complete || abandoned) && !keep.Has(p.Index) && !start.Has(p.Index) && !end.Has(p.Index) {
			spare = append(spare, p)
		}
	}
	distance := func(i int) int { return max(keep.From-i, i-keep.To+1) }
	sort.Slice(spare, func(a, b int) bool {
		if spare[a].Complete != spare[b].Complete {
			return !spare[a].Complete
		}
		da, db := distance(spare[a].Index), distance(spare[b].Index)
		if da != db {
			return da > db
		}
		return spare[a].Index < spare[b].Index
	})
	for _, p := range spare {
		if total <= r.LimitBytes {
			break
		}
		gone = append(gone, p.Index)
		total -= p.Bytes
	}
	return gone
}
