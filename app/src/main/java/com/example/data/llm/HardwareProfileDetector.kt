package com.example.data.llm

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import kotlin.math.max
import kotlin.math.min

enum class HardwareTier(
    val label: String,
    val summary: String,
    val recommendedRbtModelId: String
) {
    LOW_RAM_4GB(
        label = "3–4 GB • RBT Lite",
        summary = "1536-token ultra-light KV-cache, GPU/OpenCL priority, mmap streaming, ≤4 CPU threads",
        recommendedRbtModelId = ModelCatalog.MODEL_ID_LITE
    ),
    MID_RAM_6_8GB(
        label = "6–8 GB • RBT Core",
        summary = "2048-token fast KV-cache, GPU (OpenCL/Vulkan) priority, mmap streaming, ≤4 CPU threads",
        recommendedRbtModelId = ModelCatalog.MODEL_ID_CORE
    ),
    HIGH_RAM_12GB(
        label = "12 GB • RBT Pro",
        summary = "2048-token balanced KV-cache, GPU/NPU hardware acceleration, mmap streaming, ≤4 CPU threads",
        recommendedRbtModelId = ModelCatalog.MODEL_ID_PRO
    ),
    FLAGSHIP_16GB_PLUS(
        label = "16 GB+ • RBT Infinity",
        summary = "3072-token flagship KV-cache, GPU/NPU hardware acceleration, mmap streaming, ≤4 CPU threads",
        recommendedRbtModelId = ModelCatalog.MODEL_ID_INFINITY
    )
}

enum class AcceleratorBackend(val displayName: String, val shortBadge: String) {
    CPU("CPU (≤4T)", "CPU"),
    GPU("GPU (OpenCL / Vulkan)", "GPU"),
    NPU("NPU (Hardware Delegate)", "NPU")
}

