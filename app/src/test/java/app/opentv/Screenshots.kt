/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.graphics.drawable.ColorDrawable
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import app.opentv.pairing.ServerSecrets
import app.opentv.ui.design.SetteeColors
import app.opentv.ui.design.SetteeTheme
import coil.Coil
import coil.EventListener
import coil.ImageLoader
import coil.decode.DataSource
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.test.FakeImageLoaderEngine
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.github.takahirom.roborazzi.provideRoborazziContext
import org.junit.rules.ExternalResource

/*
 * Screenshot assertions for UI tests (#44). A screenshot is an extra line in an existing UI test,
 * not a separate suite: the test class adds
 *
 *   @Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
 *   @GraphicsMode(GraphicsMode.Mode.NATIVE)
 *   @get:Rule val artwork = PlaceholderArtwork()
 *   @get:Rule val secrets = FixedServerSecrets()   // if it opens a phone or sync address
 *
 * renders with setTvContent and calls captureScreen("<screen>_<state>") where it asserts a state.
 * captureScreen does nothing in a plain test run; ./gradlew recordRoborazziDebug writes the PNGs to
 * app/build/outputs/roborazzi/, which is what the Screenshots workflow compares on each PR.
 *
 * Video never plays under Robolectric, so a player's area renders blank.
 */

/** The Fire TV Stick's display: 1920x1080 landscape at xhdpi (960x540dp), television UI mode, D-pad. */
const val TV_1080P = RobolectricDeviceQualifiers.Television1080p

/** [TV_1080P]'s width. */
val TV_WIDTH = 960.dp

/**
 * Arabic, right to left, on top of the class's [TV_1080P]: a test method adds
 * `@Config(qualifiers = ARABIC)` for the screen's right-to-left run, and captures `<screen>_rtl`.
 */
const val ARABIC = "+ar-ldrtl"

/**
 * A small phone held sideways, as a phone is held to watch (740 x 360dp). It replaces the class's
 * [TV_1080P] rather than adding to it, so a language goes in front: `@Config(qualifiers = "ru-$SIDEWAYS_PHONE")`.
 */
const val SIDEWAYS_PHONE = "w740dp-h360dp-normal-long-land-xxhdpi"

/** A phone held upright (411 x 891dp), in place of [TV_1080P] as [SIDEWAYS_PHONE] is: `"de-$UPRIGHT_PHONE"`. */
const val UPRIGHT_PHONE = "w411dp-h891dp-normal-long-port-xxhdpi"

private val screenNamePattern = Regex("[a-z0-9_]+")

/**
 * Renders [content] as the app shows it on a TV: the dark theme on the theme's background, in
 * keyboard input mode. A remote never puts Android in touch mode, and in touch mode clickable
 * things can't take focus, so a focus highlight would never show.
 */
fun ComposeContentTestRule.setTvContent(content: @Composable () -> Unit) {
    // The SideEffect below only reaches this window; a dialog opens in a window of its own, which
    // would otherwise start in touch mode with nothing able to take focus.
    InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
    setTvScreen(content)
}

/**
 * [setTvContent] for a test of what survives Android rebuilding the screen, as it does when a phone
 * turns round: [StateRestorationTester.emulateSavedInstanceStateRestore] rebuilds it.
 */
fun StateRestorationTester.setTvContent(content: @Composable () -> Unit) {
    InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
    setContent { TvScreen(content) }
}

/**
 * [setTvContent] for an activity that draws itself, as MainActivity does, so that Android making the
 * activity again (a language change) draws it again from what it saved.
 */
fun ComponentActivity.setTvContent(content: @Composable () -> Unit) {
    InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
    setContent { TvScreen(content) }
}

// Room's work is waited for by the test's TestGraph, which registers itself with Compose (#616).
private fun ComposeContentTestRule.setTvScreen(content: @Composable () -> Unit) {
    setContent { TvScreen(content) }
}

@Composable
private fun TvScreen(content: @Composable () -> Unit) {
    val inputMode = LocalInputModeManager.current
    SideEffect { inputMode.requestInputMode(InputMode.Keyboard) }
    SetteeTheme {
        // The outer Box fills the screen with the background; the inner one lets content keep its own size.
        Box(Modifier.fillMaxSize().background(SetteeColors.Background), propagateMinConstraints = true) {
            Box { content() }
        }
    }
}

/**
 * Captures every window on screen, dialogs included, as `<name>.png`. The name becomes the file and
 * the row in the PR's table, so it's lower_snake_case: `<screen>_<state>`.
 */
fun captureScreen(name: String) {
    require(screenNamePattern.matches(name)) { "Screenshot names are lower_snake_case: $name" }
    captureScreenRoboImage("${provideRoborazziContext().outputDirectory}/$name.png")
}

/**
 * Makes every Coil image load succeed at once with a flat placeholder, so screenshots never depend
 * on the network. Each URL gets its own colour, so a screenshot still shows which artwork went where.
 */
class PlaceholderArtwork : ExternalResource() {
    /** URLs that fail to load, for a test of what a screen falls back to. */
    val failingUrls = mutableSetOf<String>()

    /** Every image asked for, with the size it was asked for at, in order. */
    val requests: MutableList<Pair<String, coil.size.Size>> = java.util.concurrent.CopyOnWriteArrayList()

    /** Whether an image has reached its target; Compose's idling doesn't wait for Coil. */
    @Volatile
    var hasLoaded = false
        private set

    override fun before() {
        val engine = FakeImageLoaderEngine.Builder()
            .default { chain ->
                requests += chain.request.data.toString() to chain.size
                if (chain.request.data.toString() in failingUrls) {
                    ErrorResult(null, chain.request, IllegalStateException("Failing on purpose"))
                } else {
                    SuccessResult(
                        drawable = ColorDrawable(colourFor(chain.request.data)),
                        request = chain.request,
                        dataSource = DataSource.MEMORY,
                    )
                }
            }
            .build()
        Coil.setImageLoader(
            ImageLoader.Builder(ApplicationProvider.getApplicationContext())
                .components { add(engine) }
                .eventListener(
                    object : EventListener {
                        override fun onSuccess(request: ImageRequest, result: SuccessResult) {
                            hasLoaded = true
                        }
                    },
                )
                .build(),
        )
    }

    override fun after() = Coil.reset()

    // Mid-tones only: dark enough for white overlay text, light enough to tell from the background.
    private fun colourFor(data: Any): Int {
        val hue = (data.toString().hashCode() and Int.MAX_VALUE) % HUES
        return android.graphics.Color.HSVToColor(floatArrayOf(hue.toFloat(), SATURATION, VALUE))
    }

    private companion object {
        const val HUES = 360
        const val SATURATION = 0.45f
        const val VALUE = 0.6f
    }
}

/**
 * Gives the servers a phone or another device reaches a fixed port and fixed secrets, so a screen
 * showing an address, QR code or code draws the same every run instead of turning up as changed on
 * every PR. The host is still the machine's own, which is the same for every render in one job.
 */
class FixedServerSecrets : ExternalResource() {
    override fun before() {
        ServerSecrets.fixed = ServerSecrets.Fixed(port = PORT, seed = SEED)
    }

    override fun after() {
        ServerSecrets.fixed = null
    }

    private companion object {
        const val PORT = 41234
        const val SEED = 44L
    }
}
