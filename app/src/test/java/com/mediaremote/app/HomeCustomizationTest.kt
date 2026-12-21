package com.mediaremote.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeCustomizationTest {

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

    private fun item(id: String): EmbyItem = EmbyItem.fromJson(
        JSONObject()
            .put("Id", id)
            .put("Name", "Item $id")
            .put("Type", "Movie")
            .put("MediaType", "Video")
    )!!

    private fun section(id: String, title: String, fromServer: Boolean = true): EmbyHomeSection =
        EmbyHomeSection(
            id = id,
            title = title,
            type = "latest",
            viewType = "horizontal",
            items = listOf(item("item-$id")),
            fromServer = fromServer
        )

    private fun actualSections(): List<EmbyHomeSection> = listOf(
        section("resume", "Continue Watching"),
        section("nextup", "Next Up"),
        section("latest-movies", "Latest Movies"),
        section("latest-tv", "Latest TV Shows")
    )

    // ------------------------------------------------------------------ ordering

    @Test
    fun customizationEntriesApplySavedOrderVisibilityAndServerTitles() {
        val saved = listOf(
            HomeSectionPreference("latest-tv", "Old TV title", enabled = true),
            HomeSectionPreference("resume", "Old Resume title", enabled = false)
        )
        val entries = HomeLayoutRules.customizationEntries(saved, actualSections())

        assertEquals(listOf("latest-tv", "resume", "nextup", "latest-movies"), entries.map { it.id })
        // Server titles win over stale saved titles.
        assertEquals("Latest TV Shows", entries[0].title)
        assertEquals("Continue Watching", entries[1].title)
        assertTrue(entries[0].enabled)
        assertFalse(entries[1].enabled)
        // New server sections are shown by default.
        assertTrue(entries[2].enabled)
        assertTrue(entries[3].enabled)
    }

    @Test
    fun customizationEntriesAppendNewSectionsAndDropStaleIds() {
        val saved = listOf(
            HomeSectionPreference("latest-movies", "Latest Movies", enabled = false),
            HomeSectionPreference("removed-section", "Removed", enabled = true)
        )
        val entries = HomeLayoutRules.customizationEntries(saved, actualSections())
        assertEquals(
            listOf("latest-movies", "resume", "nextup", "latest-tv"),
            entries.map { it.id }
        )
        assertFalse(entries.first { it.id == "latest-movies" }.enabled)
        assertFalse(entries.any { it.id == "removed-section" })
    }

    @Test
    fun applyLayoutOrdersVisibleSectionsAndHidesDisabled() {
        val saved = listOf(
            HomeSectionPreference("latest-tv", "Latest TV Shows", enabled = true),
            HomeSectionPreference("resume", "Continue Watching", enabled = false),
            HomeSectionPreference("latest-movies", "Latest Movies", enabled = true)
        )
        val visible = HomeLayoutRules.applyLayout(saved, actualSections())
        assertEquals(listOf("latest-tv", "latest-movies", "nextup"), visible.map { it.id })
    }

    @Test
    fun applyLayoutUsesServerOrderForUncustomizedAndNewSections() {
        assertEquals(
            listOf("resume", "nextup", "latest-movies", "latest-tv"),
            HomeLayoutRules.applyLayout(emptyList(), actualSections()).map { it.id }
        )
        val onlyLast = listOf(HomeSectionPreference("latest-tv", "Latest TV Shows", enabled = true))
        assertEquals(
            listOf("latest-tv", "resume", "nextup", "latest-movies"),
            HomeLayoutRules.applyLayout(onlyLast, actualSections()).map { it.id }
        )
    }

    @Test
    fun applyLayoutIgnoresUnknownSavedIdsAndEmptySections() {
        val saved = listOf(
            HomeSectionPreference("does-not-exist", "Ghost", enabled = true),
            HomeSectionPreference("resume", "Continue Watching", enabled = false)
        )
        val visible = HomeLayoutRules.applyLayout(saved, actualSections())
        assertEquals(listOf("nextup", "latest-movies", "latest-tv"), visible.map { it.id })
        assertTrue(HomeLayoutRules.applyLayout(saved, emptyList()).isEmpty())
        val emptyItems = EmbyHomeSection(
            id = "empty",
            title = "Empty",
            type = "latest",
            viewType = "horizontal",
            items = emptyList(),
            fromServer = true
        )
        assertTrue(HomeLayoutRules.applyLayout(emptyList(), listOf(emptyItems)).isEmpty())
    }

    @Test
    fun moveReordersClampsAndIgnoresInvalidIndices() {
        val entries = HomeLayoutRules.customizationEntries(emptyList(), actualSections())
        val movedDown = HomeLayoutRules.move(entries, 0, 2)
        assertEquals(
            listOf("nextup", "latest-movies", "resume", "latest-tv"),
            movedDown.map { it.id }
        )
        val movedUp = HomeLayoutRules.move(entries, 3, 1)
        assertEquals(
            listOf("resume", "latest-tv", "nextup", "latest-movies"),
            movedUp.map { it.id }
        )
        // Out-of-range targets clamp to the list ends.
        assertEquals(
            listOf("nextup", "latest-movies", "latest-tv", "resume"),
            HomeLayoutRules.move(entries, 0, 99).map { it.id }
        )
        assertEquals(entries, HomeLayoutRules.move(entries, 1, 1))
        assertEquals(entries, HomeLayoutRules.move(entries, -1, 2))
        assertEquals(entries, HomeLayoutRules.move(entries, 9, 2))
        // Visibility flags survive reordering.
        val withHidden = HomeLayoutRules.setEnabled(entries, "nextup", false)
        val reordered = HomeLayoutRules.move(withHidden, 0, 3)
        assertFalse(reordered.first { it.id == "nextup" }.enabled)
    }

    @Test
    fun setEnabledTogglesOnlyTheTargetSection() {
        val entries = HomeLayoutRules.customizationEntries(emptyList(), actualSections())
        val hidden = HomeLayoutRules.setEnabled(entries, "latest-movies", false)
        assertEquals(3, hidden.count { it.enabled })
        assertFalse(hidden.first { it.id == "latest-movies" }.enabled)
        assertEquals(entries, HomeLayoutRules.setEnabled(hidden, "latest-movies", true))
        assertEquals(hidden, HomeLayoutRules.setEnabled(hidden, "unknown", true))
    }

    @Test
    fun restoreDefaultLayoutReturnsServerOrderWithAllSectionsVisible() {
        val store = FakePreferenceStore()
        val preferences = AppPreferences(store)
        val customized = listOf(
            HomeSectionPreference("latest-tv", "Latest TV Shows", enabled = true),
            HomeSectionPreference("resume", "Continue Watching", enabled = false),
            HomeSectionPreference("nextup", "Next Up", enabled = false),
            HomeSectionPreference("latest-movies", "Latest Movies", enabled = true)
        )
        preferences.setHomeLayout(customized)
        assertEquals(customized, preferences.homeLayout.value)

        preferences.resetHomeLayout()
        assertTrue(preferences.homeLayout.value.isEmpty())
        val entries = HomeLayoutRules.customizationEntries(preferences.homeLayout.value, actualSections())
        assertEquals(
            listOf("resume", "nextup", "latest-movies", "latest-tv"),
            entries.map { it.id }
        )
        assertTrue(entries.all { it.enabled })
        assertEquals(
            listOf("resume", "nextup", "latest-movies", "latest-tv"),
            HomeLayoutRules.applyLayout(preferences.homeLayout.value, actualSections()).map { it.id }
        )
    }

    // ------------------------------------------------------------------ persistence

    @Test
    fun layoutCodecRoundTripsOrderVisibilityAndSpecialCharacters() {
        val entries = listOf(
            HomeSectionPreference("a\"b", "Title with \"quotes\" & <tags>", enabled = false),
            HomeSectionPreference("section/2", "Ünïcode 日本語", enabled = true)
        )
        val raw = HomeLayoutCodec.encode(entries)
        assertEquals(entries, HomeLayoutCodec.decode(raw))
        assertEquals(emptyList<HomeSectionPreference>(), HomeLayoutCodec.decode(null))
        assertEquals(emptyList<HomeSectionPreference>(), HomeLayoutCodec.decode(""))
        assertEquals(emptyList<HomeSectionPreference>(), HomeLayoutCodec.decode("not json"))
    }

    @Test
    fun sanitizeDropsBlankAndDuplicateIds() {
        val entries = listOf(
            HomeSectionPreference(" ", "Blank id", enabled = true),
            HomeSectionPreference("resume", " Continue Watching ", enabled = false),
            HomeSectionPreference("resume", "Duplicate", enabled = true),
            HomeSectionPreference("nextup", "Next Up", enabled = true)
        )
        assertEquals(
            listOf(
                HomeSectionPreference("resume", "Continue Watching", enabled = false),
                HomeSectionPreference("nextup", "Next Up", enabled = true)
            ),
            HomeLayoutRules.sanitize(entries)
        )
    }

    @Test
    fun preferencesPersistLayoutAcrossInstancesReconnectionsAndOtherChanges() {
        val store = FakePreferenceStore()
        val first = AppPreferences(store)
        assertTrue(first.homeLayout.value.isEmpty())

        val custom = listOf(
            HomeSectionPreference("latest-movies", "Latest Movies", enabled = true),
            HomeSectionPreference("resume", "Continue Watching", enabled = false),
            HomeSectionPreference("nextup", "Next Up", enabled = true)
        )
        first.setHomeLayout(custom)
        assertEquals(custom, first.homeLayout.value)

        // Simulate app restart / server reconnection: a new AppPreferences instance over the same store.
        val restored = AppPreferences(store)
        assertEquals(custom, restored.homeLayout.value)

        // Unrelated preferences (playback, library layout, artwork) do not reset the custom layout.
        restored.preferTranscode = true
        restored.autoPlayNext = false
        restored.gridView = false
        restored.setShowArtwork(false)
        restored.setArtworkSize(ArtworkSize.LARGE)
        restored.setLastSort("movies", "rating")
        assertEquals(custom, restored.homeLayout.value)

        val afterOtherSettings = AppPreferences(store)
        assertEquals(custom, afterOtherSettings.homeLayout.value)

        afterOtherSettings.resetHomeLayout()
        assertTrue(AppPreferences(store).homeLayout.value.isEmpty())
    }

    @Test
    fun preferencesPersistArtworkSettingsAndApplyImmediately() {
        val store = FakePreferenceStore()
        val defaults = AppPreferences(store)
        assertTrue(defaults.artwork.value.showArtwork)
        assertEquals(ArtworkSize.MEDIUM, defaults.artwork.value.size)

        defaults.setShowArtwork(false)
        assertEquals(ArtworkSettings(showArtwork = false, size = ArtworkSize.MEDIUM), defaults.artwork.value)

        defaults.setArtworkSize(ArtworkSize.EXTRA_LARGE)
        assertEquals(
            ArtworkSettings(showArtwork = false, size = ArtworkSize.EXTRA_LARGE),
            defaults.artwork.value
        )

        val restored = AppPreferences(store)
        assertEquals(ArtworkSettings(showArtwork = false, size = ArtworkSize.EXTRA_LARGE), restored.artwork.value)

        // Layout and artwork preferences are independent.
        restored.setHomeLayout(listOf(HomeSectionPreference("resume", "Continue Watching", enabled = false)))
        assertEquals(ArtworkSettings(showArtwork = false, size = ArtworkSize.EXTRA_LARGE), restored.artwork.value)
        assertFalse(AppPreferences(store).artwork.value.showArtwork)
        assertFalse(AppPreferences(store).homeLayout.value.first().enabled)
    }

    @Test
    fun invalidStoredArtworkSizeFallsBackToMedium() {
        val store = FakePreferenceStore()
        store.putString("home_artwork_size", "GIGANTIC")
        assertEquals(ArtworkSize.MEDIUM, AppPreferences(store).artwork.value.size)
        assertEquals(ArtworkSize.SMALL, ArtworkSize.fromKey("small"))
        assertEquals(ArtworkSize.EXTRA_LARGE, ArtworkSize.fromKey("EXTRA_LARGE"))
        assertEquals(ArtworkSize.MEDIUM, ArtworkSize.fromKey(null))
    }

    // ------------------------------------------------------------------ artwork sizing

    @Test
    fun artworkSizesAreDistinctOrderedAndScaleEveryCardShape() {
        val sizes = ArtworkSize.values().toList()
        assertEquals(
            listOf("Small", "Medium", "Large", "Extra Large"),
            sizes.map { it.label }
        )
        assertEquals(4, sizes.toSet().size)
        for (metric in listOf<(ArtworkSize) -> Int>(
            { it.posterWidthDp },
            { it.landscapeWidthDp },
            { it.squareWidthDp },
            { it.posterImageMaxWidth },
            { it.landscapeImageMaxWidth }
        )) {
            val values = sizes.map(metric)
            assertEquals(values.sorted(), values)
            assertEquals(values.size, values.toSet().size)
            assertTrue(values.all { it > 0 })
        }
        // Landscape cards stay wider than square cards, which stay wider than posters at every size.
        sizes.forEach { size ->
            assertTrue(size.landscapeWidthDp > size.posterWidthDp)
            assertTrue(size.squareWidthDp > size.posterWidthDp)
            assertTrue(size.landscapeWidthDp > size.squareWidthDp)
            // Image decode width is never smaller than the card's rendered width.
            assertTrue(size.posterImageMaxWidth >= size.posterWidthDp)
            assertTrue(size.landscapeImageMaxWidth >= size.landscapeWidthDp)
            assertTrue(size.squareImageMaxWidth >= size.squareWidthDp)
        }
        assertNotEquals(ArtworkSize.SMALL.posterWidthDp, ArtworkSize.MEDIUM.posterWidthDp)
    }
}
