/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import app.opentv.data.model.StremioAddon
import app.opentv.data.repo.ArrivalClock
import app.opentv.data.repo.Profiles
import app.opentv.data.repo.WaitingProgress
import app.opentv.data.repo.isNewerChange
import app.opentv.sync.SyncCategoryLock
import app.opentv.sync.SyncProfileAdd
import app.opentv.sync.SyncProfileRename
import app.opentv.sync.SyncProviderRename
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The handful of user preferences that are not "data" (sources, guides) but "how the app
 * behaves". Backed by [android.content.SharedPreferences] rather than DataStore on purpose:
 * three flags read at composition time do not need an async, Flow-based store and the
 * ceremony that comes with it. Each setting is also mirrored into a [StateFlow] so Compose
 * recomposes the moment one changes.
 */
class AppSettings private constructor(context: Context, fileName: String = "opentv_settings") {

    private val prefs = context.applicationContext.getSharedPreferences(fileName, Context.MODE_PRIVATE)

    init {
        // Viewers no longer enter a TMDB Key (#515). One saved before would otherwise stay in this file,
        // and in Android's backups of it, with nothing left to read or remove it.
        if (prefs.contains(KEY_OLD_TMDB_KEY)) prefs.edit { remove(KEY_OLD_TMDB_KEY) }
    }

    private val addonJson = Json { ignoreUnknownKeys = true }

    /** Whether the selected channel plays live inside the guide's preview pane. */
    private val _guidePreviewVideo = MutableStateFlow(prefs.getBoolean(KEY_PREVIEW_VIDEO, true))
    val guidePreviewVideo: StateFlow<Boolean> = _guidePreviewVideo.asStateFlow()

    /** Whether the guide preview plays sound (off by default — quieter while browsing). */
    private val _guidePreviewSound = MutableStateFlow(prefs.getBoolean(KEY_PREVIEW_SOUND, false))
    val guidePreviewSound: StateFlow<Boolean> = _guidePreviewSound.asStateFlow()

    /** The profile whose watch history is active. Defaults to the base profile. */
    private val _activeProfileId = MutableStateFlow(prefs.getLong(KEY_ACTIVE_PROFILE, Profiles.BASE_PROFILE_ID))
    val activeProfileId: StateFlow<Long> = _activeProfileId.asStateFlow()

    fun setActiveProfile(id: Long) {
        prefs.edit { putLong(KEY_ACTIVE_PROFILE, id) }
        _activeProfileId.value = id
    }

    /**
     * Names of Profiles removed on this device, which sync must not bring back (ADR 0005). They stay
     * on this device, and outlive a database rebuild, since a name isn't a row. As written when
     * removed: [Profiles] does the matching, so it stays the one rule for what counts as the same name.
     */
    fun removedProfileNames(): Set<String> = prefs.getStringSet(KEY_REMOVED_PROFILES, emptySet())!!.toSet()

    fun setRemovedProfileNames(names: Set<String>) = prefs.edit { putStringSet(KEY_REMOVED_PROFILES, names) }

    /** Every Profile Rename this device has made or received, passed on so old files keep resolving. */
    fun profileRenames(): List<SyncProfileRename> = readJsonList(KEY_PROFILE_RENAMES)

    fun setProfileRenames(renames: List<SyncProfileRename>) =
        prefs.edit { putString(KEY_PROFILE_RENAMES, addonJson.encodeToString(renames)) }

    /** Every Profile added deliberately, here or on a device this one heard from, kept like [profileRenames]. */
    fun profileAdds(): List<SyncProfileAdd> = readJsonList(KEY_PROFILE_ADDS)

    fun setProfileAdds(adds: List<SyncProfileAdd>) =
        prefs.edit { putString(KEY_PROFILE_ADDS, addonJson.encodeToString(adds)) }

    /** Every provider rename this device has made or received, kept like [profileRenames] (ADR 0004). */
    fun providerRenames(): List<SyncProviderRename> = readJsonList(KEY_PROVIDER_RENAMES)

    fun setProviderRenames(renames: List<SyncProviderRename>) =
        prefs.edit { putString(KEY_PROVIDER_RENAMES, addonJson.encodeToString(renames)) }

    /**
     * Provider renames received that couldn't apply yet, because no provider here had the old name or
     * another already had the new one: tried again with each sync and each provider added.
     */
    fun pendingProviderRenames(): List<SyncProviderRename> = readJsonList(KEY_PENDING_PROVIDER_RENAMES)

    fun setPendingProviderRenames(renames: List<SyncProviderRename>) =
        prefs.edit { putString(KEY_PENDING_PROVIDER_RENAMES, addonJson.encodeToString(renames)) }

    private inline fun <reified T> readJsonList(key: String): List<T> = runCatching {
        prefs.getString(key, null)?.let { addonJson.decodeFromString<List<T>>(it) }
    }.getOrNull() ?: emptyList()

    /**
     * Called when the database is rebuilt from scratch. Rows are gone and ids restart from 1, so
     * every setting that names a row goes back to its default; the VOD stamps go too, or opening
     * Movies or Shows would skip the download and leave them empty.
     */
    fun forgetDatabaseRows() {
        setActiveProfile(Profiles.BASE_PROFILE_ID)
        lastChannelId = 0L
        forgetVodFetches()
        prefs.edit {
            remove(KEY_SYNC_EPISODES_NOT_FOUND)
            remove(KEY_SETUP_SOURCE)
        }
        selfEnabledGuide = null
        matchedCatalogueSync = 0L
    }

    // ---- Parental controls -------------------------------------------------------------------

    /** Whether a parental PIN is set. The PIN itself is only ever stored as a salted hash. */
    private val _pinIsSet = MutableStateFlow(prefs.getString(KEY_PIN_HASH, null) != null)
    val pinIsSet: StateFlow<Boolean> = _pinIsSet.asStateFlow()

