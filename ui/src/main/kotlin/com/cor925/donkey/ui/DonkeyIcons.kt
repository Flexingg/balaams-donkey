package com.cor925.donkey.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Minimalist Material-style iconography for Balaam's Donkey. */
object DonkeyIcons {

    /** Clean outlined donkey head with tall ears — recognizable at 18–24dp and unobtrusive in toolbars. */
    val Donkey: ImageVector by lazy {
        ImageVector.Builder(
            name = "BalaamsDonkey",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            // Left tall ear
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(9.2f, 9.0f)
                lineTo(6.2f, 2.8f)
                curveTo(5.8f, 2.0f, 6.8f, 1.5f, 7.6f, 2.2f)
                lineTo(11.0f, 7.4f)
            }
            // Right tall ear
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(14.8f, 9.0f)
                lineTo(17.8f, 2.8f)
                curveTo(18.2f, 2.0f, 17.2f, 1.5f, 16.4f, 2.2f)
                lineTo(13.0f, 7.4f)
            }
            // Head & muzzle outline
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(11.0f, 7.4f)
                lineTo(13.0f, 7.4f)
                moveTo(8.2f, 9.0f)
                curveTo(6.6f, 10.6f, 6.4f, 13.0f, 7.4f, 15.2f)
                lineTo(8.4f, 18.8f)
                curveTo(8.8f, 20.4f, 10.2f, 21.4f, 12.0f, 21.4f)
                curveTo(13.8f, 21.4f, 15.2f, 20.4f, 15.6f, 18.8f)
                lineTo(16.6f, 15.2f)
                curveTo(17.6f, 13.0f, 17.4f, 10.6f, 15.8f, 9.0f)
            }
            // Muzzle bridge & nostrils
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.6f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(8.3f, 16.5f)
                curveTo(9.8f, 15.8f, 14.2f, 15.8f, 15.7f, 16.5f)
            }
            // Eyes (small dots)
            path(fill = SolidColor(Color.Black)) {
                moveTo(10.0f, 12.5f)
                arcTo(0.85f, 0.85f, 0f, true, true, 9.99f, 12.5f)
                close()
                moveTo(14.8f, 12.5f)
                arcTo(0.85f, 0.85f, 0f, true, true, 14.79f, 12.5f)
                close()
            }
            // Nostrils
            path(fill = SolidColor(Color.Black)) {
                moveTo(10.7f, 18.6f)
                arcTo(0.6f, 0.6f, 0f, true, true, 10.69f, 18.6f)
                close()
                moveTo(13.9f, 18.6f)
                arcTo(0.6f, 0.6f, 0f, true, true, 13.89f, 18.6f)
                close()
            }
        }.build()
    }
}
