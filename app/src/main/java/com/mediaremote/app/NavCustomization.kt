package com.mediaremote.app

import org.json.JSONArray
import org.json.JSONObject

/** Destination kinds supported by the data-driven bottom navigation bar. */
enum class NavDestinationKind(val key: String) {
    HOME("home"),
    LIBRARIES("libraries"),
    SHORTS("shorts"),
    HORIZONTAL("horizontal"),
    SETTINGS("settings"),
    LIBRARY("library");

    companion object {
        fun fromKey(value: String?): NavDestinationKind? =
            values().firstOrNull { it.key.equals(value.orEmpty(), ignoreCase = true) }
                ?: values().firstOrNull { it.name.equals(value.orEmpty(), ignoreCase = true) }
    }
}

/**
 * One customizable bottom-navigation entry. Core destinations (Home, Libraries,
 * Shorts, Horizontal, Settings) use stable ids; library shortcuts use
 * `library:<Emby view id>`.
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
 * One rendered slot in the bottom navigation bar. When the host reports that
 * the user can navigate back, the currently active destination (or, on a
 * nested page, the originating destination) is replaced by a [isBack] slot.
 */
data class NavBarSlot(
    val id: String,
    val label: String,
    val kind: NavDestinationKind?,
    val route: String,
    val isBack: Boolean = false,
    val selected: Boolean = false,
    val libraryViewId: String = "",
    val collectionType: String = ""
)

/**
 * Pure navigation customization rules shared by the bottom navigation bar,
 * Settings → Navigation Bar, and the unit tests.
 *
 * The bottom bar stays compact: Home is always present and enabled, at most
 * [MAX_ENABLED] destinations can be shown at once, and all ordering/visibility
 * choices persist locally and never depend on Emby authentication state.
 */
object NavCustomizationRules {
    const val HOME_ID = "home"
    const val LIBRARIES_ID = "libraries"
    const val SHORTS_ID = "shorts"
    const val HORIZONTAL_ID = "horizontal"
    const val SETTINGS_ID = "settings"
    const val BACK_ID = "back"
    const val MAX_ENABLED = 5
    const val MAX_ENTRIES = 12

    const val ROUTE_HOME = "home"
    const val ROUTE_LIBRARIES = "libraries"
    const val ROUTE_SHORTS = "shorts"
    const val ROUTE_HORIZONTAL = "horizontal"
    const val ROUTE_SETTINGS = "settings"
    const val ROUTE_LIBRARY_PATTERN = "library/{viewId}?title={title}&collectionType={collectionType}&parentId={parentId}"

    /**
     * Default bar: Home, Libraries, Shorts (vertical), Horizontal (landscape)
     * and Settings. Both feeds are first-class destinations.
     */
    fun defaultEntries(): List<NavDestinationPreference> = listOf(
        NavDestinationPreference(HOME_ID, "Home", NavDestinationKind.HOME, ROUTE_HOME, enabled = true),
        NavDestinationPreference(LIBRARIES_ID, "Libraries", NavDestinationKind.LIBRARIES, ROUTE_LIBRARIES, enabled = true),
        NavDestinationPreference(SHORTS_ID, "Shorts", NavDestinationKind.SHORTS, ROUTE_SHORTS, enabled = true),
        NavDestinationPreference(HORIZONTAL_ID, "Horizontal", NavDestinationKind.HORIZONTAL, ROUTE_HORIZONTAL, enabled = true),
        NavDestinationPreference(SETTINGS_ID, "Settings", NavDestinationKind.SETTINGS, ROUTE_SETTINGS, enabled = true)
    )

    fun defaultLabel(kind: NavDestinationKind): String = when (kind) {
        NavDestinationKind.HOME -> "Home"
        NavDestinationKind.LIBRARIES -> "Libraries"
        NavDestinationKind.SHORTS -> "Shorts"
        NavDestinationKind.HORIZONTAL -> "Horizontal"
        NavDestinationKind.SETTINGS -> "Settings"
        NavDestinationKind.LIBRARY -> "Library"
    }

    fun libraryId(viewId: String): String = "library:${viewId.trim()}"