    /** Category group keys the user has marked adult/hidden. */
    private val _hiddenCategories =
        MutableStateFlow(prefs.getStringSet(KEY_HIDDEN_CATS, emptySet())!!.toSet())
    val hiddenCategories: StateFlow<Set<String>> = _hiddenCategories.asStateFlow()

    /**
     * Session unlock. Deliberately *not* persisted: revealing hidden categories lasts until the
     * app is next launched, so a child restarting the app is back behind the lock.
     */
    private val _hiddenUnlocked = MutableStateFlow(false)
    val hiddenUnlocked: StateFlow<Boolean> = _hiddenUnlocked.asStateFlow()

    fun setPin(pin: String) {
        prefs.edit {
            putString(KEY_PIN_HASH, hashPin(pin))
            forgetWrongPins()
        }
        _pinIsSet.value = true
    }

    fun clearPin() {
        prefs.edit {
            remove(KEY_PIN_HASH)
            forgetWrongPins()
        }
        _pinIsSet.value = false
        _hiddenUnlocked.value = true
        _pinWaitEnds.value = null
    }

    fun verifyPin(pin: String): Boolean {
        val stored = prefs.getString(KEY_PIN_HASH, null) ?: return true
        return stored == hashPin(pin)
    }

    /**
     * When the wait after too many wrong PINs ends, or null if there isn't one. Kept in prefs, as the
     * count of wrong PINs is, so leaving the screen or restarting the app doesn't cut a wait short.
     * Can be in the past: [pinWaitEndsAt] says whether it's still running.
     */
    private val _pinWaitEnds = MutableStateFlow(prefs.getLong(KEY_PIN_WAIT_ENDS, 0L).takeIf { it > 0L })
    val pinWaitEnds: StateFlow<Long?> = _pinWaitEnds.asStateFlow()

    /** When the wait for another PIN ends, if it's still running at [now]. */
    fun pinWaitEndsAt(now: Long = System.currentTimeMillis()): Long? = _pinWaitEnds.value?.takeIf { it > now }

    // The pane checks a typed PIN as the last digit goes in and again on Save, so the count can't go
    // in verifyPin: one entry would count twice. Entering goes through here, once per entry.
    private val pinChecks = Any()

    /**
     * Checks [pin] and records the result: every [WRONG_PINS_PER_WAIT]th wrong PIN in a row starts a
     * wait, a minute and then double the last, up to [MAX_PIN_WAIT_MILLIS]. During it nothing is
     * checked or counted, so even the right PIN is turned away. The right PIN forgets the count.
     */
    fun checkPin(pin: String, now: Long = System.currentTimeMillis()): PinCheck = synchronized(pinChecks) {
        pinWaitEndsAt(now)?.let { return PinCheck.Waiting(it) }
        if (verifyPin(pin)) {
            if (prefs.getInt(KEY_WRONG_PINS, 0) > 0 || prefs.getInt(KEY_PIN_WAITS, 0) > 0) {
                prefs.edit { forgetWrongPins() }
                _pinWaitEnds.value = null
            }
            return PinCheck.Right
        }
        val wrong = prefs.getInt(KEY_WRONG_PINS, 0) + 1
        if (wrong < WRONG_PINS_PER_WAIT) {
            prefs.edit { putInt(KEY_WRONG_PINS, wrong) }
            return PinCheck.Wrong
        }
        val waits = prefs.getInt(KEY_PIN_WAITS, 0)
        // Shifted no further than an hour's worth needs, so a long run of waits can't overflow.
        val wait = minOf(FIRST_PIN_WAIT_MILLIS shl minOf(waits, MAX_PIN_WAIT_DOUBLINGS), MAX_PIN_WAIT_MILLIS)
        val ends = now + wait
        prefs.edit {
            putInt(KEY_WRONG_PINS, 0)
            putInt(KEY_PIN_WAITS, waits + 1)
            putLong(KEY_PIN_WAIT_ENDS, ends)
        }
        _pinWaitEnds.value = ends
        PinCheck.Wrong
    }

    private fun android.content.SharedPreferences.Editor.forgetWrongPins() {
        remove(KEY_WRONG_PINS)
        remove(KEY_PIN_WAITS)
        remove(KEY_PIN_WAIT_ENDS)
    }

    /**
     * Whether the PIN has been entered since the app started, which opens Parental lock's settings.
     * Not persisted, like [hiddenUnlocked], so closing the app locks them again.
     */
    private val _pinEntered = MutableStateFlow(false)
    val pinEntered: StateFlow<Boolean> = _pinEntered.asStateFlow()

    /**
     * Opens Parental lock's settings until the app closes, once [checkPin] has said the PIN is right
     * or the viewer has just chosen it. Takes no PIN itself, so there's one way to try one.
     */
    fun markPinEntered() {
        _pinEntered.value = true
    }

    /** Locks Parental lock's settings again, as closing the app does. */
    @VisibleForTesting
    fun forgetPinEntry() {
        _pinEntered.value = false
    }

    fun setHiddenCategories(keys: Set<String>) {
        prefs.edit { putStringSet(KEY_HIDDEN_CATS, keys) }
        _hiddenCategories.value = keys.toSet()
    }

    // The viewer and a sync read, change and store these on different threads; a change lost between
    // them would be an unlock silently undone.
    private val lockChanges = Any()

    /**
     * The viewer locked or unlocked a category here. The only thing that records a time: a lock that
     * arrived from another device keeps the time it was first made, or an old lock passed around
     * would look new and re-lock a device that has since unlocked (ADR 0005). A lock keeps [names], the
     * categories' names as the provider sends them, so a new normaliser can move it (`CategoryLockCarry`).
     */
    fun setCategoryLocked(
        key: String,
        locked: Boolean,
        names: Collection<String> = emptyList(),
        now: Long = System.currentTimeMillis(),
    ) = synchronized(lockChanges) {
        val times = categoryLockTimes()
        val previous = times[key] ?: CategoryLockTimes()
        val updated = if (locked) {
            previous.copy(lockedAt = now, names = previous.names + names)
        } else {
            previous.copy(unlockedAt = now)
        }
        storeCategoryLockTimes(times + (key to updated))
        setHiddenCategories(if (locked) hiddenCategories.value + key else hiddenCategories.value - key)
    }

