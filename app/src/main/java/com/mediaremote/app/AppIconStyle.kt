package com.mediaremote.app

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Selectable launcher icon styles. Each style maps to an enabled launcher
 * `activity-alias` in AndroidManifest.xml so the home-screen icon can be
 * switched at runtime without reinstalling the app.
 */
enum class AppIconStyle(
    val key: String,
    val label: String,
    val subtitle: String,
    val previewRes: Int,
    val aliasSuffix: String,
    val defaultEnabled: Boolean
) {
    STYLE_1(
        key = "style1",
        label = "Style 1",
        subtitle = "Outlined E on dark texture",
        previewRes = R.drawable.app_icon_style1_preview,
        aliasSuffix = "LauncherIconStyle1",
        defaultEnabled = true
    ),
    STYLE_2(
        key = "style2",
        label = "Style 2",
        subtitle = "Glowing green E on black",
        previewRes = R.drawable.app_icon_style2_preview,
        aliasSuffix = "LauncherIconStyle2",
        defaultEnabled = false
    );

    val isDefault: Boolean get() = this == STYLE_1

    companion object {
        val default: AppIconStyle = STYLE_1

        fun fromKey(key: String?): AppIconStyle =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: default
    }
}

/**
 * Applies the selected launcher icon style by toggling the two launcher
 * activity-aliases. Only one alias (and therefore one launcher icon) is ever
 * enabled at a time.
 */
class AppIconManager(context: Context) {
    private val appContext: Context = context.applicationContext

    /**
     * Enables the alias for [style] and disables the other alias. Component
     * state is only changed when it differs from the desired state, so a fresh
     * install keeps the manifest defaults untouched and startup restore is a
     * no-op when the system already has the right icon.
     */
    fun apply(style: AppIconStyle): Boolean {
        return try {
            val pm = appContext.packageManager
            val target = style
            val other = if (style == AppIconStyle.STYLE_1) AppIconStyle.STYLE_2 else AppIconStyle.STYLE_1

            // Disable the other alias first so two launcher icons can never be
            // enabled at the same time.
            val otherComponent = componentFor(other)
            if (isEffectivelyEnabled(pm, otherComponent, other)) {
                setEnabledState(pm, otherComponent, PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
            }
            val targetComponent = componentFor(target)
            if (!isEffectivelyEnabled(pm, targetComponent, target)) {
                setEnabledState(pm, targetComponent, PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun componentName(style: AppIconStyle): ComponentName = componentFor(style)

    private fun componentFor(style: AppIconStyle): ComponentName =
        ComponentName(appContext.packageName, "${appContext.packageName}.${style.aliasSuffix}")

    private fun isEffectivelyEnabled(
        pm: PackageManager,
        component: ComponentName,
        style: AppIconStyle
    ): Boolean = when (pm.getComponentEnabledSetting(component)) {
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED -> false
        else -> style.defaultEnabled
    }

    private fun setEnabledState(pm: PackageManager, component: ComponentName, state: Int) {
        pm.setComponentEnabledSetting(
            component,
            state,
            PackageManager.DONT_KILL_APP
        )
    }
}
