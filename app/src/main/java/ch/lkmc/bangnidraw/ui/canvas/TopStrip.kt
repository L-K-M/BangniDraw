package ch.lkmc.bangnidraw.ui.canvas

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import ch.lkmc.bangnidraw.R
import ch.lkmc.bangnidraw.engine.core.ColorText
import ch.lkmc.bangnidraw.engine.core.CanvasPanel
import ch.lkmc.bangnidraw.engine.core.CompositionGuideVisibility
import ch.lkmc.bangnidraw.engine.core.Hand
import ch.lkmc.bangnidraw.engine.core.HapticsMode
import ch.lkmc.bangnidraw.engine.core.LayoutSpec
import ch.lkmc.bangnidraw.ui.common.InfoDialog

/** The Canvas's six persistent actions, mirrored as two handed clusters. */
@Composable
internal fun TopStrip(
    layout: LayoutSpec,
    undoAvailability: ActionAvailability,
    redoAvailability: ActionAvailability,
    activeLayer: Int,
    brushColor: Int,
    openPanel: CanvasPanel?,
    hapticsMode: HapticsMode,
    onBack: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onUndoLongPress: () -> Unit,
    onRedoLongPress: () -> Unit,
    onLayers: () -> Unit,
    onColor: () -> Unit,
    onColorLongPress: () -> Unit,
    recentPaletteFocusRequester: FocusRequester,
    onShare: () -> Unit,
    onExportPng: () -> Unit,
    onExportJpeg: () -> Unit,
    onFocus: () -> Unit,
    onRename: () -> Unit,
    onTracingReference: () -> Unit,
    guideVisibility: CompositionGuideVisibility,
    onToggleGuides: () -> Unit,
    onSettings: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val navigation: @Composable () -> Unit = {
        NavigationCluster(
            undoAvailability,
            redoAvailability,
            hapticsMode,
            onBack,
            onUndo,
            onRedo,
            onUndoLongPress,
            onRedoLongPress,
        )
    }
    // One token for the strip and its badge ring: the ring "cuts out" the
    // badge against the strip, so the two must always agree.
    val stripBackground = MaterialTheme.colorScheme.surfaceContainer
    val tools: @Composable () -> Unit = {
        ToolCluster(
            activeLayer,
            brushColor,
            openPanel,
            stripBackground,
            hapticsMode,
            onLayers,
            onColor,
            onColorLongPress,
            recentPaletteFocusRequester,
            onShare,
            onExportPng,
            onExportJpeg,
            onFocus,
            onRename,
            onTracingReference,
            guideVisibility,
            onToggleGuides,
            onSettings,
        )
    }

    Surface(
        color = stripBackground,
        tonalElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .height(STRIP_HEIGHT),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (layout.railSide == Hand.RIGHT) {
                navigation()
                Spacer(Modifier.weight(1f))
                tools()
            } else {
                tools()
                Spacer(Modifier.weight(1f))
                navigation()
            }
        }
    }
}

