/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package window

import (
	"reflect"
	"testing"
	"time"
)

const mib = 1 << 20

var now = time.Date(2026, 12, 3, 12, 0, 0, 0, time.UTC)

// A 4 GiB film in 4 MiB pieces: pieces 0 to 1023. Its ends are pieces 0-1 and 1022-1023. With the read
// position at 2 GiB (piece 512) the window is pieces 480 to 575.
func bigFilm() Rules {
	return Rules{
		FileLength: 4096 * mib, PieceLength: 4 * mib,
		AheadBytes: 256 * mib, BehindBytes: 128 * mib, UrgentBytes: 16 * mib, EndBytes: 8 * mib,
		LimitBytes: 448 * mib, PartialIdle: time.Minute,
	}
}

const middle = 2048 * mib

func complete(from, to int) (held []Piece) {
	for i := from; i <= to; i++ {
		held = append(held, Piece{Index: i, Bytes: 4 * mib, Complete: true, LastWrite: now})
	}
	return
}

func partial(index int, idle time.Duration) Piece {
	return Piece{Index: index, Bytes: mib, LastWrite: now.Add(-idle)}
}

func expectDeleted(t *testing.T, r Rules, held []Piece, want ...int) {
	t.Helper()
	if got := r.Delete(middle, held, now); !reflect.DeepEqual(got, want) {
		t.Errorf("deleted %v, want %v", got, want)
	}
}

func TestNothingIsDeletedUpToTheLimit(t *testing.T) {
	// 112 pieces is 448 MiB exactly, 16 of them far behind the window.
	expectDeleted(t, bigFilm(), complete(464, 575))
}

func TestOverTheLimitTheFarthestPiecesGoFirstAndNoMoreThanNeeded(t *testing.T) {
	// 114 pieces: two over. Piece 470 is ten before the window and 590 fifteen past it.
	held := append(complete(463, 575), complete(590, 590)...)
	expectDeleted(t, bigFilm(), held, 463, 464)
	held = append(complete(464, 575), complete(700, 700)...)
	expectDeleted(t, bigFilm(), held, 700)
}

func TestTheWindowIsNeverDeleted(t *testing.T) {
	r := bigFilm()
	r.LimitBytes = 0
	expectDeleted(t, r, complete(479, 576), 479, 576)
}

func TestTheEndsAreNeverDeleted(t *testing.T) {
	r := bigFilm()
	r.LimitBytes = 0
	held := append(complete(0, 2), complete(1021, 1023)...)
	expectDeleted(t, r, held, 2, 1021)
}

func TestTheEndsOfAFileThatStartsPartWayThroughAPieceAreKeptWhole(t *testing.T) {
	r := bigFilm()
	r.LimitBytes = 0
	r.FileOffset = 2 * mib
	// The file's first 8 MiB is pieces 0 to 2, and its last 8 MiB pieces 1022 to 1024.
	held := append(complete(0, 3), complete(1021, 1024)...)
	expectDeleted(t, r, held, 3, 1021)
}

func TestAFilmThatFitsIsKeptWhole(t *testing.T) {
	r := bigFilm()
	r.KeepWhole = true
	expectDeleted(t, r, append(complete(0, 1023), partial(3, time.Hour)))
}

func TestAPartlyFetchedPieceOutsideTheWindowGoesAfterAMinuteWithoutAWrite(t *testing.T) {
	// 112 pieces and a part: over the limit.
	expectDeleted(t, bigFilm(), append(complete(480, 591), partial(700, time.Minute)), 700)
	expectDeleted(t, bigFilm(), append(complete(480, 591), partial(700, 59*time.Second)), 591)
}

func TestAPartlyFetchedPieceInTheWindowOrAtAnEndStays(t *testing.T) {
	r := bigFilm()
	r.LimitBytes = 0
	expectDeleted(t, r, []Piece{partial(500, time.Hour), partial(0, time.Hour), partial(1023, time.Hour)})
}

func TestAPartlyFetchedPieceStaysUnderTheLimit(t *testing.T) {
	expectDeleted(t, bigFilm(), []Piece{partial(700, time.Hour)})
}

func TestAPieceThatHasAllArrivedButIsNotCheckedYetStays(t *testing.T) {
	r := bigFilm()
	r.LimitBytes = 0
	expectDeleted(t, r, []Piece{{Index: 700, Bytes: 4 * mib, LastWrite: now.Add(-time.Hour)}})
}

func expectFetched(t *testing.T, r Rules, position int64, first, next, last Range) {
	t.Helper()
	if got, want := r.Fetch(position), (Order{first, next, last}); got != want {
		t.Errorf("fetched %v, want %v", got, want)
	}
}

func TestTheNext16MiBIsFetchedFirstThenTheRestOfTheWindow(t *testing.T) {
	expectFetched(t, bigFilm(), middle, Range{512, 516}, Range{516, 576}, Range{})
}

func TestFetchingFromPartWayThroughAPieceTakesThePieceAtEachEdge(t *testing.T) {
	expectFetched(t, bigFilm(), middle+mib, Range{512, 517}, Range{517, 577}, Range{})
}

func TestNothingIsFetchedPastTheEndOfTheFile(t *testing.T) {
	expectFetched(t, bigFilm(), 4092*mib, Range{1023, 1024}, Range{1024, 1024}, Range{})
}

func TestAPieceBiggerThanTheFirstBandIsStillFetchedFirst(t *testing.T) {
	r := bigFilm()
	r.PieceLength = 64 * mib
	expectFetched(t, r, middle, Range{32, 33}, Range{33, 36}, Range{})
}

func TestTheRestOfAFilmThatFitsIsFetchedAfterTheWindow(t *testing.T) {
	r := bigFilm()
	r.KeepWhole = true
	// The rest is the whole film, so what was skipped past is fetched too.
	expectFetched(t, r, middle, Range{512, 516}, Range{516, 576}, Range{0, 1024})
}

func TestAtTheEndOfAFilmThatFitsTheRestIsStillFetched(t *testing.T) {
	r := bigFilm()
	r.KeepWhole = true
	expectFetched(t, r, 4092*mib, Range{1023, 1024}, Range{1024, 1024}, Range{0, 1024})
}

func TestOnlyTheFilmsOwnPiecesAreFetchedFromATorrentOfSeveralFiles(t *testing.T) {
	r := bigFilm()
	r.KeepWhole = true
	r.FileOffset = 402 * mib // half way through piece 100
	r.FileLength = 400 * mib
	expectFetched(t, r, 0, Range{100, 105}, Range{105, 165}, Range{100, 201})
}
