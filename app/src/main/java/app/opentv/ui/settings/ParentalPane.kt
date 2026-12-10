/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import app.opentv.R
import app.opentv.core.AppSettings
import app.opentv.core.PinCheck
import app.opentv.core.ServiceLocator
import app.opentv.ui.design.ListRow
import kotlinx.coroutines.delay

/**
 * Parental lock (GLOSSARY: Parental Lock). With a PIN set, the pane shows only "Enter your PIN"
 * until the PIN is entered, and then its settings until the app closes. With none, it shows the
 * settings and a row to set one.
 *
 * The PIN is a family lock, not a vault: four digits stored as a salted hash, enough to stop casual
 * access, not a serious attacker. Five wrong PINs in a row start a wait, so it can't be found by
 * trying them all (#503).
 */
@Composable
internal fun ParentalPane(onOpenLockedCategories: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { ServiceLocator.get(context).settings }
    val pinIsSet by settings.pinIsSet.collectAsState()
    val pinEntered by settings.pinEntered.collectAsState()
    var step by remember { mutableStateOf<PinStep?>(null) }
    val mismatch = stringResource(R.string.settings_parental_pin_mismatch)

    if (pinIsSet && !pinEntered) {
        ListRow(stringResource(R.string.settings_parental_enter_pin), onClick = { step = PinStep.Enter }, opens = true)
    } else {
        ParentalSettings(pinIsSet, onSetPin = { step = PinStep.Choose }, onOpenLockedCategories)
    }

    when (val current = step) {
        PinStep.Enter -> EnterPin(settings, onDone = { step = null })
        PinStep.Choose -> PinEntry(
            title = stringResource(R.string.settings_parental_choose_pin),
            onPin = { step = PinStep.Confirm(it) },
            onCancel = { step = null },
        )
        is PinStep.Confirm -> PinEntry(
            title = stringResource(R.string.settings_parental_confirm_pin),
            refusal = { if (it.length == PIN_LENGTH && it != current.pin) mismatch else null },
            onPin = {
                if (it == current.pin) {
                    settings.setPin(it)
                    // Whoever just chose the PIN knows it, so the settings stay open.
                    settings.markPinEntered()
                    step = null
                }
            },
            onCancel = { step = null },
        )
        null -> Unit
    }
}

/**
 * Enter your PIN. Each entry is checked once through [AppSettings.checkPin]; during the wait after
 * too many wrong PINs it says when to try again and checks nothing. [onDone] when it's right.
 */
@Composable
private fun EnterPin(settings: AppSettings, onDone: () -> Unit) {
    val check = rememberPinCheck(settings)
    val waitMinutes = rememberPinWaitMinutes(settings)
    val wait = waitMinutes?.let { pluralStringResource(R.plurals.settings_parental_pin_wait, it, it) }
    val wrongPin = stringResource(R.string.settings_parental_wrong_pin)
    PinEntry(
        title = stringResource(R.string.settings_parental_enter_pin),
        refusal = {
            when {
                wait != null -> wait
                it.length < PIN_LENGTH -> null
                check(it) == PinCheck.Right -> null
                // A fifth wrong PIN says so; the wait's sentence follows as its wait starts.
                else -> wrongPin
            }
        },
        onPin = {
            if (check(it) == PinCheck.Right) {
                settings.markPinEntered()
                onDone()
            }
        },
        onCancel = onDone,
    )
}

