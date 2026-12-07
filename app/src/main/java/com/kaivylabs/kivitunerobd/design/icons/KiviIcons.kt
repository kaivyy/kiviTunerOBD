package com.kaivylabs.kivitunerobd.design.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Custom minimal vector iconography avoiding heavy icon-pack dependencies in the APK.
 */
object KiviIcons {

    val BrandK: ImageVector by lazy {
        ImageVector.Builder(
            name = "BrandK",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 1024f,
            viewportHeight = 1024f
        ).apply {
            path(
                fill = SolidColor(Color(0xFFF1F5F9)),
                pathFillType = PathFillType.NonZero
            ) {
                moveTo(236f, 240f)
                lineTo(338f, 240f)
                lineTo(232f, 764f)
                lineTo(130f, 764f)
                close()
                moveTo(288f, 476f)
                lineTo(428f, 240f)
                lineTo(544f, 240f)
                lineTo(346f, 534f)
                close()
                moveTo(290f, 488f)
                lineTo(362f, 446f)
                lineTo(480f, 764f)
                lineTo(368f, 764f)
                close()
            }
            path(
                fill = SolidColor(Color(0xFF38BDF8)),
                pathFillType = PathFillType.NonZero
            ) {
                moveTo(586f, 240f)
                lineTo(788f, 240f)
                lineTo(768f, 338f)
                lineTo(566f, 338f)
                close()
                moveTo(628f, 322f)
                lineTo(732f, 322f)
                lineTo(643f, 764f)
                lineTo(539f, 764f)
                close()
            }
            path(
                fill = SolidColor(Color(0xFFEF4444)),
                pathFillType = PathFillType.NonZero
            ) {
                moveTo(808f, 240f)
                lineTo(882f, 240f)
                lineTo(862f, 338f)
                lineTo(788f, 338f)
                close()
            }
            path(
                fill = SolidColor(Color(0xFF243044)),
                pathFillType = PathFillType.NonZero
            ) {
                moveTo(124f, 812f)
                lineTo(648f, 812f)
                lineTo(644f, 832f)
                lineTo(120f, 832f)
                close()
            }
            path(
                fill = SolidColor(Color(0xFF38BDF8)),
                pathFillType = PathFillType.NonZero
            ) {
                moveTo(668f, 812f)
                lineTo(768f, 812f)
                lineTo(764f, 832f)
                lineTo(664f, 832f)
                close()
            }
            path(
                fill = SolidColor(Color(0xFFEF4444)),
                pathFillType = PathFillType.NonZero
            ) {
                moveTo(788f, 812f)
                lineTo(842f, 812f)
                lineTo(838f, 832f)
                lineTo(784f, 832f)
                close()
            }
        }.build()
    }

    val Stethoscope: ImageVector by lazy {
        strokeIcon("Stethoscope") {
            moveTo(6f, 4f)
            verticalLineTo(9f)
            curveTo(6f, 12.3f, 8.7f, 15f, 12f, 15f)
            curveTo(15.3f, 15f, 18f, 12.3f, 18f, 9f)
            verticalLineTo(4f)
            moveTo(12f, 15f)
            verticalLineTo(18f)
            curveTo(12f, 19.7f, 13.3f, 21f, 15f, 21f)
            curveTo(16.7f, 21f, 18f, 19.7f, 18f, 18f)
            verticalLineTo(15f)
            moveTo(18f, 13f)
            arcTo(2f, 2f, 0f, true, true, 18f, 9.01f)
        }
    }

    val Activity: ImageVector by lazy {
        strokeIcon("Activity") {
            moveTo(3f, 12f)
            horizontalLineTo(7f)
            lineTo(10f, 5f)
            lineTo(14f, 19f)
            lineTo(17f, 12f)
            horizontalLineTo(21f)
        }
    }

    val Home: ImageVector by lazy {
        strokeIcon("Home") {
            moveTo(3f, 10.5f)
            lineTo(12f, 3f)
            lineTo(21f, 10.5f)
            verticalLineTo(20f)
            horizontalLineTo(15f)
            verticalLineTo(14f)
            horizontalLineTo(9f)
            verticalLineTo(20f)
            horizontalLineTo(3f)
            close()
        }
    }

