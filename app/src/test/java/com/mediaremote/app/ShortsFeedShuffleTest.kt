package com.mediaremote.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Tests random Shorts feed ordering for both the vertical Shorts feed and the
 * horizontal landscape feed: full-collection shuffling, per-open non-repeating
 * order, intra-session stability and per-mode isolation.
 */
class ShortsFeedShuffleTest {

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

    /** Deterministic [Random] that always yields the same shuffle. */
    private object ConstantRandom : Random() {
        override fun nextBits(bitCount: Int): Int = 0
    }

    private fun entry(
        id: String,
        portrait: Boolean,
        dateCreated: String = "2026-01-01T00:00:00.0000000Z",
        indexedAt: Long = 1L
    ): ShortsIndexEntry {
        val width = if (portrait) 1080 else 1920
        val height = if (portrait) 1920 else 1080
        val item = EmbyItem.fromJson(
            JSONObject()
                .put("Id", id)
                .put("Name", "Video $id")
                .put("Type", "Movie")
                .put("MediaType", "Video")
                .put("DateCreated", dateCreated)
        )!!
        return ShortsIndexEntry(
            item = item,
            libraryId = "lib",
            libraryName = "Library",
            sourceFingerprint = "fp-$id",
            metadataResolved = true,
            width = width,
            height = height,
            aspectRatio = if (portrait) height.toDouble() / width else width.toDouble() / height,
            durationSeconds = if (portrait) 30.0 else 600.0,
            isShort = portrait,
            reason = if (portrait) ShortsReasons.PORTRAIT_SHORT else ShortsReasons.LANDSCAPE_VIDEO,
            indexedAt = indexedAt
        )
    }

    private fun portraitEntries(vararg ids: String): List<ShortsIndexEntry> =
        ids.mapIndexed { index, id ->
            entry(id, portrait = true, dateCreated = "2026-01-${(index + 1).toString().padStart(2, '0')}T00:00:00.0000000Z", indexedAt = index + 1L)
        }

    private fun landscapeEntries(vararg ids: String): List<ShortsIndexEntry> =
        ids.mapIndexed { index, id ->
            entry(id, portrait = false, dateCreated = "2026-01-${(index + 1).toString().padStart(2, '0')}T00:00:00.0000000Z", indexedAt = index + 1L)
        }

    private fun ids(entries: List<ShortsIndexEntry>): List<String> = entries.map { it.item.id }

    // ------------------------------------------------------------------ pure shuffle

    @Test
    fun shuffleHandlesEmptySingleAndDuplicateCollections() {
        val empty = ShortsFeedShuffler.shuffle(emptyList(), random = Random(1))
        assertTrue(empty.isEmpty())

        val single = portraitEntries("only")
        assertEquals(listOf("only"), ids(ShortsFeedShuffler.shuffle(single, random = Random(1))))
        // Duplicates collapse before shuffling, even for a single unique item.
        val duplicatedSingle = single + single
        assertEquals(
            listOf("only"),
            ids(ShortsFeedShuffler.shuffle(duplicatedSingle, random = Random(1)))
        )

        val many = portraitEntries("a", "b", "c", "d", "e")
        val duplicatedMany = many + many.reversed()
        val shuffled = ShortsFeedShuffler.shuffle(duplicatedMany, random = Random(7))
        assertEquals(many.size, shuffled.size)
        assertEquals(ids(many).toSet(), ids(shuffled).toSet())
    }

    @Test
    fun shuffleNeverRepeatsThePreviousOrderForTwoOrMoreVideos() {
        val entries = portraitEntries("a", "b")
        val previous = listOf("a", "b")
        repeat(20) { seed ->
            val shuffled = ShortsFeedShuffler.shuffle(entries, previous, Random(seed))
            assertEquals(listOf("b", "a"), ids(shuffled))
        }

        // Even when the RNG keeps producing the previous order, a deterministic
        // fallback guarantees a new order.
        val fixed = ids(ShortsFeedShuffler.shuffle(entries, emptyList(), ConstantRandom))
        val changed = ids(ShortsFeedShuffler.shuffle(entries, fixed, ConstantRandom))
        assertNotEquals(fixed, changed)
        assertEquals(fixed.toSet(), changed.toSet())

        val many = portraitEntries("a", "b", "c", "d")
        var prior = ids(ShortsFeedShuffler.shuffle(many, emptyList(), Random(11)))
        repeat(15) { step ->
            val next = ids(ShortsFeedShuffler.shuffle(many, prior, Random(100 + step)))
            assertNotEquals(prior, next)
            assertEquals(prior.toSet(), next.toSet())
            prior = next
        }
    }

