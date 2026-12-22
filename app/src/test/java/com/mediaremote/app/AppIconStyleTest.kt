package com.mediaremote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppIconStyleTest {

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

    @Test
    fun style1IsTheDefaultIcon() {
        val preferences = AppPreferences(FakePreferenceStore())
        assertEquals(AppIconStyle.STYLE_1, preferences.appIconStyle.value)
        assertEquals(AppIconStyle.STYLE_1, AppIconStyle.default)
        assertTrue(AppIconStyle.STYLE_1.defaultEnabled)
        assertFalse(AppIconStyle.STYLE_2.defaultEnabled)
        assertEquals("LauncherIconStyle1", AppIconStyle.STYLE_1.aliasSuffix)
        assertEquals("LauncherIconStyle2", AppIconStyle.STYLE_2.aliasSuffix)
    }

    @Test
    fun invalidOrMissingStyleFallsBackToDefault() {
        assertEquals(AppIconStyle.STYLE_1, AppIconStyle.fromKey(null))
        assertEquals(AppIconStyle.STYLE_1, AppIconStyle.fromKey(""))
        assertEquals(AppIconStyle.STYLE_1, AppIconStyle.fromKey("unknown"))
        assertEquals(AppIconStyle.STYLE_2, AppIconStyle.fromKey("style2"))
        assertEquals(AppIconStyle.STYLE_2, AppIconStyle.fromKey("STYLE2"))
    }

    @Test
    fun selectedIconStylePersistsAcrossRestarts() {
        val store = FakePreferenceStore()
        val first = AppPreferences(store)
        first.setAppIconStyle(AppIconStyle.STYLE_2)

        // Simulates an app restart, device reboot or app update with the same store.
        val restored = AppPreferences(store)
        assertEquals(AppIconStyle.STYLE_2, restored.appIconStyle.value)

        restored.setAppIconStyle(AppIconStyle.STYLE_1)
        assertEquals(AppIconStyle.STYLE_1, AppPreferences(store).appIconStyle.value)
    }
}
