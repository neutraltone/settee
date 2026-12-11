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
import androidx.compose.runtime.mutableLongStateOf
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
    val graph = remember { ServiceLocator.get(context) }
    val settings = graph.settings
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
        PinStep.Enter -> EnterPin(settings, graph.clock, onDone = { step = null })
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
 * Enter your PIN. Each try is checked once through [AppSettings.checkPin], as its last digit goes in
 * or on Save. During the wait after too many wrong PINs it says when to try again and checks nothing.
 * [onDone] when it's right.
 */
@Composable
private fun EnterPin(settings: AppSettings, clock: () -> Long, onDone: () -> Unit) {
    val tries = remember(settings) { PinTries(settings, clock) }
    val waitMinutes = rememberPinWaitMinutes(settings, clock)
    val wait = waitMinutes?.let { pluralStringResource(R.plurals.settings_parental_pin_wait, it, it) }
    val wrongPin = stringResource(R.string.settings_parental_wrong_pin)
    PinEntry(
        title = stringResource(R.string.settings_parental_enter_pin),
        refusal = { typed -> wait ?: wrongPin.takeIf { tries.wasWrong(typed) } },
        onTyped = tries::typed,
        onPin = {
            if (tries.saved(it)) {
                settings.markPinEntered()
                onDone()
            }
        },
        onCancel = onDone,
    )
}

/**
 * The tries on one Enter your PIN, each checked once. The entry screen asks whether to refuse an entry
 * on every redraw and again on Save, so the check can't go there: it would count one wrong PIN several
 * times, and record it while drawing. Here it runs as the last digit goes in ([typed]), or on Save for
 * an entry typed during a wait that has since ended ([saved]), which is never checked by itself.
 */
private class PinTries(private val settings: AppSettings, private val clock: () -> Long) {
    private var entry by mutableStateOf<String?>(null)
    private var result by mutableStateOf<PinCheck?>(null)

    fun typed(typed: String) {
        if (typed.length == PIN_LENGTH && settings.pinWaitRunningUntil(clock()) == null) tryOnce(typed)
    }

    /** Whether [typed] is the PIN, checking it if it hasn't been. */
    fun saved(typed: String): Boolean = tryOnce(typed) == PinCheck.Right

    /** Whether [typed] has been checked and was wrong. */
    fun wasWrong(typed: String): Boolean = entry == typed && result == PinCheck.Wrong

    private fun tryOnce(typed: String): PinCheck? {
        if (entry != typed) {
            val check = settings.checkPin(typed, clock())
            // A try that started a wait, or met one, says nothing once that wait is over: the box
            // shows the wait instead, and afterwards Save tries what's in it again.
            val kept = check.takeUnless { settings.pinWaitRunningUntil(clock()) != null }
            entry = typed.takeIf { kept != null }
            result = kept
            return check
        }
        return result
    }
}

/**
 * Minutes left of the wait after too many wrong PINs, rounded up, or null when there's none: redrawn
 * as each minute passes, and turning to null as the wait ends, so the PIN can be typed again without
 * leaving the screen. Read from [clock] on every redraw, so typing redraws it too.
 */
@Composable
private fun rememberPinWaitMinutes(settings: AppSettings, clock: () -> Long): Int? {
    val lockout by settings.pinLockout.collectAsState()
    // Moved on by the effect below, to redraw; the clock is read afresh whenever anything redraws.
    var shownAt by remember { mutableLongStateOf(clock()) }
    val now = maxOf(shownAt, clock())
    val left = lockout.waitRunningUntil(now)?.let { it - now }
    val minutes = left?.let { ((it + MINUTE_MILLIS - 1) / MINUTE_MILLIS).toInt() }
    // Keyed on the minutes shown rather than looping, so it waits again only once the count has
    // changed: a clock that skips delays (a test's) would otherwise spin with the count unchanged.
    LaunchedEffect(lockout, minutes) {
        // Until the rounded-up count drops by one, or the wait ends.
        delay(((left ?: return@LaunchedEffect) - 1) % MINUTE_MILLIS + 1)
        shownAt = clock()
    }
    return minutes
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

/** Four digits on the number keyboard, hidden as they're typed. Fewer than four saves nothing. */
@Composable
private fun PinEntry(
    title: String,
    onPin: (String) -> Unit,
    onCancel: () -> Unit,
    refusal: (String) -> String? = { null },
    onTyped: (String) -> Unit = {},
) {
    EntryWindow(
        title = title,
        initial = "",
        keyboardType = KeyboardType.NumberPassword,
        maxLength = PIN_LENGTH,
        refusal = refusal,
        onTyped = onTyped,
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