@Composable
private fun ParentalSettings(pinIsSet: Boolean, onSetPin: () -> Unit, onOpenLockedCategories: () -> Unit) {
    val context = LocalContext.current
    val graph = remember { ServiceLocator.get(context) }
    val settings = graph.settings
    // Counted against today's categories, as Locked categories draws its switches: the stored keys
    // also hold categories a provider has dropped, or another device's provider lists (they're kept
    // in case they come back), and counting those said more were locked than the switches showed.
    val locked = graph.channelLineup.lockedCategoryCount.collectAsState(initial = null as Int?).value
    val unlocked by settings.hiddenUnlocked.collectAsState()
    val lockedRow = screenRow("locked-categories", onOpenLockedCategories)

    ListRow(
        stringResource(R.string.settings_parental_show_hidden),
        onClick = { settings.setHiddenUnlocked(!unlocked) },
        switch = unlocked,
        note = stringResource(R.string.settings_parental_show_hidden_note),
    )
    ListRow(
        stringResource(if (pinIsSet) R.string.settings_parental_change_pin else R.string.settings_parental_set_pin),
        onClick = onSetPin,
        opens = true,
    )
    if (pinIsSet) {
        ListRow(stringResource(R.string.parental_remove_pin), onClick = settings::clearPin)
    }
    // A row that opens the categories on a screen of their own, not a switch per category here: a
    // big provider has hundreds, and highlighting Parental lock on the way down composed them all.
    ListRow(
        stringResource(R.string.parental_locked_categories),
        onClick = lockedRow.open,
        modifier = lockedRow.modifier,
        value = when (locked) {
            // Nothing until the categories have been read, rather than None and then a count.
            null -> null
            0 -> stringResource(R.string.parental_locked_none)
            else -> pluralStringResource(R.plurals.parental_locked_count, locked, locked)
        },
        opens = true,
    )
}

/**
 * Checks a typed PIN through [AppSettings.checkPin] once per entry. The entry screen asks as the last
 * digit goes in, on every redraw after, and again on Save, and each of those checking afresh would
 * count one wrong PIN several times. Typing a different entry checks again.
 */
@Composable
private fun rememberPinCheck(settings: AppSettings): (String) -> PinCheck {
    val last = remember { arrayOfNulls<Pair<String, PinCheck>>(1) }
    return remember(settings) {
        { entry ->
            last[0]?.takeIf { (checked, result) -> checked == entry && result !is PinCheck.Waiting }?.second
                ?: settings.checkPin(entry).also { last[0] = entry to it }
        }
    }
}

/**
 * Minutes left of the wait after too many wrong PINs, rounded up, or null when there's none: redrawn
 * as each minute passes, and turning to null as the wait ends, so the PIN can be typed again without
 * leaving the screen.
 */
@Composable
private fun rememberPinWaitMinutes(settings: AppSettings): Int? {
    val ends by settings.pinWaitEnds.collectAsState()
    var redraw by remember { mutableIntStateOf(0) }
    val minutes = remember(ends, redraw) {
        settings.pinWaitEndsAt()?.let {
            ((it - System.currentTimeMillis() + MINUTE_MILLIS - 1) / MINUTE_MILLIS).toInt()
        }
    }
    // Keyed on the minutes shown rather than looping, so it waits again only once the count has
    // changed: a clock that skips delays (a test's) would otherwise spin with the count unchanged.
    LaunchedEffect(ends, minutes) {
        val left = (settings.pinWaitEndsAt() ?: return@LaunchedEffect) - System.currentTimeMillis()
        // Until the rounded-up count drops by one, or the wait ends.
        delay((left - 1) % MINUTE_MILLIS + 1)
        redraw++
    }
    return minutes
}

/** Four digits on the number keyboard, hidden as they're typed. Fewer than four saves nothing. */
@Composable
private fun PinEntry(
    title: String,
    onPin: (String) -> Unit,
    onCancel: () -> Unit,
    refusal: (String) -> String? = { null },
) {
    EntryWindow(
        title = title,
        initial = "",
        keyboardType = KeyboardType.NumberPassword,
        maxLength = PIN_LENGTH,
        refusal = refusal,
        onSave = { if (it.length == PIN_LENGTH && it.all(Char::isDigit)) onPin(it) },
        onCancel = onCancel,
    )
}

private sealed interface PinStep {
    data object Enter : PinStep
    data object Choose : PinStep
    data class Confirm(val pin: String) : PinStep
}

private const val PIN_LENGTH = 4

private const val MINUTE_MILLIS = 60_000L
