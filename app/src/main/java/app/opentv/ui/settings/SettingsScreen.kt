/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.settings

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.opentv.R
import app.opentv.core.CrashReports
import app.opentv.core.ServiceLocator
import app.opentv.data.repo.OpenSubtitles
import app.opentv.ui.design.HighlightStyle
import app.opentv.ui.design.HighlightSurface
import app.opentv.ui.design.Icon
import app.opentv.ui.design.LineKey
import app.opentv.ui.design.SetteeColors
import app.opentv.ui.design.SetteeSpace
import app.opentv.ui.design.SetteeType
import app.opentv.ui.design.Text
import app.opentv.ui.design.alongLine

/** Settings' sections, in the order the left pane lists them. */
enum class SettingsSection(@StringRes val title: Int, @StringRes val hint: Int, val icon: ImageVector) {
    Providers(R.string.settings_pane_providers, R.string.settings_pane_providers_hint, Icons.Filled.Dns),
    Guide(R.string.settings_pane_guide, R.string.settings_pane_guide_hint, Icons.Filled.LiveTv),
    Channels(R.string.settings_pane_channels, R.string.settings_pane_channels_hint, Icons.Filled.GridView),
    Display(R.string.settings_pane_display, R.string.settings_pane_display_hint, Icons.Filled.Tune),
    Recording(R.string.settings_pane_recording, R.string.settings_pane_recording_hint, Icons.Filled.Storage),
    Parental(R.string.settings_pane_parental, R.string.settings_pane_parental_hint, Icons.Filled.Lock),
    Devices(R.string.settings_pane_devices, R.string.settings_pane_devices_hint, Icons.Filled.Sync),
    Addons(R.string.settings_pane_addons, R.string.settings_pane_addons_hint, Icons.Filled.Extension),
    OpenSubtitles(R.string.opensubtitles_name, R.string.settings_pane_opensubtitles_hint, Icons.Filled.Subtitles),
    Manager(R.string.settings_pane_manager, R.string.settings_pane_manager_hint, Icons.Filled.PhoneAndroid),
    Privacy(R.string.settings_pane_privacy, R.string.settings_pane_privacy_hint, Icons.Filled.PrivacyTip),
    Diagnostics(R.string.settings_pane_diagnostics, R.string.settings_pane_diagnostics_hint, Icons.Filled.MonitorHeart),
    About(R.string.settings_pane_about, R.string.settings_pane_about_hint, Icons.Filled.Info),
}

/**
 * Which section Settings was on, kept outside the screen so leaving Settings and coming back
 * returns to it, as the tabs remember theirs.
 */
@Stable
class SettingsMemory(section: SettingsSection = SettingsSection.Providers) {
    var section by mutableStateOf(section)

    /** The row that opened a screen of its own, which takes the Highlight back on return. */
    internal var openedRow: String? = null

    /**
     * A provider was added from the add page, by itself or through Setup. Settings opens next on its
     * sections, where the first Back leaves it (#442): the Add row was done with, and left named it
     * would catch a later, unrelated visit when Setup went to Live TV instead.
     */
    fun providerAdded() {
        openedRow = null
    }

    /**
     * The Highlight is on [section]'s name, so it's the open one. Not while a row is waiting to take
     * the Highlight back: Android making the activity again (a language change) gives the window
     * focus, and Compose puts it on the first section, which would open Providers before the row
     * could (#443).
     */
    internal fun highlightSection(section: SettingsSection) {
        if (openedRow == null) this.section = section
    }

    companion object {
        /** The section and opened row by name, so the row takes the Highlight back in the new activity. */
        val Saver: Saver<SettingsMemory, Any> = listSaver(
            save = { listOf(it.section.name, it.openedRow.orEmpty()) },
            restore = { saved ->
                SettingsMemory(SettingsSection.valueOf(saved[0])).apply { openedRow = saved[1].ifEmpty { null } }
            },
        )
    }
}

/**
 * The app's [SettingsMemory], kept in saved state: changing the language makes the activity again,
 * and a plain remember came back on Providers instead of the section the viewer was on (#443).
 */
@Composable
fun rememberSettingsMemory(): SettingsMemory = rememberSaveable(saver = SettingsMemory.Saver) { SettingsMemory() }

