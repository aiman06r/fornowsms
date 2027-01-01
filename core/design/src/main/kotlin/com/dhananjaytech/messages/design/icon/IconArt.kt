package com.dhananjaytech.messages.design.icon

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.unit.LayoutDirection
import java.util.IdentityHashMap

/**
 * The shapes of one line icon, ready to draw. Every place that shows the icon shares them, so a row that scrolls in
 * builds no painter, no bitmap and no colour filter of its own.
 */
internal class IconArt private constructor(private val view: Float, private val mirrored: Boolean, private val parts: Array<Part>) {
    private class Part(val path: Path, val stroke: Stroke?, val alpha: Float)

    /** Draws the icon [side] pixels wide with its top left corner at [x], [y]. */
    fun draw(scope: DrawScope, color: Color, side: Float, x: Float = 0f, y: Float = 0f) = with(scope) {
        val scale = side / view
        val flip = mirrored && layoutDirection == LayoutDirection.Rtl
        withTransform({
            translate(if (flip) x + side else x, y)
            scale(if (flip) -scale else scale, scale, Offset.Zero)
        }) {
            for (part in parts) {
                if (part.stroke == null) drawPath(part.path, color, part.alpha) else drawPath(part.path, color, part.alpha, part.stroke)
            }
        }
    }

    companion object {
        private val known = IdentityHashMap<ImageVector, IconArt>()

        /** Null for a picture with groups inside, which only a vector painter can draw. */
        fun of(icon: ImageVector): IconArt? = known[icon] ?: build(icon)?.also { known[icon] = it }

        private fun build(icon: ImageVector): IconArt? {
            val parts = ArrayList<Part>()
            for (node in icon.root) {
                if (node !is VectorPath) return null
                val path = node.pathData.toPath().apply { fillType = node.pathFillType }
                if (node.fill != null) parts += Part(path, null, node.fillAlpha)
                if (node.stroke != null) parts += Part(path, Stroke(node.strokeLineWidth, node.strokeLineMiter, node.strokeLineCap, node.strokeLineJoin), node.strokeAlpha)
            }
            return IconArt(icon.viewportWidth, icon.autoMirror, parts.toTypedArray())
        }
    }
}
