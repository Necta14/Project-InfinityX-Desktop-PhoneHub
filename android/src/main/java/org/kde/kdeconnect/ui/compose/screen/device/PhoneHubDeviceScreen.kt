/*
 * SPDX-FileCopyrightText: 2026 Phone Hub
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */

package org.kde.kdeconnect.ui.compose.screen.device

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.kde.kdeconnect.extensions.safeDrawingBottomPadding
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect_tp.R

/** Icon for a laptop command, guessed from what it runs (Phone Hub presets first) */
fun laptopCommandIcon(command: String): ImageVector {
    val c = command.lowercase()
    return when {
        "screenshot" in c || "grim" in c -> Icons.Filled.Share
        "screen-off" in c || "dpms" in c && "disable" in c -> Icons.Filled.Clear
        "screen-on" in c -> Icons.Filled.Star
        "suspend" in c || "poweroff" in c || "shutdown" in c -> Icons.AutoMirrored.Filled.ExitToApp
        "dnd" in c -> Icons.Filled.Notifications
        "fan" in c -> Icons.Filled.Refresh
        "media" in c || "playerctl" in c -> Icons.Filled.PlayArrow
        "lock" in c -> Icons.Filled.Lock
        else -> Icons.Filled.Build
    }
}

/** One tile in the quick actions grid */
data class HubAction(
    val label: String,
    @param:DrawableRes val iconRes: Int? = null,
    val icon: ImageVector? = null,
    val emphasized: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * Phone Hub home for a paired, reachable computer (Material 3 Expressive):
 * hero card with a laptop drawn in the dynamic colors, live status, quick actions grid,
 * and the plugins that still need permissions.
 */
@Composable
fun PhoneHubDeviceScreen(
    deviceName: String,
    batteryCharge: Int?,
    batteryCharging: Boolean,
    isLocked: Boolean?,
    actions: List<HubAction>,
    laptopCommands: List<HubAction>,
    pluginsNeedPermissions: List<Plugin>,
    pluginsNeedOptionalPermissions: List<Plugin>,
    actionNeedPermissions: (Plugin) -> Unit,
    actionNeedOptionalPermissions: (Plugin) -> Unit,
) {
    val bottomPadding = safeDrawingBottomPadding().calculateBottomPadding()

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomPadding + 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HeroCard(
                deviceName = deviceName,
                batteryCharge = batteryCharge,
                batteryCharging = batteryCharging,
                isLocked = isLocked,
            )

            SectionTitle(stringResource(R.string.phonehub_quick_actions))
            ActionGrid(actions = actions)

            FilesStatus()

            // Commands defined on the laptop (KDE Connect "Run command"), one tap each
            if (laptopCommands.isNotEmpty()) {
                SectionTitle(stringResource(R.string.phonehub_on_laptop))
                ActionGrid(actions = laptopCommands)
            }

            if (pluginsNeedPermissions.isNotEmpty()) {
                SectionTitle(stringResource(R.string.plugins_need_permission))
                PermissionList(plugins = pluginsNeedPermissions, onClick = actionNeedPermissions)
            }
            if (pluginsNeedOptionalPermissions.isNotEmpty()) {
                SectionTitle(stringResource(R.string.plugins_need_optional_permission))
                PermissionList(plugins = pluginsNeedOptionalPermissions, onClick = actionNeedOptionalPermissions)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun HeroCard(
    deviceName: String,
    batteryCharge: Int?,
    batteryCharging: Boolean,
    isLocked: Boolean?,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(36.dp),
        color = cs.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp),
                contentAlignment = Alignment.Center,
            ) {
                // Slowly turning cookie behind the laptop
                val transition = rememberInfiniteTransition(label = "hero")
                val rotation by transition.animateFloat(
                    initialValue = 0f,
                    targetValue = 360f,
                    animationSpec = infiniteRepeatable(tween(durationMillis = 30000, easing = LinearEasing)),
                    label = "heroRotation",
                )
                val cookie = MaterialShapes.Cookie12Sided.toShape()
                Box(
                    modifier = Modifier
                        .size(196.dp)
                        .graphicsLayer { rotationZ = rotation }
                        .clip(cookie)
                        .background(cs.primaryContainer)
                )
                LaptopIllustration(
                    modifier = Modifier
                        .width(240.dp)
                        .height(156.dp),
                    locked = isLocked == true,
                )
            }

            Spacer(Modifier.height(12.dp))
            Text(
                text = deviceName,
                style = MaterialTheme.typography.headlineMedium,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusChip(
                    text = stringResource(R.string.phonehub_connected),
                    dot = cs.primary,
                    container = cs.secondaryContainer,
                    content = cs.onSecondaryContainer,
                )
                if (batteryCharge != null) {
                    StatusChip(
                        text = if (batteryCharging) {
                            stringResource(R.string.phonehub_battery_charging, batteryCharge)
                        } else {
                            stringResource(R.string.phonehub_battery, batteryCharge)
                        },
                        dot = if (batteryCharge <= 15 && !batteryCharging) cs.error else cs.tertiary,
                        container = cs.surfaceContainerHighest,
                        content = cs.onSurfaceVariant,
                    )
                }
                if (isLocked == true) {
                    StatusChip(
                        text = stringResource(R.string.phonehub_locked),
                        dot = cs.outline,
                        container = cs.surfaceContainerHighest,
                        content = cs.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** A laptop drawn in the theme's colors: dark lid, gradient desktop with windows, aluminium deck */
@Composable
private fun LaptopIllustration(modifier: Modifier, locked: Boolean) {
    val cs = MaterialTheme.colorScheme
    val bezel = Color(0xFF16161A)
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val lidW = w * 0.80f
        val lidH = h * 0.80f
        val lidLeft = (w - lidW) / 2f

        // Lid and display
        drawRoundRect(
            color = bezel,
            topLeft = Offset(lidLeft, 0f),
            size = Size(lidW, lidH),
            cornerRadius = CornerRadius(14.dp.toPx()),
        )
        val inset = 7.dp.toPx()
        val dl = lidLeft + inset
        val dt = inset
        val dw = lidW - 2 * inset
        val dh = lidH - 2 * inset
        drawRoundRect(
            brush = Brush.linearGradient(
                colors = listOf(cs.primary, cs.tertiary),
                start = Offset(dl, dt),
                end = Offset(dl + dw, dt + dh),
            ),
            topLeft = Offset(dl, dt),
            size = Size(dw, dh),
            cornerRadius = CornerRadius(7.dp.toPx()),
        )
        // Top bar of the shell
        drawRoundRect(
            color = cs.surface.copy(alpha = 0.55f),
            topLeft = Offset(dl + dw * 0.04f, dt + dh * 0.05f),
            size = Size(dw * 0.92f, dh * 0.09f),
            cornerRadius = CornerRadius(dh),
        )
        if (locked) {
            // Lock screen: a big clock-like disc
            drawCircle(
                color = cs.surface.copy(alpha = 0.85f),
                radius = dh * 0.2f,
                center = Offset(dl + dw / 2f, dt + dh * 0.58f),
            )
            drawCircle(
                color = cs.primary,
                radius = dh * 0.06f,
                center = Offset(dl + dw / 2f, dt + dh * 0.58f),
            )
        } else {
            val r = CornerRadius(5.dp.toPx())
            drawRoundRect(
                color = cs.surfaceContainerHighest.copy(alpha = 0.95f),
                topLeft = Offset(dl + dw * 0.07f, dt + dh * 0.24f),
                size = Size(dw * 0.52f, dh * 0.62f),
                cornerRadius = r,
            )
            drawRoundRect(
                color = cs.secondaryContainer.copy(alpha = 0.96f),
                topLeft = Offset(dl + dw * 0.63f, dt + dh * 0.24f),
                size = Size(dw * 0.30f, dh * 0.29f),
                cornerRadius = r,
            )
            drawRoundRect(
                color = cs.tertiaryContainer.copy(alpha = 0.96f),
                topLeft = Offset(dl + dw * 0.63f, dt + dh * 0.57f),
                size = Size(dw * 0.30f, dh * 0.29f),
                cornerRadius = r,
            )
            // A few "text lines" in the big window
            for (i in 0 until 3) {
                drawRoundRect(
                    color = cs.onSurfaceVariant.copy(alpha = 0.35f),
                    topLeft = Offset(dl + dw * 0.11f, dt + dh * (0.34f + i * 0.12f)),
                    size = Size(dw * (0.40f - i * 0.08f), dh * 0.05f),
                    cornerRadius = CornerRadius(dh),
                )
            }
        }
        // Camera
        drawCircle(color = Color(0xFF3A3A40), radius = 1.8.dp.toPx(), center = Offset(w / 2f, inset / 2f))

        // Deck: wider than the lid, rounded at the bottom
        val deckTop = lidH
        val deckRect = RoundRect(
            left = w * 0.02f,
            top = deckTop,
            right = w * 0.98f,
            bottom = h,
            topLeftCornerRadius = CornerRadius(2.dp.toPx()),
            topRightCornerRadius = CornerRadius(2.dp.toPx()),
            bottomLeftCornerRadius = CornerRadius(14.dp.toPx()),
            bottomRightCornerRadius = CornerRadius(14.dp.toPx()),
        )
        drawPath(path = Path().apply { addRoundRect(deckRect) }, color = cs.outline)
        // Opening notch
        drawRoundRect(
            color = cs.outlineVariant,
            topLeft = Offset(w / 2f - w * 0.09f, deckTop),
            size = Size(w * 0.18f, (h - deckTop) * 0.42f),
            cornerRadius = CornerRadius(4.dp.toPx()),
        )
    }
}

@Composable
private fun StatusChip(text: String, dot: Color, container: Color, content: Color) {
    Surface(shape = CircleShape, color = container) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dot)
            )
            Text(text = text, style = MaterialTheme.typography.labelLarge, color = content)
        }
    }
}