/**
 * Where the Highlight goes when Compose starts again from the top of Settings: into the pane if it
 * was there, else to the open section. A row taking the Highlight back from its own screen
 * (screenRow) is let through. Returns true when the pane couldn't take it yet and is worth trying
 * again a frame later: it can be empty for that moment, as when Enter your PIN goes just as the
 * settings arrive.
 */
private fun reenter(
    memory: SettingsMemory,
    lastIn: LastHighlight,
    pane: FocusRequester,
    current: FocusRequester,
): Boolean {
    if (memory.openedRow != null) return false
    val wasInPane = lastIn.pane
    val intoPane = wasInPane && runCatching { pane.requestFocus() }.getOrNull() == true
    if (!intoPane) runCatching { current.requestFocus() }
    return wasInPane && !intoPane
}

/** Whether the Highlight was last in the pane or the sections. Not state: nothing draws from it. */
private class LastHighlight {
    var pane = false
}

/** Test tags for what a test can't find by its text alone. */
object SettingsTags {
    const val SECTION = "settings-section"
    const val PANE_TITLE = "settings-pane-title"
    const val CODE_BLOCK = "settings-code-block"
}

/**
 * Settings (docs/LOOK.md, Settings): the sections on the left, and the highlighted section's
 * settings beside them, with no OK needed to see what's inside.
 */
