package com.bee.chorus.ui

import android.content.Context
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatImageView

/**
 * ImageView that is always as tall as it is wide — the album grid's art tile.
 *
 * Framework-only squaring: the width comes from the grid column, and onMeasure
 * forces the height to match, so the cell is a square whatever the decoded
 * artwork's native shape is. No aspect-ratio library, no layout dependency.
 */
class SquareImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : AppCompatImageView(context, attrs, defStyleAttr) {

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        super.onMeasure(widthSpec, heightSpec)
        val w = measuredWidth
        setMeasuredDimension(w, w)
    }
}
