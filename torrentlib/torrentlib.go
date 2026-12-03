/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */

// Package torrentlib is Settee's wrapper around anacrolix/torrent (ADR 0014). gomobile turns its
// exported API into the AAR the app uses.
package torrentlib

import (
	"reflect"
	"runtime/debug"

	"github.com/anacrolix/torrent"
)

const modulePath = "github.com/anacrolix/torrent"

// The real client's code has to be in the AAR, or a build that can't link or load it would pass.
// Go leaves out code nothing refers to.
var newClient = torrent.NewClient

// Version is the anacrolix/torrent version built in, such as "v1.64.0", or "" if the library
// isn't there.
func Version() string {
	info, ok := debug.ReadBuildInfo()
	if !ok || reflect.ValueOf(newClient).IsNil() {
		return ""
	}
	for _, dep := range info.Deps {
		if dep.Path == modulePath {
			return dep.Version
		}
	}
	return ""
}
