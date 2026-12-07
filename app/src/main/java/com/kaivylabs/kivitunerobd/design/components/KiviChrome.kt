package com.kaivylabs.kivitunerobd.design.components

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaivylabs.kivitunerobd.core.model.ConnectionState
import com.kaivylabs.kivitunerobd.design.i18n.LocalAppLanguage
import com.kaivylabs.kivitunerobd.design.i18n.kiviText
import com.kaivylabs.kivitunerobd.design.i18n.localizedBadgeLabel
import com.kaivylabs.kivitunerobd.design.i18n.localizedLabel
import com.kaivylabs.kivitunerobd.design.icons.KiviIcons
import com.kaivylabs.kivitunerobd.design.theme.KiviShapes
import com.kaivylabs.kivitunerobd.design.theme.KiviTheme
import com.kaivylabs.kivitunerobd.design.theme.KiviTypography
import com.kaivylabs.kivitunerobd.navigation.AppDestination
import com.kaivylabs.kivitunerobd.navigation.WindowWidthTier
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
fun KiviTopHeader(
    connectionState: ConnectionState,
    activeVehicleLabel: String?,
    widthTier: WindowWidthTier,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    isSimulated: Boolean = false
) {
    val colors = KiviTheme.colors
    val isExpanded = widthTier == WindowWidthTier.EXPANDED
    val headerHeight = if (isExpanded) 72.dp else 64.dp
    var timeText by remember {
        mutableStateOf(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()))
    }
    LaunchedEffect(isExpanded) {
        if (!isExpanded) return@LaunchedEffect
        val formatter = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) {
            timeText = formatter.format(Date())
            delay(30_000L)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.background.copy(alpha = 0.94f))
    ) {
        Spacer(
            modifier = Modifier
                .fillMaxWidth()
                .stableStatusBarsPadding()
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(headerHeight)
                .padding(horizontal = if (isExpanded) 24.dp else 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(KiviShapes.Small)
                        .background(Color(0xFF0A0D12))
                        .border(1.dp, Color(0xFF243044), KiviShapes.Small),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        imageVector = KiviIcons.BrandK,
                        contentDescription = null,
                        modifier = Modifier.size(26.dp)
                    )
                }

                Text(
                    text = "kiviTunerOBD",
                    style = KiviTypography.brandTitle,
                    color = colors.textPrimary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )

                ConnectionBadge(
                    connectionState = connectionState,
                    isSimulated = isSimulated
                )
            }

            if (isExpanded) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = KiviIcons.CarFront,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = activeVehicleLabel ?: kiviText("No vehicle selected", "Belum ada kendaraan"),
                        style = KiviTypography.body,
                        color = colors.textSecondary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = timeText,
                        style = KiviTypography.telemetryCompact,
                        color = colors.textSecondary
                    )
                }
            } else {
                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = KiviIcons.Settings,
                        contentDescription = kiviText("Open settings", "Buka pengaturan"),
                        tint = colors.textSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ConnectionBadge(
    connectionState: ConnectionState,
    isSimulated: Boolean
) {
    val colors = KiviTheme.colors
    val language = LocalAppLanguage.current
    val dotColor = when {
        isSimulated && connectionState != ConnectionState.Disconnected -> colors.warning
        connectionState is ConnectionState.SessionReady -> colors.success
        connectionState is ConnectionState.VehicleBusDetected ||
            connectionState is ConnectionState.AdapterInitialized ||
            connectionState is ConnectionState.AdapterConnected ||
            connectionState is ConnectionState.Connecting -> colors.warning
        connectionState is ConnectionState.Error -> colors.danger
        else -> colors.textSecondary
    }
    val label = if (isSimulated && connectionState != ConnectionState.Disconnected) {
        kiviText("SIMULATED", "SIMULASI")
    } else {
        connectionState.localizedBadgeLabel(language)
    }

    Row(
        modifier = Modifier
            .clip(KiviShapes.Pill)
            .background(colors.surface)
            .border(1.dp, colors.border, KiviShapes.Pill)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Text(
            text = label,
            style = KiviTypography.caption,
            color = colors.textPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Floating full-rounded (pill) glassmorphism bottom navigation bar with a progressive
 * real backdrop blur and smooth dark bottom gradient veil.
 */
@Composable
fun KiviBottomNavigation(
    currentDestination: AppDestination,
    widthTier: WindowWidthTier,
    onSelect: (AppDestination) -> Unit,
    modifier: Modifier = Modifier,
    backdropLayer: GraphicsLayer? = null,
    hasSettingsBadge: Boolean = false
) {
    val colors = KiviTheme.colors
    val isExpanded = widthTier == WindowWidthTier.EXPANDED
    val horizontalMargin = if (isExpanded) 28.dp else 10.dp
    val bottomMargin = if (isExpanded) 10.dp else 8.dp
    val barHeight = if (isExpanded) 60.dp else 56.dp

    val hasHardwareBackdropBlur = backdropLayer != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val glassSurfaceBrush = Brush.verticalGradient(
        colors = listOf(
            colors.navSurface.copy(alpha = if (hasHardwareBackdropBlur) 0.78f else 0.92f),
            colors.surface.copy(alpha = if (hasHardwareBackdropBlur) 0.88f else 0.97f)
        )
    )
    val glassRimBrush = Brush.verticalGradient(
        colors = listOf(
            colors.navBorder.copy(alpha = 0.88f),
            colors.border.copy(alpha = 0.90f)
        )
    )

    Box(modifier = modifier.fillMaxWidth()) {
        val layer = backdropLayer
        if (layer != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clipToBounds()
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        drawRect(
                            brush = Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.00f to Color.Transparent,
                                    0.16f to Color.Black.copy(alpha = 0.55f),
                                    0.38f to Color.Black.copy(alpha = 0.95f),
                                    1.00f to Color.Black
                                )
                            ),
                            blendMode = BlendMode.DstIn
                        )
                    }
            ) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .blur(radius = 26.dp, edgeTreatment = BlurredEdgeTreatment.Rectangle)
                        .drawBehind {
                            if (layer.size.width > 0 && layer.size.height > 0) {
                                val offsetY = (layer.size.height.toFloat() - size.height)
                                    .coerceAtLeast(0f)
                                translate(left = 0f, top = -offsetY) {
                                    drawLayer(layer)
                                }
                            }
                        }
                )
            }
        }

        // Progressive bottom dark gradient veil letting the frosted blur show through gently above the bottom edge.
        val veilBrush = if (hasHardwareBackdropBlur) {
            Brush.verticalGradient(
                colorStops = arrayOf(
                    0.00f to Color.Transparent,
                    0.22f to colors.background.copy(alpha = 0.14f),
                    0.48f to colors.background.copy(alpha = 0.42f),
                    0.74f to colors.background.copy(alpha = 0.74f),
                    0.90f to colors.background.copy(alpha = 0.92f),
                    1.00f to colors.background.copy(alpha = 0.99f)
                )
            )
        } else {
            Brush.verticalGradient(
                colorStops = arrayOf(
                    0.00f to Color.Transparent,
                    0.35f to colors.background.copy(alpha = 0.58f),
                    0.70f to colors.background.copy(alpha = 0.88f),
                    1.00f to colors.background
                )
            )
        }
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(veilBrush)
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .stableNavigationBarsPadding()
                .padding(start = horizontalMargin, end = horizontalMargin, top = 34.dp, bottom = bottomMargin)
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(barHeight)
                    .clip(CircleShape)
                    .background(glassSurfaceBrush)
                    .border(1.dp, glassRimBrush, CircleShape)
                    .padding(horizontal = 4.dp, vertical = 4.dp)
            ) {
                val destinations = AppDestination.entries
                val selectedIndex = destinations.indexOf(currentDestination).coerceAtLeast(0)
                val gap = 2.dp
                val activeWeight = if (isExpanded) 1.12f else 1.36f
                val inactiveWeight = if (isExpanded) 0.97f else 0.91f
                val totalWeight = activeWeight + (destinations.size - 1) * inactiveWeight
                val usableWidth = (maxWidth - gap * (destinations.size - 1)).coerceAtLeast(0.dp)
                val activeWidth = usableWidth * (activeWeight / totalWeight)
                val inactiveWidth = usableWidth * (inactiveWeight / totalWeight)
                val targetOffsetX = (inactiveWidth + gap) * selectedIndex

                val springSpecDp = spring<Dp>(
                    dampingRatio = 0.82f,
                    stiffness = Spring.StiffnessMediumLow
                )
                val springSpecFloat = spring<Float>(
                    dampingRatio = 0.82f,
                    stiffness = Spring.StiffnessMediumLow
                )
                val animatedOffsetX by animateDpAsState(
                    targetValue = targetOffsetX,
                    animationSpec = springSpecDp,
                    label = "navCapsuleOffset"
                )

                Box(
                    modifier = Modifier
                        .offset { IntOffset(animatedOffsetX.roundToPx(), 0) }
                        .width(activeWidth)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    colors.accent.copy(alpha = 0.30f),
                                    colors.accent.copy(alpha = 0.16f)
                                )
                            )
                        )
                        .border(1.dp, colors.accentHighlight.copy(alpha = 0.48f), CircleShape)
                )

                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    destinations.forEach { destination ->
                        val isSelected = destination == currentDestination
                        val animatedWeight by animateFloatAsState(
                            targetValue = if (isSelected) activeWeight else inactiveWeight,
                            animationSpec = springSpecFloat,
                            label = "navWeight_${destination.route}"
                        )
                        BottomNavItem(
                            destination = destination,
                            icon = iconForDestination(destination),
                            selected = isSelected,
                            horizontalLayout = isExpanded,
                            showBadge = hasSettingsBadge && destination == AppDestination.SETTINGS,
                            onClick = { onSelect(destination) },
                            modifier = Modifier
                                .weight(animatedWeight)
                                .fillMaxHeight()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BottomNavItem(
    destination: AppDestination,
    icon: ImageVector,
    selected: Boolean,
    horizontalLayout: Boolean,
    showBadge: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    val label = destination.localizedLabel(LocalAppLanguage.current)
    var isFocused by remember { mutableStateOf(false) }
    val itemBorder = if (isFocused) colors.accentHighlight else Color.Transparent
    val iconTint by animateColorAsState(
        targetValue = if (selected) colors.accentHighlight else colors.navInactive,
        animationSpec = tween(durationMillis = 180),
        label = "navIconTint"
    )
    val labelTint by animateColorAsState(
        targetValue = if (selected) colors.navActiveText else colors.navInactive,
        animationSpec = tween(durationMillis = 180),
        label = "navLabelTint"
    )

    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(Color.Transparent)
            .border(1.dp, itemBorder, CircleShape)
            .onFocusChanged { isFocused = it.isFocused }
            .focusable()
            .semantics {
                this.selected = selected
                this.contentDescription = label
            }
            .clickable(role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (horizontalLayout) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.padding(horizontal = 8.dp)
            ) {
                Box {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(18.dp)
                    )
                    if (showBadge) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(colors.accentHighlight)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = label,
                    style = KiviTypography.navLabel,
                    color = labelTint,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.padding(horizontal = if (selected) 6.dp else 2.dp)
            ) {
                Box {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(17.dp)
                    )
                    if (showBadge) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(colors.accentHighlight)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(1.dp))
                Text(
                    text = label,
                    style = KiviTypography.navLabel.copy(
                        fontSize = if (selected) 10.sp else 9.5.sp,
                        lineHeight = 12.sp,
                        letterSpacing = 0.sp
                    ),
                    color = labelTint,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Full-screen layout wrapper for secondary detail/tool screens with a dedicated back header.
 */
@Composable
fun KiviSubpageScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    scrollable: Boolean = true,
    trailingAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = KiviTheme.colors
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .stableStatusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = KiviIcons.ArrowLeft,
                    contentDescription = kiviText("Back", "Kembali"),
                    tint = colors.textPrimary,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = KiviTypography.screenTitle,
                    color = colors.textPrimary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = KiviTypography.caption,
                        color = colors.textSecondary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            trailingAction?.invoke()
        }

        val bodyModifier = if (scrollable) {
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        } else {
            Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        }
        Column(
            modifier = bodyModifier,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            content()
            Spacer(
                modifier = Modifier
                    .stableNavigationBarsPadding()
                    .height(82.dp)
            )
        }
    }
}

private class InsetLatch(var px: Int)

/**
 * Latches the positive status bar + cutout top inset per screen orientation so transient zero-insets
 * from system chooser/share overlays never collapse or shift top chrome upward.
 */
@Composable
fun Modifier.stableStatusBarsPadding(): Modifier {
    val density = LocalDensity.current
    val orientation = LocalConfiguration.current.orientation
    val liveTopPx = maxOf(
        WindowInsets.statusBars.getTop(density),
        WindowInsets.displayCutout.getTop(density)
    )
    val latch = remember(orientation) { InsetLatch(liveTopPx) }
    if (liveTopPx > 0) {
        latch.px = liveTopPx
    }
    val topDp = with(density) { latch.px.coerceAtLeast(liveTopPx).toDp() }
    return padding(top = topDp)
}

/**
 * Latches the positive bottom navigation bar inset per orientation to avoid vertical jitter when
 * system share sheets temporarily alter window insets.
 */
@Composable
fun Modifier.stableNavigationBarsPadding(): Modifier {
    val density = LocalDensity.current
    val orientation = LocalConfiguration.current.orientation
    val liveBottomPx = WindowInsets.navigationBars.getBottom(density)
    val latch = remember(orientation) { InsetLatch(liveBottomPx) }
    if (liveBottomPx > 0) {
        latch.px = liveBottomPx
    }
    val bottomDp = with(density) { latch.px.coerceAtLeast(liveBottomPx).toDp() }
    return padding(bottom = bottomDp)
}

private fun iconForDestination(destination: AppDestination): ImageVector = when (destination) {
    AppDestination.DIAGNOSTICS -> KiviIcons.Stethoscope
    AppDestination.LIVE_DATA -> KiviIcons.Activity
    AppDestination.DASHBOARD -> KiviIcons.Home
    AppDestination.VEHICLE -> KiviIcons.CarFront
    AppDestination.SETTINGS -> KiviIcons.Settings
}
