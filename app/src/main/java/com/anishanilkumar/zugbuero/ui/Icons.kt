package com.anishanilkumar.zugbuero.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

// Line icons, 20-unit grid, stroke 1.6, round caps (the house icon style).

private fun lineIcon(name: String, vararg paths: String): ImageVector {
    val b = ImageVector.Builder(name, 20.dp, 20.dp, 20f, 20f)
    for (d in paths) {
        b.addPath(
            PathParser().parsePathString(d).toNodes(),
            stroke = SolidColor(Color.White), strokeLineWidth = 1.6f,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        )
    }
    return b.build()
}

object Icons {
    /** A train's front. */
    val Train = lineIcon("train", "M5 2.5h10a1 1 0 0 1 1 1v9a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2v-9a1 1 0 0 1 1-1ZM4 8h12", "M7 11.5h.01M13 11.5h.01M7 14.5l-2 3M13 14.5l2 3")
    /** A passport: a booklet with a globe. */
    val Passport = lineIcon("passport", "M5 2.5h10v15H5Z", "M7.5 8.5a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0-5 0", "M7.5 8.5h5", "M8 14h4")
    /** A plug. */
    val Plug = lineIcon("plug", "M7 2.5v4M13 2.5v4", "M5 6.5h10v3a5 5 0 0 1-10 0Z", "M10 14.5v3")
}
