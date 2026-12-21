package com.mediaremote.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavCustomizationTest {

    private class FakePreferenceStore : PreferenceStore {
        val values = mutableMapOf<String, Any>()

        override fun getString(key: String, defaultValue: String?): String? =
            values[key] as? String ?: defaultValue

        override fun putString(key: String, value: String) {
            values[key] = value
        }

        override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
            values[key] as? Boolean ?: defaultValue

        override fun putBoolean(key: String, value: Boolean) {
            values[key] = value
        }

        override fun remove(key: String) {
            values.remove(key)
        }
    }

    private fun view(id: String, name: String, type: String = "movies"): EmbyItem =
        EmbyItem.fromJson(
            JSONObject()
                .put("Id", id)
                .put("Name", name)
                .put("Type", "CollectionFolder")
                .put("CollectionType", type)
                .put("IsFolder", true)
        )!!

    @Test
    fun defaultNavigationIsHomeLibrariesSettings() {
        val entries = NavCustomizationRules.defaultEntries()
        assertEquals(
            listOf(NavDestinationKind.HOME, NavDestinationKind.LIBRARIES, NavDestinationKind.SETTINGS),
            entries.map { it.kind }
        )
        assertEquals(listOf("Home", "Libraries", "Settings"), entries.map { it.label })
        assertTrue(entries.all { it.enabled })
        assertEquals(entries, NavCustomizationRules.visible(entries))
        assertTrue(NavCustomizationRules.isLocked(entries, NavCustomizationRules.HOME_ID))
    }

    @Test
    fun sanitizeKeepsHomePresentEnabledAndUnique() {
        val withDuplicate = listOf(
            NavDestinationPreference("settings", "Settings", NavDestinationKind.SETTINGS, "settings", enabled = false),
            NavDestinationPreference("settings", "Duplicate", NavDestinationKind.SETTINGS, "settings"),
            NavDestinationPreference("", "Blank", NavDestinationKind.HOME, "home")
        )
        val sanitized = NavCustomizationRules.sanitize(withDuplicate)
        assertNotNull(sanitized.firstOrNull { it.id == NavCustomizationRules.HOME_ID })
        assertTrue(sanitized.first { it.id == NavCustomizationRules.HOME_ID }.enabled)
        assertEquals(1, sanitized.count { it.id == "settings" })
        assertEquals(2, sanitized.size)
        assertTrue(sanitized.none { it.id.isBlank() })
    }

    @Test
    fun sanitizeClampsVisibleDestinationsToFive() {
        val entries = mutableListOf<NavDestinationPreference>()
        entries += NavCustomizationRules.defaultEntries()
        for (i in 1..4) {
            entries += NavDestinationPreference(
                id = NavCustomizationRules.libraryId("lib-$i"),
                label = "Library $i",
                kind = NavDestinationKind.LIBRARY,
                route = NavCustomizationRules.libraryRoute("lib-$i", "Library $i", "movies"),
                enabled = true,
                libraryViewId = "lib-$i",
                collectionType = "movies"
            )
        }
        val sanitized = NavCustomizationRules.sanitize(entries)
        assertEquals(7, sanitized.size)
        assertEquals(5, sanitized.count { it.enabled })
        assertEquals(5, NavCustomizationRules.enabledCount(sanitized))
        // Hidden extras remain editable in Customize Navigation.
        assertEquals(2, sanitized.count { !it.enabled })
        assertEquals(5, NavCustomizationRules.visible(sanitized).size)
    }

    @Test
    fun moveReordersAndStoresVisibility() {
        val entries = NavCustomizationRules.defaultEntries()
        val moved = NavCustomizationRules.move(entries, 2, 0)
        assertEquals(listOf("settings", "home", "libraries"), moved.map { it.id })
        // Out of range targets are safely clamped.
        assertEquals(listOf("libraries", "settings", "home"), NavCustomizationRules.move(entries, 0, 99).map { it.id })
        assertEquals(entries, NavCustomizationRules.move(entries, 2, 99))
        assertEquals(entries, NavCustomizationRules.move(entries, -1, 0))
    }

    @Test
    fun setEnabledRespectsMaxAndHomeLock() {
        val entries = NavCustomizationRules.defaultEntries()
        assertEquals(entries, NavCustomizationRules.setEnabled(entries, NavCustomizationRules.HOME_ID, false))
        val hiddenSettings = NavCustomizationRules.setEnabled(entries, NavCustomizationRules.SETTINGS_ID, false)
        assertEquals(2, NavCustomizationRules.enabledCount(hiddenSettings))
        assertFalse(hiddenSettings.first { it.id == NavCustomizationRules.SETTINGS_ID }.enabled)
        val restored = NavCustomizationRules.setEnabled(hiddenSettings, NavCustomizationRules.SETTINGS_ID, true)
        assertEquals(3, NavCustomizationRules.enabledCount(restored))

        val full = NavCustomizationRules.sanitize(
            entries + listOf(
                navLibrary("lib-1", "Movies"),
                navLibrary("lib-2", "TV")
            )
        )
        assertEquals(5, NavCustomizationRules.enabledCount(full))
        val hiddenMovies = full.map {
            if (it.id == "library:lib-1") it.copy(enabled = false) else it
        }
        assertEquals(4, NavCustomizationRules.enabledCount(hiddenMovies))
        val five = NavCustomizationRules.setEnabled(hiddenMovies, "library:lib-1", true)
        assertEquals(5, NavCustomizationRules.enabledCount(five))
        assertTrue(five.first { it.id == "library:lib-1" }.enabled)
    }

    private fun navLibrary(viewId: String, name: String): NavDestinationPreference =
        NavDestinationPreference(
            id = NavCustomizationRules.libraryId(viewId),
            label = name,
            kind = NavDestinationKind.LIBRARY,
            route = NavCustomizationRules.libraryRoute(viewId, name, "movies"),
            enabled = true,
            libraryViewId = viewId,
            collectionType = "movies"
        )

    @Test
    fun addLibraryShortcutUsesRealViewIdAndRoute() {
        val movies = view("lib-movies", "Movies")
        val updated = NavCustomizationRules.addLibraryShortcut(NavCustomizationRules.defaultEntries(), movies)
        assertEquals(4, updated.size)
        val shortcut = updated.last()
        assertEquals("library:lib-movies", shortcut.id)
        assertEquals("Movies", shortcut.label)
        assertEquals(NavDestinationKind.LIBRARY, shortcut.kind)
        assertEquals("lib-movies", shortcut.libraryViewId)
        assertEquals("movies", shortcut.collectionType)
        assertTrue(shortcut.enabled)
        assertEquals("library/lib-movies?title=Movies&collectionType=movies", shortcut.route)

        // Adding the same library again is idempotent.
        val again = NavCustomizationRules.addLibraryShortcut(updated, movies)
        assertEquals(updated, again)
    }

    @Test
    fun addLibraryShortcutStoresHiddenWhenFiveAreShownAndThenEnables() {
        var entries = NavCustomizationRules.defaultEntries()
        entries = NavCustomizationRules.addLibraryShortcut(entries, view("lib-1", "Movies"))
        entries = NavCustomizationRules.addLibraryShortcut(entries, view("lib-2", "TV Shows", "tvshows"))
        assertEquals(5, NavCustomizationRules.enabledCount(entries))
        entries = NavCustomizationRules.addLibraryShortcut(entries, view("lib-3", "Music", "music"))
        val music = entries.first { it.id == "library:lib-3" }
        assertFalse("Sixth destination must start hidden", music.enabled)
        assertTrue(NavCustomizationRules.canEnable(entries, music.id) == false)
        assertEquals(5, NavCustomizationRules.enabledCount(entries))

        val withSlot = NavCustomizationRules.setEnabled(
            entries,
            "library:lib-2",
            false
        )
        assertTrue(NavCustomizationRules.canEnable(withSlot, music.id))
        val enabled = NavCustomizationRules.setEnabled(withSlot, music.id, true)
        assertTrue(enabled.first { it.id == music.id }.enabled)
    }

    @Test
    fun removeShortcutOnlyRemovesLibraryEntries() {
        val entries = NavCustomizationRules.addLibraryShortcut(
            NavCustomizationRules.defaultEntries(),
            view("lib-movies", "Movies")
        )
        val withoutHome = NavCustomizationRules.removeShortcut(entries, NavCustomizationRules.HOME_ID)
        assertEquals(entries, withoutHome)
        val removed = NavCustomizationRules.removeShortcut(entries, "library:lib-movies")
        assertEquals(NavCustomizationRules.defaultEntries(), removed)
    }

    @Test
    fun mergeLibraryShortcutsRefreshesLabelsAndAvailableLibrariesExcludeExisting() {
        val old = NavCustomizationRules.addLibraryShortcut(
            NavCustomizationRules.defaultEntries(),
            view("lib-movies", "Old Movies")
        )
        val views = listOf(
            view("lib-movies", "Films", "movies"),
            view("lib-tv", "TV Shows", "tvshows"),
            view("lib-music", "Music", "music")
        )
        val merged = NavCustomizationRules.mergeLibraryShortcuts(old, views)
        val movies = merged.first { it.libraryViewId == "lib-movies" }
        assertEquals("Films", movies.label)
        assertEquals("library/lib-movies?title=Films&collectionType=movies", movies.route)

        val available = NavCustomizationRules.availableLibraries(merged, views)
        assertEquals(listOf("lib-tv", "lib-music"), available.map { it.id })
    }

    @Test
    fun restoreDefaultsReturnsCleanDefaultLayout() {
        val entries = NavCustomizationRules.addLibraryShortcut(
            NavCustomizationRules.defaultEntries(),
            view("lib-movies", "Movies")
        )
        assertEquals(NavCustomizationRules.defaultEntries(), NavCustomizationRules.restoreDefaults())
        assertTrue(entries.size > 3)
    }

    @Test
    fun codecRoundTripsAndRejectsInvalidData() {
        val entries = NavCustomizationRules.addLibraryShortcut(
            NavCustomizationRules.defaultEntries(),
            view("lib-movies", "Movies")
        ).map { if (it.kind == NavDestinationKind.SETTINGS) it.copy(enabled = false) else it }
        val encoded = NavLayoutCodec.encode(entries)
        val decoded = NavLayoutCodec.decode(encoded)
        assertEquals(NavCustomizationRules.sanitize(entries), decoded)
        assertNull(NavLayoutCodec.decode(null))
        assertNull(NavLayoutCodec.decode(""))
        assertNull(NavLayoutCodec.decode("not json"))
        assertNull(NavLayoutCodec.decode("[]"))
    }

    @Test
    fun preferencesPersistOrderVisibilityAndLibraryShortcuts() {
        val store = FakePreferenceStore()
        val prefs = AppPreferences(store)
        assertEquals(NavCustomizationRules.defaultEntries(), prefs.navLayout.value)

        val customized = NavCustomizationRules.addLibraryShortcut(
            NavCustomizationRules.move(NavCustomizationRules.defaultEntries(), 2, 0),
            view("lib-movies", "Movies")
        )
        prefs.setNavLayout(customized)
        assertEquals(customized, prefs.navLayout.value)
        assertTrue(store.values.containsKey("nav_layout_v1"))

        // A fresh AppPreferences instance restores the same layout.
        val restored = AppPreferences(store)
        assertEquals(customized, restored.navLayout.value)

        prefs.resetNavLayout()
        assertEquals(NavCustomizationRules.defaultEntries(), prefs.navLayout.value)
        assertEquals(NavCustomizationRules.defaultEntries(), AppPreferences(store).navLayout.value)
    }

    @Test
    fun librarySortAndArtworkPreferencesArePersistedPerLibrary() {
        val store = FakePreferenceStore()
        val prefs = AppPreferences(store)
        assertNull(prefs.librarySortFor("lib-movies", "movies"))
        assertEquals(ArtworkSize.MEDIUM, prefs.libraryArtworkSizeFor("lib-movies", "movies"))

        prefs.setLibrarySort("lib-movies", "movies", "date")
        prefs.setLibrarySortAscending("lib-movies", false)
        prefs.setLibraryArtworkSize("lib-movies", "movies", ArtworkSize.LARGE)

        assertEquals("date", prefs.librarySortFor("lib-movies", "movies"))
        assertFalse(prefs.librarySortAscendingFor("lib-movies", true))
        assertEquals(ArtworkSize.LARGE, prefs.libraryArtworkSizeFor("lib-movies", "movies"))

        // Another library of the same type inherits the type-level sort/size defaults.
        assertEquals("date", prefs.librarySortFor("lib-other", "movies"))
        assertEquals(ArtworkSize.LARGE, prefs.libraryArtworkSizeFor("lib-other", "movies"))
        // A different library type is unaffected.
        assertNull(prefs.librarySortFor("lib-music", "music"))
        assertEquals(ArtworkSize.MEDIUM, prefs.libraryArtworkSizeFor("lib-music", "music"))

        val restored = AppPreferences(store)
        assertEquals("date", restored.librarySortFor("lib-movies", "movies"))
        assertEquals(ArtworkSize.LARGE, restored.libraryArtworkSizeFor("lib-movies", "movies"))
    }

    @Test
    fun libraryFilterStateCountsOnlyActiveFilters() {
        assertEquals(0, LibraryUiState().activeFilterCount)
        assertFalse(LibraryUiState().hasActiveFilters)
        val filters = LibraryUiState(
            playedFilter = PlayedFilter.UNPLAYED,
            favoritesOnly = true,
            genre = "Action",
            year = 2020
        )
        assertEquals(4, filters.activeFilterCount)
        assertTrue(filters.hasActiveFilters)
        assertEquals(2, LibraryUiState(playedFilter = PlayedFilter.PLAYED, year = 1999).activeFilterCount)
    }
}
