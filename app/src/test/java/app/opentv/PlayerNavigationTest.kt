/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.opentv.core.BackFromPlayer
import app.opentv.data.repo.MediaKey
import app.opentv.ui.Tab
import app.opentv.ui.options.OptionsDestination
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Where Back goes, through the app's real routes. Each screen is a stand-in that only says which
 * screen it is (and, for the main screen, which tab it's on).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PlayerNavigationTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var nav: NavHostController

    private fun setApp() = compose.setContent {
        nav = rememberNavController()
        NavHost(nav, startDestination = Routes.MAIN) {
            composable(Routes.MAIN) { entry ->
                val tab by entry.shellTab()
                BasicText("Main: $tab")
            }
            composable(Routes.MOVIE_DETAIL) { entry -> BasicText("Movie ${entry.arguments?.getString("movieId")}") }
            composable(Routes.SERIES_DETAIL) { entry -> BasicText("Series ${entry.arguments?.getString("seriesId")}") }
            composable(Routes.SEARCH) { BasicText("Search") }
            composable(Routes.PLAYER) { BasicText("Live player") }
            composable(Routes.VOD_PLAYER) { BasicText("Movie player") }
        }
    }

    private fun act(block: NavHostController.() -> Unit) = compose.runOnIdle { nav.block() }

    private fun back() = act { popBackStack() }

    private fun showing(text: String) = compose.onNodeWithText(text).assertExists()

    @Test
    fun `the main screen is still on the tab you left when you come back from a detail page`() {
        setApp()
        act {
            selectShellTab(Tab.MOVIES)
            navigate(Routes.movieDetail(9))
        }
        showing("Movie 9")

        back()

        showing("Main: MOVIES")
    }

    @Test
    fun `a channel opened on launch or from a reminder goes back to the Live guide`() {
        setApp()
        act { openLivePlayerOverGuide(channelId = 5) }
        showing("Live player")

        back()

        showing("Main: LIVE")
    }

    @Test
    fun `a reminder tapped while on another screen still goes back to the Live guide`() {
        setApp()
        act {
            navigate(Routes.movieDetail(9))
            openLivePlayerOverGuide(channelId = 5)
        }

        back()

        showing("Main: LIVE")
    }

    @Test
    fun `a channel opened from Search goes back to Search`() {
        setApp()
        act {
            navigate(Routes.SEARCH)
            navigate(Routes.player(5))
        }

        back()

        showing("Search")
    }

    @Test
    fun `Back from a recording the live player switched to never reopens live TV`() {
        setApp()
        act {
            selectShellTab(Tab.LIVE)
            navigate(Routes.player(5))
            switchToRecording(Routes.vodPlayer(MediaKey.Recording(1)))
        }
        showing("Movie player")

        back()

        showing("Main: LIVE")
    }

    private fun playMovie(key: MediaKey = MediaKey.Movie(9)) = Routes.vodPlayer(key)

    @Test
    fun `the player's route says when a play is from the start, and only then`() {
        setApp()

        act { navigate(Routes.of(OptionsDestination.PlayFromStart(MediaKey.Movie(9)))) }
        showing("Movie player")
        compose.runOnIdle { assertThat(nav.playerArg("fromStart").toBoolean()).isTrue() }

        act { navigate(playMovie()) }
        compose.runOnIdle { assertThat(nav.playerArg("fromStart").toBoolean()).isFalse() }
    }

    @Test
    fun `an add-on stream reaches the player with its link and the headers the add-on asked for`() {
        setApp()
        val key = MediaKey.AddonStream(
            MediaKey.Movie(9),
            "https://example.com/a b.mkv?x=1&y=2",
            mapOf("Referer" to "https://example.com/", "Cookie" to "a=1; b=2"),
        )

        act { navigate(Routes.vodPlayer(key)) }
        showing("Movie player")

        compose.runOnIdle {
            fun arg(name: String) = java.net.URLDecoder.decode(nav.playerArg(name), "UTF-8")
            assertThat(Routes.vodPlayerKey(arg("key"), arg("addon"), arg("headers"))).isEqualTo(key)
        }
    }

    @Test
    fun `the options panel's pages are the title's own pages`() {
        setApp()

        act { navigate(Routes.of(OptionsDestination.MoviePage(9))) }
        showing("Movie 9")

        act { navigate(Routes.of(OptionsDestination.SeriesPage(7))) }
        showing("Series 7")
    }

    private fun NavHostController.playerArg(name: String) = currentBackStackEntry?.arguments?.getString(name).orEmpty()

    @Test
    fun `Back from a movie started on Home opens the movie's page, and Back from there goes Home`() {
        setApp()
        act { navigate(playMovie()) }

        act { leaveVodPlayer(currentBackStackEntry!!, Routes.movieDetail(9)) }
        showing("Movie 9")
        back()

        showing("Main: HOME")
    }

    @Test
    fun `Back from a movie started on its page goes back to that page, not a second copy of it`() {
        setApp()
        act {
            navigate(Routes.movieDetail(9))
            navigate(playMovie())
        }

        act { leaveVodPlayer(currentBackStackEntry!!, Routes.movieDetail(9)) }
        showing("Movie 9")
        back()

        showing("Main: HOME")
    }

    @Test
    fun `Back from an episode started on its series' page goes back to that page`() {
        setApp()
        act {
            navigate(Routes.seriesDetail(3))
            navigate(playMovie(MediaKey.Episode(5)))
        }

        act { leaveVodPlayer(currentBackStackEntry!!, Routes.seriesDetail(3)) }
        showing("Series 3")
        back()

        showing("Main: HOME")
    }

    @Test
    fun `Back from something with no page of its own goes back to where it started`() {
        setApp()
        act {
            navigate(Routes.SEARCH)
            navigate(playMovie(MediaKey.Recording(1)))
        }

        act { leaveVodPlayer(currentBackStackEntry!!, titlePage = null) }

        showing("Search")
    }

    @Test
    fun `a movie's page is the movie's, and an episode's is its series'`() = runTest {
        val seriesOfEpisode: suspend (Long) -> Long? = { episodeId -> if (episodeId == 5L) 3L else null }

        assertThat(titlePageFor(MediaKey.Movie(9), seriesOfEpisode)).isEqualTo(Routes.movieDetail(9))
        assertThat(titlePageFor(MediaKey.Episode(5), seriesOfEpisode)).isEqualTo(Routes.seriesDetail(3))
    }

    @Test
    fun `an add-on stream's page is its title's, a film's or an episode's series'`() = runTest {
        val seriesOfEpisode: suspend (Long) -> Long? = { episodeId -> if (episodeId == 5L) 3L else null }
        fun addon(title: MediaKey.Title) = MediaKey.AddonStream(title, "https://example.com/a.mkv")

        assertThat(titlePageFor(addon(MediaKey.Movie(9)), seriesOfEpisode)).isEqualTo(Routes.movieDetail(9))
        assertThat(titlePageFor(addon(MediaKey.Episode(5)), seriesOfEpisode)).isEqualTo(Routes.seriesDetail(3))
    }

    @Test
    fun `an episode's add-on stream comes back from the player's route as it went, add-on and bingeGroup too`() {
        val key = MediaKey.AddonStream(
            MediaKey.Episode(12),
            "https://example.com/s1e2.mkv",
            mapOf("Referer" to "r"),
            addonName = "Shows & more",
            bingeGroup = "shows|1080p",
        )
        val route = android.net.Uri.parse(Routes.vodPlayer(key))
        fun arg(name: String) = route.getQueryParameter(name).orEmpty()

        val back = Routes.vodPlayerKey(arg("key"), arg("addon"), arg("headers"), arg("addonName"), arg("binge"))
        assertThat(back).isEqualTo(key)
    }

    @Test
    fun `recordings, catch-up and an episode whose series is gone have no page`() = runTest {
        val seriesOfEpisode: suspend (Long) -> Long? = { null }

        assertThat(titlePageFor(MediaKey.Recording(1), seriesOfEpisode)).isNull()
        assertThat(titlePageFor(MediaKey.Catchup(7, 1_700_000_000_000L), seriesOfEpisode)).isNull()
        assertThat(titlePageFor(MediaKey.Episode(5), seriesOfEpisode)).isNull()
    }

    @Test
    fun `tapping the live player's Back twice only leaves the player once`() {
        setApp()
        act { navigate(Routes.player(5)) }

        act {
            val player = currentBackStackEntry!!
            leaveLivePlayer(player)
            leaveLivePlayer(player)
        }

        showing("Main: HOME")
    }

    @Test
    fun `tapping the movie player's Back twice only leaves the player once`() {
        setApp()
        act { navigate(playMovie()) }

        act {
            val player = currentBackStackEntry!!
            leaveVodPlayer(player, Routes.movieDetail(9))
            leaveVodPlayer(player, Routes.movieDetail(9))
        }
        showing("Movie 9")
        back()

        showing("Main: HOME")
    }

    @Test
    fun `leaving the player says whether its page was already under it or was put in its place`() {
        setApp()
        val landings = mutableListOf<BackFromPlayer.Page?>()

        act {
            navigate(Routes.seriesDetail(3))
            navigate(playMovie(MediaKey.Episode(5)))
        }
        act { landings += leaveVodPlayer(currentBackStackEntry!!, Routes.seriesDetail(3)) }
        act { navigate(playMovie()) }
        act { landings += leaveVodPlayer(currentBackStackEntry!!, Routes.movieDetail(9)) }
        act { navigate(playMovie(MediaKey.Recording(1))) }
        act { landings += leaveVodPlayer(currentBackStackEntry!!, titlePage = null) }

        assertThat(landings).containsExactly(BackFromPlayer.Page.RETURNED, BackFromPlayer.Page.NEW, null).inOrder()
    }

    @Test
    fun `a second tap of the player's Back lands nowhere`() {
        setApp()
        act { navigate(playMovie()) }
        var second: BackFromPlayer.Page? = BackFromPlayer.Page.NEW

        act {
            val player = currentBackStackEntry!!
            leaveVodPlayer(player, Routes.movieDetail(9))
            second = leaveVodPlayer(player, Routes.movieDetail(9))
        }

        assertThat(second).isNull()
    }
}
