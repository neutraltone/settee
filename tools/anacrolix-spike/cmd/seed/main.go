/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */

// Command seed is a throwaway (#701): shares one local file as a torrent, so the emulator has a
// legal film with a known peer (the Mac, at 10.0.2.2 from the emulator) to play through the spike.
package main

import (
	"flag"
	"fmt"
	"log"
	"net/url"
	"os"
	"os/signal"
	"path/filepath"
	"time"

	"github.com/anacrolix/torrent"
	"github.com/anacrolix/torrent/bencode"
	"github.com/anacrolix/torrent/metainfo"
	"github.com/anacrolix/torrent/storage"
	"golang.org/x/time/rate"
)

func main() {
	file := flag.String("file", "", "the file to share")
	port := flag.Int("port", 42069, "port to listen on")
	pieceKiB := flag.Int64("piece", 1024, "piece length, KiB")
	upKiB := flag.Int("up", 3072, "upload limit, KiB/s; 0 for none")
	peerHost := flag.String("peer-host", "10.0.2.2", "how the player reaches this machine")
	flag.Parse()
	if *file == "" {
		flag.Usage()
		os.Exit(2)
	}
	abs, err := filepath.Abs(*file)
	must(err)

	info := metainfo.Info{PieceLength: *pieceKiB * 1024}
	must(info.BuildFromFilePath(abs))
	infoBytes, err := bencode.Marshal(info)
	must(err)
	mi := metainfo.MetaInfo{InfoBytes: infoBytes, CreationDate: time.Now().Unix()}

	cc := torrent.NewDefaultClientConfig()
	cc.Seed = true
	cc.ListenPort = *port
	cc.NoDefaultPortForwarding = true
	cc.NoDHT = true
	cc.DisableWebtorrent = true
	if *upKiB > 0 {
		cc.UploadRateLimiter = rate.NewLimiter(rate.Limit(*upKiB*1024), 256*1024)
	}
	cl, err := torrent.NewClient(cc)
	must(err)
	defer cl.Close()
	t, _ := cl.AddTorrentOpt(torrent.AddTorrentOpts{
		InfoHash: mi.HashInfoBytes(),
		Storage:  storage.NewFileOpts(storage.NewFileClientOpts{ClientBaseDir: filepath.Dir(abs)}),
	})
	must(t.SetInfoBytes(infoBytes))
	<-t.GotInfo()
	log.Printf("seed: checking %s", abs)
	t.VerifyData()
	log.Printf("seed: %d of %d pieces complete", t.Stats().PiecesComplete, t.NumPieces())

	peer := url.QueryEscape(fmt.Sprintf("peer:%s:%d", *peerHost, *port))
	fmt.Printf("\ninfohash %s\nmagnet:?xt=urn:btih:%s&tr=%s\n\n", t.InfoHash().HexString(), t.InfoHash().HexString(), peer)

	stop := make(chan os.Signal, 1)
	signal.Notify(stop, os.Interrupt)
	tick := time.NewTicker(10 * time.Second)
	for {
		select {
		case <-stop:
			return
		case <-tick.C:
			s := t.Stats()
			log.Printf("seed: peers %d, uploaded %d MiB", s.ActivePeers, s.BytesWrittenData.Int64()>>20)
		}
	}
}

func must(err error) {
	if err != nil {
		log.Fatal(err)
	}
}
