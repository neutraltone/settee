/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.vod

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.zIndex
import app.opentv.ui.LocalRailReturn
import app.opentv.ui.design.CategoriesSidebarWidth
import app.opentv.ui.design.LineKey
import app.opentv.ui.design.alongLine
import app.opentv.ui.design.focusDirection
import app.opentv.ui.design.towardsEnd

/**
 * How far out the sidebar is, and how the screen beside it is laid out meanwhile, as the rail does
 * it (MainShell's RailSlide). The slide is read only in layer blocks and through derivedStateOf, so
 * a frame of it never measures anything: animating a width had the screen beside the rail measured
 * on every frame, which stuttered on a Stick (#156).
 */
@Stable
internal class SidebarSlide {
    var open by mutableStateOf(false)

    val progress = Animatable(0f)

    private val fullyOpen by derivedStateOf { progress.value >= 1f }
    private val partlyOpen by derivedStateOf { progress.value > 0f }

    /**
     * Opening, the screen keeps its closed layout until the sidebar is all the way out; closing, it
     * takes the closed layout straight away. Either way it only changes width once.
     */
    val contentLaidOutOpen get() = open && fullyOpen

    /** Kept while closing, so the sidebar slides away rather than vanishing. */
    val sidebarShown get() = open || partlyOpen
}

@Composable
internal fun rememberSidebarSlide(): SidebarSlide {
    val slide = remember { SidebarSlide() }
    LaunchedEffect(slide.open) { slide.progress.animateTo(if (slide.open) 1f else 0f) }
    return slide
}

/**
 * The screen beside a Categories Sidebar (Live TV's guide, Movies' and Shows' content), as [focus]:
 * pushed along by the sidebar while it slides, towards the end in right-to-left too, and opening it
 * when the Highlight would leave towards the start. Laid out beside it with
 * `padding(start = CategoriesSidebarWidth)` once [SidebarSlide.contentLaidOutOpen].
 */
internal fun Modifier.besideSidebar(
    slide: SidebarSlide,
    layoutDirection: LayoutDirection,
    focus: FocusRequester,
): Modifier = graphicsLayer {
    val travel = CategoriesSidebarWidth.toPx()
    val moved = slide.progress.value * travel - if (slide.contentLaidOutOpen) travel else 0f
    translationX = moved * layoutDirection.towardsEnd
}
    .focusRequester(focus)
    // Touch can put the Highlight back in the content without passing the key towards it.
    .onFocusChanged { if (it.hasFocus) slide.open = false }
    .focusProperties {
        onExit = {
            if (requestedFocusDirection == LineKey.Start.focusDirection(layoutDirection)) {
                slide.open = true
                cancelFocusChange()
            }
        }
    }
    .focusGroup()

/** The sidebar itself: drawn over the screen beside it, and slid out from the start edge. */
internal fun Modifier.slidingSidebar(slide: SidebarSlide, layoutDirection: LayoutDirection): Modifier =
    zIndex(1f).graphicsLayer {
        val hidden = (1f - slide.progress.value) * CategoriesSidebarWidth.toPx()
        translationX = -hidden * layoutDirection.towardsEnd
    }

/**
 * The keys out of a Categories Sidebar: towards the end back into [content], at the row or cell the
 * viewer left ([LocalRailReturn]) or, with none (a category was just picked), where the content
 * starts; towards the start to the rail. Either calls [onLeave], which closes it.
 */
@Composable
internal fun Modifier.leavesSidebar(content: FocusRequester, onLeave: () -> Unit): Modifier {
    val railReturn = LocalRailReturn.current
    val focusManager = LocalFocusManager.current
    val layoutDirection = LocalLayoutDirection.current
    return onKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
        val moved = when (event.key.alongLine(layoutDirection)) {
            LineKey.End -> railReturn.enter(layoutDirection) || railReturn.enterContent(content, layoutDirection)
            // Every row is at the sidebar's start edge, so the key that way leaves it, for the rail.
            LineKey.Start -> focusManager.moveFocus(LineKey.Start.focusDirection(layoutDirection))
            null -> return@onKeyEvent false
        }
        if (moved) onLeave()
        moved
    }
}
