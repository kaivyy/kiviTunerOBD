package com.kaivylabs.kivitunerobd.design.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaivylabs.kivitunerobd.design.theme.KiviShapes
import com.kaivylabs.kivitunerobd.design.theme.KiviTheme
import com.kaivylabs.kivitunerobd.design.theme.KiviTypography

@Composable
fun KiviPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    compact: Boolean = true,
    pill: Boolean = true
) {
    val colors = KiviTheme.colors
    val buttonHeight = if (compact) 38.dp else 48.dp
    val buttonShape = if (pill) CircleShape else KiviShapes.Small
    val horizontalPad = 14.dp
    val labelStyle = if (compact) {
        KiviTypography.caption.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
    } else {
        KiviTypography.cardTitle
    }
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.accent,
            contentColor = colors.onAccent,
            disabledContainerColor = if (loading) colors.accent.copy(alpha = 0.72f) else colors.surfaceSecondary,
            disabledContentColor = if (loading) colors.onAccent.copy(alpha = 0.92f) else colors.textSecondary
        ),
        shape = buttonShape,
        contentPadding = PaddingValues(horizontal = horizontalPad, vertical = 0.dp),
        modifier = modifier.height(buttonHeight)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    color = colors.onAccent.copy(alpha = 0.92f),
                    strokeWidth = 2.dp
                )
            }
            Text(
                text = text,
                style = labelStyle,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun KiviSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    compact: Boolean = true,
    pill: Boolean = true
) {
    val colors = KiviTheme.colors
    val buttonHeight = if (compact) 38.dp else 48.dp
    val buttonShape = if (pill) CircleShape else KiviShapes.Small
    val horizontalPad = 14.dp
    val labelStyle = if (compact) {
        KiviTypography.caption.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
    } else {
        KiviTypography.cardTitle
    }
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = buttonShape,
        border = BorderStroke(
            width = 1.dp,
            color = if (enabled) colors.controlBorder else colors.border.copy(alpha = 0.6f)
        ),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = Color.Transparent,
            contentColor = colors.accentHighlight,
            disabledContainerColor = Color.Transparent,
            disabledContentColor = colors.textSecondary.copy(alpha = 0.65f)
        ),
        contentPadding = PaddingValues(horizontal = horizontalPad, vertical = 0.dp),
        modifier = modifier.height(buttonHeight)
    ) {
        Text(
            text = text,
            style = labelStyle,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun KiviDangerButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    compact: Boolean = true,
    pill: Boolean = true
) {
    val colors = KiviTheme.colors
    val buttonHeight = if (compact) 38.dp else 48.dp
    val buttonShape = if (pill) CircleShape else KiviShapes.Small
    val horizontalPad = 14.dp
    val labelStyle = if (compact) {
        KiviTypography.caption.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
    } else {
        KiviTypography.cardTitle
    }
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.danger,
            contentColor = colors.onAccent,
            disabledContainerColor = colors.danger.copy(alpha = 0.35f),
            disabledContentColor = colors.onAccent.copy(alpha = 0.65f)
        ),
        shape = buttonShape,
        contentPadding = PaddingValues(horizontal = horizontalPad, vertical = 0.dp),
        modifier = modifier.height(buttonHeight)
    ) {
        Text(
            text = text,
            style = labelStyle,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun KiviDangerOutlineButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    compact: Boolean = true,
    pill: Boolean = true
) {
    val colors = KiviTheme.colors
    val buttonHeight = if (compact) 38.dp else 48.dp
    val buttonShape = if (pill) CircleShape else KiviShapes.Small
    val horizontalPad = 14.dp
    val labelStyle = if (compact) {
        KiviTypography.caption.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
    } else {
        KiviTypography.cardTitle
    }
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = buttonShape,
        border = BorderStroke(1.dp, if (enabled) colors.danger.copy(alpha = 0.65f) else colors.border),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = Color.Transparent,
            contentColor = colors.danger,
            disabledContainerColor = Color.Transparent,
            disabledContentColor = colors.textSecondary.copy(alpha = 0.65f)
        ),
        contentPadding = PaddingValues(horizontal = horizontalPad, vertical = 0.dp),
        modifier = modifier.height(buttonHeight)
    ) {
        Text(
            text = text,
            style = labelStyle,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}
