package com.bee.chorus

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ViewFlipper
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.bee.chorus.data.Settings
import com.bee.chorus.ui.CycleMode
import com.bee.chorus.ui.Theming

/**
 * First-run onboarding: three read-only pages (what Chorus is / nothing to set up /
 * the library is already there) and a Get started button. Launched once from
 * [MainActivity] before the library is visible; the flag lives in [Settings] and is
 * never shown again. Back skips the rest — it marks the pages seen either way.
 */
class OnboardingActivity : AppCompatActivity() {

    private lateinit var flipper: ViewFlipper
    private lateinit var dots: List<View>
    private lateinit var next: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        CycleMode.applyTheme(this, Settings.isCycleMode(this))
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_onboarding)

        // targetSdk 36 forces edge-to-edge; pad the root like MainActivity does.
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.onboard_root)) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }

        flipper = findViewById(R.id.onboard_flipper)
        val dotRow = findViewById<LinearLayout>(R.id.onboard_dots)
        dots = (0 until dotRow.childCount).map { dotRow.getChildAt(it) }
        next = findViewById(R.id.onboard_next)

        next.setOnClickListener {
            if (flipper.displayedChild < flipper.childCount - 1) {
                flipper.showNext()
                render()
            } else {
                Settings.setOnboarded(this)
                finish()
            }
        }
        render()
    }

    private fun render() {
        val accent = Theming.color(this, R.attr.chorusAccent)
        val rest = Theming.color(this, R.attr.chorusDivider)
        dots.forEachIndexed { i, d ->
            // The XML background is a themed colour drawable, so a tint per position
            // is all the recolouring needed.
            d.background?.setTint(if (i == flipper.displayedChild) accent else rest)
        }
        val last = flipper.displayedChild == flipper.childCount - 1
        next.setText(if (last) R.string.main_onboard_start else R.string.main_onboard_next)
    }
}