    val CarFront: ImageVector by lazy {
        strokeIcon("CarFront") {
            moveTo(5f, 11f)
            lineTo(7f, 5.5f)
            horizontalLineTo(17f)
            lineTo(19f, 11f)
            moveTo(4f, 11f)
            horizontalLineTo(20f)
            verticalLineTo(17f)
            horizontalLineTo(4f)
            close()
            moveTo(6f, 17f)
            verticalLineTo(19.5f)
            moveTo(18f, 17f)
            verticalLineTo(19.5f)
            moveTo(7f, 14f)
            horizontalLineTo(9f)
            moveTo(15f, 14f)
            horizontalLineTo(17f)
        }
    }

    val Settings: ImageVector by lazy {
        strokeIcon("Settings") {
            moveTo(12f, 8.5f)
            arcTo(3.5f, 3.5f, 0f, true, true, 11.99f, 8.5f)
            moveTo(12f, 2.5f)
            verticalLineTo(5f)
            moveTo(12f, 19f)
            verticalLineTo(21.5f)
            moveTo(4.9f, 4.9f)
            lineTo(6.8f, 6.8f)
            moveTo(17.2f, 17.2f)
            lineTo(19.1f, 19.1f)
            moveTo(2.5f, 12f)
            horizontalLineTo(5f)
            moveTo(19f, 12f)
            horizontalLineTo(21.5f)
            moveTo(4.9f, 19.1f)
            lineTo(6.8f, 17.2f)
            moveTo(17.2f, 6.8f)
            lineTo(19.1f, 4.9f)
        }
    }

    val Search: ImageVector by lazy {
        strokeIcon("Search") {
            moveTo(10.5f, 4f)
            arcTo(6.5f, 6.5f, 0f, true, true, 10.49f, 4f)
            moveTo(15.5f, 15.5f)
            lineTo(20.5f, 20.5f)
        }
    }

    val Trash: ImageVector by lazy {
        strokeIcon("Trash") {
            moveTo(4f, 7f)
            horizontalLineTo(20f)
            moveTo(9f, 7f)
            verticalLineTo(4f)
            horizontalLineTo(15f)
            verticalLineTo(7f)
            moveTo(6f, 7f)
            lineTo(7f, 20f)
            horizontalLineTo(17f)
            lineTo(18f, 7f)
            moveTo(10f, 11f)
            verticalLineTo(16f)
            moveTo(14f, 11f)
            verticalLineTo(16f)
        }
    }

    val Snowflake: ImageVector by lazy {
        strokeIcon("Snowflake") {
            moveTo(12f, 3f)
            verticalLineTo(21f)
            moveTo(4.2f, 7.5f)
            lineTo(19.8f, 16.5f)
            moveTo(19.8f, 7.5f)
            lineTo(4.2f, 16.5f)
        }
    }

    val ListChecks: ImageVector by lazy {
        strokeIcon("ListChecks") {
            moveTo(4f, 7f)
            lineTo(5.8f, 8.8f)
            lineTo(9f, 5.5f)
            moveTo(12f, 7f)
            horizontalLineTo(20f)
            moveTo(4f, 13f)
            lineTo(5.8f, 14.8f)
            lineTo(9f, 11.5f)
            moveTo(12f, 13f)
            horizontalLineTo(20f)
            moveTo(12f, 19f)
            horizontalLineTo(20f)
            moveTo(4f, 19f)
            horizontalLineTo(8f)
        }
    }

    val Gauge: ImageVector by lazy {
        strokeIcon("Gauge") {
            moveTo(4.5f, 17.5f)
            arcTo(9f, 9f, 0f, true, true, 19.5f, 17.5f)
            moveTo(12f, 14f)
            lineTo(16.5f, 9.5f)
        }
    }

    val FileText: ImageVector by lazy {
        strokeIcon("FileText") {
            moveTo(6f, 3f)
            horizontalLineTo(14f)
            lineTo(18f, 7f)
            verticalLineTo(21f)
            horizontalLineTo(6f)
            close()
            moveTo(14f, 3f)
            verticalLineTo(7f)
            horizontalLineTo(18f)
            moveTo(9f, 12f)
            horizontalLineTo(15f)
            moveTo(9f, 16f)
            horizontalLineTo(15f)
        }
    }

