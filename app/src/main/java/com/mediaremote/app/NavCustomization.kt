package com.mediaremote.app

import org.json.JSONArray
import org.json.JSONObject

/** Destination kinds supported by the data-driven main navigation. */
enum class NavDestinationKind(val key: String) {
    HOME("home"),
    LIBRARIES("libraries"),
    SETTINGS("settings"),
    LIBRARY("library");

    companion object {
        fun fromKey(value: String?): NavDestinationKind? =
            values().firstOrNull { it.key.equals(value.orEmpty(), ignoreCase = true) }
                ?: values().firstOrNull { it.name.equals(value.orEmpty(), ignoreCase = true) }
    }
}

/**
 * One customizable main-navigation entry. Core destinations (Home, Libraries,
 * Settings) use stable ids; library shortcuts use `library:<Emby view id>`.
 */
data class NavDestinationPreference(
    val id: String,
    val label: String,
    val kind: NavDestinationKind,
    val route: String,
    val enabled: Boolean = true,
    val libraryViewId: String = "",
    val collectionType: String = ""
)

/**
 * Pure navigation customization rules shared by the bottom navigation bar,
 * Settings → Navigation, and the unit tests.
 *
 * The bottom bar stays compact: Home is always available, and at most
 * [MAX_ENABLED] destinations can be shown at once. All ordering/visibility
 * choices persist locally and never depend on Emby authentication state.
 */
object NavCustomizationRules {
    const val HOME_ID = "home"
    const val LIBRARIES_ID = "libraries"
    const val SETTINGS_ID = "settings"
    const val MAX_ENABLED = 5
    const val MAX_ENTRIES = 8

    fun defaultEntries(): List<NavDestinationPreference> = listOf(
        NavDestinationPreference(HOME_ID, "Home", NavDestinationKind.HOME, "home", enabled = true),
        NavDestinationPreference(LIBRARIES_ID, "Libraries", NavDestinationKind.LIBRARIES, "libraries", enabled = true),
        NavDestinationPreference(SETTINGS_ID, "Settings", NavDestinationKind.SETTINGS, "settings", enabled = true)
    )

    fun libraryId(viewId: String): String = "library:${viewId.trim()}"

    fun libraryRoute(viewId: String, title: String, collectionType: String): String {
        val id = EmbyFormat.encode(viewId)
        val encodedTitle = EmbyFormat.encode(title)
        val encodedType = EmbyFormat.encode(collectionType)
        return "library/$id?title=$encodedTitle&collectionType=$encodedType"
    }

    fun libraryEntry(view: EmbyItem, enabled: Boolean = true): NavDestinationPreference? {
        if (view.id.isBlank()) return null
        val label = view.name.ifBlank { "Library" }
        return NavDestinationPreference(
            id = libraryId(view.id),
            label = label,
            kind = NavDestinationKind.LIBRARY,
            route = libraryRoute(view.id, label, view.collectionType),
            enabled = enabled,
            libraryViewId = view.id,
            collectionType = view.collectionType
        )
    }

    /**
     * Normalize a saved list: drop malformed/duplicate entries, keep Home
     * present and enabled, clamp visibility to [MAX_ENABLED], and cap total size.
     */
    fun sanitize(entries: List<NavDestinationPreference>): List<NavDestinationPreference> {
        val cleaned = mutableListOf<NavDestinationPreference>()
        val seen = mutableSetOf<String>()
        for (raw in entries) {
            val id = raw.id.trim()
            if (id.isEmpty() || !seen.add(id)) continue
            val kind = raw.kind
            if (kind == NavDestinationKind.LIBRARY && raw.libraryViewId.isBlank()) continue
            val label = raw.label.trim().ifBlank {
                when (kind) {
                    NavDestinationKind.HOME -> "Home"
                    NavDestinationKind.LIBRARIES -> "Libraries"
                    NavDestinationKind.SETTINGS -> "Settings"
                    NavDestinationKind.LIBRARY -> "Library"
                }
            }
            val route = raw.route.trim().ifBlank {
                when (kind) {
                    NavDestinationKind.HOME -> "home"
                    NavDestinationKind.LIBRARIES -> "libraries"
                    NavDestinationKind.SETTINGS -> "settings"
                    NavDestinationKind.LIBRARY ->
                        libraryRoute(raw.libraryViewId, label, raw.collectionType)
                }
            }
            cleaned.add(
                raw.copy(
                    id = id,
                    label = label,
                    route = route,
                    enabled = if (kind == NavDestinationKind.HOME) true else raw.enabled
                )
            )
            if (cleaned.size >= MAX_ENTRIES) break
        }
        if (cleaned.none { it.kind == NavDestinationKind.HOME }) {
            cleaned.add(0, defaultEntries().first())
        }
        // Keep only the first MAX_ENABLED enabled entries; others become hidden
        // (still editable in Customize Navigation) rather than silently dropped.
        var enabledCount = 0
        return cleaned.map { entry ->
            if (!entry.enabled) entry
            else if (enabledCount < MAX_ENABLED) {
                enabledCount++
                entry
            } else {
                entry.copy(enabled = false)
            }
        }
    }

    fun visible(entries: List<NavDestinationPreference>): List<NavDestinationPreference> =
        sanitize(entries).filter { it.enabled }

    fun enabledCount(entries: List<NavDestinationPreference>): Int =
        entries.count { it.enabled }

