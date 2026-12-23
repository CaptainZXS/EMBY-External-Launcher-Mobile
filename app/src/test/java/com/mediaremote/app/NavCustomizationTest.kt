package com.mediaremote.app

import org.json.JSONArray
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
    fun defaultNavigationIncludesHomeLibrariesShortsHorizontalAndSettings() {
        val entries = NavCustomizationRules.defaultEntries()
        assertEquals(
            listOf(
                NavDestinationKind.HOME,
                NavDestinationKind.LIBRARIES,
                NavDestinationKind.SHORTS,
                NavDestinationKind.HORIZONTAL,
                NavDestinationKind.SETTINGS
            ),
            entries.map { it.kind }
        )
        assertEquals(
            listOf("Home", "Libraries", "Shorts", "Horizontal", "Settings"),
            entries.map { it.label }
        )
        assertEquals(
            listOf("home", "libraries", "shorts", "horizontal", "settings"),
            entries.map { it.route }
        )
        assertTrue(entries.all { it.enabled })
        assertEquals(entries, NavCustomizationRules.visible(entries))
        assertTrue(NavCustomizationRules.isLocked(entries, NavCustomizationRules.HOME_ID))
        assertFalse(NavCustomizationRules.isLocked(entries, NavCustomizationRules.SHORTS_ID))
        assertFalse(NavCustomizationRules.isLocked(entries, NavCustomizationRules.HORIZONTAL_ID))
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
        assertTrue(sanitized.none { it.id.isBlank() })
        // Missing core destinations are appended so they stay editable.
        assertEquals(5, sanitized.size)
        assertEquals(
            setOf(
                NavDestinationKind.HOME,
                NavDestinationKind.LIBRARIES,
                NavDestinationKind.SHORTS,
                NavDestinationKind.HORIZONTAL,
                NavDestinationKind.SETTINGS
            ),
            sanitized.map { it.kind }.toSet()
        )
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
        assertEquals(9, sanitized.size)
        assertEquals(5, sanitized.count { it.enabled })
        assertEquals(5, NavCustomizationRules.enabledCount(sanitized))
        // Hidden extras remain editable in Settings → Navigation Bar.
        assertEquals(4, sanitized.count { !it.enabled })
        assertEquals(5, NavCustomizationRules.visible(sanitized).size)
    }

    @Test
    fun homeStaysEnabledEvenWhenReorderedLast() {
        var entries = NavCustomizationRules.defaultEntries()
        entries = NavCustomizationRules.move(entries, 0, entries.lastIndex)
        assertEquals(NavCustomizationRules.HOME_ID, entries.last().id)
        assertTrue(entries.last().enabled)
        // Fill all five enabled slots with other destinations before Home.
        val full = entries.map { if (it.kind == NavDestinationKind.HOME) it.copy(enabled = false) else it }
        assertEquals(4, NavCustomizationRules.enabledCount(full))
        val withExtra = NavCustomizationRules.sanitize(
            full + NavDestinationPreference(
                id = "library:lib-1",
                label = "Movies",
                kind = NavDestinationKind.LIBRARY,
                route = NavCustomizationRules.libraryRoute("lib-1", "Movies", "movies"),
                enabled = true,
                libraryViewId = "lib-1",
                collectionType = "movies"
            )
        )
        assertTrue(withExtra.first { it.kind == NavDestinationKind.HOME }.enabled)
        assertEquals(5, NavCustomizationRules.enabledCount(withExtra))
    }

    @Test
    fun moveReordersAndStoresVisibility() {
        val entries = NavCustomizationRules.defaultEntries()
        val moved = NavCustomizationRules.move(entries, 2, 0)
        assertEquals(listOf("shorts", "home", "libraries", "horizontal", "settings"), moved.map { it.id })
        // Out of range targets are safely clamped.
        assertEquals(
            listOf("libraries", "shorts", "horizontal", "settings", "home"),
            NavCustomizationRules.move(entries, 0, 99).map { it.id }
        )
        assertEquals(entries, NavCustomizationRules.move(entries, 4, 99))
        assertEquals(entries, NavCustomizationRules.move(entries, -1, 0))
    }

    @Test
    fun setEnabledRespectsMaxAndHomeLock() {
        val entries = NavCustomizationRules.defaultEntries()
        assertEquals(entries, NavCustomizationRules.setEnabled(entries, NavCustomizationRules.HOME_ID, false))
        val hiddenSettings = NavCustomizationRules.setEnabled(entries, NavCustomizationRules.SETTINGS_ID, false)
        assertEquals(4, NavCustomizationRules.enabledCount(hiddenSettings))
        assertFalse(hiddenSettings.first { it.id == NavCustomizationRules.SETTINGS_ID }.enabled)
        val restored = NavCustomizationRules.setEnabled(hiddenSettings, NavCustomizationRules.SETTINGS_ID, true)
        assertEquals(5, NavCustomizationRules.enabledCount(restored))

        val shortList = NavCustomizationRules.sanitize(
            hiddenSettings + listOf(
                navLibrary("lib-1", "Movies"),
                navLibrary("lib-2", "TV")
            )
        )
        // hiddenSettings had 4 enabled; lib-1 fills the fifth slot, lib-2 is hidden.
        assertEquals(5, NavCustomizationRules.enabledCount(shortList))
        assertTrue(shortList.first { it.id == "library:lib-1" }.enabled)
        assertFalse(shortList.first { it.id == "library:lib-2" }.enabled)
        // No free slot: cannot enable lib-2 until something else is hidden.
        val blocked = NavCustomizationRules.setEnabled(shortList, "library:lib-2", true)
        assertEquals(shortList, blocked)
        val withSlot = NavCustomizationRules.setEnabled(shortList, "library:lib-1", false)
        assertEquals(4, NavCustomizationRules.enabledCount(withSlot))
        val enabled = NavCustomizationRules.setEnabled(withSlot, "library:lib-2", true)
        assertTrue(enabled.first { it.id == "library:lib-2" }.enabled)
        assertEquals(5, NavCustomizationRules.enabledCount(enabled))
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
        // Free one slot so the shortcut is shown immediately.
        val base = NavCustomizationRules.setEnabled(
            NavCustomizationRules.defaultEntries(),
            NavCustomizationRules.SETTINGS_ID,
            false
        )
        val updated = NavCustomizationRules.addLibraryShortcut(base, movies)
        assertEquals(6, updated.size)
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
        assertEquals(5, NavCustomizationRules.enabledCount(entries))
        entries = NavCustomizationRules.addLibraryShortcut(entries, view("lib-3", "Music", "music"))
        val music = entries.first { it.id == "library:lib-3" }
        assertFalse("Sixth destination must start hidden", music.enabled)
        assertFalse(NavCustomizationRules.canEnable(entries, music.id))
        assertEquals(5, NavCustomizationRules.enabledCount(entries))

        val withSlot = NavCustomizationRules.setEnabled(entries, NavCustomizationRules.SETTINGS_ID, false)
        assertTrue(NavCustomizationRules.canEnable(withSlot, music.id))
        val enabled = NavCustomizationRules.setEnabled(withSlot, music.id, true)
        assertTrue(enabled.first { it.id == music.id }.enabled)
        assertEquals(5, NavCustomizationRules.enabledCount(enabled))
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
        assertTrue(entries.size > NavCustomizationRules.defaultEntries().size)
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
            NavCustomizationRules.move(NavCustomizationRules.defaultEntries(), 3, 0),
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
    fun shortsAndHorizontalVisibilityPersistsAndAppliesImmediately() {
        val store = FakePreferenceStore()
        val prefs = AppPreferences(store)
        val hidden = NavCustomizationRules.setEnabled(
            prefs.navLayout.value,
            NavCustomizationRules.HORIZONTAL_ID,
            false
        )
        val alsoHidden = NavCustomizationRules.setEnabled(
            hidden,
            NavCustomizationRules.SHORTS_ID,
            false
        )
        prefs.setNavLayout(alsoHidden)
        assertEquals(alsoHidden, prefs.navLayout.value)
        assertFalse(prefs.navLayout.value.first { it.kind == NavDestinationKind.SHORTS }.enabled)
        assertFalse(prefs.navLayout.value.first { it.kind == NavDestinationKind.HORIZONTAL }.enabled)

        val restored = AppPreferences(store)
        assertFalse(restored.navLayout.value.first { it.kind == NavDestinationKind.SHORTS }.enabled)
        assertFalse(restored.navLayout.value.first { it.kind == NavDestinationKind.HORIZONTAL }.enabled)
        val shownAgain = NavCustomizationRules.setEnabled(
            restored.navLayout.value,
            NavCustomizationRules.HORIZONTAL_ID,
            true
        )
        restored.setNavLayout(shownAgain)
        assertTrue(AppPreferences(store).navLayout.value.first { it.kind == NavDestinationKind.HORIZONTAL }.enabled)
    }

    @Test
    fun legacyLayoutMigrationAddsCoreDestinationsAndCanonicalRoutes() {
        val legacy = JSONArray()
            .put(JSONObject().put("id", "settings").put("label", "Settings").put("kind", "settings")
                .put("route", "movies").put("enabled", true))
            .put(JSONObject().put("id", "home").put("label", "Home").put("kind", "home")
                .put("route", "home").put("enabled", true))
            .put(JSONObject().put("id", "libraries").put("label", "Libraries").put("kind", "libraries")
                .put("route", "libraries").put("enabled", true))
        val decoded = NavLayoutCodec.decode(legacy.toString())
        assertNotNull(decoded)
        val entries = decoded!!
        assertEquals(
            listOf("settings", "home", "libraries", "shorts", "horizontal"),
            entries.map { it.id }
        )
        // Arbitrary stored routes are regenerated from the destination kind.
        assertEquals("settings", entries.first { it.id == "settings" }.route)
        assertTrue(entries.all { it.enabled })
    }

    @Test
    fun bottomBarShowsSelectedHomeWithoutHistory() {
        val slots = NavCustomizationRules.barSlots(
            entries = NavCustomizationRules.defaultEntries(),
            activeDestinationId = NavCustomizationRules.HOME_ID,
            canGoBack = false
        )
        assertEquals(
            listOf("home", "libraries", "shorts", "horizontal", "settings"),
            slots.map { it.id }
        )
        assertTrue(slots.first().selected)
        assertTrue(slots.none { it.isBack })
        assertTrue(slots.none { it.selected && it.id != NavCustomizationRules.HOME_ID })
    }

    @Test
    fun bottomBarReplacesActiveDestinationWithBackInSameSlot() {
        val slots = NavCustomizationRules.barSlots(
            entries = NavCustomizationRules.defaultEntries(),
            activeDestinationId = NavCustomizationRules.HORIZONTAL_ID,
            canGoBack = true
        )
        assertEquals(
            listOf("home", "libraries", "shorts", "back", "settings"),
            slots.map { it.id }
        )
        val back = slots[3]
        assertTrue(back.isBack)
        assertEquals("Back", back.label)
        assertTrue(slots.none { it.selected })
    }

    @Test
    fun bottomBarShowsBackInHomeSlotForNestedPages() {
        val slots = NavCustomizationRules.barSlots(
            entries = NavCustomizationRules.defaultEntries(),
            activeDestinationId = null,
            canGoBack = true
        )
        assertEquals("back", slots.first().id)
        assertEquals(5, slots.size)
        assertEquals(
            listOf("back", "libraries", "shorts", "horizontal", "settings"),
            slots.map { it.id }
        )
    }

    @Test
    fun activeDestinationResolvesLibraryRoutesAndNestedOrigins() {
        val entries = NavCustomizationRules.setEnabled(
            NavCustomizationRules.addLibraryShortcut(
                NavCustomizationRules.setEnabled(
                    NavCustomizationRules.defaultEntries(),
                    NavCustomizationRules.SETTINGS_ID,
                    false
                ),
                view("lib-movies", "Movies")
            ),
            NavCustomizationRules.HORIZONTAL_ID,
            false
        )
        val visible = NavCustomizationRules.visible(entries)
        val shortcutId = NavCustomizationRules.libraryId("lib-movies")
        assertEquals(
            shortcutId,
            NavCustomizationRules.activeDestinationId(
                visible,
                NavCustomizationRules.ROUTE_LIBRARY_PATTERN,
                "lib-movies"
            )
        )
        assertEquals(
            NavCustomizationRules.LIBRARIES_ID,
            NavCustomizationRules.activeDestinationId(
                visible,
                NavCustomizationRules.ROUTE_LIBRARY_PATTERN,
                "some-other-library"
            )
        )
        // Nested details page inherits the destination it was opened from.
        assertEquals(
            NavCustomizationRules.HOME_ID,
            NavCustomizationRules.activeDestinationId(
                visible,
                "details/{itemId}",
                null,
                NavCustomizationRules.ROUTE_HOME,
                null
            )
        )
        assertEquals(
            NavCustomizationRules.LIBRARIES_ID,
            NavCustomizationRules.activeDestinationId(
                visible,
                "details/{itemId}",
                null,
                NavCustomizationRules.ROUTE_LIBRARY_PATTERN,
                "some-other-library"
            )
        )
        assertEquals(
            NavCustomizationRules.SHORTS_ID,
            NavCustomizationRules.activeDestinationId(
                visible,
                NavCustomizationRules.ROUTE_SHORTS,
                null
            )
        )
    }

    @Test
    fun libraryFolderRouteEmbedsParentIdForRealBackStack() {
        val folderRoute = NavCustomizationRules.libraryRoute("lib-movies", "Action", "movies", "folder-42")
        assertEquals("library/lib-movies?title=Action&collectionType=movies&parentId=folder-42", folderRoute)
        assertTrue(folderRoute.startsWith("library/lib-movies?"))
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
