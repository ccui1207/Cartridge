package dev.cartridge.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.ui.adaptive.ModelContent
import dev.cartridge.data.voice.RealtimeVoiceController
import dev.cartridge.ui.chat.ImportReportDialog
import dev.cartridge.ui.chat.TitleBar
import dev.cartridge.ui.chat.capsuleStatus
import dev.cartridge.ui.drawer.SessionDrawer
import dev.cartridge.ui.theme.CartridgeTheme
import dev.cartridge.ui.theme.ModalScrim
import dev.cartridge.ui.theme.cartridgeColors
import kotlinx.coroutines.launch

@Composable
internal fun ChatScreen(state: ChatUiState, voice: RealtimeVoiceController, actions: ChatActions) {
    CartridgeTheme {
        val drawer = rememberDrawerState(DrawerValue.Closed)
        val scope = rememberCoroutineScope()
        var controls by rememberSaveable { mutableStateOf<ControlTab?>(null) }
        val focus = LocalFocusManager.current
        val haptics = LocalHapticFeedback.current
        val shell = state.shell
        val voiceState by voice.session.collectAsState()
        LaunchedEffect(state.busy) {
            if (state.busy) voice.stop()
        }

        fun openControls() {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            voice.stop()
            focus.clearFocus()
            controls = ControlTab.OVERVIEW
        }

        fun switchConversation(action: () -> Unit) {
            voice.stop()
            if (!drawer.isClosed) scope.launch { drawer.close() }
            action()
        }

        ModalNavigationDrawer(
            drawerState = drawer,
            scrimColor = ModalScrim,
            drawerContent = {
                SessionDrawer(
                    state = state,
                    onNewConversation = { switchConversation(actions.conversations.onNewConversation) },
                    onOpenConversation = { id -> switchConversation { actions.conversations.onOpenConversation(id) } },
                    onDeleteConversation = actions.conversations.onDeleteConversation,
                )
            },
        ) {
            Scaffold(
                containerColor = cartridgeColors().canvas,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
            ) { _ ->
                Column(Modifier.fillMaxSize().statusBarsPadding()) {
                    TitleBar(
                        status = capsuleStatus(state, shell, voiceState),
                        onMenu = {
                            voice.stop()
                            scope.launch { drawer.open() }
                        },
                        onOpen = ::openControls,
                        onNew = { switchConversation(actions.conversations.onNewConversation) },
                        canStart = state.modelReady && !state.busy && !state.generating,
                        modifier = Modifier.alpha(if (controls == null) 1f else 0f).pullControls(::openControls),
                    )
                    ChatNotices(state)
                    ModelContent(state, shell, voice, actions.models, actions.messages)
                }
            }
            controls?.let { tab ->
                ChatControls(tab, state, actions, onNavigate = { controls = it })
            }
            state.pendingImport?.let { report ->
                ImportReportDialog(
                    report = report,
                    onConfirm = actions.models.onConfirmImport,
                    onDismiss = actions.models.onCancelImport,
                )
            }
        }
    }
}

@Composable
private fun ChatNotices(state: ChatUiState) {
    val notice = state.status.takeIf { it.isNotEmpty() && it !in LiveStatus && !state.restoringBase }
    if (notice == null && state.hint.isEmpty() && state.error.isEmpty()) return
    val colors = cartridgeColors()
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        @Composable
        fun Line(text: String, error: Boolean = false) {
            if (text.isEmpty()) return
            Text(
                text = text,
                color = if (error) colors.danger else colors.muted,
                fontFamily = if (error) FontFamily.Default else FontFamily.Monospace,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Line(notice.orEmpty())
        Line(state.hint)
        Line(state.error, error = true)
    }
}