data class DeviceHardwareProfile(
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val freeStorageBytes: Long,
    val isLowMemoryNow: Boolean,
    val cpuCores: Int,
    val socModel: String,
    val isEmulator: Boolean,
    val npuCapableSoc: Boolean,
    val tier: HardwareTier,
    val recommendedRbtModelId: String,
    val recommendedContextTokens: Int,
    val recommendedCpuThreads: Int,
    val useMmap: Boolean = true,
    val preferredBackend: AcceleratorBackend,
    val backendFallbackChain: List<AcceleratorBackend>
) {
    val totalRamGb: Double get() = totalRamBytes / (1024.0 * 1024.0 * 1024.0)
    val availableRamGb: Double get() = availableRamBytes / (1024.0 * 1024.0 * 1024.0)
    val freeStorageGb: Double get() = freeStorageBytes / (1024.0 * 1024.0 * 1024.0)

    val recommendedRbtDisplayName: String
        get() = ModelCatalog.displayNameForId(recommendedRbtModelId)

    /**
     * Picks the highest RBT tier up to [recommendedRbtModelId] that safely fits inside
     * available internal storage (preserving a 512 MB safety cushion).
     */
    fun bestFittingRbtModelId(): String {
        val orderedTiers = listOf(
            ModelCatalog.MODEL_ID_LITE,
            ModelCatalog.MODEL_ID_CORE,
            ModelCatalog.MODEL_ID_PRO,
            ModelCatalog.MODEL_ID_INFINITY
        )
        val targetIndex = orderedTiers.indexOf(recommendedRbtModelId).coerceAtLeast(0)
        val safetyMarginBytes = 512L * 1024L * 1024L
        for (idx in targetIndex downTo 0) {
            val candidateId = orderedTiers[idx]
            val estimated = ModelCatalog.defaultModels
                .firstOrNull { it.modelId == candidateId }
                ?.estimatedSizeBytes ?: continue
            if (freeStorageBytes >= estimated + safetyMarginBytes) {
                return candidateId
            }
        }
        return ModelCatalog.MODEL_ID_LITE
    }

    /**
     * Dynamically tunes KV-cache token budget per RBT model tier AND live free RAM.
     * Prevents OOM crashes on smaller phones and accelerates prefill & decode for every model.
     */
    fun contextTokensForModel(modelId: String): Int {
        if (isLowMemoryNow || availableRamGb < 1.6) {
            return HardwareProfileDetector.ULTRA_LIGHT_CONTEXT_TOKENS
        }
        return when (modelId) {
            ModelCatalog.MODEL_ID_LITE -> when {
                totalRamGb < 5.0 -> HardwareProfileDetector.ULTRA_LIGHT_CONTEXT_TOKENS
                totalRamGb < 12.0 -> HardwareProfileDetector.LIGHT_CONTEXT_TOKENS
                else -> HardwareProfileDetector.DEFAULT_CONTEXT_TOKENS
            }
            ModelCatalog.MODEL_ID_CORE -> when {
                totalRamGb < 5.0 -> HardwareProfileDetector.ULTRA_LIGHT_CONTEXT_TOKENS
                totalRamGb < 9.5 -> HardwareProfileDetector.LIGHT_CONTEXT_TOKENS
                else -> HardwareProfileDetector.DEFAULT_CONTEXT_TOKENS
            }
            ModelCatalog.MODEL_ID_PRO -> when {
                totalRamGb < 7.5 || availableRamGb < 2.6 -> HardwareProfileDetector.ULTRA_LIGHT_CONTEXT_TOKENS
                totalRamGb < 11.0 -> HardwareProfileDetector.LIGHT_CONTEXT_TOKENS
                totalRamGb < 15.0 -> HardwareProfileDetector.DEFAULT_CONTEXT_TOKENS
                else -> HardwareProfileDetector.FLAGSHIP_CONTEXT_TOKENS
            }
            ModelCatalog.MODEL_ID_INFINITY -> when {
                totalRamGb < 11.0 || availableRamGb < 3.4 -> HardwareProfileDetector.LIGHT_CONTEXT_TOKENS
                totalRamGb < 15.0 -> HardwareProfileDetector.DEFAULT_CONTEXT_TOKENS
                else -> HardwareProfileDetector.FLAGSHIP_CONTEXT_TOKENS
            }
            else -> recommendedContextTokens
        }
    }

    /**
     * Resolves the optimal hardware delegate order for an on-device RBT weight file.
     * Targets GPU (OpenCL/Vulkan) first to prevent slow CPU fallback; tries NPU when available.
     */
    fun backendChainForModel(modelFileNameOrPath: String): List<AcceleratorBackend> {
        if (isEmulator) return listOf(AcceleratorBackend.CPU)
        val lower = modelFileNameOrPath.lowercase()
        val isNpuCompiledModel = lower.contains("npu") ||
            lower.contains("qualcomm") ||
            lower.contains("mediatek") ||
            lower.contains("tensor_g")
        return when {
            isNpuCompiledModel && npuCapableSoc -> listOf(
                AcceleratorBackend.NPU,
                AcceleratorBackend.GPU,
                AcceleratorBackend.CPU
            )
            npuCapableSoc -> listOf(
                AcceleratorBackend.GPU,
                AcceleratorBackend.NPU,
                AcceleratorBackend.CPU
            )
            else -> listOf(
                AcceleratorBackend.GPU,
                AcceleratorBackend.CPU
            )
        }
    }
}

/**
 * Inspects real Android RAM, free internal storage, CPU cores, and GPU/NPU hardware capabilities:
 * - Maps devices automatically to the optimal RBT tier (Lite / Core / Pro / Infinity).
 * - Prioritizes GPU / NPU hardware delegates with 2048-token default KV-cache (4096 on 16GB+).
 * - Caps CPU fallback strictly at 4 performance cores to prevent overheating & thermal throttling.
 * - Enables memory-mapped weight streaming (`use_mmap = true`).
 */
object HardwareProfileDetector {

    const val ULTRA_LIGHT_CONTEXT_TOKENS = 1024
    const val LIGHT_CONTEXT_TOKENS = 1536
    const val DEFAULT_CONTEXT_TOKENS = 2048
    const val FLAGSHIP_CONTEXT_TOKENS = 3072
    const val MAX_CPU_FALLBACK_THREADS = 4

    fun detect(context: Context): DeviceHardwareProfile {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)