@Composable
fun SettingsScreen(
    memory: SettingsMemory,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onAddProvider: () -> Unit = {},
    onEditProvider: (sourceId: Long) -> Unit = {},
    onOpenChannels: () -> Unit = {},
    onOpenLockedCategories: () -> Unit = {},
    onOpenLicences: () -> Unit = {},
    onOpenHomeRows: () -> Unit = {},
    onOpenDiagnostics: () -> Unit = {},
    // A seam so tests can show each answer without reaching GitHub.
    checkForUpdate: UpdateCheck = CheckGitHub,
    // And one so tests can have OpenSubtitles whatever key the build has; the app's own by default.
    openSubtitles: OpenSubtitles? = ServiceLocator.get(LocalContext.current).openSubtitles,
    // And Crash Reports, so tests can have them whatever DSN the build has.
    crashReports: CrashReports = ServiceLocator.get(LocalContext.current).crashReports,
) {
    val current = remember { FocusRequester() }
    val pane = remember { FocusRequester() }
    var inPane by remember { mutableStateOf(false) }
    // Where the Highlight last was, which outlives the row it was on (inPane goes false with it).
    val lastIn = remember { LastHighlight() }
    var paneRetries by remember { mutableIntStateOf(0) }
    LaunchedEffect(paneRetries) {
        if (paneRetries == 0) return@LaunchedEffect
        withFrameNanos {}
        runCatching { pane.requestFocus() }
    }
    BackHandler { if (inPane) runCatching { current.requestFocus() } else onBack() }
    LaunchedEffect(Unit) {
        // A frame first: until the input mode has gone to keyboard, nothing can take focus.
        withFrameNanos {}
        if (memory.openedRow != null) {
            // Coming back from a row's own screen: the row takes the Highlight itself (screenRow).
            // If it's gone, such as a provider removed meanwhile, start on the section instead.
            withFrameNanos {}
            withFrameNanos {}
            if (memory.openedRow == null) return@LaunchedEffect
            memory.openedRow = null
        }
        runCatching { current.requestFocus() }
    }
    val layout = settingsLayout(LocalConfiguration.current.screenWidthDp)
    Row(
        modifier
            .fillMaxSize()
            .background(SetteeColors.Background)
            // When the row with the Highlight goes (a provider, guide or add-on removed, Enter your
            // PIN once the PIN is in), Compose starts again from the first thing on screen, and
            // highlighting a section opens it: so Settings jumped to Providers. Going back into the
            // pane, or to the open section, keeps the viewer where they were. One rule for every
            // pane, rather than each pane moving the Highlight after its own removals. A row taking
            // the Highlight back from its own screen (screenRow) is let through.
            .focusProperties { onEnter = { if (reenter(memory, lastIn, pane, current)) paneRetries++ } }
            .focusGroup(),
    ) {
        Column(
            Modifier
                .width(layout.sectionsWidth)
                .fillMaxHeight()
                .background(SetteeColors.Surface)
                // With OpenSubtitles the sections are taller than a 1080p TV (#386): without
                // scrolling, the column squeezed the last ones, About down to nothing the
                // Highlight could reach.
                .verticalScroll(rememberScrollState())
                .padding(horizontal = layout.side, vertical = SetteeSpace.ScreenTopBottom)
                .onFocusChanged { if (it.hasFocus) lastIn.pane = false }
                .focusGroup(),
        ) {
            Text(stringResource(R.string.nav_settings), SetteeType.ScreenTitle)
            Spacer(Modifier.height(SetteeSpace.RowGap))
            shownSections(openSubtitles, crashReports).forEach { section ->
                SectionRow(
                    section = section,
                    titleLines = layout.titleLines,
                    icon = layout.icons,
                    isCurrent = section == memory.section,
                    onHighlighted = { memory.highlightSection(section) },
                    onClick = { runCatching { pane.requestFocus() } },
                    modifier = (if (section == memory.section) Modifier.focusRequester(current) else Modifier)
                        .focusProperties { end = pane },
                )
            }
        }
        // One scroll per section (#441): a single one carried a long section's offset into the
        // next, which opened scrolled past its title with nothing above its first row to bring it back.
        val paneScroll = key(memory.section) { rememberScrollState() }
        val paneLeft = remember { mutableStateOf<FocusRequester?>(null) }
        val layoutDirection = LocalLayoutDirection.current
        Column(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .verticalScroll(paneScroll)
                .padding(horizontal = layout.side, vertical = SetteeSpace.ScreenTopBottom)
                .onFocusChanged {
                    inPane = it.hasFocus
                    if (it.hasFocus) lastIn.pane = true
                }
                // Left (Right in right-to-left) goes back to the sections: the nearest section by
                // position is rarely the one being shown. Only a Help beside its row (HelpBesideRow)
                // has something before it.
                .onPreviewKeyEvent { event ->
                    if (event.key.alongLine(layoutDirection) != LineKey.Start) return@onPreviewKeyEvent false
                    if (event.type == KeyEventType.KeyDown) {
                        val beside = paneLeft.value
                        if (beside == null || runCatching { beside.requestFocus() }.isFailure) {
                            runCatching { current.requestFocus() }
                        }
                    }
                    true
                },
        ) {
            val section = memory.section
            Text(stringResource(section.title), SetteeType.ScreenTitle, Modifier.testTag(SettingsTags.PANE_TITLE))
            Text(stringResource(section.hint), SetteeType.Body, color = SetteeColors.QuietText)
            Spacer(Modifier.height(SetteeSpace.RowGap))
            Column(
                Modifier.focusRequester(pane).focusGroup(),
                verticalArrangement = Arrangement.spacedBy(ROW_GAP),
            ) {
                CompositionLocalProvider(LocalSettingsMemory provides memory, LocalPaneLeft provides paneLeft) {
                    Pane(
                        section,
                        onAddProvider,
                        onEditProvider,
                        onOpenChannels,
                        onOpenLockedCategories,
                        onOpenLicences,
                        onOpenHomeRows,
                        onOpenDiagnostics,
                        checkForUpdate,
                        openSubtitles,
                        crashReports,
                    )
                }
            }
        }
    }
}

/**
 * The sections this build has: only one with Settee's OpenSubtitles key has that section, and only one
 * with its Sentry DSN has Privacy, whose one setting is Crash Reports.
 */
private fun shownSections(openSubtitles: OpenSubtitles?, crashReports: CrashReports) = SettingsSection.entries.filter {
    when (it) {
        SettingsSection.OpenSubtitles -> openSubtitles != null
        SettingsSection.Privacy -> crashReports.available
        else -> true
    }
}