@Composable
private fun NavigationCluster(
    undoAvailability: ActionAvailability,
    redoAvailability: ActionAvailability,
    hapticsMode: HapticsMode,
    onBack: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onUndoLongPress: () -> Unit,
    onRedoLongPress: () -> Unit,
) {
    val view = LocalView.current
    val undoEnabled = undoAvailability == ActionAvailability.ENABLED
    val redoEnabled = redoAvailability == ActionAvailability.ENABLED
    val iconColor = LocalContentColor.current
    val unavailableText = stringResource(R.string.cd_unavailable)
    val readoutLabel = stringResource(R.string.cd_history_readout)
    Row(horizontalArrangement = Arrangement.Start) {
        IconButton(onClick = onBack) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.canvas_back),
            )
        }
        // Long-press = the §3.1 readout: how deep the undo history is and
        // how close to the cap. combinedClickable keeps tap and long-press
        // mutually exclusive — checking the budget never costs a stroke —
        // and the node stays enabled either way, so the readout also works
        // with nothing to undo (the click itself is gated below).
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(ICON_BUTTON)
                .clip(CircleShape)
                .combinedClickable(
                    role = Role.Button,
                    onLongClickLabel = readoutLabel,
                    onClick = {
                        if (!undoEnabled) return@combinedClickable
                        if (hapticsMode == HapticsMode.ENABLED) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        onUndo()
                    },
                    onLongClick = {
                        if (hapticsMode == HapticsMode.ENABLED) {
                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        }
                        onUndoLongPress()
                    },
                )
                // The node stays enabled so the long-press readout works with
                // nothing to undo; the state says why a tap does nothing.
                .semantics {
                    if (!undoEnabled) stateDescription = unavailableText
                },
        ) {
            Icon(
                Icons.AutoMirrored.Filled.Undo,
                contentDescription = stringResource(R.string.canvas_undo),
                tint = if (undoEnabled) iconColor else iconColor.copy(alpha = DISABLED_ALPHA),
            )
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(ICON_BUTTON)
                .clip(CircleShape)
                .combinedClickable(
                    role = Role.Button,
                    onLongClickLabel = readoutLabel,
                    onClick = {
                        if (!redoEnabled) return@combinedClickable
                        if (hapticsMode == HapticsMode.ENABLED) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        onRedo()
                    },
                    onLongClick = {
                        if (hapticsMode == HapticsMode.ENABLED) {
                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        }
                        onRedoLongPress()
                    },
                )
                // Same shape as undo: the node stays enabled so the readout
                // works with nothing to redo; the state explains a dead tap.
                .semantics {
                    if (!redoEnabled) stateDescription = unavailableText
                },
        ) {
            Icon(
                Icons.AutoMirrored.Filled.Redo,
                contentDescription = stringResource(R.string.canvas_redo),
                tint = if (redoEnabled) iconColor else iconColor.copy(alpha = DISABLED_ALPHA),
            )
        }
    }
}

@Composable
private fun ToolCluster(
    activeLayer: Int,
    brushColor: Int,
    openPanel: CanvasPanel?,
    stripBackground: Color,
    hapticsMode: HapticsMode,
    onLayers: () -> Unit,
    onColor: () -> Unit,
    onColorLongPress: () -> Unit,
    recentPaletteFocusRequester: FocusRequester,
    onShare: () -> Unit,
    onExportPng: () -> Unit,
    onExportJpeg: () -> Unit,
    onFocus: () -> Unit,
    onRename: () -> Unit,
    onTracingReference: () -> Unit,
    guideVisibility: CompositionGuideVisibility,
    onToggleGuides: () -> Unit,
    onSettings: (() -> Unit)?,
) {
    val view = LocalView.current
    Row(horizontalArrangement = Arrangement.End) {
        Box(contentAlignment = Alignment.BottomEnd) {
            IconButton(onClick = onLayers) {
                Icon(
                    Icons.Filled.Layers,
                    contentDescription = stringResource(R.string.layers_title),
                    tint = if (openPanel == CanvasPanel.LAYERS) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
            }
            // Count badge: inset from the icon's corner and ringed in the
            // strip's surface colour, so a two-digit count reads as a badge
            // instead of growing over the glyph.
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(BADGE_RADIUS),
                modifier = Modifier
                    .padding(BADGE_INSET)
                    .border(
                        width = BADGE_RING,
                        color = stripBackground,
                        shape = RoundedCornerShape(BADGE_RADIUS),
                    ),
            ) {
                Text(
                    text = activeLayer.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }
        }
        val colorDescription = stringResource(
            R.string.cd_color,
            ColorText.hex(brushColor),
        )
        val quickPaletteLabel = stringResource(R.string.cd_quick_palette)
        // Long-press = the quick palette: the last colours painted with,
        // without opening the colour panel. combinedClickable keeps tap and
        // long-press mutually exclusive — releasing after a long press must
        // not also open the panel over the popover. Its built-in LongPress
        // haptic knows nothing of the app's HapticsMode, so the provider
        // silences it for haptics-off users.
        CompositionLocalProvider(
            LocalHapticFeedback provides if (hapticsMode == HapticsMode.ENABLED) {
                LocalHapticFeedback.current
            } else {
                NoOpHapticFeedback
            },
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(ICON_BUTTON)
                    .focusRequester(recentPaletteFocusRequester)
                    .combinedClickable(
                        onClick = onColor,
                        onLongClickLabel = quickPaletteLabel,
                        onLongClick = { onColorLongPress() },
                    )
                    .semantics {
                        role = Role.Button
                        contentDescription = colorDescription
                    },
            ) {
                Box(
                    modifier = Modifier
                        .size(COLOR_SWATCH)
                        .border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outline,
                            shape = RoundedCornerShape(COLOR_RADIUS),
                        ),
                ) {
                    Canvas(Modifier.size(COLOR_SWATCH)) { drawRect(Color(brushColor)) }
                }
            }
        }
        OverflowMenu(
            onShare,
            onExportPng,
            onExportJpeg,
            onFocus,
            onRename,
            onTracingReference,
            guideVisibility,
            onToggleGuides,
            onSettings,
        )
    }
}

