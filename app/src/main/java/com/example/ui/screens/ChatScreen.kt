package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.ads.IsolatedNativeAdSlot
import com.example.data.companion.SorenVoiceSpeaker
import com.example.data.llm.DeviceHardwareProfile
import com.example.data.llm.LocalEngineLifecycle
import com.example.data.llm.LocalEngineState
import com.example.data.local.ChatMessage
import com.example.data.local.ChatSession
import com.example.data.local.LocalModelEntity
import com.example.data.local.LocalVaultFile
import com.example.data.local.LocalVaultStats
import com.example.data.local.ModelDownloadStatus
import com.example.data.remote.UserAccount
import com.example.data.search.ResearchMessageFormatter
import com.example.data.search.ResearchProgress
import com.example.data.search.ResearchStage
import com.example.data.search.SearchMode
import com.example.data.search.WebSearchSnippet
import com.example.ui.components.MarkdownMessageText
import com.example.ui.components.SorenAvatarBadge
import com.example.ui.components.SorenEmblemIcon
import com.example.ui.theme.SorenBrandTitleStyle
import com.example.ui.viewmodel.ChatComposerState
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

private val STARTER_PROMPTS = listOf(
    "Latest news briefing" to "Give me a clean summary of today's biggest AI and tech news headlines.",
    "Research a person or brand" to "Who is the founder of OnyXplus and what do they build?",
    "Compare & analyze" to "Compare solid-state batteries vs lithium-ion batteries in 2026: pros, cons, and timeline.",
    "Quick device action" to "Set an alarm for 7:00 AM tomorrow morning"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    account: UserAccount,
    sessions: List<ChatSession>,
    activeSessionId: String?,
    messages: List<ChatMessage>,
    vaultStats: LocalVaultStats,
    activeLocalModel: LocalModelEntity?,
    activeDownloadModel: LocalModelEntity?,
    engineState: LocalEngineState,
    hardwareProfile: DeviceHardwareProfile,
    composerState: ChatComposerState,
    streamingTextFlow: StateFlow<String>,
    ttsRepliesFlow: SharedFlow<String>,
    onInputChanged: (String) -> Unit,
    onSendPrompt: (String?) -> Unit,
    onStopGeneration: () -> Unit,
    onStartNewChat: () -> Unit,
    onSelectSession: (String) -> Unit,
    onRenameSession: (String, String) -> Unit,
    onTogglePinSession: (String, Boolean) -> Unit,
    onDeleteSession: (String) -> Unit,
    onAttachUri: (Uri) -> Unit,
    onAttachCameraBitmap: (Bitmap) -> Unit,
    onClearAttachment: () -> Unit,
    onToggleForceDeepSearch: () -> Unit,
    onClearSearchMode: () -> Unit,
    onToggleHandsFreeVoice: () -> Unit,
    onFollowUpClick: (String, Boolean) -> Unit,
    onPauseModelDownload: (String) -> Unit,
    onPrewarmModel: () -> Unit,
    onDismissError: () -> Unit,
    onChatScreenExited: () -> Unit,
    onOpenModelManager: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current

    // On-device Hindi + English Text-to-Speech speaker
    val voiceSpeaker = remember(context) { SorenVoiceSpeaker(context) }

    // On-device Android SpeechRecognizer state for hands-free voice input
    var isVoiceListening by remember { mutableStateOf(false) }
    var voiceStatusMessage by remember { mutableStateOf<String?>(null) }
    val speechRecognizerHolder = remember { arrayOfNulls<SpeechRecognizer>(1) }

    fun stopVoiceCapture() {
        runCatching { speechRecognizerHolder[0]?.stopListening() }
        runCatching { speechRecognizerHolder[0]?.destroy() }
        speechRecognizerHolder[0] = null
        isVoiceListening = false
    }

    fun startVoiceCapture() {
        voiceSpeaker.stop()
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            voiceStatusMessage = "Voice recognition service is unavailable on this device."
            return
        }
        stopVoiceCapture()
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        speechRecognizerHolder[0] = recognizer
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                isVoiceListening = true
                voiceStatusMessage = null
            }

            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() {
                isVoiceListening = false
            }

            override fun onError(error: Int) {
                isVoiceListening = false
                if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_CLIENT) {
                    voiceStatusMessage = "Couldn't hear clearly — tap the mic to try again."
                }
            }

            override fun onResults(results: Bundle?) {
                isVoiceListening = false
                val spoken = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                if (!spoken.isNullOrBlank()) {
                    onSendPrompt(spoken)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                if (!partial.isNullOrBlank()) {
                    onInputChanged(partial)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "hi-IN")
            putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, false)
        }
        isVoiceListening = true
        recognizer.startListening(intent)
    }

    val recordAudioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startVoiceCapture()
        } else {
            voiceStatusMessage = "Microphone permission is needed for Voice Talk."
        }
    }

    LaunchedEffect(ttsRepliesFlow) {
        ttsRepliesFlow.collect { reply ->
            voiceSpeaker.speak(reply)
        }
    }

    LaunchedEffect(activeLocalModel?.modelId, activeLocalModel?.localFilePath) {
        if (activeLocalModel != null && !activeLocalModel.localFilePath.isNullOrBlank()) {
            onPrewarmModel()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            stopVoiceCapture()
            voiceSpeaker.shutdown()
            onChatScreenExited()
        }
    }

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var showAttachSheet by remember { mutableStateOf(false) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onAttachUri(uri)
    }

    val cameraScanLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicturePreview()
    ) { bitmap ->
        if (bitmap != null) onAttachCameraBitmap(bitmap)
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onAttachUri(uri)
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isExpandedLayout = maxWidth >= 840.dp

        val sidebarContent: @Composable () -> Unit = {
            SorenSidebar(
                account = account,
                sessions = sessions,
                activeSessionId = activeSessionId,
                vaultStats = vaultStats,
                activeLocalModel = activeLocalModel,
                activeDownloadModel = activeDownloadModel,
                hardwareProfile = hardwareProfile,
                onNewChat = {
                    onStartNewChat()
                    if (!isExpandedLayout) scope.launch { drawerState.close() }
                },
                onSelectSession = { id ->
                    onSelectSession(id)
                    if (!isExpandedLayout) scope.launch { drawerState.close() }
                },
                onRenameSession = onRenameSession,
                onTogglePinSession = onTogglePinSession,
                onDeleteSession = onDeleteSession,
                onOpenModelManager = {
                    if (!isExpandedLayout) scope.launch { drawerState.close() }
                    onOpenModelManager()
                },
                onOpenSettings = {
                    if (!isExpandedLayout) scope.launch { drawerState.close() }
                    onOpenSettings()
                }
            )
        }

        val chatMainContent: @Composable () -> Unit = {
            ChatMainPane(
                showMenuButton = !isExpandedLayout,
                onMenuClick = { scope.launch { drawerState.open() } },
                messages = messages,
                activeLocalModel = activeLocalModel,
                activeDownloadModel = activeDownloadModel,
                engineState = engineState,
                hardwareProfile = hardwareProfile,
                composerState = composerState,
                streamingTextFlow = streamingTextFlow,
                isVoiceListening = isVoiceListening,
                voiceStatusMessage = voiceStatusMessage,
                onDismissVoiceStatus = { voiceStatusMessage = null },
                onInputChanged = onInputChanged,
                onSendPrompt = onSendPrompt,
                onStopGeneration = {
                    voiceSpeaker.stop()
                    onStopGeneration()
                },
                onStartNewChat = onStartNewChat,
                onAttachClick = { showAttachSheet = true },
                onClearAttachment = onClearAttachment,
                onToggleForceDeepSearch = onToggleForceDeepSearch,
                onClearSearchMode = onClearSearchMode,
                onToggleHandsFreeVoice = {
                    if (composerState.isHandsFreeVoiceMode) voiceSpeaker.stop()
                    onToggleHandsFreeVoice()
                },
                onMicClick = {
                    if (isVoiceListening) {
                        stopVoiceCapture()
                    } else {
                        val hasAudioPerm = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasAudioPerm) {
                            startVoiceCapture()
                        } else {
                            recordAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }
                },
                onSpeakText = { text -> voiceSpeaker.speak(text) },
                onFollowUpClick = onFollowUpClick,
                onPauseModelDownload = onPauseModelDownload,
                onDismissError = onDismissError,
                onOpenModelManager = onOpenModelManager
            )
        }

        if (isExpandedLayout) {
            Row(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .width(300.dp)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.surface)
                        .statusBarsPadding()
                        .navigationBarsPadding()
                ) {
                    sidebarContent()
                }
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Box(modifier = Modifier.weight(1f)) {
                    chatMainContent()
                }
            }
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ModalDrawerSheet(
                        drawerContainerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.widthIn(max = 310.dp)
                    ) {
                        sidebarContent()
                    }
                }
            ) {
                chatMainContent()
            }
        }
    }

    if (showAttachSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAttachSheet = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Attach for on-device analysis",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "PDFs, text files, and OCR images are encrypted with AES-256 and read offline on this phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                AttachOptionRow(
                    icon = Icons.Outlined.Description,
                    title = "PDF or Document",
                    subtitle = "Ask questions about PDF, TXT, Markdown, JSON, or CSV",
                    testTag = "attach_document_option",
                    onClick = {
                        showAttachSheet = false
                        documentPickerLauncher.launch(
                            arrayOf("application/pdf", "text/*", "application/json")
                        )
                    }
                )
                AttachOptionRow(
                    icon = Icons.Outlined.Image,
                    title = "Gallery Photo (Offline OCR)",
                    subtitle = "Extract & analyze text privately with zero-permission Picker",
                    testTag = "attach_photo_option",
                    onClick = {
                        showAttachSheet = false
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }
                )
                AttachOptionRow(
                    icon = Icons.Outlined.CameraAlt,
                    title = "Camera Scan (Offline OCR)",
                    subtitle = "Snap notes, receipts, or pages to read offline on-device",
                    testTag = "attach_camera_option",
                    onClick = {
                        showAttachSheet = false
                        runCatching { cameraScanLauncher.launch(null) }
                    }
                )
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun ChatMainPane(
    showMenuButton: Boolean,
    onMenuClick: () -> Unit,
    messages: List<ChatMessage>,
    activeLocalModel: LocalModelEntity?,
    activeDownloadModel: LocalModelEntity?,
    engineState: LocalEngineState,
    hardwareProfile: DeviceHardwareProfile,
    composerState: ChatComposerState,
    streamingTextFlow: StateFlow<String>,
    isVoiceListening: Boolean,
    voiceStatusMessage: String?,
    onDismissVoiceStatus: () -> Unit,
    onInputChanged: (String) -> Unit,
    onSendPrompt: (String?) -> Unit,
    onStopGeneration: () -> Unit,
    onStartNewChat: () -> Unit,
    onAttachClick: () -> Unit,
    onClearAttachment: () -> Unit,
    onToggleForceDeepSearch: () -> Unit,
    onClearSearchMode: () -> Unit,
    onToggleHandsFreeVoice: () -> Unit,
    onMicClick: () -> Unit,
    onSpeakText: (String) -> Unit,
    onFollowUpClick: (String, Boolean) -> Unit,
    onPauseModelDownload: (String) -> Unit,
    onDismissError: () -> Unit,
    onOpenModelManager: () -> Unit
) {
    val listState = rememberLazyListState()
    val lastAssistantMessageId = remember(messages) {
        messages.lastOrNull { it.role != "user" }?.id
    }

    LaunchedEffect(messages.size, composerState.isStreaming) {
        val total = messages.size + if (composerState.isStreaming) 1 else 0
        if (total > 0) {
            listState.scrollToItem(total - 1)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .statusBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        if (showMenuButton) {
                            IconButton(
                                onClick = onMenuClick,
                                modifier = Modifier.testTag("open_drawer_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Menu,
                                    contentDescription = "Open chat history drawer",
                                    tint = MaterialTheme.colorScheme.onBackground
                                )
                            }
                        } else {
                            Spacer(modifier = Modifier.width(8.dp))
                        }

                        Text(
                            text = "Soren Ai",
                            style = SorenBrandTitleStyle,
                            color = MaterialTheme.colorScheme.onBackground
                        )

                        Spacer(modifier = Modifier.width(6.dp))

                        // Active RBT Model Badge (zero countdown clutter)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(
                                    if (activeLocalModel != null || activeDownloadModel != null) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    }
                                )
                                .clickable(onClick = onOpenModelManager)
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                                .testTag("top_model_selector_chip")
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            activeLocalModel == null && activeDownloadModel != null ->
                                                MaterialTheme.colorScheme.secondary
                                            activeLocalModel == null -> MaterialTheme.colorScheme.outline
                                            engineState.lifecycle == LocalEngineLifecycle.READY ||
                                                engineState.lifecycle == LocalEngineLifecycle.GENERATING ->
                                                MaterialTheme.colorScheme.primary
                                            engineState.lifecycle == LocalEngineLifecycle.LOADING ->
                                                MaterialTheme.colorScheme.secondary
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                            )
                            val chipLabel = buildTopModelBadgeLabel(
                                activeLocalModel = activeLocalModel,
                                activeDownloadModel = activeDownloadModel,
                                engineState = engineState
                            )
                            Text(
                                text = chipLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (activeLocalModel != null || activeDownloadModel != null) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // Hands-free Voice Auto-Speak Toggle
                        IconButton(
                            onClick = onToggleHandsFreeVoice,
                            modifier = Modifier.testTag("toggle_hands_free_voice_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.RecordVoiceOver,
                                contentDescription = if (composerState.isHandsFreeVoiceMode) {
                                    "Hands-free voice replies on"
                                } else {
                                    "Enable hands-free voice replies"
                                },
                                tint = if (composerState.isHandsFreeVoiceMode) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        IconButton(
                            onClick = onStartNewChat,
                            modifier = Modifier.testTag("top_new_chat_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.EditNote,
                                contentDescription = "Start new chat",
                                tint = MaterialTheme.colorScheme.onBackground
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (activeDownloadModel != null) {
                InlineRbtSetupBanner(
                    model = activeDownloadModel,
                    onPause = { onPauseModelDownload(activeDownloadModel.modelId) },
                    onOpenModels = onOpenModelManager
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .widthIn(max = 760.dp)
                    .fillMaxWidth()
            ) {
                if (messages.isEmpty() && !composerState.isStreaming) {
                    EmptyChatCanvas(
                        activeLocalModel = activeLocalModel,
                        activeDownloadModel = activeDownloadModel,
                        hardwareProfile = hardwareProfile,
                        onOpenModelManager = onOpenModelManager,
                        onPickStarterPrompt = { prompt -> onSendPrompt(prompt) }
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        items(messages, key = { it.id }) { message ->
                            if (message.role == "user") {
                                UserMessageBubble(message = message)
                            } else {
                                val isLatest = !composerState.isStreaming && message.id == lastAssistantMessageId
                                // PERSISTENT compact sponsored strip bound to EVERY AI message by message.id
                                AssistantMessageBlock(
                                    content = message.content,
                                    showFollowUps = isLatest,
                                    showIsolatedAd = true,
                                    adSlotKey = message.id,
                                    onSpeakText = onSpeakText,
                                    onFollowUpClick = onFollowUpClick,
                                    onExploreLocalModels = onOpenModelManager
                                )
                            }
                        }

                        if (composerState.isStreaming) {
                            item(key = "streaming_reply") {
                                StreamingAssistantRow(
                                    streamingTextFlow = streamingTextFlow,
                                    researchProgress = composerState.researchProgress,
                                    loadingLabel = if (engineState.lifecycle == LocalEngineLifecycle.LOADING) {
                                        "Warming ${activeLocalModel?.displayName ?: "Soren AI"} on ${hardwareProfile.preferredBackend.shortBadge}…"
                                    } else {
                                        "Soren AI is thinking…"
                                    }
                                )
                            }
                        }
                    }
                }
            }

            if (voiceStatusMessage != null) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .widthIn(max = 760.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 3.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = voiceStatusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = onDismissVoiceStatus,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss voice notice",
                                modifier = Modifier.size(15.dp),
                                tint = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                }
            }

            if (composerState.errorMessage != null) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .widthIn(max = 760.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = composerState.errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                        if (composerState.needsModelDownloadPrompt) {
                            TextButton(onClick = onOpenModelManager) {
                                Text("RBT Models")
                            }
                        }
                        IconButton(
                            onClick = onDismissError,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss error",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }

            ChatComposerBar(
                composerState = composerState,
                isVoiceListening = isVoiceListening,
                onInputChanged = onInputChanged,
                onSendClick = { onSendPrompt(null) },
                onStopClick = onStopGeneration,
                onAttachClick = onAttachClick,
                onClearAttachment = onClearAttachment,
                onToggleForceDeepSearch = onToggleForceDeepSearch,
                onClearSearchMode = onClearSearchMode,
                onMicClick = onMicClick
            )
        }
    }
}

private fun buildTopModelBadgeLabel(
    activeLocalModel: LocalModelEntity?,
    activeDownloadModel: LocalModelEntity?,
    engineState: LocalEngineState
): String {
    if (activeLocalModel == null) {
        return if (activeDownloadModel != null) {
            "Setting up ${activeDownloadModel.displayName}…"
        } else {
            "Get RBT Model"
        }
    }
    return when (engineState.lifecycle) {
        LocalEngineLifecycle.LOADING -> "${activeLocalModel.displayName} • Loading…"
        else -> activeLocalModel.displayName
    }
}

@Composable
private fun InlineRbtSetupBanner(
    model: LocalModelEntity,
    onPause: () -> Unit,
    onOpenModels: () -> Unit
) {
    val total = model.totalBytes.takeIf { it > 0L } ?: model.estimatedSizeBytes
    val progress = if (total > 0L) {
        (model.downloadedBytes.toFloat() / total.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val percent = (progress * 100).toInt()

    Column(
        modifier = Modifier
            .widthIn(max = 760.dp)
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("inline_rbt_setup_banner"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = when (model.status) {
                        ModelDownloadStatus.VERIFYING -> "Verifying ${model.displayName} integrity…"
                        else -> "Setting up ${model.displayName} for your device…"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = when (model.status) {
                        ModelDownloadStatus.QUEUED -> "Connecting for secure on-device download…"
                        ModelDownloadStatus.VERIFYING -> "Running SHA-256 verification • 100% private"
                        else -> "${formatCompactMb(model.downloadedBytes)} / ${formatCompactMb(total)} ($percent%)"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (model.status == ModelDownloadStatus.DOWNLOADING || model.status == ModelDownloadStatus.QUEUED) {
                    IconButton(
                        onClick = onPause,
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("inline_setup_pause_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Pause,
                            contentDescription = "Pause setup download",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                TextButton(
                    onClick = onOpenModels,
                    modifier = Modifier.testTag("inline_setup_manage_button")
                ) {
                    Text("Models")
                }
            }
        }

        if (model.status == ModelDownloadStatus.DOWNLOADING && total > 0L) {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(50))
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(50))
            )
        }
    }
}

@Composable
private fun EmptyChatCanvas(
    activeLocalModel: LocalModelEntity?,
    activeDownloadModel: LocalModelEntity?,
    hardwareProfile: DeviceHardwareProfile,
    onOpenModelManager: () -> Unit,
    onPickStarterPrompt: (String) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        SorenEmblemIcon(
            size = 240.dp,
            tint = MaterialTheme.colorScheme.onBackground,
            contentDescription = null,
            modifier = Modifier.alpha(0.035f)
        )

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            SorenAvatarBadge(size = 64.dp)
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "Soren Ai",
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "${stringResource(R.string.brand_credit)} • Personal AI Assistant",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = when {
                    activeLocalModel != null ->
                        "Running privately on ${activeLocalModel.displayName} • Deep Research, Personal Memory, Voice & Offline OCR ready."
                    activeDownloadModel != null ->
                        "Setting up ${activeDownloadModel.displayName} for your device. Ready to assist in a moment."
                    else ->
                        "Matched for your phone: ${hardwareProfile.recommendedRbtDisplayName}. Open RBT Models to download and start chatting privately."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            if (activeLocalModel == null && activeDownloadModel == null) {
                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = onOpenModelManager,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.testTag("empty_state_open_models_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Download,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Download ${hardwareProfile.recommendedRbtDisplayName}")
                }
            }

            Spacer(modifier = Modifier.height(22.dp))

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                STARTER_PROMPTS.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        pair.forEach { (title, fullPrompt) ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surface,
                                modifier = Modifier
                                    .weight(1f)
                                    .border(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant,
                                        RoundedCornerShape(16.dp)
                                    )
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { onPickStarterPrompt(fullPrompt) }
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = fullPrompt,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UserMessageBubble(message: ChatMessage) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (!message.attachmentName.isNullOrBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Icon(
                    imageVector = if (message.attachmentMimeType?.startsWith("image/") == true) {
                        Icons.Outlined.Image
                    } else {
                        Icons.Outlined.Description
                    },
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = message.attachmentName,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(
                topStart = 20.dp,
                topEnd = 20.dp,
                bottomStart = 20.dp,
                bottomEnd = 6.dp
            ),
            modifier = Modifier.widthIn(max = 310.dp)
        ) {
            Text(
                text = message.content,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StreamingAssistantRow(
    streamingTextFlow: StateFlow<String>,
    researchProgress: ResearchProgress,
    loadingLabel: String
) {
    val streamedText by streamingTextFlow.collectAsStateWithLifecycle()

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        SorenAvatarBadge(
            size = 28.dp,
            modifier = Modifier.padding(top = 2.dp)
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (researchProgress.stage != ResearchStage.IDLE) {
                AiModeResearchProgressCard(progress = researchProgress)
            }

            if (streamedText.isNotBlank()) {
                MarkdownMessageText(
                    markdown = streamedText,
                    isStreaming = true
                )
            } else if (researchProgress.stage == ResearchStage.IDLE) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(vertical = 4.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = loadingLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiModeResearchProgressCard(progress: ResearchProgress) {
    val isDeep = progress.mode == SearchMode.DEEP_RESEARCH
    val readingCount = progress.readingDomains.size.coerceAtLeast(1)
    val stageTitle = when (progress.stage) {
        ResearchStage.PLANNING -> "Researching online…"
        ResearchStage.SEARCHING -> "Researching online…"
        ResearchStage.READING_PAGES -> "Reading $readingCount ${if (readingCount == 1) "source" else "sources"}…"
        ResearchStage.SYNTHESIZING -> "Synthesizing ${progress.sourcesFoundCount} verified sources…"
        ResearchStage.IDLE -> ""
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            .padding(12.dp)
            .testTag("ai_mode_research_progress_card"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (isDeep) Icons.Rounded.AutoAwesome else Icons.Outlined.Language,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = if (isDeep) "Deep Research" else "Auto Web Research",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.weight(1f))
            if (progress.stage != ResearchStage.SYNTHESIZING) {
                CircularProgressIndicator(
                    modifier = Modifier.size(13.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        Text(
            text = stageTitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )

        if (progress.plannedQueries.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                progress.plannedQueries.forEach { query ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            modifier = Modifier.size(12.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = query,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        if (progress.readingDomains.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                progress.readingDomains.forEach { domain ->
                    Text(
                        text = domain,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun AssistantMessageBlock(
    content: String,
    showFollowUps: Boolean,
    showIsolatedAd: Boolean,
    adSlotKey: String,
    onSpeakText: (String) -> Unit,
    onFollowUpClick: (String, Boolean) -> Unit,
    onExploreLocalModels: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val parsed = remember(content) { ResearchMessageFormatter.parse(content) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            SorenAvatarBadge(
                size = 28.dp,
                modifier = Modifier.padding(top = 2.dp)
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (parsed.sources.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f))
                            .padding(horizontal = 9.dp, vertical = 3.dp)
                    ) {
                        Icon(
                            imageVector = if (parsed.isDeepResearch) Icons.Rounded.AutoAwesome else Icons.Outlined.Language,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = if (parsed.isDeepResearch) {
                                "Deep Research • ${parsed.sources.size} sources"
                            } else {
                                "Verified Web Sources • ${parsed.sources.size}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }

                MarkdownMessageText(markdown = parsed.cleanBody)

                if (parsed.sources.isNotEmpty()) {
                    ResearchSourceCardsStrip(sources = parsed.sources)
                }

                if (showFollowUps && parsed.followUps.isNotEmpty()) {
                    ResearchFollowUpChips(
                        followUps = parsed.followUps,
                        isDeep = parsed.isDeepResearch,
                        onPickFollowUp = onFollowUpClick
                    )
                }

                if (parsed.cleanBody.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        IconButton(
                            onClick = { clipboard.setText(AnnotatedString(parsed.cleanBody)) },
                            modifier = Modifier.size(38.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = "Copy response",
                                modifier = Modifier.size(17.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = { onSpeakText(parsed.cleanBody) },
                            modifier = Modifier.size(38.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                contentDescription = "Read response aloud",
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // Persistent, ultra-compact ChatGPT-style horizontal sponsored strip below every AI message
        if (showIsolatedAd && parsed.cleanBody.isNotBlank()) {
            IsolatedNativeAdSlot(
                slotKey = adSlotKey,
                onExploreLocalModels = onExploreLocalModels
            )
        }
    }
}

@Composable
private fun ResearchSourceCardsStrip(sources: List<WebSearchSnippet>) {
    val uriHandler = LocalUriHandler.current

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "Sources",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("research_source_cards_row")
        ) {
            itemsIndexed(sources) { index, source ->
                Column(
                    modifier = Modifier
                        .width(210.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                        .clickable {
                            runCatching { uriHandler.openUri(source.url) }
                        }
                        .padding(11.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer)
                        ) {
                            Text(
                                text = "${index + 1}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        Text(
                            text = source.domain,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = "Open source",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    Text(
                        text = source.title,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = source.snippet,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun ResearchFollowUpChips(
    followUps: List<String>,
    isDeep: Boolean,
    onPickFollowUp: (String, Boolean) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "Explore further",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        followUps.forEach { suggestion ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                    .clickable {
                        val useDeep = isDeep || suggestion.contains("deep", ignoreCase = true) ||
                            suggestion.contains("compare", ignoreCase = true)
                        onPickFollowUp(suggestion, useDeep)
                    }
                    .padding(horizontal = 12.dp, vertical = 9.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = suggestion,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun ChatComposerBar(
    composerState: ChatComposerState,
    isVoiceListening: Boolean,
    onInputChanged: (String) -> Unit,
    onSendClick: () -> Unit,
    onStopClick: () -> Unit,
    onAttachClick: () -> Unit,
    onClearAttachment: () -> Unit,
    onToggleForceDeepSearch: () -> Unit,
    onClearSearchMode: () -> Unit,
    onMicClick: () -> Unit
) {
    val canSend = composerState.inputText.isNotBlank() || composerState.pendingAttachment != null

    Column(
        modifier = Modifier
            .widthIn(max = 760.dp)
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(26.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    width = 1.dp,
                    color = when {
                        isVoiceListening -> MaterialTheme.colorScheme.primary
                        composerState.isDeepResearchEnabled -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.outline
                    },
                    shape = RoundedCornerShape(26.dp)
                )
        ) {
            Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                if (isVoiceListening) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(50))
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                            .testTag("voice_listening_chip")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Listening in Hindi / English… tap mic to stop",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                } else if (composerState.isDeepResearchEnabled) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(50))
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .padding(start = 10.dp, end = 4.dp, top = 3.dp, bottom = 3.dp)
                            .testTag("active_search_mode_banner")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Language,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Force Deep Search • Multi-page research active",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        IconButton(
                            onClick = onClearSearchMode,
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Return to Auto-Search",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }

                if (composerState.pendingAttachment != null) {
                    PendingAttachmentChip(
                        file = composerState.pendingAttachment,
                        onClear = onClearAttachment
                    )
                } else if (composerState.isImportingAttachment) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Text(
                            text = "Encrypting attachment into local vault…",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(0.dp)
                ) {
                    IconButton(
                        onClick = onAttachClick,
                        enabled = !composerState.isStreaming && !composerState.isImportingAttachment,
                        modifier = Modifier.testTag("attach_file_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AttachFile,
                            contentDescription = "Attach PDF, gallery photo, or camera scan",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // Globe toggle = Force Deep Search (Auto-Search is ON by default)
                    IconButton(
                        onClick = onToggleForceDeepSearch,
                        enabled = !composerState.isStreaming,
                        modifier = Modifier.testTag("toggle_force_deep_search_button")
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(
                                    if (composerState.isDeepResearchEnabled) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surface
                                    }
                                )
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Language,
                                contentDescription = if (composerState.isDeepResearchEnabled) {
                                    "Force Deep Search enabled"
                                } else {
                                    "Force Deep Search (Auto-Search is already on)"
                                },
                                tint = if (composerState.isDeepResearchEnabled) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 4.dp, top = 12.dp, bottom = 12.dp, end = 4.dp)
                    ) {
                        if (composerState.inputText.isEmpty()) {
                            Text(
                                text = when {
                                    isVoiceListening -> "Speak now…"
                                    composerState.isDeepResearchEnabled -> "Force Deep Search with Soren AI…"
                                    else -> stringResource(R.string.message_placeholder)
                                },
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = composerState.inputText,
                            onValueChange = onInputChanged,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            maxLines = 5,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("chat_prompt_input")
                        )
                    }

                    // Voice Talk Microphone button (Hindi + English)
                    if (!composerState.isStreaming) {
                        IconButton(
                            onClick = onMicClick,
                            modifier = Modifier.testTag("voice_mic_button")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isVoiceListening) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.surface
                                    )
                            ) {
                                Icon(
                                    imageVector = if (isVoiceListening) Icons.Rounded.GraphicEq else Icons.Rounded.Mic,
                                    contentDescription = if (isVoiceListening) "Stop listening" else "Voice input (Hindi or English)",
                                    tint = if (isVoiceListening) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    if (composerState.isStreaming) {
                        IconButton(
                            onClick = onStopClick,
                            modifier = Modifier
                                .padding(bottom = 4.dp)
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onSurface)
                                .testTag("stop_generation_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = "Stop generating",
                                tint = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    } else {
                        IconButton(
                            onClick = onSendClick,
                            enabled = canSend,
                            modifier = Modifier
                                .padding(bottom = 4.dp)
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(
                                    if (canSend) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.surfaceVariant
                                )
                                .testTag("send_message_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ArrowUpward,
                                contentDescription = "Send prompt",
                                tint = if (canSend) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PendingAttachmentChip(
    file: LocalVaultFile,
    onClear: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .padding(horizontal = 6.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.primaryContainer)
            .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
    ) {
        Icon(
            imageVector = if (file.mimeType.startsWith("image/")) {
                Icons.Outlined.Image
            } else {
                Icons.Outlined.Description
            },
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.primary
        )
        Text(
            text = if (file.mimeType.startsWith("image/")) {
                "${file.displayName} (Offline OCR)"
            } else {
                "${file.displayName} (AES-256)"
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        IconButton(
            onClick = onClear,
            modifier = Modifier.size(28.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Remove attachment",
                modifier = Modifier.size(15.dp),
                tint = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}

@Composable
private fun AttachOptionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick)
            .padding(14.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
        }
        Column {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SorenSidebar(
    account: UserAccount,
    sessions: List<ChatSession>,
    activeSessionId: String?,
    vaultStats: LocalVaultStats,
    activeLocalModel: LocalModelEntity?,
    activeDownloadModel: LocalModelEntity?,
    hardwareProfile: DeviceHardwareProfile,
    onNewChat: () -> Unit,
    onSelectSession: (String) -> Unit,
    onRenameSession: (String, String) -> Unit,
    onTogglePinSession: (String, Boolean) -> Unit,
    onDeleteSession: (String) -> Unit,
    onOpenModelManager: () -> Unit,
    onOpenSettings: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var sessionToRename by remember { mutableStateOf<ChatSession?>(null) }

    val filteredSessions = remember(sessions, searchQuery) {
        if (searchQuery.isBlank()) sessions
        else sessions.filter { it.title.contains(searchQuery.trim(), ignoreCase = true) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SorenAvatarBadge(size = 30.dp)
            Text(
                text = "Soren Ai",
                style = SorenBrandTitleStyle,
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.primaryContainer)
                .clickable(onClick = onNewChat)
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .testTag("drawer_new_chat_button"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Text(
                text = stringResource(R.string.new_chat),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                .clickable(onClick = onOpenModelManager)
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .testTag("drawer_model_manager_button"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Memory,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.rbt_models_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = when {
                        activeDownloadModel != null -> "Setting up ${activeDownloadModel.displayName}…"
                        activeLocalModel != null -> "${activeLocalModel.displayName} • Active on-device"
                        else -> "Recommended: ${hardwareProfile.recommendedRbtDisplayName}"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Search encrypted chats") },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("drawer_search_input")
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "ON-DEVICE CHATS",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "${vaultStats.sessionCount} chats • ${vaultStats.memoryCount} memories",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (filteredSessions.isEmpty()) {
                item {
                    Text(
                        text = if (sessions.isEmpty()) {
                            "No local chats yet. Everything you share with Soren AI stays 100% encrypted on this phone."
                        } else {
                            "No chats match \"$searchQuery\"."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp, horizontal = 4.dp)
                    )
                }
            } else {
                items(filteredSessions, key = { it.id }) { session ->
                    val isSelected = session.id == activeSessionId
                    var menuExpanded by remember(session.id) { mutableStateOf(false) }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.surfaceVariant
                                else MaterialTheme.colorScheme.surface
                            )
                            .clickable { onSelectSession(session.id) }
                            .padding(start = 12.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (session.isPinned) {
                            Icon(
                                imageVector = Icons.Rounded.PushPin,
                                contentDescription = "Pinned chat",
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(
                            text = session.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Box {
                            IconButton(
                                onClick = { menuExpanded = true },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.MoreVert,
                                    contentDescription = "Chat options",
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            DropdownMenu(
                                expanded = menuExpanded,
                                onDismissRequest = { menuExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text(if (session.isPinned) "Unpin chat" else "Pin chat") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (session.isPinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onTogglePinSession(session.id, !session.isPinned)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Rename") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Outlined.Edit,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        sessionToRename = session
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Outlined.DeleteOutline,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onDeleteSession(session.id)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .clickable(onClick = onOpenSettings)
                .padding(horizontal = 10.dp, vertical = 10.dp)
                .testTag("open_settings_button"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = (account.displayName.ifBlank { account.email }).take(1).uppercase(),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onPrimary
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = account.displayName.ifBlank { "Soren AI Member" },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = account.email,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.Outlined.Settings,
                contentDescription = "Open settings",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    sessionToRename?.let { target ->
        var newTitle by remember(target.id) { mutableStateOf(target.title) }
        AlertDialog(
            onDismissRequest = { sessionToRename = null },
            title = { Text("Rename chat") },
            text = {
                OutlinedTextField(
                    value = newTitle,
                    onValueChange = { newTitle = it.take(64) },
                    singleLine = true,
                    label = { Text("Chat title") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRenameSession(target.id, newTitle.trim())
                        sessionToRename = null
                    },
                    enabled = newTitle.isNotBlank()
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { sessionToRename = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

private fun formatCompactMb(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) String.format("%.2f GB", mb / 1024.0)
    else String.format("%.0f MB", mb)
}