    fun canEnable(entries: List<NavDestinationPreference>, id: String): Boolean {
        val target = entries.firstOrNull { it.id == id } ?: return false
        if (target.enabled) return true
        return enabledCount(entries) < MAX_ENABLED
    }

    fun isLocked(entries: List<NavDestinationPreference>, id: String): Boolean =
        entries.firstOrNull { it.id == id }?.kind == NavDestinationKind.HOME

    fun move(
        entries: List<NavDestinationPreference>,
        fromIndex: Int,
        toIndex: Int
    ): List<NavDestinationPreference> {
        val clean = sanitize(entries)
        if (fromIndex !in clean.indices) return clean
        val target = toIndex.coerceIn(0, clean.lastIndex)
        if (target == fromIndex) return clean
        val mutable = clean.toMutableList()
        val item = mutable.removeAt(fromIndex)
        mutable.add(target, item)
        return sanitize(mutable)
    }

    fun setEnabled(
        entries: List<NavDestinationPreference>,
        id: String,
        enabled: Boolean
    ): List<NavDestinationPreference> {
        val clean = sanitize(entries)
        val target = clean.firstOrNull { it.id == id } ?: return clean
        if (target.kind == NavDestinationKind.HOME) return clean
        if (enabled && !target.enabled && enabledCount(clean) >= MAX_ENABLED) return clean
        return clean.map { if (it.id == id) it.copy(enabled = enabled) else it }
    }

    /** Add (or re-enable) a shortcut to an actual Emby library. */
    fun addLibraryShortcut(
        entries: List<NavDestinationPreference>,
        view: EmbyItem
    ): List<NavDestinationPreference> {
        val entry = libraryEntry(view) ?: return sanitize(entries)
        val clean = sanitize(entries)
        val existing = clean.firstOrNull { it.id == entry.id }
        if (existing != null) {
            if (existing.enabled) return clean
            return setEnabled(clean, existing.id, true)
        }
        if (clean.size >= MAX_ENTRIES) return clean
        if (enabledCount(clean) >= MAX_ENABLED) {
            // Store it hidden so the user can reorder/free a slot manually.
            return sanitize(clean + entry.copy(enabled = false))
        }
        return sanitize(clean + entry)
    }

    /** Remove a user-added library shortcut. Core destinations cannot be removed. */
    fun removeShortcut(
        entries: List<NavDestinationPreference>,
        id: String
    ): List<NavDestinationPreference> =
        sanitize(entries.filterNot { it.id == id && it.kind == NavDestinationKind.LIBRARY })

    /** Update saved library shortcut labels from the current server views. */
    fun mergeLibraryShortcuts(
        entries: List<NavDestinationPreference>,
        views: List<EmbyItem>
    ): List<NavDestinationPreference> {
        val clean = sanitize(entries)
        if (views.isEmpty()) return clean
        val byId = views.associateBy { it.id }
        return sanitize(clean.map { entry ->
            if (entry.kind != NavDestinationKind.LIBRARY) return@map entry
            val view = byId[entry.libraryViewId] ?: return@map entry
            val label = view.name.ifBlank { entry.label }
            entry.copy(
                label = label,
                collectionType = view.collectionType.ifBlank { entry.collectionType },
                route = libraryRoute(entry.libraryViewId, label, view.collectionType.ifBlank { entry.collectionType })
            )
        })
    }

    /** Server libraries that do not yet have a shortcut. */
    fun availableLibraries(
        entries: List<NavDestinationPreference>,
        views: List<EmbyItem>
    ): List<EmbyItem> {
        val existing = sanitize(entries)
            .filter { it.kind == NavDestinationKind.LIBRARY }
            .map { it.libraryViewId }
            .toSet()
        return views.filter { it.id.isNotBlank() && it.id !in existing }
    }

    fun restoreDefaults(): List<NavDestinationPreference> = defaultEntries()
}

/** JSON persistence for navigation customization. */
object NavLayoutCodec {
    fun encode(entries: List<NavDestinationPreference>): String {
        val array = JSONArray()
        for (entry in NavCustomizationRules.sanitize(entries)) {
            array.put(
                JSONObject()
                    .put("id", entry.id)
                    .put("label", entry.label)
                    .put("kind", entry.kind.key)
                    .put("route", entry.route)
                    .put("enabled", entry.enabled)
                    .put("libraryViewId", entry.libraryViewId)
                    .put("collectionType", entry.collectionType)
            )
        }
        return array.toString()
    }

    /** Decode a saved layout. Returns null when nothing valid was stored. */
    fun decode(raw: String?): List<NavDestinationPreference>? {
        if (raw.isNullOrBlank()) return null
        return try {
            val array = JSONArray(raw)
            val entries = mutableListOf<NavDestinationPreference>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").trim()
                if (id.isEmpty()) continue
                val kind = NavDestinationKind.fromKey(obj.optString("kind", "")) ?: continue
                entries.add(
                    NavDestinationPreference(
                        id = id,
                        label = obj.optString("label", ""),
                        kind = kind,
                        route = obj.optString("route", ""),
                        enabled = if (obj.has("enabled")) obj.optBoolean("enabled", true) else true,
                        libraryViewId = obj.optString("libraryViewId", ""),
                        collectionType = obj.optString("collectionType", "")
                    )
                )
            }
            if (entries.isEmpty()) null else NavCustomizationRules.sanitize(entries)
        } catch (_: Exception) {
            null
        }
    }
}
