/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.vod

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.opentv.R
import app.opentv.player.NextEpisodeCountdown.Overlay
import app.opentv.ui.design.HighlightStyle
import app.opentv.ui.design.HighlightSurface
import app.opentv.ui.design.ProgressBar
import app.opentv.ui.design.SetteeColors
import app.opentv.ui.design.SetteeShapes
import app.opentv.ui.design.SetteeType
import app.opentv.ui.design.Text
import app.opentv.ui.design.arriving
import app.opentv.ui.design.rememberArrival
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

/**
 * Reports every key press and touch on the player to [viewModel], so a run of episodes nobody is
 * watching is told apart from someone sitting there. Observes only: the event carries on as usual.
 */
fun Modifier.countsAsInput(viewModel: VodPlayerViewModel): Modifier = this
    .onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown) viewModel.input()
        false
    }
    .pointerInput(viewModel) {
        awaitPointerEventScope {
            while (true) {
                // Presses only: a mouse or air-remote pointer resting on the picture sends a stream
                // of moves that would otherwise keep resetting the run.
                if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) viewModel.input()
            }
        }
    }

/**
 * Draws the Next Episode card or "Are you still watching?" over the episode player, whichever
 * [viewModel] says is showing; [onStop] leaves the player.
 */
@Composable
fun NextEpisodeOverlay(viewModel: VodPlayerViewModel, onStop: () -> Unit, modifier: Modifier = Modifier) {
    val overlay by viewModel.overlay.collectAsState()
    val next by viewModel.nextEpisode.collectAsState()
    val scope = rememberCoroutineScope()

    Box(modifier.fillMaxSize()) {
        when (val showing = overlay) {
            is Overlay.Card -> next?.let { card ->
                BackHandler { viewModel.cancel() }
                NextEpisodeCardView(
                    card = card,
                    showing = showing,
                    onPlay = { scope.launch { viewModel.ok() } },
                    onCancel = viewModel::cancel,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(48.dp),
                )
            }
            is Overlay.StillWatching -> {
                BackHandler(onBack = onStop)
                StillWatchingPrompt(onContinue = { scope.launch { viewModel.continueWatching() } }, onStop = onStop)
            }
            Overlay.None -> Unit
        }
    }
}

/**
 * The Next Episode card in the bottom right: a still, the episode, a countdown, and Play now (where
 * the Highlight starts, so OK skips the credits straight away) beside Watch credits.
 */
@Composable
private fun NextEpisodeCardView(
    card: VodPlayerViewModel.NextEpisodeCard,
    showing: Overlay.Card,
    onPlay: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    // Keyed to the card arriving, not to [showing]: the countdown replaces it every second, and a
    // rise on each would bob the card up and down until it plays.
    val arrival = rememberArrival()
    Column(
        modifier
            .arriving(arrival, rise = 24.dp)
            .testTag(NEXT_EPISODE_CARD_TAG)
            .width(CARD_WIDTH)
            .background(SetteeColors.Surface, SetteeShapes.Card)
            .clip(SetteeShapes.Card),
    ) {
        // The still gives way to the words: on a screen too short for both, as a phone held sideways
        // is, it takes only the height they leave, rather than push the countdown and buttons off.
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .height(CARD_WIDTH * 9 / 16)
                .background(SetteeColors.Raised),
        ) {
            card.imageUrl?.let { url ->
                AsyncImage(
                    model = url,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            }
            // Along the still's foot rather than a row of its own, so the card is one height whether
            // it counts down or waits for OK.
            if (showing.counting) {
                ProgressBar(
                    showing.secondsLeft / COUNTDOWN_SECONDS,
                    Modifier.fillMaxWidth().align(Alignment.BottomStart),
                )
            }
        }
        Column(Modifier.padding(CARD_PADDING)) {
            Text(stringResource(R.string.player_next_episode_label), SetteeType.Body, color = SetteeColors.Accent)
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.common_season_episode, card.season, card.episode),
                SetteeType.Body,
                color = SetteeColors.QuietText,
            )
            Text(
                card.title.ifBlank {
                    stringResource(R.string.episode_untitled)
                },
                SetteeType.RowTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                if (showing.counting) {
                    pluralStringResource(R.plurals.player_next_episode_in, showing.secondsLeft, showing.secondsLeft)
                } else {
                    stringResource(R.string.player_next_episode_press_ok)
                },
                SetteeType.Body,
                color = SetteeColors.QuietText,
            )
            Spacer(Modifier.height(14.dp))
            // With the credits over there is nothing to watch: the same press leaves the player.
            val leave = if (showing.atEnd) R.string.common_back else R.string.player_watch_credits
            NextEpisodeButtons(
                stringResource(R.string.player_play_now),
                stringResource(leave),
                onPlay,
                onCancel,
                playModifier = Modifier.focusRequester(focus),
            )
        }
    }
}

