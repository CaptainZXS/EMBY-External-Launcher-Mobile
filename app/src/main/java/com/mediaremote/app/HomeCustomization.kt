package com.mediaremote.app

import org.json.JSONArray
import org.json.JSONObject

/**
 * Home artwork size options. Widths are scaled together so posters, landscape
 * thumbnails and square cards keep their native aspect ratios at every size.
 */
enum class ArtworkSize(
    val label: String,
    val posterWidthDp: Int,
    val landscapeWidthDp: Int,
    val squareWidthDp: Int,
    val posterImageMaxWidth: Int,
    val landscapeImageMaxWidth: Int
) {
    SMALL("Small", posterWidthDp = 96, landscapeWidthDp = 176, squareWidthDp = 104, posterImageMaxWidth = 320, landscapeImageMaxWidth = 480),
    MEDIUM("Medium", posterWidthDp = 128, landscapeWidthDp = 232, squareWidthDp = 136, posterImageMaxWidth = 420, landscapeImageMaxWidth = 640),
    LARGE("Large", posterWidthDp = 160, landscapeWidthDp = 288, squareWidthDp = 168, posterImageMaxWidth = 560, landscapeImageMaxWidth = 840),
    EXTRA_LARGE("Extra Large", posterWidthDp = 196, landscapeWidthDp = 348, squareWidthDp = 204, posterImageMaxWidth = 720, landscapeImageMaxWidth = 1080);

    val squareImageMaxWidth: Int get() = posterImageMaxWidth

    companion object {
        fun fromKey(value: String?): ArtworkSize =
            values().firstOrNull { it.name.equals(value.orEmpty(), ignoreCase = true) } ?: MEDIUM
    }
}

/** Home dashboard artwork presentation preferences. */
data class ArtworkSettings(
    val showArtwork: Boolean = true,
    val size: ArtworkSize = ArtworkSize.MEDIUM
)

/**
 * User preference for a single home section. [id] is the stable section id from
 * the Emby server (or the fallback section id) and [enabled] controls whether
 * the section is shown on Home.
 */
data class HomeSectionPreference(
    val id: String,
    val title: String,
    val enabled: Boolean = true
)

/**
 * Pure home layout rules (ordering, visibility and default restoration) shared
 * by the Home dashboard, Customize Home screen and unit tests.
 */
object HomeLayoutRules {
    private const val MAX_SECTIONS = 100

    fun sanitize(entries: List<HomeSectionPreference>): List<HomeSectionPreference> =
        entries.asSequence()
            .map { it.copy(id = it.id.trim(), title = it.title.trim()) }
            .filter { it.id.isNotEmpty() }
            .distinctBy { it.id }
            .take(MAX_SECTIONS)
            .toList()

    /**
     * Build the list shown in Customize Home from the actual loaded server
     * sections. Saved order and visibility are applied; newly returned server
     * sections are appended enabled; stale saved ids that the server no longer
     * returns are dropped.
     */
    fun customizationEntries(
        saved: List<HomeSectionPreference>,
        actual: List<EmbyHomeSection>
    ): List<HomeSectionPreference> {
        val sections = actual.filter { it.id.isNotBlank() }.distinctBy { it.id }
        if (sections.isEmpty()) return emptyList()
        val actualById = sections.associateBy { it.id }
        val savedById = saved.associateBy { it.id }
        val ordered = mutableListOf<HomeSectionPreference>()
        val placed = mutableSetOf<String>()

        for (pref in saved) {
            val section = actualById[pref.id] ?: continue
            if (!placed.add(section.id)) continue
            ordered.add(
                HomeSectionPreference(
                    id = section.id,
                    title = section.title.ifBlank { pref.title }.ifBlank { "Recommended" },
                    enabled = pref.enabled
                )
            )
        }
        for (section in sections) {
            if (!placed.add(section.id)) continue
            ordered.add(
                HomeSectionPreference(
                    id = section.id,
                    title = section.title.ifBlank { "Recommended" },
                    enabled = savedById[section.id]?.enabled ?: true
                )
            )
        }
        return ordered
    }

    /**
     * Apply saved ordering/visibility to the actual home sections. Hidden
     * sections are removed, saved order wins, and sections that are new or were
     * never customized appear at the end in server order.
     */
    fun applyLayout(
        saved: List<HomeSectionPreference>,
        actual: List<EmbyHomeSection>
    ): List<EmbyHomeSection> {
        val sections = actual
            .filter { it.id.isNotBlank() && it.items.isNotEmpty() }
            .distinctBy { it.id }
        if (sections.isEmpty()) return emptyList()
        val actualById = sections.associateBy { it.id }
        val savedById = saved.associateBy { it.id }
        val ordered = mutableListOf<EmbyHomeSection>()
        val placed = mutableSetOf<String>()

        for (pref in saved) {
            if (!pref.enabled) continue
            val section = actualById[pref.id] ?: continue
            if (placed.add(section.id)) ordered.add(section)
        }
        for (section in sections) {
            if (section.id in placed) continue
            val pref = savedById[section.id]
            if (pref != null && !pref.enabled) continue
            placed.add(section.id)
            ordered.add(section)
        }
        return ordered
    }

    fun move(
        entries: List<HomeSectionPreference>,
        fromIndex: Int,
        toIndex: Int
    ): List<HomeSectionPreference> {
        if (fromIndex !in entries.indices) return entries
        val target = toIndex.coerceIn(0, entries.lastIndex)
        if (target == fromIndex) return entries
        val mutable = entries.toMutableList()
        val item = mutable.removeAt(fromIndex)
        mutable.add(target, item)
        return mutable
    }

    fun setEnabled(
        entries: List<HomeSectionPreference>,
        id: String,
        enabled: Boolean
    ): List<HomeSectionPreference> = entries.map {
        if (it.id == id) it.copy(enabled = enabled) else it
    }
}

/** JSON serialization for persisted home section layout preferences. */
object HomeLayoutCodec {
    fun encode(entries: List<HomeSectionPreference>): String {
        val clean = HomeLayoutRules.sanitize(entries)
        val array = JSONArray()
        for (entry in clean) {
            array.put(
                JSONObject()
                    .put("id", entry.id)
                    .put("title", entry.title)
                    .put("enabled", entry.enabled)
            )
        }
        return array.toString()
    }

    fun decode(raw: String?): List<HomeSectionPreference> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            val entries = mutableListOf<HomeSectionPreference>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.str("id").ifBlank { obj.str("Id") }
                if (id.isBlank()) continue
                entries.add(
                    HomeSectionPreference(
                        id = id,
                        title = obj.str("title").ifBlank { obj.str("Title") },
                        enabled = if (obj.has("enabled")) obj.optBoolean("enabled", true) else true
                    )
                )
            }
            HomeLayoutRules.sanitize(entries)
        } catch (_: Exception) {
            emptyList()
        }
    }
}