    /** The locks in force here, each with the time it was made, as they travel to the other side. */
    fun exportCategoryLocks(): List<SyncCategoryLock> {
        val times = categoryLockTimes()
        return hiddenCategories.value.map {
            SyncCategoryLock(it, times[it]?.lockedAt ?: 0, times[it]?.names?.toList().orEmpty())
        }
    }

    /**
     * Takes each lock from another device unless it's no newer than this device's last unlock of that
     * category. An undated lock counts as the oldest possible, so only a category never unlocked
     * here takes one. Keeps the newest time, so a deliberate new lock travels on through this device.
     * Each time is compared on this device's clock ([arrival]).
     */
    fun importCategoryLocks(locks: List<SyncCategoryLock>, arrival: ArrivalClock = ArrivalClock.NONE) =
        synchronized(lockChanges) {
            val times = categoryLockTimes().toMutableMap()
            val taken = locks.filter { lock ->
                val previous = times[lock.key] ?: CategoryLockTimes()
                val lockedAt = arrival.corrected(lock.lockedAtMillis)
                val takes = isNewerChange(lockedAt, previous.unlockedAt)
                if (takes) {
                    times[lock.key] = previous.copy(
                        lockedAt = maxOf(previous.lockedAt, lockedAt),
                        names = previous.names + lock.names,
                    )
                }
                takes
            }
            if (taken.isEmpty()) return@synchronized
            storeCategoryLockTimes(times)
            setHiddenCategories(hiddenCategories.value + taken.map { it.key })
        }

    /**
     * Moves every lock, and its unlock, to the key [newKey] gives it, as a provider rename moves a
     * nameless category's (`NamelessCategory`). A key that lands on one already here keeps the newer
     * of each time, and stays locked if either was.
     */
    fun rekeyCategoryLocks(newKey: (String) -> String) = synchronized(lockChanges) {
        val times = categoryLockTimes()
        val moved = mutableMapOf<String, CategoryLockTimes>()
        for ((key, time) in times) {
            val target = newKey(key)
            val there = moved[target]
            moved[target] = if (there == null) {
                time
            } else {
                CategoryLockTimes(
                    lockedAt = maxOf(there.lockedAt, time.lockedAt),
                    unlockedAt = listOfNotNull(there.unlockedAt, time.unlockedAt).maxOrNull(),
                    names = there.names + time.names,
                )
            }
        }
        val hidden = hiddenCategories.value.mapTo(HashSet(), newKey)
        if (moved == times && hidden == hiddenCategories.value) return@synchronized
        storeCategoryLockTimes(moved)
        setHiddenCategories(hidden)
    }

    /**
     * What `CategoryLockCarry.remember` last looked for names with and didn't find them all: the locks
     * still without names and the catalogue it searched, so it doesn't search the same one again.
     */
    var lockNamesSearched: String?
        get() = prefs.getString(KEY_LOCK_NAMES_SEARCHED, null)
        set(value) = prefs.edit { putString(KEY_LOCK_NAMES_SEARCHED, value) }

    private fun categoryLockTimes(): Map<String, CategoryLockTimes> = runCatching {
        prefs.getString(KEY_CATEGORY_LOCK_TIMES, null)?.let {
            addonJson.decodeFromString<Map<String, CategoryLockTimes>>(it)
        }
    }.getOrNull() ?: emptyMap()

    private fun storeCategoryLockTimes(times: Map<String, CategoryLockTimes>) =
        prefs.edit { putString(KEY_CATEGORY_LOCK_TIMES, addonJson.encodeToString(times)) }

    @Serializable
    private data class CategoryLockTimes(
        val lockedAt: Long = 0,
        val unlockedAt: Long? = null,
        val names: Set<String> = emptySet(),
    )

    fun setHiddenUnlocked(unlocked: Boolean) {
        _hiddenUnlocked.value = unlocked
    }

    private fun hashPin(pin: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest("opentv-pin::$pin".toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun setGuidePreviewVideo(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_PREVIEW_VIDEO, enabled) }
        _guidePreviewVideo.value = enabled
    }

