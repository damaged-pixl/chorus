package com.bee.chorus.ui

import androidx.appcompat.app.AppCompatActivity
import com.bee.chorus.R
import com.bee.chorus.data.Settings

/**
 * Appearance choices, applied at theme time: accent colour and the light/dark override.
 *
 * Both must be decided before the Activity inflates anything, so this is called from
 * `onCreate` where [CycleMode.applyTheme] used to sit:
 *  - cycle mode still wins (it is a max-contrast *function*, not a look), then the
 *    light/dark override picks an explicit config-independent theme (see the
 *    Theme.Chorus.Light / Theme.Chorus.Dark comments in themes.xml), else the normal
 *    DayNight theme follows the system;
 *  - the accent is a theme *overlay* style — values/ carries the light values and
 *    values-night/ the dark ones under the same style name, so one `applyStyle` call
 *    resolves to whichever palette is now active. Every screen already reads
 *    `?attr/chorusAccent`, so the overlay repaints them all.
 *
 * Deliberately NOT AppCompatDelegate.setDefaultNightMode: that fights the app's
 * setTheme-before-inflation discipline (the theme file the -night qualifier picks,
 * AppCompat's own DayNight parents and the override config can disagree mid-recreate),
 * which is how the half-dark-half-light screens came about.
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

    /** The whole theme-time decision: cycle > override > system. Call before super.onCreate. */
    fun applyTheme(activity: AppCompatActivity, cycle: Boolean) {
        activity.setTheme(
            when {
                cycle -> R.style.Theme_Chorus_Cycle
                Settings.themeMode(activity) == 1 -> R.style.Theme_Chorus_Light
                Settings.themeMode(activity) == 2 -> R.style.Theme_Chorus_Dark
                else -> R.style.Theme_Chorus
            }
        )
        // Not conditional on cycle: the system-bar icon contrast follows whichever
        // palette is now active (see Theming.applySystemBars).
        Theming.applySystemBars(activity)
        if (!cycle) {
            val style = STYLES[Settings.accent(activity)]
            if (style != 0) activity.theme.applyStyle(style, true)
        }
    }

    /** Accent overlay alone, for hosts (ShareActivity) that keep their manifest theme. */
    fun applyAccent(activity: AppCompatActivity) {
        val style = STYLES[Settings.accent(activity)]
        if (style != 0) activity.theme.applyStyle(style, true)
    }
}
