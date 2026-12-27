package com.lokal.music.nativeapp.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lokal.music.nativeapp.model.HomeMode
import com.lokal.music.nativeapp.ui.theme.DMMonoFontFamily
import com.lokal.music.nativeapp.ui.theme.LocalLokalPalette
import com.lokal.music.nativeapp.ui.theme.LokalSpace
import com.lokal.music.nativeapp.ui.theme.LokalTypography

/**
 * Shared Apple HIG top screen header enforcing strict 4/8 dp rhythm and consistent Title1 hierarchy.
 */
@Composable
fun LokalScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = LokalSpace.ScreenHorizontal,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val palette = LocalLokalPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = horizontalPadding, end = horizontalPadding, top = LokalSpace.Sm)
            .heightIn(min = LokalSpace.HeaderHeight),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = LokalTypography.Title1,
            color = palette.textPrimary,
            maxLines = 1,
            modifier = Modifier.weight(1f)
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(LokalSpace.Xs),
            verticalAlignment = Alignment.CenterVertically,
            content = actions
        )
    }
}

/**
 * Shared top bar glass action button: crisp 44 dp visual circle inside a 48 dp minimum accessible hit box.
 */
@Composable
fun LokalGlassCircleButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    iconSize: Dp = 20.dp,
    tint: Color? = null,
    activeTint: Boolean = false
) {
    val palette = LocalLokalPalette.current
    val bg = when {
        activeTint -> palette.accent.copy(alpha = 0.20f)
        else -> palette.surfaceCard.copy(alpha = 0.88f)
    }
    val border = when {
        activeTint -> palette.accent.copy(alpha = 0.45f)
        else -> palette.border
    }
    Box(
        modifier = modifier
            .sizeIn(minWidth = LokalSpace.TouchTarget, minHeight = LokalSpace.TouchTarget)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(bg)
                .border(1.dp, border, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint ?: if (activeTint) palette.accent else palette.textPrimary,
                modifier = Modifier.size(iconSize)
            )
        }
    }
}

/**
 * Floating glass capsule segmented selector matching Flutter's `_HomeModeSelector`,
 * with proper `Role.Tab` accessibility semantics.
 */
@Composable
fun LokalHomeModePill(
    selected: HomeMode,
    onSelect: (HomeMode) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalLokalPalette.current
    Row(
        modifier = modifier
            .height(LokalSpace.HeaderHeight)
            .clip(RoundedCornerShape(50))
            .background(palette.surfaceCard.copy(alpha = 0.90f))
            .border(1.dp, palette.border, RoundedCornerShape(50))
            .padding(LokalSpace.Xxs)
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LokalSpace.Xxs)
    ) {
        HomeMode.entries.forEach { mode ->
            val active = mode == selected
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(50))
                    .background(if (active) palette.accent else Color.Transparent)
                    .selectable(
                        selected = active,
                        role = Role.Tab,
                        onClick = { onSelect(mode) }
                    )
                    .padding(horizontal = LokalSpace.Sm),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = mode.label.uppercase(),
                    fontFamily = DMMonoFontFamily,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.6.sp,
                    color = if (active) palette.onAccent else palette.textSecondary,
                    maxLines = 1
                )
            }
        }
    }
}
