package com.bee.chorus.ui

import android.content.Context
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.bee.chorus.R
import com.bee.chorus.data.Settings

/**
 * Every menu in the app, in one place.
 *
 * The app's menus are alert dialogs — a long-press on a track, a playlist or a queue row
 * opens one — and they used to be built with a bare `AlertDialog.Builder(context)`, which
 * means the platform's stock dialog: the app's own colours nowhere in sight, and cycle
 * mode's big touch targets nowhere either (the Activity's content view is a different
 * tree from a dialog's).
 *
 * [builder] fixes both: it picks the dialog theme that matches the current palette
 * (normal or cycle) and hooks the show listener that applies cycle mode's larger targets
 * to the dialog's own view tree.
 */
object Dialogs {

    /**
     * An alert-dialog builder in the app's dialog theme.
     *
     * Cycle keeps its own config-qualified pair: the cycle Activity also follows the
     * system, so the two always agree. Otherwise the dialog context is wrapped in
     * [Appearance.themed], which forces the night configuration to the override's answer:
     * `Theme.Chorus.Dialog` resolves by *system* ui mode, so under an Always-light/dark
     * override that disagrees with the system it used to hand back the other palette's
     * ink over the surface the Activity's tokens had painted — an unreadable menu.
     */
    fun builder(context: Context): AlertDialog.Builder {
        if (Settings.isCycleMode(context)) {
            return AlertDialog.Builder(context, R.style.Theme_Chorus_Cycle_Dialog)
        }
        return AlertDialog.Builder(
            Appearance.themed(context, Appearance.isDark(context)),
            R.style.Theme_Chorus_Dialog,
        )
    }

    /**
     * Show the dialog, then apply cycle mode's 72dp targets and larger text to it.
     *
     * The dialog's views are inflated by the dialog, not by the Activity, so the Activity's
     * own `CycleMode.apply` call never reaches them — this is the only thing that puts
     * cycle mode's big targets inside a menu.
     */
    fun show(builder: AlertDialog.Builder): AlertDialog {
        val dialog = builder.show()
        val cycle = Settings.isCycleMode(dialog.context)
        dialog.window?.decorView?.let { CycleMode.apply(it, cycle) }

        // The title and the buttons in the app's accent ink. A theme cannot do either: the
        // platform's window-title style is private, and a button's text appearance wins
        // over any colour a theme sets — so the views that carry them are coloured here,
        // from the *Activity's* theme (the dialog's own theme has no Chorus tokens in it).
        val accent = Theming.color(builder.context, R.attr.chorusAccentText)
        dialog.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)?.setTextColor(accent)
        for (id in DIALOG_BUTTON_IDS) {
            dialog.findViewById<TextView>(id)?.setTextColor(accent)
        }
        return dialog
    }

    /**
     * The alert dialog's three buttons: positive, negative and neutral. All three take the
     * accent ink, so a menu's actions read the same wherever they sit in the bar.
     */
    private val DIALOG_BUTTON_IDS = intArrayOf(
        android.R.id.button1,
        android.R.id.button2,
        android.R.id.button3,
    )
}

/**
 * Show the dialog with cycle mode's big targets applied — the drop-in replacement for
 * `AlertDialog.Builder.show()` in this app.
 */
fun AlertDialog.Builder.chorusShow(): AlertDialog = Dialogs.show(this)
