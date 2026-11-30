package com.example.ui.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.companion.DeviceIntentExecutor
import com.example.data.llm.DeviceHardwareProfile
import com.example.data.llm.LocalEngineState
import com.example.data.llm.LocalLlmEngineManager
import com.example.data.llm.ModelManagerRepository
import com.example.data.llm.SorenOutputSanitizer
import com.example.data.local.ChatMessage
import com.example.data.local.ChatSession
import com.example.data.local.ImageOcrExtractor
import com.example.data.local.LocalModelEntity
import com.example.data.local.LocalVaultFile
import com.example.data.local.LocalVaultRepository
import com.example.data.local.LocalVaultStats
import com.example.data.local.ModelDownloadStatus
import com.example.data.local.PdfTextExtractor
import com.example.data.local.PersonalMemoryExtractor
import com.example.data.local.UserMemory
import com.example.data.search.OnDeviceWebSearchClient
import com.example.data.search.ResearchDossier
import com.example.data.search.ResearchMessageFormatter
import com.example.data.search.ResearchProgress
import com.example.data.search.SearchMode
import com.example.sync.AdminSyncScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ChatComposerState(
    val inputText: String = "",
    val pendingAttachment: LocalVaultFile? = null,
    val isImportingAttachment: Boolean = false,
    val searchMode: SearchMode = SearchMode.AUTO,
    val isHandsFreeVoiceMode: Boolean = false,
    val researchProgress: ResearchProgress = ResearchProgress(),
    val isStreaming: Boolean = false,
    val errorMessage: String? = null,
    val needsModelDownloadPrompt: Boolean = false
) {
    val isWebSearchEnabled: Boolean get() = searchMode == SearchMode.WEB_SEARCH
    val isDeepResearchEnabled: Boolean get() = searchMode == SearchMode.DEEP_RESEARCH
}

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel(
    private val appContext: Context,
    private val localVaultRepository: LocalVaultRepository,
    private val modelManagerRepository: ModelManagerRepository,
    private val localLlmEngineManager: LocalLlmEngineManager,
    private val currentUserId: String
) : ViewModel() {

    private val _activeSessionId = MutableStateFlow<String?>(null)
    val activeSessionId: StateFlow<String?> = _activeSessionId.asStateFlow()

    val sessions: StateFlow<List<ChatSession>> = localVaultRepository
        .observeSessions(currentUserId)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = emptyList()
        )

    val messages: StateFlow<List<ChatMessage>> = _activeSessionId
        .flatMapLatest { sessionId ->
            if (sessionId == null) flowOf(emptyList())
            else localVaultRepository.observeMessages(sessionId, currentUserId)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = emptyList()
        )

    val localFiles: StateFlow<List<LocalVaultFile>> = localVaultRepository
        .observeLocalFiles(currentUserId)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = emptyList()
        )

    val userMemories: StateFlow<List<UserMemory>> = localVaultRepository
        .observeUserMemories(currentUserId)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = emptyList()
        )

    val vaultStats: StateFlow<LocalVaultStats> = localVaultRepository
        .observeVaultStats(currentUserId)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = LocalVaultStats()
        )

    val activeLocalModel: StateFlow<LocalModelEntity?> = modelManagerRepository.activeModel
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = null
        )

    /** Observes any RBT model currently queued, downloading, or verifying for the inline Chat banner. */
    val activeDownloadModel: StateFlow<LocalModelEntity?> = modelManagerRepository.models
        .map { list ->
            list.firstOrNull {
                it.status == ModelDownloadStatus.DOWNLOADING ||
                    it.status == ModelDownloadStatus.VERIFYING ||
                    it.status == ModelDownloadStatus.QUEUED
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = null
        )

    val engineState: StateFlow<LocalEngineState> = localLlmEngineManager.engineState
    val hardwareProfile: StateFlow<DeviceHardwareProfile> = localLlmEngineManager.hardwareProfile

    private val _composerState = MutableStateFlow(ChatComposerState())
    val composerState: StateFlow<ChatComposerState> = _composerState.asStateFlow()

    /**
     * Isolated streaming text StateFlow updated in 50ms batches so ONLY the active streaming
     * message row recomposes (zero composer/history/top-bar recomposition overhead).
     */
    private val _streamingText = MutableStateFlow("")
    val streamingText: StateFlow<String> = _streamingText.asStateFlow()

    /** Emits completed AI replies when Hands-Free Voice mode is active so TTS speaks automatically. */
    private val _ttsReplies = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val ttsReplies: SharedFlow<String> = _ttsReplies.asSharedFlow()

    private var streamingJob: Job? = null
    private var activeResearchDossier: ResearchDossier? = null
    @Volatile
    private var postLoginSetupTriggered: Boolean = false

    init {
        viewModelScope.launch(Dispatchers.IO) {
            modelManagerRepository.ensureCatalogSeeded()
        }
    }

    /**
     * Triggered immediately after login once the user's Soren AI account is active:
     * profiles device RAM, free storage, CPU cores, and GPU/NPU delegates, then automatically
     * downloads the optimal RBT tier via WorkManager if no RBT model is ready yet.
     */
    fun triggerPostLoginHardwareSetup() {
        if (postLoginSetupTriggered) return
        postLoginSetupTriggered = true
        viewModelScope.launch(Dispatchers.IO) {
            val profile = localLlmEngineManager.refreshHardwareProfile()
            val activeModelName = activeLocalModel.value?.displayName ?: profile.recommendedRbtDisplayName
            AdminSyncScheduler.queueDeviceMetadata(
                context = appContext,
                activeRbtModel = activeModelName,
                deviceRamGb = profile.totalRamGb
            )
            val startedId = modelManagerRepository.ensureAutoDownloadRecommendedModel(profile)
            if (startedId != null) {
                Log.i(
                    TAG,
                    "Auto-setup started ${profile.recommendedRbtDisplayName} for ${String.format("%.1f", profile.totalRamGb)}GB RAM device"
                )
            }
        }
    }

    fun pauseModelDownload(modelId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            modelManagerRepository.pauseDownload(modelId)
        }
    }

    fun prewarmActiveModel() {
        val model = activeLocalModel.value ?: return
        val path = model.localFilePath
        if (model.status == ModelDownloadStatus.READY && !path.isNullOrBlank()) {
            localLlmEngineManager.preloadModel(model.modelId, model.displayName, path)
        }
    }

    /**
     * Globe button = Force Deep Search toggle (`DEEP_RESEARCH` <-> `AUTO`).
     * Auto-Search stays ON by default whenever `searchMode == SearchMode.AUTO`.
     */
    fun toggleWebSearch() {
        toggleDeepResearch()
    }

    fun toggleDeepResearch() {
        val current = _composerState.value.searchMode
        _composerState.value = _composerState.value.copy(
            searchMode = if (current == SearchMode.DEEP_RESEARCH) SearchMode.AUTO else SearchMode.DEEP_RESEARCH
        )
    }

    fun clearSearchMode() {
        _composerState.value = _composerState.value.copy(searchMode = SearchMode.AUTO)
    }

    fun toggleHandsFreeVoice() {
        _composerState.value = _composerState.value.copy(
            isHandsFreeVoiceMode = !_composerState.value.isHandsFreeVoiceMode
        )
    }

    fun sendFollowUp(followUpPrompt: String, preferDeepResearch: Boolean, deviceContext: Context? = null) {
        val targetMode = if (preferDeepResearch) SearchMode.DEEP_RESEARCH else SearchMode.WEB_SEARCH
        sendPrompt(overridePrompt = followUpPrompt, overrideMode = targetMode, deviceContext = deviceContext)
    }

    fun onInputChanged(text: String) {
        _composerState.value = _composerState.value.copy(
            inputText = text,
            errorMessage = null,
            needsModelDownloadPrompt = false
        )
    }

    fun startNewChat() {
        stopGeneration()
        localLlmEngineManager.resetConversationCache()
        _activeSessionId.value = null
        _streamingText.value = ""
        _composerState.value = _composerState.value.copy(
            inputText = "",
            pendingAttachment = null,
            researchProgress = ResearchProgress(),
            errorMessage = null,
            needsModelDownloadPrompt = false
        )
    }

    fun selectSession(sessionId: String) {
        stopGeneration()
        localLlmEngineManager.resetConversationCache()
        _activeSessionId.value = sessionId
        _streamingText.value = ""
        _composerState.value = _composerState.value.copy(
            researchProgress = ResearchProgress(),
            errorMessage = null,
            needsModelDownloadPrompt = false
        )
    }

    fun renameSession(sessionId: String, newTitle: String) {
        if (newTitle.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            localVaultRepository.renameSession(sessionId, currentUserId, newTitle)
        }
    }

    fun togglePinSession(sessionId: String, pinned: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            localVaultRepository.setSessionPinned(sessionId, currentUserId, pinned)
        }
    }

    fun deleteSession(sessionId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            if (_activeSessionId.value == sessionId) {
                stopGeneration()
                localLlmEngineManager.resetConversationCache()
                _activeSessionId.value = null
            }
            localVaultRepository.deleteSession(sessionId, currentUserId)
        }
    }

    fun addManualMemory(category: String, fact: String) {
        if (fact.trim().length < 4) return
        viewModelScope.launch(Dispatchers.IO) {
            localVaultRepository.saveUserMemory(currentUserId, category, fact)
        }
    }

    fun deleteMemory(memoryId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            localVaultRepository.deleteUserMemory(currentUserId, memoryId)
        }
    }

    fun clearAllMemories() {
        viewModelScope.launch(Dispatchers.IO) {
            localVaultRepository.clearAllUserMemories(currentUserId)
        }
    }

    fun attachLocalUri(uri: Uri) {
        viewModelScope.launch {
            _composerState.value = _composerState.value.copy(
                isImportingAttachment = true,
                errorMessage = null
            )
            val result = localVaultRepository.importLocalFile(
                ownerUid = currentUserId,
                sessionId = _activeSessionId.value,
                uri = uri
            )
            _composerState.value = result.fold(
                onSuccess = { file ->
                    _composerState.value.copy(
                        pendingAttachment = file,
                        isImportingAttachment = false
                    )
                },
                onFailure = { e ->
                    _composerState.value.copy(
                        isImportingAttachment = false,
                        errorMessage = e.localizedMessage ?: "Unable to encrypt selected file."
                    )
                }
            )
        }
    }

    fun attachCameraBitmap(bitmap: Bitmap) {
        viewModelScope.launch {
            _composerState.value = _composerState.value.copy(
                isImportingAttachment = true,
                errorMessage = null
            )
            val result = localVaultRepository.importLocalBitmap(
                ownerUid = currentUserId,
                sessionId = _activeSessionId.value,
                bitmap = bitmap
            )
            _composerState.value = result.fold(
                onSuccess = { file ->
                    _composerState.value.copy(
                        pendingAttachment = file,
                        isImportingAttachment = false
                    )
                },
                onFailure = { e ->
                    _composerState.value.copy(
                        isImportingAttachment = false,
                        errorMessage = e.localizedMessage ?: "Unable to save camera scan."
                    )
                }
            )
        }
    }

    fun clearPendingAttachment() {
        _composerState.value = _composerState.value.copy(pendingAttachment = null)
    }

    fun deleteVaultFile(fileId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            if (_composerState.value.pendingAttachment?.id == fileId) {
                _composerState.value = _composerState.value.copy(pendingAttachment = null)
            }
            localVaultRepository.deleteLocalFile(currentUserId, fileId)
        }
    }

    fun clearAllLocalVault() {
        stopGeneration()
        localLlmEngineManager.resetConversationCache()
        viewModelScope.launch(Dispatchers.IO) {
            _activeSessionId.value = null
            _streamingText.value = ""
            _composerState.value = ChatComposerState(
                isHandsFreeVoiceMode = _composerState.value.isHandsFreeVoiceMode
            )
            localVaultRepository.wipeAllLocalDataForUser(currentUserId)
        }
    }

    /** Called when user navigates away from Chat: closes active session, clears KV-cache & frees RAM. */
    fun onChatScreenExited() {
        if (_composerState.value.isStreaming) {
            stopGeneration()
        }
        localLlmEngineManager.onChatLeft()
    }

    fun stopGeneration() {
        localLlmEngineManager.cancelActiveGeneration()
        streamingJob?.cancel()
        streamingJob = null
        val partial = SorenOutputSanitizer.sanitizeComplete(_streamingText.value).trim()
        val sessionId = _activeSessionId.value
        val dossierSnapshot = activeResearchDossier
        activeResearchDossier = null
        _streamingText.value = ""
        _composerState.value = _composerState.value.copy(
            isStreaming = false,
            researchProgress = ResearchProgress()
        )
        if (partial.isNotBlank() && sessionId != null) {
            val payload = ResearchMessageFormatter.attachMetadata(partial, dossierSnapshot)
            viewModelScope.launch(Dispatchers.IO) {
                localVaultRepository.saveMessage(
                    sessionId = sessionId,
                    ownerUid = currentUserId,
                    role = "model",
                    content = payload
                )
            }
        }
    }

    fun dismissError() {
        _composerState.value = _composerState.value.copy(
            errorMessage = null,
            needsModelDownloadPrompt = false
        )
    }

    /**
     * Executes:
     * 1. Native Android Intents (Alarms, Calendar, Dialer, Open App) via DeviceActionRouter.
     * 2. On-device Self-Learning User Observation Engine into encrypted Room DB.
     * 3. Autonomous Multi-Query Deep Research over the last 4 messages + prompt (Auto-Search ON by default, Globe = Force Deep Search).
     * 4. Local PDF / TXT / Offline ML Kit Image OCR extraction on `Dispatchers.IO`.
     * 5. 100% on-device Soren Ai inference with Personal Memory & lightweight KV-cache, batching UI updates every 65ms.
     */
    fun sendPrompt(
        overridePrompt: String? = null,
        overrideMode: SearchMode? = null,
        deviceContext: Context? = null
    ) {
        val state = _composerState.value
        if (state.isStreaming) return

        val prompt = (overridePrompt ?: state.inputText).trim()
        val attachment = state.pendingAttachment
        if (prompt.isEmpty() && attachment == null) return

        val effectivePrompt = prompt.ifEmpty {
            if (attachment?.mimeType?.startsWith("image/") == true) {
                "Read and explain the text from my attached image (${attachment.displayName})."
            } else {
                "Analyze attached local file: ${attachment?.displayName.orEmpty()}"
            }
        }

        // Fast-path native Android Intents (alarms, calendar, dialer, opening apps)
        if (deviceContext != null && attachment == null) {
            val intentResult = DeviceIntentExecutor.tryExecute(deviceContext, effectivePrompt)
            if (intentResult != null && intentResult.handled) {
                viewModelScope.launch(Dispatchers.IO) {
                    val sessionId = _activeSessionId.value ?: run {
                        val created = localVaultRepository.createSession(
                            currentUserId,
                            buildSessionTitle(effectivePrompt, null)
                        )
                        _activeSessionId.value = created.id
                        created.id
                    }
                    localVaultRepository.saveMessage(
                        sessionId = sessionId,
                        ownerUid = currentUserId,
                        role = "user",
                        content = effectivePrompt
                    )
                    // Observe user style/preferences even on device-action turns
                    val existingMemories = localVaultRepository.getUserMemoriesSnapshot(currentUserId)
                    PersonalMemoryExtractor.observeTurn(effectivePrompt, existingMemories).forEach { obs ->
                        localVaultRepository.saveUserMemory(currentUserId, obs.category, obs.fact)
                    }
                    localVaultRepository.saveMessage(
                        sessionId = sessionId,
                        ownerUid = currentUserId,
                        role = "model",
                        content = intentResult.confirmationMessage
                    )
                    // Privacy-safe offline/online chat count increment (zero message content uploaded)
                    AdminSyncScheduler.recordChatCompleted(appContext, currentUserId)
                    _composerState.value = state.copy(inputText = "", errorMessage = null)
                    if (state.isHandsFreeVoiceMode) {
                        _ttsReplies.tryEmit(intentResult.confirmationMessage)
                    }
                }
                return
            }
        }

        val activeModel = activeLocalModel.value
        val modelPath = activeModel?.localFilePath
        if (activeModel == null ||
            activeModel.status != ModelDownloadStatus.READY ||
            modelPath.isNullOrBlank()
        ) {
            val downloading = activeDownloadModel.value
            val message = if (downloading != null) {
                "Soren AI is setting up ${downloading.displayName} for your device. You can chat as soon as setup finishes."
            } else {
                "Download an RBT model in RBT Models to chat 100% privately with Soren AI."
            }
            _composerState.value = state.copy(
                needsModelDownloadPrompt = true,
                errorMessage = message
            )
            return
        }

        val selectedMode = overrideMode ?: state.searchMode
        val speakWhenDone = state.isHandsFreeVoiceMode

        streamingJob = viewModelScope.launch(Dispatchers.IO) {
            activeResearchDossier = null
            _streamingText.value = ""
            _composerState.value = state.copy(
                inputText = "",
                pendingAttachment = null,
                isStreaming = true,
                researchProgress = ResearchProgress(),
                errorMessage = null,
                needsModelDownloadPrompt = false
            )

            try {
                // 1. Ensure a local encrypted Room session exists
                val sessionId = _activeSessionId.value ?: run {
                    val autoTitle = buildSessionTitle(effectivePrompt, attachment?.displayName)
                    val created = localVaultRepository.createSession(currentUserId, autoTitle)
                    _activeSessionId.value = created.id
                    created.id
                }

                // 2. Capture prior encrypted history BEFORE saving current prompt
                val priorHistory = localVaultRepository.getMessagesSnapshot(sessionId, currentUserId)

                // 3. Persist the user prompt strictly into local AES-256 encrypted Room DB
                localVaultRepository.saveMessage(
                    sessionId = sessionId,
                    ownerUid = currentUserId,
                    role = "user",
                    content = effectivePrompt,
                    attachment = attachment
                )

                // 4. Self-Learning On-Device User Observation Engine (explicit facts + language/style/interests)
                val existingMemories = localVaultRepository.getUserMemoriesSnapshot(currentUserId)
                val observedMemories = PersonalMemoryExtractor.observeTurn(
                    rawPrompt = effectivePrompt,
                    existingMemories = existingMemories
                )
                observedMemories.forEach { observed ->
                    localVaultRepository.saveUserMemory(currentUserId, observed.category, observed.fact)
                }
                val personalMemories = if (observedMemories.isNotEmpty()) {
                    localVaultRepository.getUserMemoriesSnapshot(currentUserId)
                } else {
                    existingMemories
                }
                val personalMemoryBlock = PersonalMemoryExtractor.formatForSystemPrompt(personalMemories)

                // 5. Autonomous Multi-Query Deep Research Engine (inspects last 4 messages + prompt)
                val effectiveMode = OnDeviceWebSearchClient.resolveEffectiveMode(
                    selectedMode = selectedMode,
                    prompt = effectivePrompt,
                    recentHistory = priorHistory
                )
                val dossier: ResearchDossier? = if (effectiveMode != SearchMode.AUTO) {
                    val contextBudget = hardwareProfile.value.contextTokensForModel(activeModel.modelId)
                    OnDeviceWebSearchClient.executeResearch(
                        rawPrompt = effectivePrompt,
                        mode = effectiveMode,
                        contextTokens = contextBudget,
                        recentHistory = priorHistory,
                        onProgress = { progress ->
                            _composerState.value = _composerState.value.copy(researchProgress = progress)
                        }
                    ).also { activeResearchDossier = it }
                } else {
                    null
                }

                // 6. Parse local PDF, TXT, or Image (offline ML Kit OCR) on Dispatchers.IO
                val attachmentPrompt = buildLocalPromptWithAttachment(effectivePrompt, attachment)
                val fullLocalPrompt = if (dossier != null && dossier.promptContext.isNotBlank()) {
                    buildString {
                        appendLine(dossier.promptContext)
                        appendLine()
                        append("User question: ")
                        append(attachmentPrompt)
                    }
                } else {
                    attachmentPrompt
                }

                // 7. Stream sanitized Soren Ai tokens on Dispatchers.IO, batching UI flushes every 65ms
                val accumulated = StringBuilder()
                var lastUiEmitMs = 0L

                localLlmEngineManager.streamReply(
                    sessionId = sessionId,
                    modelId = activeModel.modelId,
                    modelName = activeModel.displayName,
                    modelPath = modelPath,
                    priorHistory = priorHistory,
                    userPrompt = fullLocalPrompt,
                    personalMemoryBlock = personalMemoryBlock
                ).collect { chunk ->
                    accumulated.append(chunk)
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastUiEmitMs >= STREAM_UI_BATCH_INTERVAL_MS) {
                        lastUiEmitMs = now
                        _streamingText.value = accumulated.toString()
                    }
                }

                // Final guardrail sweep + persist rich source cards metadata inside local encrypted Room DB
                val finalReply = SorenOutputSanitizer.sanitizeComplete(accumulated.toString()).trim()
                _streamingText.value = finalReply

                if (finalReply.isNotEmpty()) {
                    val persistedPayload = ResearchMessageFormatter.attachMetadata(finalReply, dossier)
                    localVaultRepository.saveMessage(
                        sessionId = sessionId,
                        ownerUid = currentUserId,
                        role = "model",
                        content = persistedPayload
                    )
                    // Privacy-safe offline/online chat count & active model telemetry (zero message text uploaded)
                    AdminSyncScheduler.queueDeviceMetadata(
                        context = appContext,
                        activeRbtModel = activeModel.displayName,
                        deviceRamGb = hardwareProfile.value.totalRamGb
                    )
                    AdminSyncScheduler.recordChatCompleted(appContext, currentUserId)
                    activeResearchDossier = null
                    _streamingText.value = ""
                    _composerState.value = _composerState.value.copy(
                        isStreaming = false,
                        researchProgress = ResearchProgress()
                    )
                    if (speakWhenDone) {
                        _ttsReplies.tryEmit(finalReply)
                    }
                } else {
                    activeResearchDossier = null
                    _streamingText.value = ""
                    _composerState.value = _composerState.value.copy(
                        isStreaming = false,
                        researchProgress = ResearchProgress(),
                        errorMessage = "Soren AI returned an empty response. Try again or switch RBT models."
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Soren AI on-device inference failed", e)
                activeResearchDossier = null
                _streamingText.value = ""
                _composerState.value = _composerState.value.copy(
                    isStreaming = false,
                    researchProgress = ResearchProgress(),
                    errorMessage = "Soren AI couldn't respond on-device right now. Please try again."
                )
            }
        }
    }

    private suspend fun buildLocalPromptWithAttachment(
        userPrompt: String,
        attachment: LocalVaultFile?
    ): String = withContext(Dispatchers.IO) {
        if (attachment == null) return@withContext userPrompt

        val isImage = attachment.mimeType.startsWith("image/", ignoreCase = true) ||
            attachment.displayName.endsWith(".jpg", ignoreCase = true) ||
            attachment.displayName.endsWith(".jpeg", ignoreCase = true) ||
            attachment.displayName.endsWith(".png", ignoreCase = true) ||
            attachment.displayName.endsWith(".webp", ignoreCase = true)

        if (isImage) {
            val bytes = localVaultRepository.readDecryptedFileBytes(currentUserId, attachment.id)
            val ocrText = if (bytes != null && bytes.isNotEmpty()) {
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bitmap != null) {
                    try {
                        ImageOcrExtractor.extractText(bitmap)
                    } finally {
                        bitmap.recycle()
                    }
                } else ""
            } else ""

            return@withContext if (ocrText.isNotBlank()) {
                buildString {
                    appendLine("Offline OCR text extracted from attached image (${attachment.displayName}):")
                    appendLine("```")
                    appendLine(ocrText)
                    appendLine("```")
                    appendLine()
                    append(userPrompt)
                }
            } else {
                "[Attached image: ${attachment.displayName} — no readable printed text was detected by offline OCR.]\n\n$userPrompt"
            }
        }

        val isPdf = attachment.mimeType.equals("application/pdf", ignoreCase = true) ||
            attachment.displayName.endsWith(".pdf", ignoreCase = true)
        val isTextLike = attachment.mimeType.startsWith("text/") ||
            attachment.mimeType.contains("json") ||
            attachment.mimeType.contains("xml") ||
            attachment.mimeType.contains("csv")

        if (isPdf) {
            val bytes = localVaultRepository.readDecryptedFileBytes(currentUserId, attachment.id)
            val extracted = if (bytes != null) PdfTextExtractor.extractText(bytes) else ""
            if (extracted.isBlank()) {
                return@withContext "[Local attached PDF: ${attachment.displayName}]\n\n$userPrompt"
            }
            return@withContext buildString {
                appendLine("Extracted text from local PDF (${attachment.displayName}):")
                appendLine("```")
                appendLine(extracted)
                appendLine("```")
                appendLine()
                append(userPrompt)
            }
        }

        if (!isTextLike) {
            return@withContext "[Local attached file: ${attachment.displayName} (${attachment.mimeType})]\n\n$userPrompt"
        }

        val bytes = localVaultRepository.readDecryptedFileBytes(currentUserId, attachment.id)
        val snippet = bytes?.toString(Charsets.UTF_8)?.take(MAX_LOCAL_FILE_SNIPPET_CHARS).orEmpty()
        buildString {
            appendLine("Attached local file (${attachment.displayName}):")
            appendLine("```")
            appendLine(snippet)
            appendLine("```")
            appendLine()
            append(userPrompt)
        }
    }

    private fun buildSessionTitle(prompt: String, attachmentName: String?): String {
        val raw = prompt.ifBlank { attachmentName ?: "New chat" }
            .replace("\n", " ")
            .trim()
        return if (raw.length <= 42) raw else raw.take(39).trimEnd() + "…"
    }

    companion object {
        private const val TAG = "SorenChatViewModel"
        private const val STOP_TIMEOUT_MS = 5000L
        private const val STREAM_UI_BATCH_INTERVAL_MS = 65L
        private const val MAX_LOCAL_FILE_SNIPPET_CHARS = 3_000
    }
}
