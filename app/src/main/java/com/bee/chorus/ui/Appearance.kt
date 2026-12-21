package com.bee.chorus.ui

import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import com.bee.chorus.R
import com.bee.chorus.data.Settings

/**
 * Appearance choices, applied at theme time: accent colour and the light/dark override.
 *
 * Both must be decided before the Activity inflates anything, so this is called from
 * `onCreate` right after [CycleMode.applyTheme]:
 *  - the light/dark override goes through `AppCompatDelegate.setDefaultNightMode`,
 *    which flips the DayNight themes process-wide (PlayerActivity follows automatically);
 *  - the accent is a theme *overlay* style — values/ carries the light values and
 *    values-night/ the dark ones under the same style name, so one `applyStyle` call
 *    resolves to whichever palette is now active. Every screen already reads
 *    `?attr/chorusAccent`, so the overlay repaints them all.
 *
 * Cycle mode sits out: it owns the whole palette for maximum-contrast legibility, so
 * an accent choice has no meaning there.
 */
object Appearance {

    /** Overlay styles per accent, index-aligned with [Settings.accent]. 0 = the palettes' own amber: no overlay. */
    private val STYLES = intArrayOf(
        0,
        R.style.Accent_Brass,
        R.style.Accent_Copper,
        R.style.Accent_Oxblood,
        R.style.Accent_Green,
        R.style.Accent_Steel,
    )

    /** The count of real accent choices, for settings dialogs. */
    const val COUNT = 6

    fun apply(activity: AppCompatActivity) {
        AppCompatDelegate.setDefaultNightMode(
            when (Settings.themeMode(activity)) {
                1 -> AppCompatDelegate.MODE_NIGHT_NO
                2 -> AppCompatDelegate.MODE_NIGHT_YES
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
        )
        if (!Settings.isCycleMode(activity)) {
            val style = STYLES[Settings.accent(activity)]
            if (style != 0) activity.theme.applyStyle(style, true)
        }
    }
}
