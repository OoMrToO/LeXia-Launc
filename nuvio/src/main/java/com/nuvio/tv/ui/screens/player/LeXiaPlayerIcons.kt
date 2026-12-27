// LeXia's own (not Nuvio code): the player's line icons, drawn in one hand (2-unit rounded lines on a
// 24 grid, as the source and subtitle icons) so the controls no longer mix two icon families.
package com.nuvio.tv.ui.screens.player

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

internal object LeXiaIcons {
    private fun icon(name: String, lines: PathBuilder.() -> Unit, dots: (PathBuilder.() -> Unit)? = null): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = lines
            )
            if (dots != null) path(fill = SolidColor(Color.White), pathBuilder = dots)
        }.build()

    private fun PathBuilder.dot(cx: Float, cy: Float, r: Float) {
        moveTo(cx - r, cy)
        arcToRelative(r, r, 0f, true, true, 2 * r, 0f)
        arcToRelative(r, r, 0f, true, true, -2 * r, 0f)
        close()
    }

    /** A circle three quarters round, its arrow pointing back (the "10" is written inside). */
    val back: ImageVector = icon("lx_back", {
        moveTo(12f, 3.5f)
        arcTo(8.5f, 8.5f, 0f, true, true, 3.5f, 12f)
        moveTo(14.5f, 1f)
        lineTo(12f, 3.5f)
        lineTo(14.5f, 6f)
    })

    /** The same circle the other way, its arrow pointing forward. */
    val forward: ImageVector = icon("lx_forward", {
        moveTo(12f, 3.5f)
        arcTo(8.5f, 8.5f, 0f, true, false, 20.5f, 12f)
        moveTo(9.5f, 1f)
        lineTo(12f, 3.5f)
        lineTo(9.5f, 6f)
    })

    /** Three dots: "Diğer". */
    val more: ImageVector = icon("lx_more", {}, {
        dot(5.5f, 12f, 1.8f)
        dot(12f, 12f, 1.8f)
        dot(18.5f, 12f, 1.8f)
    })

    /** A half dial and its needle: speed. */
    val speed: ImageVector = icon("lx_speed", {
        moveTo(3.5f, 16f)
        arcTo(8.5f, 8.5f, 0f, false, true, 20.5f, 16f)
        moveTo(12f, 16f)
        lineTo(16f, 10.5f)
    }, { dot(12f, 16f, 1.6f) })

    /** A ring with an "i": information. */
    val info: ImageVector = icon("lx_info", {
        moveTo(3f, 12f)
        arcTo(9f, 9f, 0f, true, true, 21f, 12f)
        arcTo(9f, 9f, 0f, true, true, 3f, 12f)
        moveTo(12f, 11f)
        lineTo(12f, 16.5f)
    }, { dot(12f, 7.6f, 1.3f) })

    /** Three lines with a dot before each: scenes. */
    val scenes: ImageVector = icon("lx_scenes", {
        moveTo(9f, 6.5f); lineTo(20.5f, 6.5f)
        moveTo(9f, 12f); lineTo(20.5f, 12f)
        moveTo(9f, 17.5f); lineTo(20.5f, 17.5f)
    }, {
        dot(4.5f, 6.5f, 1.4f)
        dot(4.5f, 12f, 1.4f)
        dot(4.5f, 17.5f, 1.4f)
    })

    /** Two arrows passing each other: try the other player. */
    val swap: ImageVector = icon("lx_swap", {
        moveTo(4f, 8f); lineTo(19f, 8f)
        moveTo(15.5f, 4.5f); lineTo(19f, 8f); lineTo(15.5f, 11.5f)
        moveTo(20f, 16f); lineTo(5f, 16f)
        moveTo(8.5f, 12.5f); lineTo(5f, 16f); lineTo(8.5f, 19.5f)
    })

    /** A ring with a line across: not liked. */
    val leave: ImageVector = icon("lx_leave", {
        moveTo(3f, 12f)
        arcTo(9f, 9f, 0f, true, true, 21f, 12f)
        arcTo(9f, 9f, 0f, true, true, 3f, 12f)
        moveTo(5.8f, 5.8f); lineTo(18.2f, 18.2f)
    })

    /** A thin tick: the chosen line in a list. */
    val check: ImageVector = icon("lx_check", {
        moveTo(5f, 12.5f)
        lineTo(10f, 17.5f)
        lineTo(19.5f, 7f)
    })

    /** A thin "‹": back to the list before. */
    val chevronBack: ImageVector = icon("lx_chevron_back", {
        moveTo(14.5f, 5.5f)
        lineTo(8f, 12f)
        lineTo(14.5f, 18.5f)
    })
}
