/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.opentv.ui.settings.DiagnosticsReportScreen
import app.opentv.ui.settings.HomeRowsScreen
import app.opentv.ui.settings.LicencesScreen
import app.opentv.ui.settings.LockedCategoriesScreen
import app.opentv.ui.settings.SettingsMemory
import app.opentv.ui.settings.SettingsScreen
import app.opentv.ui.settings.SettingsSection
import app.opentv.ui.settings.providerRow

/** Settings › Providers, with the Highlight on [sourceId]'s row, as Home's banner opens it. */
fun FromScreen.openProviders(memory: SettingsMemory, sourceId: Long) = open(
    Routes.SETTINGS,
    // Only when Settings opens, or an ignored second press would leave it remembered for later.
    before = {
        memory.section = SettingsSection.Providers
        memory.openedRow = providerRow(sourceId)
    },
)

/**
 * Settings, one route for every section, and the screens its rows open that aren't anyone else's.
 * Kept apart from the rest of the graph, as [providerRoutes] is, so a test can build them with the
 * real screens and check where each row leads. The channel manager's route is the app's own.
 */
fun NavGraphBuilder.settingsRoutes(nav: NavController, memory: SettingsMemory) {
    composable(Routes.SETTINGS) { entry ->
        val go = nav.from(entry)
        SettingsScreen(
            memory = memory,
            onBack = { nav.popBackStack() },
            onAddProvider = { go.openAddProvider() },
            onEditProvider = { id -> go.openEditProvider(id) },
            onOpenChannels = { go.open(Routes.CHANNELS) },
            onOpenLockedCategories = { go.open(Routes.LOCKED_CATEGORIES) },
            onOpenLicences = { go.open(Routes.LICENCES) },
            onOpenHomeRows = { go.open(Routes.HOME_ROWS) },
            onOpenDiagnostics = { go.open(Routes.DIAGNOSTICS) },
        )
    }

    composable(Routes.HOME_ROWS) {
        HomeRowsScreen(onBack = { nav.popBackStack() })
    }

    composable(Routes.LOCKED_CATEGORIES) {
        LockedCategoriesScreen(onBack = { nav.popBackStack() })
    }

    composable(Routes.DIAGNOSTICS) {
        DiagnosticsReportScreen(onBack = { nav.popBackStack() })
    }

    composable(Routes.LICENCES) {
        LicencesScreen(onBack = { nav.popBackStack() })
    }
}
