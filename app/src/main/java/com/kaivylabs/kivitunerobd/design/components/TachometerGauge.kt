package com.kaivylabs.kivitunerobd.design.components

import android.graphics.BlurMaskFilter
import android.os.Build
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaivylabs.kivitunerobd.core.model.TelemetryValue
import com.kaivylabs.kivitunerobd.design.theme.KiviTheme
import com.kaivylabs.kivitunerobd.design.theme.KiviTypography
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal data class RpmReadoutTypography(
    val fontSizeSp: Float,
    val letterSpacingSp: Float
)

internal fun computeRpmReadoutTypography(
    rpmText: String,
    diameterDp: Float,
    fontScale: Float = 1f
): RpmReadoutTypography {
    val diameterScale = (diameterDp / 296f).coerceIn(0.72f, 1.0f)
    val fontScaleGuard = fontScale.coerceIn(1f, 1.35f)
    val effectiveScale = diameterScale / fontScaleGuard
    val (baseFontSp, baseLetterSpacingSp) = when {
        rpmText.length >= 6 -> 32f to -1.2f
        rpmText.length == 5 -> 38f to -0.8f
        rpmText.length == 4 -> 48f to -0.4f
        else -> 52f to 0f
    }
    return RpmReadoutTypography(
        fontSizeSp = baseFontSp * effectiveScale,
        letterSpacingSp = baseLetterSpacingSp * effectiveScale
    )
}

internal fun tachometerScaleValues(maxRpm: Int): List<Int> {
    val maxMajor = (maxRpm / 1000).coerceIn(4, 12)
    return (0..maxMajor).toList()
}

/**
 * Circular 240-degree automotive tachometer gauge.
 * Renders only an inactive scale track and "--" when telemetry is unavailable or unsupported.
 */
