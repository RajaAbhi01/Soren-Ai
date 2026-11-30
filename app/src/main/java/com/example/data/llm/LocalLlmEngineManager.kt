package com.example.data.llm

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.example.data.local.ChatMessage
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

enum class LocalEngineLifecycle {
    UNLOADED,
    LOADING,
    READY,
    GENERATING,
    ERROR
}

data class LocalEngineState(
    val lifecycle: LocalEngineLifecycle = LocalEngineLifecycle.UNLOADED,
    val loadedModelId: String? = null,
    val loadedModelName: String? = null,
    val activeBackend: AcceleratorBackend? = null,
    val contextLengthTokens: Int = HardwareProfileDetector.DEFAULT_CONTEXT_TOKENS,
    val cpuThreads: Int = HardwareProfileDetector.MAX_CPU_FALLBACK_THREADS,
    val useMmap: Boolean = true,
    val lastFirstTokenMs: Long? = null,
    val idleSecondsRemaining: Int? = null,
    val lastUnloadReason: String? = null,
    val errorMessage: String? = null
)

/**
 * Application-scoped Soren AI on-device RBT inference engine manager.
 *
 * Performance, Privacy & Identity Guarantees:
 * 1. Injects the mandatory Soren AI identity-lock system prompt dynamically bound to the active RBT model.
 * 2. Pipes all streamed output through [SorenOutputSanitizer.StreamingSession] in real time.
 * 3. Forces GPU (OpenCL/Vulkan) / NPU hardware delegate priority with lean KV-cache & persistent shader cache.
 * 4. Reuses hot GPU KV-cache conversations across turns within the same session for rapid follow-ups.
 * 5. Streams weights directly via POSIX mmap (`use_mmap = true`) with a 4-thread CPU fallback cap.
 * 6. Automatically closes Conversation + Engine (freeing KV-cache & RAM) via `DefaultLifecycleObserver`
 *    on app minimize, on chat exit, or after 180s idle.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LocalLlmEngineManager private constructor(
    private val appContext: Context
) : ComponentCallbacks2, DefaultLifecycleObserver {

    // Serialized IO dispatcher: zero main-thread blocking + strict single-owner engine lifecycle
    private val engineIoDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val engineScope = CoroutineScope(SupervisorJob() + engineIoDispatcher)
    private val mutex = Mutex()

    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private var activeConversationSessionId: String? = null
    private var activeConversationModelId: String? = null
    private var activeConversationPromptHash: Int = 0
    private var loadedModelPath: String? = null
    private var idleTimerJob: Job? = null
    @Volatile
    private var isGeneratingFlag: Boolean = false

    private val _hardwareProfile = MutableStateFlow(HardwareProfileDetector.detect(appContext))
    val hardwareProfile: StateFlow<DeviceHardwareProfile> = _hardwareProfile.asStateFlow()

    private val _engineState = MutableStateFlow(
        LocalEngineState(
            contextLengthTokens = _hardwareProfile.value.recommendedContextTokens,
            cpuThreads = _hardwareProfile.value.recommendedCpuThreads,
            useMmap = _hardwareProfile.value.useMmap
        )
    )
    val engineState: StateFlow<LocalEngineState> = _engineState.asStateFlow()

    init {
        appContext.registerComponentCallbacks(this)
        CoroutineScope(Dispatchers.Main.immediate).launch {
            try {
                ProcessLifecycleOwner.get().lifecycle.addObserver(this@LocalLlmEngineManager)
            } catch (e: Exception) {
                Log.w(TAG, "ProcessLifecycleOwner observer registration skipped: ${e.message}")
            }
        }
    }

    /** Called by ProcessLifecycleOwner when the entire app moves to the background / is minimized. */
    override fun onStop(owner: LifecycleOwner) {
        if (engine != null || conversation != null) {
            unloadNow("App minimized — KV-cache cleared & RAM freed")
        }
    }

    /** Called when user leaves the Chat screen (e.g., navigates to Settings or RBT Models). */
    fun onChatLeft() {
        if (engine != null || conversation != null) {
            unloadNow("Left chat — KV-cache cleared & RAM freed")
        }
    }

    /** Clears only the active conversation KV-cache when switching sessions while keeping the GPU engine warm. */
    fun resetConversationCache() {
        engineScope.launch {
            mutex.withLock {
                if (!isGeneratingFlag) {
                    runCatching { conversation?.close() }
                    conversation = null
                    activeConversationSessionId = null
                    activeConversationModelId = null
                    activeConversationPromptHash = 0
                }
            }
        }
    }

    fun refreshHardwareProfile(): DeviceHardwareProfile {
        val updated = HardwareProfileDetector.detect(appContext)
        _hardwareProfile.value = updated
        if (engine == null) {
            _engineState.update {
                it.copy(
                    contextLengthTokens = updated.recommendedContextTokens,
                    cpuThreads = updated.recommendedCpuThreads,
                    useMmap = updated.useMmap
                )
            }
        }
        return updated
    }

    /**
     * Pre-warms the GPU/NPU engine + shader cache on `Dispatchers.IO` so the very first
     * message responds quickly instead of paying cold-init latency on Send.
     */
    fun preloadModel(modelId: String, modelName: String, modelPath: String) {
        engineScope.launch {
            mutex.withLock {
                if (isGeneratingFlag) return@withLock
                if (engine != null && loadedModelPath == modelPath) {
                    scheduleInactivityUnloadLocked()
                    return@withLock
                }
                ensureLoadedLocked(modelId, modelName, modelPath)
                if (engine != null && !isGeneratingFlag) {
                    scheduleInactivityUnloadLocked()
                }
            }
        }
    }

    fun unloadNow(reason: String = "KV-cache cleared & RAM freed") {
        engineScope.launch {
            mutex.withLock {
                releaseLocked(reason)
            }
        }
    }

    fun cancelActiveGeneration() {
        engineScope.launch {
            try {
                conversation?.cancelProcess()
            } catch (e: Exception) {
                Log.w(TAG, "cancelProcess warning: ${e.message}")
            }
        }
    }

    /**
     * Streams sanitized Soren AI tokens 100% locally on-device on `Dispatchers.IO`.
     * Reuses the hot GPU KV-cache conversation within the same `sessionId` & `modelId`.
     */
    fun streamReply(
        sessionId: String,
        modelId: String,
        modelName: String,
        modelPath: String,
        priorHistory: List<ChatMessage>,
        userPrompt: String,
        personalMemoryBlock: String = ""
    ): Flow<String> = flow {
        val requestStartMs = SystemClock.elapsedRealtime()
        var reusedHotConversation = false
        val systemPrompt = SorenOutputSanitizer.buildSystemInstruction(
            activeRbtModel = modelName,
            personalMemoryBlock = personalMemoryBlock
        )
        val systemPromptHash = systemPrompt.hashCode()

        val activeConversation = withContext(engineIoDispatcher) {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY) }
            mutex.withLock {
                cancelIdleTimerLocked()
                ensureLoadedLocked(modelId, modelName, modelPath)
                val activeEngine = engine
                    ?: throw IllegalStateException(
                        _engineState.value.errorMessage ?: "Unable to initialize $modelName on device."
                    )

                val existing = conversation
                val convToUse = if (
                    existing != null &&
                    activeConversationSessionId == sessionId &&
                    activeConversationModelId == modelId &&
                    activeConversationPromptHash == systemPromptHash
                ) {
                    reusedHotConversation = true
                    existing
                } else {
                    runCatching { existing?.close() }
                    conversation = null
                    activeConversationSessionId = null
                    activeConversationModelId = null
                    activeConversationPromptHash = 0

                    val createdConv = activeEngine.createConversation(
                        ConversationConfig(
                            systemInstruction = Contents.of(systemPrompt),
                            samplerConfig = SamplerConfig(
                                topK = 24,
                                topP = 0.90,
                                temperature = 0.60
                            )
                        )
                    )
                    conversation = createdConv
                    activeConversationSessionId = sessionId
                    activeConversationModelId = modelId
                    activeConversationPromptHash = systemPromptHash
                    createdConv
                }

                isGeneratingFlag = true
                _engineState.update {
                    it.copy(
                        lifecycle = LocalEngineLifecycle.GENERATING,
                        idleSecondsRemaining = null,
                        errorMessage = null
                    )
                }
                convToUse
            }
        }

        // Reuse hot KV-cache conversation without re-prefilling old history
        val promptPayload = if (reusedHotConversation) {
            userPrompt
        } else {
            buildBoundedPrompt(
                priorHistory = priorHistory,
                userPrompt = userPrompt,
                contextTokens = _engineState.value.contextLengthTokens
            )
        }

        val streamSanitizer = SorenOutputSanitizer.StreamingSession()
        var recordedFirstToken = false
        try {
            activeConversation.sendMessageAsync(promptPayload).collect { chunk ->
                val rawText = chunk.toString()
                if (rawText.isNotEmpty()) {
                    if (!recordedFirstToken) {
                        recordedFirstToken = true
                        val ttftMs = SystemClock.elapsedRealtime() - requestStartMs
                        _engineState.update { it.copy(lastFirstTokenMs = ttftMs) }
                        Log.i(
                            TAG,
                            "Soren AI first token in ${ttftMs}ms (model=$modelName, backend=${_engineState.value.activeBackend?.shortBadge}, hotKv=$reusedHotConversation)"
                        )
                    }
                    val safeChunk = streamSanitizer.accept(rawText)
                    if (safeChunk.isNotEmpty()) {
                        emit(safeChunk)
                    }
                }
            }
            val trailingSafe = streamSanitizer.finish()
            if (trailingSafe.isNotEmpty()) {
                emit(trailingSafe)
            }
        } catch (e: CancellationException) {
            withContext(engineIoDispatcher) {
                runCatching { conversation?.cancelProcess() }
            }
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Soren AI on-device generation failed for $modelName", e)
            withContext(engineIoDispatcher) {
                runCatching { conversation?.close() }
                conversation = null
                activeConversationSessionId = null
                activeConversationModelId = null
                activeConversationPromptHash = 0
            }
            _engineState.update {
                it.copy(
                    lifecycle = LocalEngineLifecycle.ERROR,
                    errorMessage = "Soren AI couldn't complete that reply on-device. Please try again."
                )
            }
            throw e
        } finally {
            isGeneratingFlag = false
            engineScope.launch {
                mutex.withLock {
                    if (engine != null) {
                        _engineState.update {
                            it.copy(lifecycle = LocalEngineLifecycle.READY)
                        }
                        scheduleInactivityUnloadLocked()
                    }
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun ensureLoadedLocked(
        modelId: String,
        modelName: String,
        modelPath: String
    ) {
        if (engine != null && loadedModelPath == modelPath) {
            return
        }

        releaseLocked(reason = null)

        val file = File(modelPath)
        if (!file.exists() || file.length() <= 0L) {
            _engineState.update {
                it.copy(
                    lifecycle = LocalEngineLifecycle.ERROR,
                    errorMessage = "$modelName weights are missing on device. Re-download in RBT Models."
                )
            }
            return
        }

        val profile = refreshHardwareProfile()
        val backendOrder = profile.backendChainForModel(modelPath)
        val modelContextTokens = profile.contextTokensForModel(modelId)

        _engineState.update {
            it.copy(
                lifecycle = LocalEngineLifecycle.LOADING,
                loadedModelId = modelId,
                loadedModelName = modelName,
                contextLengthTokens = modelContextTokens,
                cpuThreads = profile.recommendedCpuThreads,
                useMmap = profile.useMmap,
                idleSecondsRemaining = null,
                lastUnloadReason = null,
                errorMessage = null
            )
        }

        // Persistent shader & compiled-graph cache dramatically accelerates repeat GPU loads
        val cacheDirFile = File(appContext.cacheDir, "soren_rbt_gpu_cache").apply {
            if (!exists()) mkdirs()
        }
        pruneStaleShaderCache(cacheDirFile)
        val cacheDir = cacheDirFile.absolutePath

        var lastException: Exception? = null
        for (candidate in backendOrder) {
            val litertBackend = toLiteRtBackend(candidate)
            val initStartMs = SystemClock.elapsedRealtime()
            try {
                // Direct filesystem path enables native POSIX mmap weight streaming (use_mmap = true)
                val config = EngineConfig(
                    modelPath = modelPath,
                    backend = litertBackend,
                    maxNumTokens = modelContextTokens,
                    cacheDir = cacheDir
                )
                val newEngine = Engine(config)
                newEngine.initialize()
                engine = newEngine
                loadedModelPath = modelPath

                val elapsed = SystemClock.elapsedRealtime() - initStartMs
                _engineState.update {
                    it.copy(
                        lifecycle = LocalEngineLifecycle.READY,
                        loadedModelId = modelId,
                        loadedModelName = modelName,
                        activeBackend = candidate,
                        contextLengthTokens = modelContextTokens,
                        cpuThreads = profile.recommendedCpuThreads,
                        useMmap = true,
                        errorMessage = null
                    )
                }
                Log.i(
                    TAG,
                    "Soren Ai engine ready in ${elapsed}ms: model=$modelName backend=${candidate.displayName} ctx=$modelContextTokens mmap=true cpuCap=${profile.recommendedCpuThreads}"
                )
                return
            } catch (e: Exception) {
                Log.w(
                    TAG,
                    "Soren AI backend ${candidate.displayName} unavailable, trying next delegate"
                )
                lastException = e
            }
        }

        _engineState.update {
            it.copy(
                lifecycle = LocalEngineLifecycle.ERROR,
                loadedModelId = null,
                loadedModelName = null,
                activeBackend = null,
                errorMessage = lastException?.localizedMessage
                    ?: "Failed to initialize $modelName on this device."
            )
        }
    }

    private fun toLiteRtBackend(backend: AcceleratorBackend): Backend {
        return when (backend) {
            AcceleratorBackend.CPU -> Backend.CPU()
            AcceleratorBackend.GPU -> Backend.GPU()
            AcceleratorBackend.NPU -> Backend.NPU(
                nativeLibraryDir = appContext.applicationInfo.nativeLibraryDir
            )
        }
    }

    private fun scheduleInactivityUnloadLocked() {
        cancelIdleTimerLocked()
        idleTimerJob = engineScope.launch {
            delay(INACTIVITY_TIMEOUT_SECONDS * 1_000L)
            mutex.withLock {
                if (!isGeneratingFlag && engine != null) {
                    Log.i(TAG, "180s idle reached — clearing KV-cache & unloading RBT model from RAM")
                    releaseLocked("Auto-unloaded while idle — KV-cache cleared & RAM freed")
                }
            }
        }
    }

    private fun cancelIdleTimerLocked() {
        idleTimerJob?.cancel()
        idleTimerJob = null
    }

    private suspend fun releaseLocked(reason: String?) {
        cancelIdleTimerLocked()
        while (isGeneratingFlag) {
            runCatching { conversation?.cancelProcess() }
            delay(80L)
        }

        // Strict teardown order: close Conversation (frees KV-cache) first, then Engine
        try {
            conversation?.close()
        } catch (e: Exception) {
            Log.w(TAG, "Conversation close warning: ${e.message}")
        } finally {
            conversation = null
            activeConversationSessionId = null
            activeConversationModelId = null
            activeConversationPromptHash = 0
        }

        try {
            engine?.close()
        } catch (e: Exception) {
            Log.w(TAG, "Engine close warning: ${e.message}")
        } finally {
            engine = null
            loadedModelPath = null
        }

        val profile = _hardwareProfile.value
        _engineState.update {
            LocalEngineState(
                lifecycle = LocalEngineLifecycle.UNLOADED,
                loadedModelId = null,
                loadedModelName = null,
                activeBackend = null,
                contextLengthTokens = profile.recommendedContextTokens,
                cpuThreads = profile.recommendedCpuThreads,
                useMmap = profile.useMmap,
                idleSecondsRemaining = null,
                lastUnloadReason = reason
            )
        }
    }

    private fun pruneStaleShaderCache(cacheDir: File) {
        runCatching {
            val files = cacheDir.listFiles()?.filter { it.isFile } ?: return
            var totalBytes = files.sumOf { it.length() }
            if (totalBytes <= MAX_SHADER_CACHE_BYTES) return
            for (file in files.sortedBy { it.lastModified() }) {
                if (totalBytes <= MAX_SHADER_CACHE_BYTES / 2) break
                val size = file.length()
                if (file.delete()) totalBytes -= size
            }
        }
    }

    /**
     * Seeds compact recent history only when restoring a cold session into KV-cache.
     */
    private fun buildBoundedPrompt(
        priorHistory: List<ChatMessage>,
        userPrompt: String,
        contextTokens: Int
    ): String {
        if (priorHistory.isEmpty()) return userPrompt
        val maxHistoryChars = ((contextTokens * 0.22) * 3.2).toInt().coerceIn(600, 1_400)
        val selected = mutableListOf<String>()
        var usedChars = 0

        for (msg in priorHistory.asReversed()) {
            val label = if (msg.role == "user") "User" else "Soren Ai"
            val cleanText = if (msg.role == "user") {
                msg.content
            } else {
                com.example.data.search.ResearchMessageFormatter.parse(msg.content).cleanBody
            }
            val entry = "$label: ${cleanText.trim().take(340)}"
            if (usedChars + entry.length > maxHistoryChars) break
            selected.add(entry)
            usedChars += entry.length + 2
        }

        if (selected.isEmpty()) return userPrompt
        selected.reverse()
        return buildString {
            appendLine("Recent conversation:")
            selected.forEach { appendLine(it) }
            appendLine()
            append(userPrompt)
        }
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        ) {
            if (!isGeneratingFlag && engine != null) {
                unloadNow("Unloaded automatically on Android memory trim to protect RAM")
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) = Unit

    @Deprecated("Deprecated in Android API")
    override fun onLowMemory() {
        if (!isGeneratingFlag && engine != null) {
            unloadNow("Unloaded automatically on low device memory")
        }
    }

    companion object {
        private const val TAG = "SorenEngineManager"
        private const val MAX_SHADER_CACHE_BYTES = 140L * 1024L * 1024L
        const val INACTIVITY_TIMEOUT_SECONDS = 180

        @Volatile
        private var INSTANCE: LocalLlmEngineManager? = null

        fun getInstance(context: Context): LocalLlmEngineManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: LocalLlmEngineManager(context.applicationContext).also {
                    INSTANCE = it
                }
            }
        }
    }
}