    val Bluetooth: ImageVector by lazy {
        strokeIcon("Bluetooth") {
            moveTo(7f, 7f)
            lineTo(17f, 17f)
            lineTo(12f, 21f)
            verticalLineTo(3f)
            lineTo(17f, 7f)
            lineTo(7f, 17f)
        }
    }

    val Usb: ImageVector by lazy {
        strokeIcon("Usb") {
            moveTo(12f, 4f)
            verticalLineTo(20f)
            moveTo(9f, 7f)
            lineTo(12f, 4f)
            lineTo(15f, 7f)
            moveTo(12f, 15f)
            lineTo(7f, 11f)
            verticalLineTo(9f)
            moveTo(12f, 13f)
            lineTo(17f, 10f)
            verticalLineTo(8f)
        }
    }

    val Wifi: ImageVector by lazy {
        strokeIcon("Wifi") {
            moveTo(3.5f, 9f)
            curveTo(8.5f, 4.5f, 15.5f, 4.5f, 20.5f, 9f)
            moveTo(6.8f, 13f)
            curveTo(10f, 10f, 14f, 10f, 17.2f, 13f)
            moveTo(10.5f, 17f)
            curveTo(11.3f, 16.2f, 12.7f, 16.2f, 13.5f, 17f)
        }
    }

    val ChevronRight: ImageVector by lazy {
        strokeIcon("ChevronRight") {
            moveTo(9f, 6f)
            lineTo(15f, 12f)
            lineTo(9f, 18f)
        }
    }

    val ArrowLeft: ImageVector by lazy {
        strokeIcon("ArrowLeft") {
            moveTo(19f, 12f)
            horizontalLineTo(5f)
            moveTo(11f, 6f)
            lineTo(5f, 12f)
            lineTo(11f, 18f)
        }
    }

    val CheckCircle: ImageVector by lazy {
        strokeIcon("CheckCircle") {
            moveTo(12f, 3f)
            arcTo(9f, 9f, 0f, true, true, 11.99f, 3f)
            moveTo(8.5f, 12.2f)
            lineTo(11f, 14.7f)
            lineTo(15.8f, 9.5f)
        }
    }

    val AlertCircle: ImageVector by lazy {
        strokeIcon("AlertCircle") {
            moveTo(12f, 3f)
            arcTo(9f, 9f, 0f, true, true, 11.99f, 3f)
            moveTo(12f, 8f)
            verticalLineTo(13f)
            moveTo(12f, 16.5f)
            verticalLineTo(17f)
        }
    }

    val Plus: ImageVector by lazy {
        strokeIcon("Plus") {
            moveTo(12f, 5f)
            verticalLineTo(19f)
            moveTo(5f, 12f)
            horizontalLineTo(19f)
        }
    }

    val Close: ImageVector by lazy {
        strokeIcon("Close") {
            moveTo(6f, 6f)
            lineTo(18f, 18f)
            moveTo(18f, 6f)
            lineTo(6f, 18f)
        }
    }

    val Thermometer: ImageVector by lazy {
        strokeIcon("Thermometer") {
            moveTo(14f, 14.8f)
            verticalLineTo(5f)
            arcTo(2f, 2f, 0f, false, false, 10f, 5f)
            verticalLineTo(14.8f)
            arcTo(4f, 4f, 0f, true, false, 14f, 14.8f)
            close()
            moveTo(12f, 9f)
            verticalLineTo(16.5f)
            moveTo(16.5f, 6.5f)
            horizontalLineTo(18.5f)
            moveTo(16.5f, 10f)
            horizontalLineTo(18.5f)
        }
    }