@Composable
private fun OverflowMenu(
    onShare: () -> Unit,
    onExportPng: () -> Unit,
    onExportJpeg: () -> Unit,
    onFocus: () -> Unit,
    onRename: () -> Unit,
    onTracingReference: () -> Unit,
    guideVisibility: CompositionGuideVisibility,
    onToggleGuides: () -> Unit,
    onSettings: (() -> Unit)?,
) {
    var open by remember { mutableStateOf(false) }
    // The dialog is saveable (a rotation must not dismiss it); the menu
    // stays transient like every platform menu.
    var showHelp by rememberSaveable { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(
                Icons.Filled.MoreVert,
                contentDescription = stringResource(R.string.canvas_more),
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            OverflowItem(R.string.studio_share, onShare) { open = false }
            OverflowItem(R.string.canvas_export_png, onExportPng) { open = false }
            OverflowItem(R.string.canvas_export_jpeg, onExportJpeg) { open = false }
            OverflowItem(R.string.canvas_focus, onFocus) { open = false }
            OverflowItem(R.string.studio_rename, onRename) { open = false }
            OverflowItem(R.string.reference_image, onTracingReference) { open = false }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.canvas_guides)) },
                modifier = Modifier.semantics {
                    selected = guideVisibility == CompositionGuideVisibility.VISIBLE
                },
                leadingIcon = if (guideVisibility == CompositionGuideVisibility.VISIBLE) {
                    { Icon(Icons.Filled.Check, contentDescription = null) }
                } else {
                    null
                },
                onClick = {
                    open = false
                    onToggleGuides()
                },
            )
            if (onSettings != null) {
                OverflowItem(R.string.canvas_settings, onSettings) { open = false }
            }
            OverflowItem(R.string.canvas_help, { showHelp = true }) { open = false }
        }
    }
    if (showHelp) {
        InfoDialog(
            title = stringResource(R.string.help_canvas_title),
            body = R.string.help_canvas_body,
            onDismiss = { showHelp = false },
        )
    }
}

@Composable
private fun OverflowItem(label: Int, action: () -> Unit, dismiss: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(label)) },
        onClick = {
            dismiss()
            action()
        },
    )
}

private val STRIP_HEIGHT = 48.dp
private val COLOR_SWATCH = 24.dp
private val ICON_BUTTON = 48.dp
private const val DISABLED_ALPHA = 0.38f
private val COLOR_RADIUS = 6.dp
private val BADGE_RADIUS = 8.dp
private val BADGE_INSET = 2.dp
private val BADGE_RING = 1.dp

/** Silences combinedClickable's built-in long-press haptic (HapticsMode.DISABLED). */
private object NoOpHapticFeedback : HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
}

internal enum class ActionAvailability { ENABLED, DISABLED }
