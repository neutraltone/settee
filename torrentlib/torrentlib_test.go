/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package torrentlib

import "testing"

func TestVersionIsThePinnedLibrary(t *testing.T) {
	if got, want := Version(), "v1.64.0"; got != want {
		t.Errorf("Version() = %q, want %q", got, want)
	}
}