    val Wind: ImageVector by lazy {
        strokeIcon("Wind") {
            moveTo(3f, 8f)
            horizontalLineTo(14.5f)
            curveTo(16.2f, 8f, 17f, 6.8f, 16.5f, 5.5f)
            curveTo(16f, 4.3f, 14.5f, 4.2f, 13.7f, 5f)
            moveTo(3f, 12f)
            horizontalLineTo(18.5f)
            curveTo(20.2f, 12f, 21f, 13.2f, 20.5f, 14.5f)
            curveTo(20f, 15.7f, 18.5f, 15.8f, 17.7f, 15f)
            moveTo(3f, 16f)
            horizontalLineTo(11.5f)
            curveTo(12.9f, 16f, 13.8f, 17f, 13.4f, 18.2f)
            curveTo(13f, 19.3f, 11.7f, 19.4f, 11f, 18.7f)
        }
    }

    val Zap: ImageVector by lazy {
        strokeIcon("Zap") {
            moveTo(13f, 2.5f)
            lineTo(4.5f, 13.5f)
            horizontalLineTo(11.5f)
            lineTo(10.5f, 21.5f)
            lineTo(19.5f, 10.5f)
            horizontalLineTo(12.5f)
            close()
        }
    }

    val Droplet: ImageVector by lazy {
        strokeIcon("Droplet") {
            moveTo(12f, 3f)
            curveTo(12f, 3f, 6f, 10.2f, 6f, 14.5f)
            arcTo(6f, 6f, 0f, true, false, 18f, 14.5f)
            curveTo(18f, 10.2f, 12f, 3f, 12f, 3f)
            close()
        }
    }

    val Sliders: ImageVector by lazy {
        strokeIcon("Sliders") {
            moveTo(4f, 6f)
            horizontalLineTo(12f)
            moveTo(16f, 6f)
            horizontalLineTo(20f)
            moveTo(14f, 4f)
            verticalLineTo(8f)
            moveTo(4f, 12f)
            horizontalLineTo(7f)
            moveTo(11f, 12f)
            horizontalLineTo(20f)
            moveTo(9f, 10f)
            verticalLineTo(14f)
            moveTo(4f, 18f)
            horizontalLineTo(14f)
            moveTo(18f, 18f)
            horizontalLineTo(20f)
            moveTo(16f, 16f)
            verticalLineTo(20f)
        }
    }

    val Filter: ImageVector by lazy {
        strokeIcon("Filter") {
            moveTo(3f, 5f)
            horizontalLineTo(21f)
            lineTo(14f, 13f)
            verticalLineTo(19f)
            lineTo(10f, 21f)
            verticalLineTo(13f)
            close()
        }
    }

    val BookOpen: ImageVector by lazy {
        strokeIcon("BookOpen") {
            moveTo(12f, 6.5f)
            verticalLineTo(19.5f)
            moveTo(3f, 5.5f)
            curveTo(6.5f, 4.5f, 9.5f, 5f, 12f, 6.5f)
            curveTo(14.5f, 5f, 17.5f, 4.5f, 21f, 5.5f)
            verticalLineTo(18.5f)
            curveTo(17.5f, 17.5f, 14.5f, 18f, 12f, 19.5f)
            curveTo(9.5f, 18f, 6.5f, 17.5f, 3f, 18.5f)
            close()
        }
    }

    val Download: ImageVector by lazy {
        strokeIcon("Download") {
            moveTo(12f, 4f)
            verticalLineTo(15f)
            moveTo(7.5f, 10.5f)
            lineTo(12f, 15f)
            lineTo(16.5f, 10.5f)
            moveTo(4.5f, 17f)
            verticalLineTo(19f)
            horizontalLineTo(19.5f)
            verticalLineTo(17f)
        }
    }

    val Globe: ImageVector by lazy {
        strokeIcon("Globe") {
            moveTo(12f, 3f)
            arcTo(9f, 9f, 0f, true, true, 11.99f, 3f)
            moveTo(3.5f, 12f)
            horizontalLineTo(20.5f)
            moveTo(12f, 3f)
            curveTo(9.2f, 6.2f, 9.2f, 17.8f, 12f, 21f)
            moveTo(12f, 3f)
            curveTo(14.8f, 6.2f, 14.8f, 17.8f, 12f, 21f)
        }
    }

    private inline fun strokeIcon(
        name: String,
        crossinline builder: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = 1.75f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            builder()
        }
    }.build()
}