/** The phone's storage as a place in the laptop's file manager: on by itself while connected. */
@Composable
private fun FilesStatus() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val ready = org.kde.kdeconnect.phonehub.PhoneFtp.hasCredentials(context)
    val running = org.kde.kdeconnect.phonehub.PhoneFtp.isRunning
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(
                text = if (running) "Files on the laptop · active" else "Files on the laptop",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = when {
                    running -> "The phone's storage shows up as 'Phone' in the laptop's File Manager while the laptop is connected."
                    ready -> "Starts on its own when the laptop is connected."
                    else -> "Tap 'Phone' once in the laptop's File Manager; after that it stays on by itself."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 8.dp, top = 8.dp),
    )
}

@Composable
private fun ActionGrid(actions: List<HubAction>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        actions.chunked(2).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { action ->
                    ActionTile(action = action, modifier = Modifier.weight(1f))
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** Tonal tile; its corners tighten while pressed (Material 3 Expressive shape morph) */
@Composable
private fun ActionTile(action: HubAction, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val corner by animateDpAsState(targetValue = if (pressed) 12.dp else 28.dp, label = "tileCorner")
    val container = if (action.emphasized) cs.primaryContainer else cs.surfaceContainerHigh
    val content = if (action.emphasized) cs.onPrimaryContainer else cs.onSurface
    val iconContainer = if (action.emphasized) cs.primary else cs.secondaryContainer
    val iconContent = if (action.emphasized) cs.onPrimary else cs.onSecondaryContainer

    Surface(
        onClick = action.onClick,
        shape = RoundedCornerShape(corner),
        color = container,
        contentColor = content,
        interactionSource = interaction,
        modifier = modifier.height(108.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(iconContainer),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    action.icon != null -> Icon(action.icon, contentDescription = null, tint = iconContent)
                    action.iconRes != null -> Icon(painterResource(action.iconRes), contentDescription = null, tint = iconContent)
                }
            }
            Text(
                text = action.label,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PermissionList(plugins: List<Plugin>, onClick: (Plugin) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        plugins.forEachIndexed { index, plugin ->
            val first = index == 0
            val last = index == plugins.lastIndex
            Surface(
                onClick = { onClick(plugin) },
                shape = RoundedCornerShape(
                    topStart = if (first) 24.dp else 6.dp,
                    topEnd = if (first) 24.dp else 6.dp,
                    bottomStart = if (last) 24.dp else 6.dp,
                    bottomEnd = if (last) 24.dp else 6.dp,
                ),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
                    Text(text = plugin.displayName, style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = plugin.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
