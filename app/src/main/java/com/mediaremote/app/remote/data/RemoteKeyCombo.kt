package com.mediaremote.app.remote.data

import android.view.KeyEvent

/** Formats Android hardware key events as human-readable display combinations. */
object RemoteKeyCombo {
    fun format(event: KeyEvent): String {
        if (event.action != KeyEvent.ACTION_DOWN) return ""
        if (event.keyCode in MODIFIER_KEYS) return ""
        val parts = mutableListOf<String>()
        if (event.isCtrlPressed) parts.add("Ctrl")
        if (event.isAltPressed) parts.add("Alt")
        if (event.isShiftPressed) parts.add("Shift")
        if (event.isMetaPressed) parts.add("Meta")
        parts.add(keyName(event.keyCode))
        return parts.joinToString(" + ")
    }

    private fun keyName(keyCode: Int): String {
        val raw = KeyEvent.keyCodeToString(keyCode)
            .removePrefix("KEYCODE_")
            .lowercase()
            .replace('_', ' ')
            .trim()
        return raw.split(' ').joinToString(" ") { word ->
            word.replaceFirstChar { it.uppercaseChar() }
        }.ifBlank { "Key $keyCode" }
    }

    private val MODIFIER_KEYS = setOf(
        KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT,
        KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT,
        KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT,
        KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_META_RIGHT,
        KeyEvent.KEYCODE_SYM, KeyEvent.KEYCODE_FUNCTION
    )
}
