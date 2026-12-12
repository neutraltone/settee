/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.vod

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.opentv.R
import app.opentv.core.freeSpaceGigabytes
import app.opentv.core.freeSpaceText
import app.opentv.data.model.StreamLink
import app.opentv.data.repo.RankedStream
import app.opentv.ui.design.HighlightStyle
import app.opentv.ui.design.HighlightSurface
import app.opentv.ui.design.SetteeColors
import app.opentv.ui.design.SetteeShapes
import app.opentv.ui.design.SetteeType
import app.opentv.ui.design.Text
import app.opentv.ui.detailLine
import java.text.NumberFormat

/** How much free space the torrents greyed for want of it need. */
@Composable
internal fun NeedsSpaceLine(freeNeeded: Long, modifier: Modifier = Modifier) {
    Text(
        stringResource(
            R.string.vod_addon_needs_space,
            stringResource(R.string.common_size_gb, freeSpaceGigabytes(freeNeeded)),
        ),
        style = SetteeType.Body,
        color = SetteeColors.QuietText,
        modifier = modifier,
    )
}

/**
 * Whether a row can be picked: every link, and torrents while the Torrents switch is on that this device
 * has room for. Others are still listed, greyed, so the viewer sees an add-on found something and how to
 * play it.
 */
internal fun AddonSearch.Results.pickable(ranked: RankedStream): Boolean =
    ranked.stream.link !is StreamLink.Torrent || (torrentsOn && !lacksSpace(ranked))

/** Whether there's too little free space for [ranked], a torrent. One whose size nobody said is given a go. */
internal fun AddonSearch.Results.lacksSpace(ranked: RankedStream): Boolean = ranked.stream.link is StreamLink.Torrent &&
    ranked.sizeBytes != null &&
    torrentSpace?.plays(ranked.sizeBytes) == false

/**
 * One row per stream, greyed and passed over by the Highlight for one that can't be picked. Until the
 * viewer moves, the Highlight stays on the top row that can be picked as better streams arrive above
 * it; once they have, a stream arriving leaves it where they put it.
 */
@Composable
internal fun StreamList(search: AddonSearch.Results, onPick: (RankedStream) -> Unit) {
    val streams = search.streams
    val first = remember { FocusRequester() }
    val firstPickable = streams.indexOfFirst { search.pickable(it) }
    val list = rememberLazyListState()
    var moved by remember { mutableStateOf(false) }
    LaunchedEffect(streams) {
        if (!moved) {
            withFrameNanos {}
            list.scrollToItem(0)
            runCatching { first.requestFocus() }
        }
    }
    LazyColumn(
        state = list,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.heightIn(max = 360.dp),
    ) {
        itemsIndexed(streams, key = { _, ranked -> ranked.stream.link.toString() }) { index, stream ->
            HighlightSurface(
                onClick = { onPick(stream) },
                style = HighlightStyle.Row,
                enabled = search.pickable(stream),
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (index == firstPickable) Modifier.focusRequester(first) else Modifier)
                    .onFocusChanged { if (it.isFocused && index != firstPickable) moved = true },
            ) { highlighted ->
                val titleColour = when {
                    highlighted -> SetteeColors.OnAccent
                    search.pickable(stream) -> SetteeColors.Text
                    else -> SetteeColors.QuietText
                }
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stream.stream.title,
                            style = SetteeType.RowTitle,
                            color = titleColour,
                            maxLines = 2,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        // Only torrents carry one: they're the streams that work differently (they
                        // need room and depend on people sharing), so the mark stands out.
                        if (stream.stream.link is StreamLink.Torrent) {
                            Spacer(Modifier.width(10.dp))
                            TorrentBadge(highlighted)
                        }
                    }
                    Text(
                        streamLabel(stream, sharersText(stream.sharers)),
                        style = SetteeType.Body,
                        color = if (highlighted) SetteeColors.OnAccent else SetteeColors.QuietText,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * The quiet pill after a torrent's title: Mushroom on Cushion, never the accent, which on a TV reads as
 * something to press. On the Highlight it turns plum-ink on cream, like the rest of the row.
 */
@Composable
private fun TorrentBadge(highlighted: Boolean) {
    Text(
        stringResource(R.string.vod_addon_torrent),
        style = SetteeType.Body,
        color = if (highlighted) SetteeColors.OnAccent else SetteeColors.QuietText,
        maxLines = 1,
        modifier = Modifier
            .background(if (highlighted) SetteeColors.Text else SetteeColors.Raised, SetteeShapes.Pill)
            .padding(horizontal = 10.dp),
    )
}

/**
 * Which add-on sent [stream], its Quality, its size and, for a torrent, how many are sharing it
 * ([sharers]), where known: `Films · FHD · 2.1 GB · 45 people sharing`.
 */
@Composable
private fun streamLabel(stream: RankedStream, sharers: String?): String = detailLine(
    listOf(stream.stream.addonName, stream.qualityLabel, stream.sizeBytes?.let { sizeText(it) }, sharers),
)

@Composable
private fun sharersText(sharers: Int?): String? =
    sharers?.let { pluralStringResource(R.plurals.vod_addon_sharers, it, it) }

/**
 * A size as add-ons and Stremio write them, in binary gigabytes or megabytes, in the viewer's digits: the
 * same number as in the stream's title beside it. The free-space line is decimal ([freeSpaceText]), as
 * Android's storage settings are, so the two aren't quite the same unit.
 */
@Composable
private fun sizeText(bytes: Long): String {
    val format = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }
    return if (bytes >= GIGABYTE) {
        stringResource(R.string.common_size_gb, format.format(bytes.toDouble() / GIGABYTE))
    } else {
        stringResource(R.string.common_size_mb, format.format(bytes.toDouble() / MEGABYTE))
    }
}

private const val GIGABYTE = 1L shl 30
private const val MEGABYTE = 1L shl 20
