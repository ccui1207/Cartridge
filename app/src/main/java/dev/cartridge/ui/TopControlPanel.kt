package dev.cartridge.ui

import android.app.ActivityManager
import android.os.Build
import android.os.PowerManager
import android.view.WindowManager
import androidx.annotation.StringRes
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import dev.cartridge.R
import dev.cartridge.ui.theme.cartridgeColors
import kotlinx.coroutines.launch

internal enum class ControlTab(@StringRes val title: Int) {
    OVERVIEW(R.string.controls_title),
    MODELS(R.string.ui_models),
    ENGINE(R.string.hub_engine),
    CARTRIDGES(R.string.ui_cartridges),
    SETTINGS(R.string.ui_settings),
}

/** The system status bar and the scrolling content retain their own gestures. */
@Composable
internal fun Modifier.pullControls(open: () -> Unit): Modifier {
    var distance by remember { mutableFloatStateOf(0f) }
    val currentOpen by rememberUpdatedState(open)
    return graphicsLayer { translationY = distance * 0.28f }.pointerInput(Unit) {
        val threshold = 22.dp.toPx()
        detectVerticalDragGestures(
            onDragStart = { distance = 0f },
            onVerticalDrag = { _, dy -> distance = (distance + dy).coerceIn(0f, threshold * 2) },
            onDragCancel = { distance = 0f },
            onDragEnd = {
                val expand = distance >= threshold
                distance = 0f
                if (expand) currentOpen()
            },
        )
    }
}

@Composable
internal fun TopControlPanel(
    tab: ControlTab,
    allowBlur: Boolean,
    onSelect: (ControlTab) -> Unit,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = cartridgeColors()
    val motion = remember { Animatable(0f) }
    val dismiss by rememberUpdatedState(onDismiss)
    val scope = rememberCoroutineScope()
    var drag by remember { mutableFloatStateOf(0f) }
    var closing by remember { mutableStateOf(false) }
    val close = {
        if (!closing) {
            closing = true
            scope.launch {
                motion.animateTo(0f, tween(155))
                dismiss()
            }
        }
    }
    val dismissGesture = Modifier.pointerInput(Unit) {
        val threshold = 32.dp.toPx()
        detectVerticalDragGestures(
            onDragStart = { drag = 0f },
            onVerticalDrag = { _, dy -> drag = (drag + dy).coerceAtMost(0f) },
            onDragCancel = { drag = 0f },
            onDragEnd = { if (drag <= -threshold) close() else drag = 0f },
        )
    }
    val back = {
        if (tab == ControlTab.OVERVIEW) close() else onSelect(ControlTab.OVERVIEW)
    }
    Dialog(
        onDismissRequest = back,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        PanelBackdrop(allowBlur)
        LaunchedEffect(Unit) { motion.animateTo(1f, tween(245)) }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { close() } })
            BoxWithConstraints(
                Modifier.windowInsetsPadding(WindowInsets.safeDrawing).imePadding()
                    .padding(horizontal = 10.dp, vertical = 6.dp).widthIn(max = 620.dp),
            ) {
                val saved = rememberSaveableStateHolder()
                Surface(
                    modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight * 0.92f)
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(0.5f, 0f)
                            scaleX = 0.48f + 0.52f * motion.value
                            scaleY = 0.14f + 0.86f * motion.value
                            translationY = drag
                            alpha = motion.value
                        },
                    shape = RoundedCornerShape(28.dp),
                    color = colors.surfaceMuted.copy(alpha = 0.96f),
                    contentColor = colors.ink,
                    shadowElevation = 14.dp,
                ) {
                    Column(Modifier.animateContentSize(tween(190))) {
                        Row(
                            Modifier.fillMaxWidth().then(dismissGesture).padding(horizontal = 5.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (tab == ControlTab.OVERVIEW) Spacer(Modifier.width(48.dp))
                            else IconButton(onClick = back) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.controls_title), Modifier.size(20.dp))
                            }
                            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                Text(
                                    stringResource(tab.title), fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(onClick = close) {
                                Icon(Icons.Filled.Close, stringResource(R.string.ui_close), Modifier.size(20.dp))
                            }
                        }
                        Box(Modifier.weight(1f, fill = false)) {
                            saved.SaveableStateProvider(tab.name) { content() }
                        }
                        Box(
                            Modifier.fillMaxWidth().height(36.dp).then(dismissGesture)
                                .clickable(onClickLabel = stringResource(R.string.ui_close), onClick = close),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(Modifier.size(48.dp, 5.dp).background(colors.muted.copy(alpha = 0.44f), CircleShape))
                        }
                    }
                }
            }
        }
    }
}

/** Use the system compositor only when it supports window blur and inference is idle. */
@Composable
private fun PanelBackdrop(allowBlur: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, allowBlur) {
        val window = (view.parent as? DialogWindowProvider)?.window
        window?.setDimAmount(0.3f)
        if (window != null && Build.VERSION.SDK_INT >= 31 && allowBlur &&
            window.windowManager.isCrossWindowBlurEnabled &&
            view.context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == false &&
            view.context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == false
        ) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.attributes = window.attributes.apply { blurBehindRadius = 24 }
        }
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND) }
    }
}