    fun setGuidePreviewSound(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_PREVIEW_SOUND, enabled) }
        _guidePreviewSound.value = enabled
    }

    /**
     * Whether 1.0's device-wide "Live preview on Home" switch was left off. It became each Profile's,
     * on the Home rows page (#212); [carryLivePreviewFromBefore] reads this once and then forgets it.
     */
    internal fun livePreviewWasOffBefore(): Boolean = !prefs.getBoolean(KEY_LIVE_PREVIEW_HOME_BEFORE, true)

    internal fun forgetLivePreviewFromBefore() = prefs.edit { remove(KEY_LIVE_PREVIEW_HOME_BEFORE) }

    /**
     * Whether an episode's Next Episode card counts down and plays it on its own. Off, the card
     * still comes up but waits for OK.
     */
    private val _playNextAutomatically = MutableStateFlow(prefs.getBoolean(KEY_PLAY_NEXT, true))
    val playNextAutomatically: StateFlow<Boolean> = _playNextAutomatically.asStateFlow()

    fun setPlayNextAutomatically(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_PLAY_NEXT, enabled) }
        _playNextAutomatically.value = enabled
    }

    /**
     * Whether episodes' timings are looked up on TheIntroDB and IntroDB, so the Next Episode card comes
     * up as the credits start (#517). On by default; off, nothing is asked and the card comes up 30
     * seconds before the end.
     */
    private val _skipIntrosAndCredits = MutableStateFlow(prefs.getBoolean(KEY_SKIP_INTROS_CREDITS, true))
    val skipIntrosAndCredits: StateFlow<Boolean> = _skipIntrosAndCredits.asStateFlow()

    fun setSkipIntrosAndCredits(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_SKIP_INTROS_CREDITS, enabled) }
        _skipIntrosAndCredits.value = enabled
    }

    // ---- Recording behaviour -----------------------------------------------------------------

    /** Minutes to start a scheduled recording early, so a late start isn't clipped. */
    private val _recordPadStartMinutes = MutableStateFlow(prefs.getInt(KEY_PAD_START, 1))
    val recordPadStartMinutes: StateFlow<Int> = _recordPadStartMinutes.asStateFlow()

    /** Minutes to keep recording past the listed end, so an overrun (sport/news) isn't cut off. */
    private val _recordPadEndMinutes = MutableStateFlow(prefs.getInt(KEY_PAD_END, 5))
    val recordPadEndMinutes: StateFlow<Int> = _recordPadEndMinutes.asStateFlow()

    fun setRecordPadding(startMinutes: Int, endMinutes: Int) {
        val s = startMinutes.coerceIn(0, 30)
        val e = endMinutes.coerceIn(0, 60)
        prefs.edit { putInt(KEY_PAD_START, s).putInt(KEY_PAD_END, e) }
        _recordPadStartMinutes.value = s
        _recordPadEndMinutes.value = e
    }

    /**
     * When a scheduled recording starts, switch the box to it (playing from the growing file, so no
     * extra provider connection). Essential on a single-connection provider, where recording one
     * channel while another plays gets one of them cut. Default on.
     */
    private val _recordAutoSwitch = MutableStateFlow(prefs.getBoolean(KEY_REC_AUTOSWITCH, true))
    val recordAutoSwitch: StateFlow<Boolean> = _recordAutoSwitch.asStateFlow()

    fun setRecordAutoSwitch(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_REC_AUTOSWITCH, enabled) }
        _recordAutoSwitch.value = enabled
    }

    /**
     * Pause & rewind live TV via a rolling in-memory buffer of the current channel. Experimental and
     * heavier on weak boxes, so it's opt-in (off by default); when off, playback is unchanged.
     */
    private val _livePauseEnabled = MutableStateFlow(prefs.getBoolean(KEY_LIVE_PAUSE, false))
    val livePauseEnabled: StateFlow<Boolean> = _livePauseEnabled.asStateFlow()

    fun setLivePauseEnabled(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_LIVE_PAUSE, enabled) }
        _livePauseEnabled.value = enabled
        // Turning it on is the viewer changing their mind, so turning it off again later asks again.
        if (enabled) setLivePausePromptDismissed(false)
    }

    /**
     * The viewer chose "Don't ask again" when pausing live TV with live pause off: from then on the
     * live player's Pause does nothing rather than offering to turn live pause on. Device-wide.
     */
    private val _livePausePromptDismissed = MutableStateFlow(prefs.getBoolean(KEY_LIVE_PAUSE_PROMPT_DISMISSED, false))
    val livePausePromptDismissed: StateFlow<Boolean> = _livePausePromptDismissed.asStateFlow()

    fun setLivePausePromptDismissed(dismissed: Boolean) {
        prefs.edit { putBoolean(KEY_LIVE_PAUSE_PROMPT_DISMISSED, dismissed) }
        _livePausePromptDismissed.value = dismissed
    }

    // ---- Content types -----------------------------------------------------------------------

    /**
     * Which content types the user wants synced and shown. Turning one off skips fetching that
     * type's catalogue on the next sync (the speed-up) and hides its tab; already-synced rows are
     * left in place, so turning it back on and refreshing brings everything straight back.
     */
    private val _liveEnabled = MutableStateFlow(prefs.getBoolean(KEY_CONTENT_LIVE, true))
    val liveEnabled: StateFlow<Boolean> = _liveEnabled.asStateFlow()

    private val _moviesEnabled = MutableStateFlow(prefs.getBoolean(KEY_CONTENT_MOVIES, true))
    val moviesEnabled: StateFlow<Boolean> = _moviesEnabled.asStateFlow()

    private val _seriesEnabled = MutableStateFlow(prefs.getBoolean(KEY_CONTENT_SERIES, true))
    val seriesEnabled: StateFlow<Boolean> = _seriesEnabled.asStateFlow()

    fun setLiveEnabled(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_CONTENT_LIVE, enabled) }
        _liveEnabled.value = enabled
    }

    fun setMoviesEnabled(enabled: Boolean) {
        // Also forget when VOD was fetched so the next Movies/Shows open fetches immediately rather
        // than waiting out the 12 hours — turning a content type on should show it now.
        prefs.edit { putBoolean(KEY_CONTENT_MOVIES, enabled) }
        forgetVodFetches()
        _moviesEnabled.value = enabled
    }

    fun setSeriesEnabled(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_CONTENT_SERIES, enabled) }
        forgetVodFetches()
        _seriesEnabled.value = enabled
    }

    /**
     * UI language override. Blank = follow the device; otherwise a BCP-47 tag ("en", "es").
     * Applied at [android.content.ContextWrapper.attachBaseContext] time so the whole app —
     * including notifications built off the app context — picks it up.
     */
    private val _languageTag = MutableStateFlow(prefs.getString(KEY_LANGUAGE, "").orEmpty())
    val languageTag: StateFlow<String> = _languageTag.asStateFlow()

    fun setLanguageTag(tag: String) {
        prefs.edit { putString(KEY_LANGUAGE, tag) }
        _languageTag.value = tag
    }

    /** The last channel played, for boot-to-last-channel. Not a flow — only read once at launch. */
    var lastChannelId: Long
        get() = prefs.getLong(KEY_LAST_CHANNEL, 0L)
        set(value) {
            prefs.edit { putLong(KEY_LAST_CHANNEL, value) }
        }

    /**
     * The version whose What's new this device last showed (or skipped as a fresh install). Per
     * device, not per Profile, and kept when the database is rebuilt: it names a release, not a row.
     */
    var lastSeenVersion: String?
        get() = prefs.getString(KEY_LAST_SEEN_VERSION, null)
        set(value) {
            prefs.edit { putString(KEY_LAST_SEEN_VERSION, value) }
        }

    /** The built-in guide Settee switched on by itself ([app.opentv.data.repo.EpgRepository.SelfEnabledGuide]). */
    var selfEnabledGuide: String?
        get() = prefs.getString(KEY_SELF_ENABLED_GUIDE, null)
        set(value) {
            prefs.edit { putString(KEY_SELF_ENABLED_GUIDE, value) }
        }

    /**
     * The saved channels the guide matcher last saw
     * ([app.opentv.data.repo.EpgRepository.SelfEnabledGuide.matchedCatalogueSync]).
     */
    var matchedCatalogueSync: Long
        get() = prefs.getLong(KEY_MATCHED_CATALOGUE_SYNC, 0L)
        set(value) {
            prefs.edit { putLong(KEY_MATCHED_CATALOGUE_SYNC, value) }
        }

    /**
     * Video scaling in the player, as an [androidx.media3.ui.AspectRatioFrameLayout] RESIZE_MODE_*
     * constant (0 = Fit). Persisted so the choice survives leaving the player, which testers asked
     * for — picking Fill every single time you open a channel gets old fast.
     */
    private val _playerResizeMode = MutableStateFlow(prefs.getInt(KEY_RESIZE_MODE, 0))
    val playerResizeMode: StateFlow<Int> = _playerResizeMode.asStateFlow()

    fun setPlayerResizeMode(mode: Int) {
        prefs.edit { putInt(KEY_RESIZE_MODE, mode) }
        _playerResizeMode.value = mode
    }

    // ---- Recording ---------------------------------------------------------------------------

    /**
     * Where recordings are written: this box's internal storage, a NAS over SMB, or a plugged-in
     * USB / external drive addressed through the Storage Access Framework (a granted tree URI —
     * the only way to write removable storage on modern Android without a raw filesystem path).
     */
    enum class RecordingTarget { INTERNAL, SMB, USB }

    private val _recordingTarget = MutableStateFlow(readRecordingTarget())
    val recordingTarget: StateFlow<RecordingTarget> = _recordingTarget.asStateFlow()

    /**
     * The SAF tree URI the user granted for USB recordings (a `content://` document-tree URI), or
     * null if none has been picked. Persisted as a string; a matching persistable permission is
     * taken when it is chosen, so the grant survives restarts.
     */
    private val _usbTreeUri = MutableStateFlow(prefs.getString(KEY_USB_TREE, null))
    val usbTreeUri: StateFlow<String?> = _usbTreeUri.asStateFlow()

    /** A friendly name for the chosen USB folder (e.g. the DocumentFile's name), for display. */
    private val _usbFolderLabel = MutableStateFlow(prefs.getString(KEY_USB_LABEL, null))
    val usbFolderLabel: StateFlow<String?> = _usbFolderLabel.asStateFlow()

    /** Save (or clear, with null) the granted USB tree URI and its display label together. */
    fun setUsbTree(treeUri: String?, label: String?) {
        prefs.edit {
            putString(KEY_USB_TREE, treeUri)
            putString(KEY_USB_LABEL, label)
        }
        _usbTreeUri.value = treeUri
        _usbFolderLabel.value = label
    }

    /** SMB / NAS connection. Stored on-device only, exactly like provider credentials. */
    private val _smbHost = MutableStateFlow(prefs.getString(KEY_SMB_HOST, "").orEmpty())
    val smbHost: StateFlow<String> = _smbHost.asStateFlow()

    private val _smbShare = MutableStateFlow(prefs.getString(KEY_SMB_SHARE, "").orEmpty())
    val smbShare: StateFlow<String> = _smbShare.asStateFlow()

    /** Sub-folder within the share, e.g. `Recordings`. Blank = share root. */
    private val _smbFolder = MutableStateFlow(prefs.getString(KEY_SMB_FOLDER, "Settee").orEmpty())
    val smbFolder: StateFlow<String> = _smbFolder.asStateFlow()

    private val _smbUser = MutableStateFlow(prefs.getString(KEY_SMB_USER, "").orEmpty())
    val smbUser: StateFlow<String> = _smbUser.asStateFlow()

    private val _smbPassword = MutableStateFlow(prefs.getString(KEY_SMB_PASS, "").orEmpty())
    val smbPassword: StateFlow<String> = _smbPassword.asStateFlow()

    fun setRecordingTarget(target: RecordingTarget) {
        prefs.edit { putString(KEY_REC_TARGET, target.name) }
        _recordingTarget.value = target
    }

    fun setSmbConfig(host: String, share: String, folder: String, user: String, password: String) {
        prefs.edit {
            putString(KEY_SMB_HOST, host.trim())
            putString(KEY_SMB_SHARE, share.trim())
            putString(KEY_SMB_FOLDER, folder.trim())
            putString(KEY_SMB_USER, user)
            putString(KEY_SMB_PASS, password)
        }
        _smbHost.value = host.trim()
        _smbShare.value = share.trim()
        _smbFolder.value = folder.trim()
        _smbUser.value = user
        _smbPassword.value = password
    }

    private fun readRecordingTarget(): RecordingTarget =
        runCatching { RecordingTarget.valueOf(prefs.getString(KEY_REC_TARGET, null) ?: "") }
            .getOrDefault(RecordingTarget.INTERNAL)

    // ---- NAS ("cloud") sync ------------------------------------------------------------------

    /**
     * A stable, random id for this install. It names this device's bundle file in the NAS sync
     * folder, so every device writes its own file and reads the others'. Generated once, on first
     * read, then persisted — distinct per device without needing any hardware identifier.
     */
    val syncDeviceId: String
        get() = prefs.getString(KEY_SYNC_DEVICE_ID, null) ?: java.util.UUID.randomUUID().toString()
            .also { prefs.edit { putString(KEY_SYNC_DEVICE_ID, it) } }

    /** Episodes a provider's answer left out, so sync stops asking it for them; see [WaitingProgress]. */
    fun syncEpisodesNotFound(): Set<String> = prefs.getStringSet(KEY_SYNC_EPISODES_NOT_FOUND, emptySet())!!.toSet()

    fun addSyncEpisodesNotFound(keys: List<String>) = setSyncEpisodesNotFound(syncEpisodesNotFound() + keys)

    fun setSyncEpisodesNotFound(keys: Set<String>) {
        prefs.edit { putStringSet(KEY_SYNC_EPISODES_NOT_FOUND, keys) }
    }

    /** Whether to run a NAS sync automatically each time the app is opened. Off by default. */
    private val _nasAutoSync = MutableStateFlow(prefs.getBoolean(KEY_NAS_AUTO_SYNC, false))
    val nasAutoSync: StateFlow<Boolean> = _nasAutoSync.asStateFlow()

    fun setNasAutoSync(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_NAS_AUTO_SYNC, enabled) }
        _nasAutoSync.value = enabled
    }

    // ---- Catalogue freshness & TMDB ----------------------------------------------------------

    /**
     * When this provider's movies and series were last fetched, in epoch millis; 0 = never. A 40k-title
     * list is expensive to download and write, so [app.opentv.data.repo.CatalogueRefresh] skips it
     * when opening Movies or Shows while this is recent. A preference per provider, keyed by its
     * id, so this needs no schema change; ids aren't reused until the database is rebuilt, which
     * clears these through [forgetDatabaseRows].
     */
    /**
     * The provider Setup is adding, until its channels are in; 0 otherwise. One still set at the next
     * save was left by Settee closing during Setup's first step, and never was a provider.
     */
    val setupSourceId: Long get() = prefs.getLong(KEY_SETUP_SOURCE, 0L)

    fun setSetupSourceId(sourceId: Long) {
        prefs.edit { putLong(KEY_SETUP_SOURCE, sourceId) }
    }

    fun vodFetchedAtMillis(sourceId: Long): Long = prefs.getLong(KEY_VOD_FETCHED_AT + sourceId, 0L)

    fun setVodFetchedAtMillis(sourceId: Long, millis: Long) {
        prefs.edit { putLong(KEY_VOD_FETCHED_AT + sourceId, millis) }
    }

    private fun forgetVodFetches() {
        val stamps = prefs.all.keys.filter {
            it.startsWith(KEY_VOD_FETCHED_AT) || it.startsWith(KEY_TMDB_BLANKS_RETRIED)
        }
        prefs.edit { stamps.forEach(::remove) }
    }

    // ---- OpenSubtitles Account --------------------------------------------------------------

    /**
     * The box's OpenSubtitles Account, shared by every Profile and never synced.
     * The password is kept only as `OpenSubtitlesAccount` sealed it, so the 24-hour token can renew
     * without asking. Read and written only through `OpenSubtitlesAccount`.
     */
    private val _openSubtitlesUsername = MutableStateFlow(prefs.getString(KEY_OS_USERNAME, null))
    val openSubtitlesUsername: StateFlow<String?> = _openSubtitlesUsername.asStateFlow()

    val openSubtitlesSealedPassword: String? get() = prefs.getString(KEY_OS_PASSWORD, null)
    val openSubtitlesToken: String? get() = prefs.getString(KEY_OS_TOKEN, null)
    val openSubtitlesTokenAt: Long get() = prefs.getLong(KEY_OS_TOKEN_AT, 0L)

    fun setOpenSubtitlesAccount(username: String, sealedPassword: String, token: String, tokenAt: Long) {
        prefs.edit {
            putString(KEY_OS_USERNAME, username)
            putString(KEY_OS_PASSWORD, sealedPassword)
            putString(KEY_OS_TOKEN, token)
            putLong(KEY_OS_TOKEN_AT, tokenAt)
        }
        _openSubtitlesUsername.value = username
    }

    fun setOpenSubtitlesToken(token: String, tokenAt: Long) {
        prefs.edit {
            putString(KEY_OS_TOKEN, token)
            putLong(KEY_OS_TOKEN_AT, tokenAt)
        }
    }

    /** The host that issued the token: a VIP account's own, which the token only works with. */
    var openSubtitlesHost: String?
        get() = prefs.getString(KEY_OS_HOST, null)
        set(value) {
            prefs.edit { putString(KEY_OS_HOST, value) }
        }

    fun removeOpenSubtitlesAccount() {
        prefs.edit {
            listOf(KEY_OS_USERNAME, KEY_OS_PASSWORD, KEY_OS_TOKEN, KEY_OS_TOKEN_AT, KEY_OS_HOST).forEach(::remove)
        }
        _openSubtitlesUsername.value = null
    }

    /** Whether a signed-in box fetches a missing subtitle by itself. On unless turned off. */
    private val _openSubtitlesAuto = MutableStateFlow(prefs.getBoolean(KEY_OS_AUTO, true))
    val openSubtitlesAuto: StateFlow<Boolean> = _openSubtitlesAuto.asStateFlow()

    fun setOpenSubtitlesAuto(on: Boolean) {
        prefs.edit { putBoolean(KEY_OS_AUTO, on) }
        _openSubtitlesAuto.value = on
    }

    // ---- Crash reports ------------------------------------------------------------------------

    /**
     * Whether this device sends Crash Reports (ADR 0009). Off until the viewer turns it on. The
     * device's own choice: not per Profile and never in the sync bundle. Read and written only
     * through `CrashReports`.
     */
    private val _crashReportsOn = MutableStateFlow(prefs.getBoolean(KEY_CRASH_REPORTS, false))
    val crashReportsOn: StateFlow<Boolean> = _crashReportsOn.asStateFlow()

    /** Turns reports [on] or off; turned on, they count as on since [atMillis]. */
    fun setCrashReportsOn(on: Boolean, atMillis: Long = System.currentTimeMillis()) {
        prefs.edit {
            putBoolean(KEY_CRASH_REPORTS, on)
            if (on && !_crashReportsOn.value) putLong(KEY_CRASH_ON_SINCE, atMillis)
        }
        _crashReportsOn.value = on
    }

    /**
     * When reports were last turned on, in UTC millis: a freeze or crash Android recorded before then
     * happened while the viewer hadn't said yes, so it's never sent from Android's exit history.
     */
    val crashReportsOnSince: Long
        get() = prefs.getLong(KEY_CRASH_ON_SINCE, Long.MAX_VALUE)

    /**
     * How far back Android's exit history has been looked through for freezes to hold, in UTC millis;
     * 0 before the first look. Moved on at each look, and when reports are turned off, so a freeze is
     * held at most once and never one from while they were on.
     */
    var crashReportsLookedBackTo: Long
        get() = prefs.getLong(KEY_CRASH_LOOKED_BACK, 0L)
        set(value) = prefs.edit { putLong(KEY_CRASH_LOOKED_BACK, value) }

    /**
     * The random id a Crash Report carries, so one device crashing ten times can be told from ten
     * devices crashing once. Made the first time reports are turned on, and apart from [syncDeviceId],
     * which names this device to the viewer's other devices and has no business reaching Sentry.
     */
    val crashReportsInstallId: String?
        get() = prefs.getString(KEY_CRASH_INSTALL_ID, null)

    fun makeCrashReportsInstallId(): String = crashReportsInstallId
        ?: java.util.UUID.randomUUID().toString().also { prefs.edit { putString(KEY_CRASH_INSTALL_ID, it) } }

    /**
     * How many times the viewer has answered Don't send to the question after a crash. At two it
     * isn't asked again; Settings › Privacy can still turn reports on. The device's own, like
     * [crashReportsOn].
     */
    val crashReportsRefusals: Int
        get() = prefs.getInt(KEY_CRASH_REFUSALS, 0)

    fun addCrashReportsRefusal() {
        prefs.edit { putInt(KEY_CRASH_REFUSALS, crashReportsRefusals + 1) }
    }

    /**
     * How many reports that aren't crashes or freezes went to Sentry on [day], a UTC day number:
     * none for any day but the one last counted, so the count starts again each day ([DailyCap]).
     * The device's own, like [crashReportsOn].
     */
    fun crashReportsCappedOn(day: Long): Int =
        if (prefs.getLong(KEY_CRASH_CAP_DAY, -1L) == day) prefs.getInt(KEY_CRASH_CAP_COUNT, 0) else 0

    fun setCrashReportsCappedOn(day: Long, count: Int) {
        prefs.edit {
            putLong(KEY_CRASH_CAP_DAY, day)
            putInt(KEY_CRASH_CAP_COUNT, count)
        }
    }

    // ---- Stremio add-ons ---------------------------------------------------------------------

    /**
     * The user's Stremio add-ons, stored on-device as JSON. OpenTV ships with none; each entry is a
     * manifest URL the user pasted (a debrid key, if any, is baked into that URL on the add-on's own
     * site — never entered here). Empty = the whole feature stays inert.
     */
    /**
     * Whether add-ons' torrent results may play. Off until the viewer turns them on knowing that everyone
     * sharing a file sees this box's internet address. It belongs to the box, as that address does, so
     * it's neither a Profile setting nor synced.
     */
    private val _torrentsEnabled = MutableStateFlow(prefs.getBoolean(KEY_TORRENTS, false))
    val torrentsEnabled: StateFlow<Boolean> = _torrentsEnabled.asStateFlow()

    fun setTorrentsEnabled(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_TORRENTS, enabled) }
        _torrentsEnabled.value = enabled
    }

    private val _stremioAddons = MutableStateFlow(readStremioAddons())
    val stremioAddons: StateFlow<List<StremioAddon>> = _stremioAddons.asStateFlow()

    /**
     * Keeps [addon], in place of any stored one at the same address, so adding one again refreshes it
     * without moving it: the list's order is the viewer's.
     */
    fun addStremioAddon(addon: StremioAddon) {
        val current = _stremioAddons.value
        val same = current.indexOfFirst { it.manifestUrl.equals(addon.manifestUrl, ignoreCase = true) }
        persistStremioAddons(if (same < 0) current + addon else current.toMutableList().apply { set(same, addon) })
    }

    /** Replaces the stored add-on at [addon]'s address, unless the viewer has removed it meanwhile. */
    fun refreshStremioAddon(addon: StremioAddon) {
        val stored = _stremioAddons.value.any { it.manifestUrl.equals(addon.manifestUrl, ignoreCase = true) }
        if (stored) addStremioAddon(addon)
    }

    fun removeStremioAddon(manifestUrl: String) {
        persistStremioAddons(_stremioAddons.value.filterNot { it.manifestUrl == manifestUrl })
    }

    private fun persistStremioAddons(list: List<StremioAddon>) {
        prefs.edit { putString(KEY_STREMIO_ADDONS, addonJson.encodeToString(list)) }
        _stremioAddons.value = list
    }

    private fun readStremioAddons(): List<StremioAddon> = runCatching {
        prefs.getString(KEY_STREMIO_ADDONS, null)?.let { addonJson.decodeFromString<List<StremioAddon>>(it) }
    }.getOrNull() ?: emptyList()

    companion object {
        private const val KEY_PREVIEW_VIDEO = "guide_preview_video"
        private const val KEY_PREVIEW_SOUND = "guide_preview_sound"
        private const val KEY_PIN_HASH = "parental_pin_hash"
        private const val KEY_WRONG_PINS = "parental_wrong_pins"
        private const val KEY_PIN_WAITS = "parental_pin_waits"
        private const val KEY_PIN_WAIT_ENDS = "parental_pin_wait_ends"
        private const val WRONG_PINS_PER_WAIT = 5
        private const val FIRST_PIN_WAIT_MILLIS = 60_000L
        private const val MAX_PIN_WAIT_MILLIS = 60 * 60_000L
        private const val MAX_PIN_WAIT_DOUBLINGS = 6
        private const val KEY_HIDDEN_CATS = "hidden_categories"
        private const val KEY_CATEGORY_LOCK_TIMES = "category_lock_times"
        private const val KEY_LOCK_NAMES_SEARCHED = "lock_names_searched"
        private const val KEY_ACTIVE_PROFILE = "active_profile_id"
        private const val KEY_REMOVED_PROFILES = "removed_profile_names"
        private const val KEY_PROFILE_RENAMES = "profile_renames"
        private const val KEY_PROFILE_ADDS = "profile_adds"
        private const val KEY_PROVIDER_RENAMES = "provider_renames"
        private const val KEY_PENDING_PROVIDER_RENAMES = "pending_provider_renames"
        private const val KEY_LIVE_PREVIEW_HOME_BEFORE = "live_preview_on_home"
        private const val KEY_PLAY_NEXT = "play_next_automatically"
        private const val KEY_SKIP_INTROS_CREDITS = "skip_intros_and_credits"
        private const val KEY_CONTENT_LIVE = "content_live"
        private const val KEY_CONTENT_MOVIES = "content_movies"
        private const val KEY_CONTENT_SERIES = "content_series"
        private const val KEY_LAST_CHANNEL = "last_channel_id"
        private const val KEY_LAST_SEEN_VERSION = "last_seen_version"
        private const val KEY_SELF_ENABLED_GUIDE = "self_enabled_guide"
        private const val KEY_MATCHED_CATALOGUE_SYNC = "matched_catalogue_sync"
        private const val KEY_RESIZE_MODE = "player_resize_mode"
        private const val KEY_LANGUAGE = "language_tag"

        /**
         * Reads the saved language tag straight from prefs, for use in attachBaseContext before
         * the settings singleton (or anything else) is initialised. Blank = follow the device.
         */
        fun savedLanguageTag(context: Context): String =
            context.getSharedPreferences("opentv_settings", Context.MODE_PRIVATE)
                .getString(KEY_LANGUAGE, "").orEmpty()
        private const val KEY_REC_TARGET = "recording_target"
        private const val KEY_SMB_HOST = "smb_host"
        private const val KEY_SMB_SHARE = "smb_share"
        private const val KEY_SMB_FOLDER = "smb_folder"
        private const val KEY_SMB_USER = "smb_user"
        private const val KEY_SMB_PASS = "smb_password"
        private const val KEY_USB_TREE = "usb_tree_uri"
        private const val KEY_USB_LABEL = "usb_folder_label"
        private const val KEY_SYNC_DEVICE_ID = "sync_device_id"
        private const val KEY_SYNC_EPISODES_NOT_FOUND = "sync_episodes_not_found"
        private const val KEY_NAS_AUTO_SYNC = "nas_auto_sync"
        private const val KEY_VOD_FETCHED_AT = "vod_fetched_at_"
        private const val KEY_SETUP_SOURCE = "setup_source_id"

        // No longer written: the background pass asks TMDB about each film, in a build with a TMDB key.
        // Still cleared with a provider's other stamps, so it doesn't linger on devices that had it.
        private const val KEY_TMDB_BLANKS_RETRIED = "tmdb_blanks_retried_"

        // The TMDB Key viewers used to enter, cleared wherever it's found.
        private const val KEY_OLD_TMDB_KEY = "tmdb_api_key"
        private const val KEY_OS_USERNAME = "opensubtitles_username"
        private const val KEY_OS_PASSWORD = "opensubtitles_password_sealed"
        private const val KEY_OS_TOKEN = "opensubtitles_token"
        private const val KEY_OS_TOKEN_AT = "opensubtitles_token_at"
        private const val KEY_OS_HOST = "opensubtitles_host"
        private const val KEY_OS_AUTO = "opensubtitles_auto"
        private const val KEY_STREMIO_ADDONS = "stremio_addons"
        private const val KEY_TORRENTS = "torrents_enabled"
        private const val KEY_CRASH_REPORTS = "crash_reports_on"
        private const val KEY_CRASH_INSTALL_ID = "crash_reports_install_id"
        private const val KEY_CRASH_REFUSALS = "crash_reports_refusals"
        private const val KEY_CRASH_ON_SINCE = "crash_reports_on_since"
        private const val KEY_CRASH_LOOKED_BACK = "crash_reports_looked_back_to"
        private const val KEY_CRASH_CAP_DAY = "crash_reports_cap_day"
        private const val KEY_CRASH_CAP_COUNT = "crash_reports_cap_count"
        private const val KEY_PAD_START = "rec_pad_start_min"
        private const val KEY_PAD_END = "rec_pad_end_min"
        private const val KEY_REC_AUTOSWITCH = "rec_auto_switch"
        private const val KEY_LIVE_PAUSE = "live_pause_enabled"
        private const val KEY_LIVE_PAUSE_PROMPT_DISMISSED = "live_pause_prompt_dismissed"

        @Volatile private var instance: AppSettings? = null

        fun get(context: Context): AppSettings = instance ?: synchronized(this) {
            instance ?: AppSettings(context).also { instance = it }
        }

        /** Settings of their own, for a test standing up several devices in one process. */
        internal fun separate(context: Context, fileName: String) = AppSettings(context, fileName)
    }
}

/** What [AppSettings.checkPin] made of a PIN. */
sealed interface PinCheck {
    data object Right : PinCheck
    data object Wrong : PinCheck

    /** Too many wrong PINs: none is checked until [untilMillis]. */
    data class Waiting(val untilMillis: Long) : PinCheck
}