    fun libraryRoute(
        viewId: String,
        title: String,
        collectionType: String,
        parentId: String = ""
    ): String {
        val id = EmbyFormat.encode(viewId)
        val encodedTitle = EmbyFormat.encode(title)
        val encodedType = EmbyFormat.encode(collectionType)
        val base = "library/$id?title=$encodedTitle&collectionType=$encodedType"
        return if (parentId.isBlank()) base else "$base&parentId=${EmbyFormat.encode(parentId)}"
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

    /** Canonical route for a destination; saved routes are always regenerated. */
    private fun canonicalRoute(
        kind: NavDestinationKind,
        libraryViewId: String,
        label: String,
        collectionType: String
    ): String = when (kind) {
        NavDestinationKind.HOME -> ROUTE_HOME
        NavDestinationKind.LIBRARIES -> ROUTE_LIBRARIES
        NavDestinationKind.SHORTS -> ROUTE_SHORTS
        NavDestinationKind.HORIZONTAL -> ROUTE_HORIZONTAL
        NavDestinationKind.SETTINGS -> ROUTE_SETTINGS
        NavDestinationKind.LIBRARY -> libraryRoute(libraryViewId, label, collectionType)
    }

    /**
     * Normalize a saved list: drop malformed/duplicate entries, keep Home
     * present and enabled, migrate layouts saved before Shorts/Horizontal
     * existed by appending any missing core destinations, regenerate canonical
     * routes, clamp visibility to [MAX_ENABLED], and cap total size.
     */
    fun sanitize(entries: List<NavDestinationPreference>): List<NavDestinationPreference> {
        val cleaned = mutableListOf<NavDestinationPreference>()
        val seen = mutableSetOf<String>()
        for (raw in entries) {
            val id = raw.id.trim()
            if (id.isEmpty() || !seen.add(id)) continue
            val kind = raw.kind
            if (kind == NavDestinationKind.LIBRARY && raw.libraryViewId.isBlank()) continue
            val label = raw.label.trim().ifBlank { defaultLabel(kind) }
            cleaned.add(
                raw.copy(
                    id = id,
                    label = label,
                    route = canonicalRoute(kind, raw.libraryViewId, label, raw.collectionType),
                    enabled = if (kind == NavDestinationKind.HOME) true else raw.enabled
                )
            )
            if (cleaned.size >= MAX_ENTRIES) break
        }
        if (cleaned.none { it.kind == NavDestinationKind.HOME }) {
            cleaned.add(0, defaultEntries().first())
        }
        // Older saved layouts only contained Home/Libraries/Settings (plus
        // library shortcuts). Append newly introduced core destinations so they
        // are immediately editable in Settings and appear when slots are free.
        for (core in defaultEntries()) {
            if (cleaned.none { it.kind == core.kind }) {
                cleaned.add(core)
            }
        }
        val coreKinds = defaultEntries().map { it.kind }.toSet()
        val bounded = if (cleaned.size <= MAX_ENTRIES) {
            cleaned
        } else {
            // Keep every core destination; trim only surplus library shortcuts.
            val kept = cleaned.filter { it.kind in coreKinds }.toMutableList()
            cleaned.forEach { entry ->
                if (entry.kind !in coreKinds && kept.size < MAX_ENTRIES) kept.add(entry)
            }
            kept
        }
        var enabledCount = 0
        val clamped = bounded.map { entry ->
            if (!entry.enabled) entry
            else if (enabledCount < MAX_ENABLED) {
                enabledCount++
                entry
            } else {
                entry.copy(enabled = false)
            }
        }.toMutableList()
        // Home is locked on even when the user reordered it to the end.
        val homeIndex = clamped.indexOfFirst { it.kind == NavDestinationKind.HOME }
        if (homeIndex >= 0 && !clamped[homeIndex].enabled) {
            val excess = clamped.indexOfLast { it.enabled && it.kind != NavDestinationKind.HOME }
            if (excess >= 0) clamped[excess] = clamped[excess].copy(enabled = false)
            clamped[homeIndex] = clamped[homeIndex].copy(enabled = true)
        }
        return clamped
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

    // ------------------------------------------------------------------ bottom bar state

    /**
     * Resolve which enabled destination best represents [route]. A library
     * route maps to the matching library shortcut when one is shown, otherwise
     * to the Libraries destination. Nested pages (details, search, offline,
     * customize) return null so the caller can fall back to the previous entry.
     */
    fun destinationIdForRoute(
        visible: List<NavDestinationPreference>,
        route: String?,
        libraryViewId: String? = null
    ): String? = when (route) {
        ROUTE_HOME -> HOME_ID
        ROUTE_LIBRARIES -> LIBRARIES_ID
        ROUTE_SHORTS -> SHORTS_ID
        ROUTE_HORIZONTAL -> HORIZONTAL_ID
        ROUTE_SETTINGS -> SETTINGS_ID
        ROUTE_LIBRARY_PATTERN ->
            visible.firstOrNull {
                it.kind == NavDestinationKind.LIBRARY &&
                    !libraryViewId.isNullOrBlank() &&
                    it.libraryViewId == libraryViewId
            }?.id ?: LIBRARIES_ID
        else -> null
    }

    /**
     * The destination slot that currently owns the screen. For a nested page
     * the previous destination on the back stack identifies where the Back
     * button should appear.
     */
    fun activeDestinationId(
        visible: List<NavDestinationPreference>,
        currentRoute: String?,
        currentLibraryViewId: String? = null,
        previousRoute: String? = null,
        previousLibraryViewId: String? = null
    ): String? =
        destinationIdForRoute(visible, currentRoute, currentLibraryViewId)
            ?: destinationIdForRoute(visible, previousRoute, previousLibraryViewId)

    /**
     * Slots to render in the bottom bar. With somewhere to go back to, the
     * active destination slot (or Home for nested pages) becomes a single Back
     * button in the same position; without history the active destination is
     * shown selected.
     */
    fun barSlots(
        entries: List<NavDestinationPreference>,
        activeDestinationId: String?,
        canGoBack: Boolean
    ): List<NavBarSlot> {
        val visible = visible(entries)
        if (visible.isEmpty()) return emptyList()
        val backIndex = if (!canGoBack) {
            -1
        } else {
            val activeIndex = visible.indexOfFirst { it.id == activeDestinationId }
            if (activeIndex >= 0) {
                activeIndex
            } else {
                visible.indexOfFirst { it.id == HOME_ID }.let { if (it >= 0) it else 0 }
            }
        }
        return visible.mapIndexed { index, entry ->
            if (index == backIndex) {
                NavBarSlot(
                    id = BACK_ID,
                    label = "Back",
                    kind = null,
                    route = "",
                    isBack = true,
                    selected = false
                )
            } else {
                NavBarSlot(
                    id = entry.id,
                    label = entry.label,
                    kind = entry.kind,
                    route = entry.route,
                    isBack = false,
                    selected = !canGoBack && entry.id == activeDestinationId,
                    libraryViewId = entry.libraryViewId,
                    collectionType = entry.collectionType
                )
            }
        }
    }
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
