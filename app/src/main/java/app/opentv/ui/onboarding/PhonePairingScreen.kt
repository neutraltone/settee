/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.onboarding

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.opentv.R
import app.opentv.core.ErrorWording
import app.opentv.core.ServerProblem
import app.opentv.core.ServiceLocator
import app.opentv.core.ViewerError
import app.opentv.pairing.PairingServer
import app.opentv.pairing.QrCodes
import app.opentv.ui.HelpButton
import app.opentv.ui.design.AerialTv
import app.opentv.ui.design.ButtonFlow
import app.opentv.ui.design.ErrorMessage
import app.opentv.ui.design.PillButton
import app.opentv.ui.design.ScreenFrame
import app.opentv.ui.design.SetteeColors
import app.opentv.ui.design.SetteeShapes
import app.opentv.ui.design.SetteeType
import app.opentv.ui.design.Text
import app.opentv.ui.settings.ScreenKeptOnWhile
import app.opentv.update.startsFocused

/**
 * "Set it up from your phone."
 *
 * Shows a QR code pointing at a web server running on this television, plus a six-digit code
 * the phone must echo back. See [PairingServer] for why it works this way rather than through
 * a website.
 */
@Composable
fun PhonePairingScreen(
    onReceived: (PairingServer.State.Received) -> Unit,
    onCancel: () -> Unit,
    mode: PairingServer.Mode = PairingServer.Mode.Provider(),
    /** True once Setup's OpenSubtitles step is taking the address over, so leaving doesn't close it. */
    keepListening: () -> Boolean = { false },
) {
    val context = LocalContext.current
    val server = remember(context) { ServiceLocator.get(context).pairingServer }
    val state by server.state.collectAsState()

    ScreenKeptOnWhile(state is PairingServer.State.Listening && !keepListening())
    DisposableEffect(Unit) {
        server.start(mode)
        onDispose {
            // Never leave a socket listening on someone's home network after they have
            // navigated away, unless the OpenSubtitles step is carrying on with it.
            if (!keepListening()) server.stop()
        }
    }

    LaunchedEffect(state) {
        (state as? PairingServer.State.Received)?.let(onReceived)
        // Back from Setup's OpenSubtitles step, which stops the server as it goes, after this screen
        // has started it again: listen again, with a new address, as the step does the other way round.
        if (state == PairingServer.State.Idle && !keepListening()) server.start(mode)
    }

    ScreenFrame {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            // Handed on to the OpenSubtitles step, it stays on Got it: the server listens again for the
            // sign-in as the channels come in, which would otherwise show the code again for the moment
            // before that step opens.
            if (keepListening()) {
                PairingConnecting()
                return@Box
            }
            when (val current = state) {
                is PairingServer.State.Listening -> Listening(current.session, onCancel)

                is PairingServer.State.Failed -> {
                    val wording = ServiceLocator.get(LocalContext.current).errorWording
                    val reason = remember(current) { describePairingFailure(wording, current) }
                    PairingFailed(reason, onTryAgain = { server.start(mode) }, onTypeHere = onCancel)
                }

                // An OpenSubtitles sign-in only arrives once a later step has taken over, and add-ons only
                // in Settings, so neither is seen here.
                is PairingServer.State.Received,
                is PairingServer.State.SignInReceived,
                is PairingServer.State.AddonReceived,
                PairingServer.State.AddonsDone,
                PairingServer.State.KeySkipped,
                -> PairingConnecting()

                PairingServer.State.Idle -> PairingStarting()
            }
        }
    }
}

/** Why the phone can't set it up, with the Highlight on Try again. */
@Composable
internal fun PairingFailed(reason: ViewerError, onTryAgain: () -> Unit, onTypeHere: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(R.string.pairing_stopped), SetteeType.Section)
        Spacer(Modifier.height(10.dp))
        ErrorMessage(reason.sentence, reason.detailLine, help = { HelpButton(reason) })
        Spacer(Modifier.height(24.dp))
        ButtonFlow {
            PillButton(
                stringResource(R.string.common_try_again),
                onClick = onTryAgain,
                modifier = Modifier.startsFocused(),
            )
            PillButton(stringResource(R.string.pairing_type_here), onClick = onTypeHere)
        }
    }
}

/** Waiting for this TV's pairing server to start listening. */
@Composable
internal fun PairingStarting(modifier: Modifier = Modifier) {
    AerialTv(stringResource(R.string.pairing_starting), modifier)
}

/** The phone has sent its details, and the provider is being tried with them. */
@Composable
internal fun PairingConnecting(modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        AerialTv(stringResource(R.string.progress_still_working))
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.pairing_got_it), SetteeType.Body)
    }
}

@Composable
internal fun Listening(session: PairingServer.Session, onCancel: () -> Unit) {
    // Generated once per session rather than on every recomposition — encoding is not free
    // and the content does not change.
    val qr = remember(session.url) { QrCodes.render(session.url, QR_SIZE_PX) }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(48.dp),
    ) {
        if (qr != null) {
            Image(
                bitmap = qr.asImageBitmap(),
                contentDescription = stringResource(R.string.pairing_qr_desc),
                modifier = Modifier
                    .size(300.dp)
                    .clip(SetteeShapes.Card)
                    .background(Color.White)
                    .padding(12.dp),
            )
        }

        Column(Modifier.widthIn(max = 520.dp)) {
            Text(stringResource(R.string.pairing_setup_title), SetteeType.ScreenTitle)
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.pairing_setup_desc), SetteeType.Synopsis, color = SetteeColors.QuietText)

            Spacer(Modifier.height(28.dp))
            Text(stringResource(R.string.pairing_enter_code), SetteeType.Body, color = SetteeColors.QuietText)
            Spacer(Modifier.height(6.dp))
            Text(
                // Spaced out because it is being read across a room and typed into a phone.
                text = session.confirmCode.toCharArray().joinToString("  "),
                style = SetteeType.Display,
                color = SetteeColors.Accent,
            )

            Spacer(Modifier.height(24.dp))
            Text(stringResource(R.string.pairing_camera_fail), SetteeType.Body, color = SetteeColors.QuietText)
            Spacer(Modifier.height(4.dp))
            Text(session.shortUrl, SetteeType.Section)

            Spacer(Modifier.height(32.dp))
            PillButton(
                stringResource(R.string.pairing_type_on_tv),
                onClick = onCancel,
                modifier = Modifier.startsFocused(),
            )
        }
    }
}

private const val QR_SIZE_PX = 600

/** What [failed] says to the viewer (docs/ERRORS.md). */
internal fun describePairingFailure(wording: ErrorWording, failed: PairingServer.State.Failed): ViewerError =
    when (failed.problem) {
        ServerProblem.NO_NETWORK -> wording.ofHardware(
            R.string.pairing_no_network_tv,
            R.string.pairing_no_network_device,
        )
        ServerProblem.COULDNT_START ->
            wording.ofHardware(R.string.pairing_failed_tv, R.string.pairing_failed_device, failed.code)
        ServerProblem.TIMED_OUT -> wording.of(R.string.pairing_timed_out)
        ServerProblem.TOO_MANY_CODES -> wording.of(R.string.pairing_too_many_codes)
    }