        val totalRamBytes = memInfo.totalMem.coerceAtLeast(1L)
        val totalRamGb = totalRamBytes / (1024.0 * 1024.0 * 1024.0)
        val cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(2)

        val freeStorageBytes = runCatching {
            StatFs(context.filesDir.absolutePath).availableBytes
        }.getOrDefault(0L)

        val socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.takeUnless { it.isNullOrBlank() || it == Build.UNKNOWN }
                ?: Build.HARDWARE
        } else {
            Build.HARDWARE
        }

        val isEmulator = isRunningOnEmulator()
        val npuCapableSoc = !isEmulator && isFlagshipNpuSoc(socModel, Build.BOARD)

        val tier = when {
            totalRamGb < 5.0 -> HardwareTier.LOW_RAM_4GB       // 3GB–4GB RAM -> RBT Lite
            totalRamGb < 9.5 -> HardwareTier.MID_RAM_6_8GB     // 6GB–8GB RAM -> RBT Core
            totalRamGb < 14.0 -> HardwareTier.HIGH_RAM_12GB    // 12GB RAM -> RBT Pro
            else -> HardwareTier.FLAGSHIP_16GB_PLUS            // 16GB+ RAM -> RBT Infinity
        }

        // Strict thermal-safe CPU fallback cap (never exceeds 4 performance threads)
        val cappedCpuThreads = when (tier) {
            HardwareTier.LOW_RAM_4GB -> min(MAX_CPU_FALLBACK_THREADS, max(2, cpuCores / 2))
            else -> min(MAX_CPU_FALLBACK_THREADS, max(2, cpuCores))
        }

        val contextTokens = when (tier) {
            HardwareTier.LOW_RAM_4GB -> LIGHT_CONTEXT_TOKENS
            HardwareTier.FLAGSHIP_16GB_PLUS -> FLAGSHIP_CONTEXT_TOKENS
            else -> DEFAULT_CONTEXT_TOKENS
        }

        val fallbackChain = when {
            isEmulator -> listOf(AcceleratorBackend.CPU)
            npuCapableSoc -> listOf(
                AcceleratorBackend.GPU,
                AcceleratorBackend.NPU,
                AcceleratorBackend.CPU
            )
            else -> listOf(
                AcceleratorBackend.GPU,
                AcceleratorBackend.CPU
            )
        }

        return DeviceHardwareProfile(
            totalRamBytes = totalRamBytes,
            availableRamBytes = memInfo.availMem,
            freeStorageBytes = freeStorageBytes,
            isLowMemoryNow = memInfo.lowMemory,
            cpuCores = cpuCores,
            socModel = socModel,
            isEmulator = isEmulator,
            npuCapableSoc = npuCapableSoc,
            tier = tier,
            recommendedRbtModelId = tier.recommendedRbtModelId,
            recommendedContextTokens = contextTokens,
            recommendedCpuThreads = cappedCpuThreads,
            useMmap = true,
            preferredBackend = fallbackChain.first(),
            backendFallbackChain = fallbackChain
        )
    }

    private fun isRunningOnEmulator(): Boolean {
        return Build.FINGERPRINT.startsWith("generic") ||
            Build.FINGERPRINT.startsWith("unknown") ||
            Build.MODEL.contains("google_sdk") ||
            Build.MODEL.contains("Emulator") ||
            Build.MODEL.contains("Android SDK built for") ||
            Build.HARDWARE.contains("goldfish") ||
            Build.HARDWARE.contains("ranchu") ||
            Build.PRODUCT.contains("sdk_gphone")
    }

    private fun isFlagshipNpuSoc(socModel: String, board: String): Boolean {
        val combined = "$socModel $board".uppercase()
        return combined.contains("SM8650") || // Snapdragon 8 Gen 3
            combined.contains("SM8750") || // Snapdragon 8 Elite
            combined.contains("SM8550") || // Snapdragon 8 Gen 2
            combined.contains("TENSOR") ||
            combined.contains("MT6989") || // Dimensity 9300
            combined.contains("MT6991") || // Dimensity 9400
            combined.contains("MT6993")
    }
}