/**
 * The Next Episode card's Play now and Watch credits (or Back), side by side, sharing the card's
 * width evenly at one height. Left to their own widths, the first took what it wanted and a longer
 * second ("Regarder le générique") wrapped in what was left, a button taller than its neighbour;
 * now a label too long for its half wraps inside it, and both buttons grow together (#507).
 */
@Composable
internal fun NextEpisodeButtons(
    play: String,
    leave: String,
    onPlay: () -> Unit,
    onLeave: () -> Unit,
    playModifier: Modifier = Modifier,
) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OverlayButton(play, onPlay, playModifier.weight(1f).fillMaxHeight())
        OverlayButton(leave, onLeave, Modifier.weight(1f).fillMaxHeight())
    }
}

/** "Are you still watching?" centred over a dimmed picture, with Keep watching highlighted. */
@Composable
private fun StillWatchingPrompt(onContinue: () -> Unit, onStop: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    // Whoever this is for is likely half-asleep, and the room going dark in one frame is the harshest
    // way to ask. Keyed to the prompt arriving, not to the stream being let go, which changes it in place.
    // Faded only, not risen: it fills the screen, so there's no place for it to rise into.
    val fade = rememberArrival(millis = STILL_WATCHING_FADE_MILLIS)
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = fade.value
                // Each draw faded on its own, not the whole screen drawn offscreen and faded: that would
                // be a full-screen buffer on a Stick. The words sit on the dim, so mid-fade they're a
                // touch see-through against it, which nobody sees in 300 ms.
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            .background(Dim),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(max = 560.dp)) {
            Text(stringResource(R.string.player_still_watching), SetteeType.ScreenTitle)
            Spacer(Modifier.height(28.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                OverlayButton(
                    stringResource(R.string.player_continue_watching),
                    onContinue,
                    Modifier.focusRequester(focus),
                )
                OverlayButton(stringResource(R.string.player_stop), onStop)
            }
        }
    }
}

/** A button drawn over the picture: the Next Episode card's, the question's, and Skip intro's. */
@Composable
internal fun OverlayButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    HighlightSurface(onClick = onClick, style = HighlightStyle.Button, modifier = modifier) { highlighted ->
        // Centred, for a button stretched wider or taller than its label.
        Text(
            label,
            SetteeType.RowTitle,
            color = if (highlighted) SetteeColors.OnAccent else SetteeColors.Text,
            textAlign = TextAlign.Center,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 20.dp, vertical = 10.dp),
        )
    }
}

private val CARD_WIDTH = 340.dp
private val CARD_PADDING = 16.dp

/** How wide the Next Episode card's buttons have to fit: its width inside its padding. */
internal val NEXT_EPISODE_BUTTONS_WIDTH = CARD_WIDTH - CARD_PADDING * 2

/** The Next Episode card, for tests to measure. */
internal const val NEXT_EPISODE_CARD_TAG = "next_episode_card"

// A touch longer than an overlay's 250 ms arrival: the whole picture dims, not a corner of it, and a
// dim that lands too quickly reads as a cut to someone half-asleep. If a frame of it misses on a Stick,
// it goes to 0, never longer (docs/LOOK.md, Motion and cost).
private const val STILL_WATCHING_FADE_MILLIS = 300
private const val COUNTDOWN_SECONDS = 15f

// A plain dim over the picture: LOOK.md rules out blur.
private val Dim = SetteeColors.Background.copy(alpha = 0.8f)