    // ------------------------------------------------------------------ session lifecycle

    @Test
    fun sessionShufflesOnBeginAndStaysStableAcrossRepositoryUpdates() {
        val candidates = portraitEntries("s1", "s2", "s3", "s4", "s5")
        val session = ShortsFeedShuffleSession(Random(42))
        val first = session.beginSession(candidates, previousOrderIds = emptyList())
        assertEquals(candidates.size, first.size)
        assertEquals(ids(candidates).toSet(), ids(first).toSet())
        // Any number of repository emissions during the session keeps the order.
        repeat(5) {
            assertEquals(ids(first), ids(session.refresh(candidates)))
        }

        // A temporarily empty snapshot does not destroy the session order.
        assertTrue(session.refresh(emptyList()).isEmpty())
        assertEquals(ids(first), ids(session.refresh(candidates)))

        // Newly indexed videos append without disturbing the established order.
        val added = portraitEntries("s6")
        val withNew = session.refresh(candidates + added)
        assertEquals(ids(first) + "s6", ids(withNew))

        // Removed videos disappear while the remaining relative order is kept.
        val removedId = ids(first).first()
        val withRemoved = session.refresh(candidates + added - candidates.first { it.item.id == removedId })
        assertEquals(ids(first).drop(1) + "s6", ids(withRemoved))
    }

    @Test
    fun reopeningTheSessionProducesANewOrderDifferentFromThePreviousOne() {
        val candidates = landscapeEntries("v1", "v2", "v3", "v4")
        val session = ShortsFeedShuffleSession(Random(5))
        var order = ids(session.beginSession(candidates, previousOrderIds = emptyList()))
        repeat(8) { round ->
            val reopened = ids(session.beginSession(candidates, previousOrderIds = order))
            assertNotEquals("Reopen #$round repeated the previous order", order, reopened)
            assertEquals(order.toSet(), reopened.toSet())
            order = reopened
        }
    }

    @Test
    fun cancelingPendingShuffleOnEmptyFeedDoesNotActivateOrClearOrder() {
        val pendingOnly = ShortsFeedShuffleSession(Random(1))
        assertTrue(pendingOnly.beginSession(emptyList(), previousOrderIds = listOf("old")).isEmpty())
        assertTrue(pendingOnly.pendingFreshShuffle)
        pendingOnly.cancelPendingShuffle()
        assertFalse(pendingOnly.pendingFreshShuffle)
        assertFalse(pendingOnly.active)
        assertTrue(pendingOnly.orderIds.isEmpty())

        val candidates = portraitEntries("a", "b", "c")
        val established = ShortsFeedShuffleSession(Random(2))
        val original = ids(established.beginSession(candidates, emptyList()))
        // Entering with an empty snapshot must not erase the prior order.
        assertTrue(established.beginSession(emptyList(), original).isEmpty())
        assertEquals(original, established.orderIds)
        established.cancelPendingShuffle()
        assertTrue(established.active)
        assertEquals(original, ids(established.refresh(candidates)))
    }

    @Test
    fun manualReshuffleChangesTheOrderAndIgnoresEmptyFeeds() {
        val candidates = landscapeEntries("v1", "v2", "v3", "v4", "v5")
        val session = ShortsFeedShuffleSession(Random(9))
        val first = ids(session.beginSession(candidates, emptyList()))
        val second = ids(session.reshuffle(candidates))
        assertNotEquals(first, second)
        assertEquals(first.toSet(), second.toSet())
        assertTrue(session.reshuffle(emptyList()).isEmpty())
        assertEquals(second, session.orderIds)
    }

    // ------------------------------------------------------------------ feed isolation