@Composable
fun TachometerGauge(
    rpm: TelemetryValue,
    speed: TelemetryValue,
    speedUnitLabel: String,
    modifier: Modifier = Modifier,
    maxRpm: Int = 8000,
    maxDiameter: Dp = 296.dp
) {
    val colors = KiviTheme.colors
    val numericRpm = when (rpm) {
        is TelemetryValue.Available -> rpm.numeric.toFloat().coerceIn(0f, maxRpm.toFloat())
        is TelemetryValue.Stale -> rpm.lastNumeric.toFloat().coerceIn(0f, maxRpm.toFloat())
        TelemetryValue.Unsupported, is TelemetryValue.Unavailable -> null
    }
    val targetFraction = if (numericRpm != null && numericRpm > 0f) {
        (numericRpm / maxRpm.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
        label = "rpmArc"
    )

    val density = LocalDensity.current
    val outerBlurPx = remember(density) { with(density) { 16.dp.toPx() } }
    val innerBlurPx = remember(density) { with(density) { 7.dp.toPx() } }
    val needleBlurPx = remember(density) { with(density) { 6.dp.toPx() } }
    val outerBlurFilter = remember(outerBlurPx) {
        BlurMaskFilter(outerBlurPx, BlurMaskFilter.Blur.NORMAL)
    }
    val innerBlurFilter = remember(innerBlurPx) {
        BlurMaskFilter(innerBlurPx, BlurMaskFilter.Blur.NORMAL)
    }
    val needleBlurFilter = remember(needleBlurPx) {
        BlurMaskFilter(needleBlurPx, BlurMaskFilter.Blur.NORMAL)
    }
    val glowPaint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG) }
    val scaleTextPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = android.graphics.Paint.Align.CENTER
            typeface = android.graphics.Typeface.create(
                android.graphics.Typeface.DEFAULT,
                android.graphics.Typeface.BOLD
            )
        }
    }
    val arcRect = remember { android.graphics.RectF() }
    val needleComposePath = remember { Path() }
    val needleAndroidPath = remember { android.graphics.Path() }
    val scaleValues = remember(maxRpm) { tachometerScaleValues(maxRpm) }

    val rpmText = rpm.displayNumber(decimals = 0)
    val speedText = speed.displayNumber(decimals = 0)
    val accessibilityText = if (numericRpm != null) {
        "Engine speed $rpmText RPM, vehicle speed $speedText $speedUnitLabel"
    } else {
        "Engine speed unavailable, waiting for ECU connection"
    }

    BoxWithConstraints(
        modifier = modifier
            .widthIn(max = maxDiameter)
            .aspectRatio(1f)
            .semantics(mergeDescendants = true) {
                contentDescription = accessibilityText
            },
        contentAlignment = Alignment.Center
    ) {
        val diameterDp = minOf(maxWidth.value, maxDiameter.value).coerceAtLeast(160f)
        val diameterScale = (diameterDp / 296f).coerceIn(0.72f, 1.0f)
        val fontScale = density.fontScale
        val targetTypography = remember(rpmText, diameterDp, fontScale) {
            computeRpmReadoutTypography(rpmText = rpmText, diameterDp = diameterDp, fontScale = fontScale)
        }
        val animatedFontSizeSp by animateFloatAsState(
            targetValue = targetTypography.fontSizeSp,
            animationSpec = tween(durationMillis = 140, easing = FastOutSlowInEasing),
            label = "rpmFontSize"
        )
        val animatedLetterSpacingSp by animateFloatAsState(
            targetValue = targetTypography.letterSpacingSp,
            animationSpec = tween(durationMillis = 140, easing = FastOutSlowInEasing),
            label = "rpmLetterSpacing"
        )
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(22.dp)
        ) {
            val startAngle = 150f
            val totalSweep = 240f
            val strokePx = 7.5.dp.toPx()
            val arcDiameter = size.minDimension - strokePx
            val radius = arcDiameter / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            val topLeft = Offset(
                (size.width - arcDiameter) / 2f,
                (size.height - arcDiameter) / 2f
            )
            val arcSize = Size(arcDiameter, arcDiameter)
            arcRect.set(
                topLeft.x,
                topLeft.y,
                topLeft.x + arcDiameter,
                topLeft.y + arcDiameter
            )

            // Base inactive track
            drawArc(
                color = colors.trackInactive,
                startAngle = startAngle,
                sweepAngle = totalSweep,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )

            // Subtle high-RPM redline zone (top 18.75% = 6500..8000 RPM)
            val redlineFraction = 0.1875f
            val redlineSweep = totalSweep * redlineFraction
            drawArc(
                color = colors.redlineArc.copy(alpha = 0.35f),
                startAngle = startAngle + totalSweep - redlineSweep,
                sweepAngle = redlineSweep,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )

            // Active RPM arc with smooth Gaussian optical glow when a real reading exists
            val normalLimit = 1f - redlineFraction
            val inRedline = animatedFraction > normalLimit
            val activeGlowColor = if (inRedline) colors.danger else colors.accent
            if (animatedFraction > 0.001f) {
                val activeSweep = totalSweep * animatedFraction

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            activeGlowColor.copy(alpha = 0.05f + 0.08f * animatedFraction),
                            activeGlowColor.copy(alpha = 0.02f + 0.03f * animatedFraction),
                            Color.Transparent
                        ),
                        center = center,
                        radius = arcDiameter * 0.48f
                    ),
                    radius = arcDiameter * 0.48f,
                    center = center
                )

                val normalSweep = totalSweep * minOf(animatedFraction, normalLimit)
                if (normalSweep > 0f) {
                    drawSmoothGlowingArc(
                        segStart = startAngle,
                        segSweep = normalSweep,
                        strokePx = strokePx,
                        topLeft = topLeft,
                        arcSize = arcSize,
                        arcRect = arcRect,
                        glowPaint = glowPaint,
                        outerBlurFilter = outerBlurFilter,
                        innerBlurFilter = innerBlurFilter,
                        baseColor = colors.accent,
                        coreHighlightColor = colors.accentHighlight.copy(alpha = 0.78f)
                    )
                }
                if (inRedline) {
                    val redSweep = activeSweep - totalSweep * normalLimit
                    if (redSweep > 0f) {
                        drawSmoothGlowingArc(
                            segStart = startAngle + totalSweep * normalLimit,
                            segSweep = redSweep,
                            strokePx = strokePx,
                            topLeft = topLeft,
                            arcSize = arcSize,
                            arcRect = arcRect,
                            glowPaint = glowPaint,
                            outerBlurFilter = outerBlurFilter,
                            innerBlurFilter = innerBlurFilter,
                            baseColor = colors.danger,
                            coreHighlightColor = Color(0xFFFCA5A5).copy(alpha = 0.80f)
                        )
                    }
                }
            }

            // Major & minor automotive scale tick marks + dial numerals drawn before the pointer needle
            val majorCount = scaleValues.last()
            val tickOuter = radius - strokePx * 0.5f - 3.dp.toPx()
            val majorLen = (8f * diameterScale).dp.toPx()
            val minorLen = (4.5f * diameterScale).dp.toPx()
            val majorWidth = 2.dp.toPx()
            val minorWidth = 1.1.dp.toPx()

            val needleLen = (radius * 0.21f).coerceIn(19.dp.toPx(), 25.dp.toPx())
            val tipR = radius + strokePx * 0.65f
            val baseR = tipR - needleLen
            val labelRadius = (baseR - (11f * diameterScale).dp.toPx()).coerceAtLeast(radius * 0.68f)
            scaleTextPaint.textSize = (11.5f * diameterScale).dp.toPx()
            val scaleFontMetrics = scaleTextPaint.fontMetrics
            val baselineOffset = -(scaleFontMetrics.ascent + scaleFontMetrics.descent) / 2f

            for (step in 1 until (majorCount * 2) step 2) {
                val frac = step / (majorCount * 2f)
                val angleDeg = startAngle + totalSweep * frac
                val rad = angleDeg * (PI / 180.0)
                val inner = tickOuter - minorLen
                val isRedlineTick = frac >= normalLimit - 0.005f
                val isLit = numericRpm != null && frac <= animatedFraction + 0.005f
                val tickColor = when {
                    isLit && isRedlineTick -> colors.danger.copy(alpha = 0.78f)
                    isLit -> colors.accentHighlight.copy(alpha = 0.60f)
                    isRedlineTick -> colors.danger.copy(alpha = 0.34f)
                    else -> colors.textSecondary.copy(alpha = 0.28f)
                }
                drawLine(
                    color = tickColor,
                    start = Offset(
                        center.x + (inner * cos(rad)).toFloat(),
                        center.y + (inner * sin(rad)).toFloat()
                    ),
                    end = Offset(
                        center.x + (tickOuter * cos(rad)).toFloat(),
                        center.y + (tickOuter * sin(rad)).toFloat()
                    ),
                    strokeWidth = minorWidth,
                    cap = StrokeCap.Round
                )
            }

            scaleValues.forEachIndexed { i, scaleValue ->
                val frac = i / majorCount.toFloat()
                val angleDeg = startAngle + (totalSweep / majorCount) * i
                val rad = angleDeg * (PI / 180.0)
                val cosA = cos(rad).toFloat()
                val sinA = sin(rad).toFloat()
                val inner = tickOuter - majorLen
                val isRedlineTick = frac >= normalLimit - 0.005f
                val isLit = numericRpm != null && frac <= animatedFraction + 0.005f
                val tickColor = when {
                    isLit && isRedlineTick -> colors.danger
                    isLit -> colors.accentHighlight.copy(alpha = 0.85f)
                    isRedlineTick -> colors.danger.copy(alpha = 0.45f)
                    else -> colors.textSecondary.copy(alpha = 0.42f)
                }
                drawLine(
                    color = tickColor,
                    start = Offset(
                        center.x + inner * cosA,
                        center.y + inner * sinA
                    ),
                    end = Offset(
                        center.x + tickOuter * cosA,
                        center.y + tickOuter * sinA
                    ),
                    strokeWidth = majorWidth,
                    cap = StrokeCap.Round
                )

                val labelColor = when {
                    isLit && isRedlineTick -> colors.danger
                    isLit -> colors.textPrimary
                    isRedlineTick -> colors.danger.copy(alpha = 0.68f)
                    else -> colors.textSecondary.copy(alpha = 0.74f)
                }
                scaleTextPaint.color = labelColor.toArgb()
                val lx = center.x + labelRadius * cosA
                val ly = center.y + labelRadius * sinA
                drawIntoCanvas { canvas ->
                    canvas.nativeCanvas.drawText(
                        scaleValue.toString(),
                        lx,
                        ly + baselineOffset,
                        scaleTextPaint
                    )
                }
            }

            // Authentic OEM automotive tachometer pointer arrow / needle along the outer scale rim
            if (numericRpm != null) {
                val needleDeg = startAngle + totalSweep * animatedFraction
                val rad = needleDeg * (PI / 180.0)
                val ux = cos(rad).toFloat()
                val uy = sin(rad).toFloat()
                val vx = -uy
                val vy = ux

                val notchR = baseR + needleLen * 0.24f
                val wingHalfW = (radius * 0.048f).coerceIn(4.4.dp.toPx(), 5.8.dp.toPx())

                val tip = Offset(center.x + ux * tipR, center.y + uy * tipR)
                val rightWing = Offset(
                    center.x + ux * baseR + vx * wingHalfW,
                    center.y + uy * baseR + vy * wingHalfW
                )
                val notch = Offset(center.x + ux * notchR, center.y + uy * notchR)
                val leftWing = Offset(
                    center.x + ux * baseR - vx * wingHalfW,
                    center.y + uy * baseR - vy * wingHalfW
                )

                val needleAccent = if (animatedFraction > normalLimit) colors.danger else colors.accent

                needleComposePath.reset()
                needleComposePath.moveTo(tip.x, tip.y)
                needleComposePath.lineTo(rightWing.x, rightWing.y)
                needleComposePath.lineTo(notch.x, notch.y)
                needleComposePath.lineTo(leftWing.x, leftWing.y)
                needleComposePath.close()

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    needleAndroidPath.reset()
                    needleAndroidPath.moveTo(tip.x, tip.y)
                    needleAndroidPath.lineTo(rightWing.x, rightWing.y)
                    needleAndroidPath.lineTo(notch.x, notch.y)
                    needleAndroidPath.lineTo(leftWing.x, leftWing.y)
                    needleAndroidPath.close()

                    drawIntoCanvas { canvas ->
                        glowPaint.style = android.graphics.Paint.Style.FILL
                        glowPaint.color = needleAccent.copy(alpha = 0.78f).toArgb()
                        glowPaint.maskFilter = needleBlurFilter
                        canvas.nativeCanvas.drawPath(needleAndroidPath, glowPaint)
                        glowPaint.maskFilter = null
                    }
                } else {
                    drawPath(
                        path = needleComposePath,
                        color = needleAccent.copy(alpha = 0.35f),
                        style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                    )
                }

                drawPath(
                    path = needleComposePath,
                    brush = Brush.linearGradient(
                        colors = listOf(needleAccent, Color(0xFFF8FAFC)),
                        start = notch,
                        end = tip
                    )
                )

                drawLine(
                    color = Color.White.copy(alpha = 0.94f),
                    start = notch,
                    end = tip,
                    strokeWidth = 1.2.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
        }

        val glowColor = if (animatedFraction > 0.8125f) colors.danger else colors.accentHighlight
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .width((diameterDp * 0.56f).dp)
                    .height((58f * diameterScale).dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = rpmText,
                    style = KiviTypography.telemetryHero.copy(
                        fontSize = animatedFontSizeSp.sp,
                        lineHeight = (animatedFontSizeSp * 1.08f).sp,
                        letterSpacing = animatedLetterSpacingSp.sp,
                        shadow = if (numericRpm != null) {
                            Shadow(
                                color = glowColor.copy(alpha = 0.42f),
                                offset = Offset.Zero,
                                blurRadius = 18f
                            )
                        } else {
                            null
                        }
                    ),
                    color = if (numericRpm != null) colors.textPrimary else colors.textSecondary,
                    maxLines = 1,
                    softWrap = false,
                    textAlign = TextAlign.Center
                )
            }
            Text(
                text = "RPM",
                style = KiviTypography.caption,
                color = colors.textSecondary,
                maxLines = 1,
                softWrap = false
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = speedText,
                    style = KiviTypography.telemetryCompact.copy(fontSize = 18.sp),
                    color = colors.textPrimary,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = speedUnitLabel,
                    style = KiviTypography.caption,
                    color = colors.textSecondary,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

private fun DrawScope.drawSmoothGlowingArc(
    segStart: Float,
    segSweep: Float,
    strokePx: Float,
    topLeft: Offset,
    arcSize: Size,
    arcRect: android.graphics.RectF,
    glowPaint: android.graphics.Paint,
    outerBlurFilter: BlurMaskFilter,
    innerBlurFilter: BlurMaskFilter,
    baseColor: Color,
    coreHighlightColor: Color
) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        drawIntoCanvas { canvas ->
            glowPaint.style = android.graphics.Paint.Style.STROKE
            glowPaint.strokeCap = android.graphics.Paint.Cap.ROUND

            glowPaint.strokeWidth = strokePx * 1.9f
            glowPaint.color = baseColor.copy(alpha = 0.30f).toArgb()
            glowPaint.maskFilter = outerBlurFilter
            canvas.nativeCanvas.drawArc(arcRect, segStart, segSweep, false, glowPaint)

            glowPaint.strokeWidth = strokePx * 1.15f
            glowPaint.color = baseColor.copy(alpha = 0.56f).toArgb()
            glowPaint.maskFilter = innerBlurFilter
            canvas.nativeCanvas.drawArc(arcRect, segStart, segSweep, false, glowPaint)

            glowPaint.maskFilter = null
        }
    } else {
        drawArc(
            color = baseColor.copy(alpha = 0.06f),
            startAngle = segStart,
            sweepAngle = segSweep,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokePx * 2.2f, cap = StrokeCap.Round)
        )
        drawArc(
            color = baseColor.copy(alpha = 0.10f),
            startAngle = segStart,
            sweepAngle = segSweep,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokePx * 1.8f, cap = StrokeCap.Round)
        )
        drawArc(
            color = baseColor.copy(alpha = 0.16f),
            startAngle = segStart,
            sweepAngle = segSweep,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokePx * 1.45f, cap = StrokeCap.Round)
        )
        drawArc(
            color = baseColor.copy(alpha = 0.24f),
            startAngle = segStart,
            sweepAngle = segSweep,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokePx * 1.2f, cap = StrokeCap.Round)
        )
    }

    drawArc(
        color = baseColor,
        startAngle = segStart,
        sweepAngle = segSweep,
        useCenter = false,
        topLeft = topLeft,
        size = arcSize,
        style = Stroke(width = strokePx, cap = StrokeCap.Round)
    )
    drawArc(
        color = coreHighlightColor,
        startAngle = segStart,
        sweepAngle = segSweep,
        useCenter = false,
        topLeft = topLeft,
        size = arcSize,
        style = Stroke(width = strokePx * 0.28f, cap = StrokeCap.Round)
    )
}