@Composable
private fun Pane(
    section: SettingsSection,
    onAddProvider: () -> Unit,
    onEditProvider: (sourceId: Long) -> Unit,
    onOpenChannels: () -> Unit,
    onOpenLockedCategories: () -> Unit,
    onOpenLicences: () -> Unit,
    onOpenHomeRows: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    checkForUpdate: UpdateCheck,
    openSubtitles: OpenSubtitles?,
    crashReports: CrashReports,
) {
    // Each section's pane, looked up rather than branched to: a section without one fails
    // SettingsSectionsScrollTest, which opens them all.
    val panes = mapOf(
        SettingsSection.Providers to pane { ProvidersPane(onAddProvider, onEditProvider) },
        SettingsSection.Guide to pane { GuidePane() },
        SettingsSection.Channels to pane { ChannelsPane(onOpenChannels) },
        SettingsSection.Display to pane { DisplayPane(onOpenHomeRows) },
        SettingsSection.Recording to pane { RecordingPane() },
        SettingsSection.Parental to pane { ParentalPane(onOpenLockedCategories) },
        SettingsSection.Devices to pane { DevicesPane() },
        SettingsSection.Addons to pane { AddonsPane() },
        SettingsSection.OpenSubtitles to pane { openSubtitles?.let { OpenSubtitlesPane(it) } },
        SettingsSection.Manager to pane { ManagerPane() },
        SettingsSection.Privacy to pane { PrivacyPane(crashReports) },
        SettingsSection.Diagnostics to pane { DiagnosticsPane(onOpenDiagnostics) },
        SettingsSection.About to pane { AboutPane(onOpenLicences, checkForUpdate) },
    )
    panes.getValue(section)()
}

/** [content], typed as a composable, so a map can hold it. */
private fun pane(content: @Composable () -> Unit): @Composable () -> Unit = content

@Composable
private fun SectionRow(
    section: SettingsSection,
    titleLines: Int,
    icon: Boolean,
    isCurrent: Boolean,
    onHighlighted: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    HighlightSurface(
        onClick = onClick,
        style = HighlightStyle.Row,
        modifier = modifier
            .testTag(SettingsTags.SECTION)
            .fillMaxWidth()
            .onFocusChanged { if (it.isFocused) onHighlighted() },
    ) { highlighted ->
        val colour = when {
            highlighted -> SetteeColors.OnAccent
            isCurrent -> SetteeColors.Accent
            else -> SetteeColors.Text
        }
        Row(
            Modifier.padding(horizontal = SECTION_PADDING, vertical = SECTION_PADDING_VERTICAL),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon) {
                Icon(section.icon, contentDescription = null, tint = colour, modifier = Modifier.size(ICON_SIZE))
                Spacer(Modifier.width(SECTION_PADDING))
            }
            // Two lines, not one: a longer language's title ("Gérer depuis un téléphone ou un
            // ordinateur"), or a larger font size, runs past the column's width (#507).
            Text(
                stringResource(section.title),
                SetteeType.Synopsis,
                color = colour,
                maxLines = titleLines,
            )
        }
    }
}

/**
 * How wide the sections are, the margin at each side of them and of the section beside them, and how
 * many lines a section's title may take. A TV's or a phone held sideways is the fixed column; a phone
 * held upright is too narrow for it, which left the section beside it almost no room, so there the
 * sections take a share of the width, with narrower margins, a line more for a title and no icons,
 * whose room a long word ("Конфиденциальность") needed to stay whole.
 */
private data class SettingsLayout(val sectionsWidth: Dp, val side: Dp, val titleLines: Int, val icons: Boolean = true)

private fun settingsLayout(screenWidthDp: Int): SettingsLayout =
    if (screenWidthDp >= COMPACT_BELOW_DP) {
        SettingsLayout(SECTIONS_WIDTH, SetteeSpace.ScreenSide, titleLines = 2)
    } else {
        SettingsLayout((screenWidthDp * COMPACT_SECTIONS_SHARE).dp, COMPACT_SIDE, titleLines = 3, icons = false)
    }

private val SECTIONS_WIDTH = 360.dp
private const val COMPACT_BELOW_DP = 600
private const val COMPACT_SECTIONS_SHARE = 0.55f
private val COMPACT_SIDE = 12.dp
private val SECTION_PADDING = 12.dp
private val SECTION_PADDING_VERTICAL = 9.dp
private val ICON_SIZE = 22.dp
private val ROW_GAP = 8.dp