    @Test
    fun portraitAndLandscapeShuffleIndependentlyWithoutSharingState() {
        val mixed = portraitEntries("p1", "p2", "p3", "p4") + landscapeEntries("l1", "l2", "l3", "l4")
        val portraitCandidates = ShortsFeedSorter.sort(mixed)
        val landscapeCandidates = ShortsFeedSorter.sortLandscape(mixed)
        assertEquals(setOf("p1", "p2", "p3", "p4"), ids(portraitCandidates).toSet())
        assertEquals(setOf("l1", "l2", "l3", "l4"), ids(landscapeCandidates).toSet())

        val portraitSession = ShortsFeedShuffleSession(Random(21))
        val landscapeSession = ShortsFeedShuffleSession(Random(22))
        val portraitOrder = ids(portraitSession.beginSession(portraitCandidates, emptyList()))
        val landscapeOrder = ids(landscapeSession.beginSession(landscapeCandidates, emptyList()))
        assertEquals(setOf("p1", "p2", "p3", "p4"), portraitOrder.toSet())
        assertEquals(setOf("l1", "l2", "l3", "l4"), landscapeOrder.toSet())

        // Reopening portrait never touches the active landscape session.
        val portraitAgain = ids(portraitSession.beginSession(portraitCandidates, portraitOrder))
        assertNotEquals(portraitOrder, portraitAgain)
        assertEquals(landscapeOrder, ids(landscapeSession.refresh(landscapeCandidates)))
        assertTrue(portraitAgain.none { it.startsWith("l") })
        assertTrue(landscapeOrder.none { it.startsWith("p") })

        // Reopening landscape never touches the active portrait session.
        val landscapeAgain = ids(landscapeSession.beginSession(landscapeCandidates, landscapeOrder))
        assertNotEquals(landscapeOrder, landscapeAgain)
        assertEquals(portraitAgain, ids(portraitSession.refresh(portraitCandidates)))
        assertEquals(landscapeOrder.toSet(), landscapeAgain.toSet())
    }

    @Test
    fun portraitAndLandscapeOpensTrackPreviousOrderIndependently() {
        val portraitCandidates = ShortsFeedSorter.sort(
            portraitEntries("p1", "p2", "p3", "p4", "p5")
        )
        val landscapeCandidates = ShortsFeedSorter.sortLandscape(
            landscapeEntries("l1", "l2", "l3", "l4", "l5")
        )
        val store = FakePreferenceStore()
        var preferences = AppPreferences(store)
        assertTrue(preferences.shortsLastVerticalShuffleOrder.isEmpty())
        assertTrue(preferences.shortsLastLandscapeShuffleOrder.isEmpty())

        // Simulate vertical opens.
        val portraitSession = ShortsFeedShuffleSession(Random(31))
        var portraitOrder = emptyList<String>()
        repeat(4) { open ->
            val next = ids(
                portraitSession.beginSession(
                    portraitCandidates,
                    preferences.shortsLastVerticalShuffleOrder
                )
            )
            if (open > 0) assertNotEquals(portraitOrder, next)
            portraitOrder = next
            preferences.shortsLastVerticalShuffleOrder = next
        }
        assertTrue(preferences.shortsLastLandscapeShuffleOrder.isEmpty())

        // Simulate horizontal opens after a fresh process (restored preferences).
        val landscapeSession = ShortsFeedShuffleSession(Random(32))
        var landscapeOrder = emptyList<String>()
        repeat(4) { open ->
            preferences = AppPreferences(store)
            val next = ids(
                landscapeSession.beginSession(
                    landscapeCandidates,
                    preferences.shortsLastLandscapeShuffleOrder
                )
            )
            if (open > 0) assertNotEquals(landscapeOrder, next)
            landscapeOrder = next
            preferences.shortsLastLandscapeShuffleOrder = next
        }
        assertEquals(portraitOrder, AppPreferences(store).shortsLastVerticalShuffleOrder)
        assertEquals(landscapeOrder, AppPreferences(store).shortsLastLandscapeShuffleOrder)
        assertNotEquals(
            AppPreferences(store).shortsLastVerticalShuffleOrder,
            AppPreferences(store).shortsLastLandscapeShuffleOrder
        )
    }

    @Test
    fun landscapeDateOrderTabsRemainAvailableAlongsideShuffleCandidates() {
        val entries = landscapeEntries("a", "b", "c")
        val newest = ShortsFeedSorter.sortLandscape(
            entries,
            order = ShortsLandscapeFeedOrder.DATE_ADDED_NEWEST
        )
        val oldest = ShortsFeedSorter.sortLandscape(
            entries,
            order = ShortsLandscapeFeedOrder.DATE_ADDED_OLDEST
        )
        assertEquals(listOf("c", "b", "a"), ids(newest))
        assertEquals(listOf("a", "b", "c"), ids(oldest))
        // Random still returns the complete landscape collection exactly once.
        val random = ShortsFeedShuffler.shuffle(entries, newest.map { it.item.id }, Random(3))
        assertEquals(entries.map { it.item.id }.toSet(), ids(random).toSet())
        assertNotEquals(ids(newest), ids(random))
    }
}
