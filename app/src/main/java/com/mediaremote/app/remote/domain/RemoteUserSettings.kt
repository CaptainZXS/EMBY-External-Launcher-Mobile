package com.mediaremote.app.remote.domain

import com.mediaremote.app.remote.domain.RemoteCommandCatalog as Commands

/** Logical Android remote buttons that can be rebound to whitelisted commands. */
enum class RemoteButtonSlot(
    val displayName: String,
    val defaultCommand: String,
    val category: String,
    val supportsRepeat: Boolean = false
) {
    BACK("Back", Commands.NAV_BACK, "Navigation"),
    HOME("Home", Commands.NAV_HOME, "Navigation"),
    FORWARD("Forward", Commands.NAV_FORWARD, "Navigation"),
    SCROLL_UP("Scroll up", Commands.NAV_SCROLL_UP, "Navigation", true),
    SCROLL_DOWN("Scroll down", Commands.NAV_SCROLL_DOWN, "Navigation", true),
    END("End of list", Commands.NAV_END, "Navigation"),

    PLAY_PAUSE("Play / Pause", Commands.PLAY_TOGGLE, "Playback"),
    PREVIOUS("Previous", Commands.PLAY_PREVIOUS, "Playback"),
    NEXT("Next", Commands.PLAY_NEXT, "Playback"),
    STOP("Stop", Commands.PLAY_STOP, "Playback"),
    REWIND("Rewind", Commands.PLAY_REWIND, "Playback", true),
    FAST_FORWARD("Fast forward", Commands.PLAY_FAST_FORWARD, "Playback", true),

    CHAPTER_PREVIOUS("Previous chapter", Commands.CHAPTER_PREVIOUS, "Chapters"),
    CHAPTER_NEXT("Next chapter", Commands.CHAPTER_NEXT, "Chapters"),

    VOLUME_DOWN("Volume down", Commands.VOLUME_DOWN, "Audio", true),
    MUTE("Mute", Commands.VOLUME_MUTE, "Audio"),
    VOLUME_UP("Volume up", Commands.VOLUME_UP, "Audio", true),
    AUDIO("Audio track", Commands.PLAY_AUDIO, "Audio"),
    SUBTITLES("Subtitles", Commands.PLAY_SUBTITLE, "Audio"),

    FULLSCREEN("Fullscreen", Commands.PLAY_FULLSCREEN, "Display"),
    PLAY_SELECTED("Play selected", Commands.PLAY_SELECTED, "Playback");

    companion object {
        fun fromName(name: String?): RemoteButtonSlot? = entries.firstOrNull { it.name == name }
    }
}

/** Android-side assignment of logical commands and optional physical key combos. */
data class RemoteKeyBindingsConfig(
    val commands: Map<RemoteButtonSlot, String> = defaultCommands(),
    val keyCombos: Map<RemoteButtonSlot, String> = emptyMap()
) {
    fun commandFor(slot: RemoteButtonSlot): String = commands[slot] ?: slot.defaultCommand
    fun keyComboFor(slot: RemoteButtonSlot): String = keyCombos[slot].orEmpty()

    fun withCommand(slot: RemoteButtonSlot, command: String?): RemoteKeyBindingsConfig {
        val canonical = Commands.canonical(command)
        return if (canonical == null) this else copy(commands = commands + (slot to canonical))
    }

    fun withKeyCombo(slot: RemoteButtonSlot, combo: String?): RemoteKeyBindingsConfig {
        val cleaned = combo?.trim()?.take(64).orEmpty()
        return if (cleaned.isEmpty()) {
            copy(keyCombos = keyCombos - slot)
        } else {
            copy(keyCombos = keyCombos + (slot to cleaned))
        }
    }

    /** Drops unknown slots and any non-whitelisted command IDs before use. */
    fun normalized(): RemoteKeyBindingsConfig {
        val cleanCommands = commands.mapNotNull { (slot, command) ->
            Commands.canonical(command)?.let { slot to it }
        }.toMap()
        val cleanCombos = keyCombos.filterKeys { it in RemoteButtonSlot.entries }
            .mapValues { (_, value) -> value.trim().take(64) }
            .filterValues { it.isNotEmpty() }
        return RemoteKeyBindingsConfig(cleanCommands, cleanCombos)
    }

    companion object {
        fun defaultCommands(): Map<RemoteButtonSlot, String> =
            RemoteButtonSlot.entries.associateWith { it.defaultCommand }

        fun defaults(): RemoteKeyBindingsConfig =
            RemoteKeyBindingsConfig(defaultCommands(), emptyMap())
    }
}

enum class RemoteButtonLayout(val wire: String, val label: String) {
    COMPACT("compact", "Compact"),
    BALANCED("balanced", "Balanced"),
    SPACIOUS("spacious", "Spacious");

    companion object {
        fun fromWire(value: String?): RemoteButtonLayout = entries.firstOrNull { it.wire == value } ?: BALANCED
    }
}

enum class RemotePreferredLayout(val wire: String, val label: String) {
    GRID("grid", "Grouped grid"),
    COMFORT("comfort", "Comfort list"),
    LIST("list", "Compact list");

    companion object {
        fun fromWire(value: String?): RemotePreferredLayout = entries.firstOrNull { it.wire == value } ?: GRID
    }
}

/** Persisted Android-side preferences; all changes apply immediately. */
data class RemoteUserSettings(
    val mouseSpeed: Float = 1.0f,
    val scrollSensitivity: Float = 1.0f,
    val buttonLayout: RemoteButtonLayout = RemoteButtonLayout.BALANCED,
    val hapticFeedback: Boolean = true,
    val preferredLayout: RemotePreferredLayout = RemotePreferredLayout.GRID,
    val keyBindings: RemoteKeyBindingsConfig = RemoteKeyBindingsConfig.defaults()
) {
    fun normalized(): RemoteUserSettings = copy(
        mouseSpeed = mouseSpeed.coerceIn(MIN_MOUSE_SPEED, MAX_MOUSE_SPEED),
        scrollSensitivity = scrollSensitivity.coerceIn(MIN_SCROLL_SENSITIVITY, MAX_SCROLL_SENSITIVITY),
        keyBindings = keyBindings.normalized()
    )

    companion object {
        const val MIN_MOUSE_SPEED = 0.25f
        const val MAX_MOUSE_SPEED = 3.0f
        const val MIN_SCROLL_SENSITIVITY = 0.25f
        const val MAX_SCROLL_SENSITIVITY = 3.0f
        fun defaults(): RemoteUserSettings = RemoteUserSettings()
    }
}
