package com.example.data.llm

import com.example.data.local.LocalModelEntity

/**
 * Presentation metadata for each proprietary RBT model tier shown in Settings -> RBT Models.
 */
data class RbtTierSpec(
    val modelId: String,
    val displayName: String,
    val approxSizeLabel: String,
    val ramTargetLabel: String,
    val speedTag: String,
    val intelligenceTag: String
)

/**
 * Proprietary 4-tier "RBT" on-device model registry for Soren AI (by Rebitto).
 * Zero weights are bundled inside the APK; every tier is downloaded in the background via
 * WorkManager with HTTP Range pause/resume and cryptographic SHA-256 verification.
 *
 * Remote asset coordinates remain strictly internal and are never displayed in UI or logs.
 */
object ModelCatalog {

    const val MODEL_ID_LITE = "rbt_lite"
    const val MODEL_ID_CORE = "rbt_core"
    const val MODEL_ID_PRO = "rbt_pro"
    const val MODEL_ID_INFINITY = "rbt_infinity"

    /** On-device download safety ceiling supporting up to flagship RBT Infinity weights. */
    const val MAX_MODEL_SIZE_BYTES: Long = 6_500L * 1024L * 1024L

    /** Legacy IDs migrated seamlessly on upgrade so prior downloads aren't lost. */
    val legacyToRbtMigrationMap: Map<String, String> = mapOf(
        "qwen3_0_6b_int4" to MODEL_ID_LITE,
        "qwen2_5_1_5b_int4" to MODEL_ID_CORE,
        "gemma4_e2b_int4" to MODEL_ID_PRO
    )

    val legacyModelIds: Set<String> = setOf(
        "qwen3_0_6b_int4",
        "gemma3_1b_int4",
        "qwen2_5_1_5b_int4",
        "gemma4_e2b_int4"
    )

    /** Internal fallback repo used if a tier's primary remote asset is temporarily unavailable. */
    internal const val FALLBACK_HIGH_TIER_REPO = "litert-community/gemma-4-E2B-it-litert-lm"
    internal const val FALLBACK_HIGH_TIER_FILE = "gemma-4-E2B-it.litertlm"

    val tierSpecsById: Map<String, RbtTierSpec> = listOf(
        RbtTierSpec(
            modelId = MODEL_ID_LITE,
            displayName = "RBT Lite",
            approxSizeLabel = "~900 MB",
            ramTargetLabel = "3GB–4GB RAM",
            speedTag = "Ultra Fast",
            intelligenceTag = "Everyday Empathy"
        ),
        RbtTierSpec(
            modelId = MODEL_ID_CORE,
            displayName = "RBT Core",
            approxSizeLabel = "~1.5 GB",
            ramTargetLabel = "6GB–8GB RAM",
            speedTag = "Fast GPU",
            intelligenceTag = "Balanced Intelligence"
        ),
        RbtTierSpec(
            modelId = MODEL_ID_PRO,
            displayName = "RBT Pro",
            approxSizeLabel = "~2.5 GB",
            ramTargetLabel = "12GB RAM",
            speedTag = "GPU Accelerated",
            intelligenceTag = "Deep Reasoning"
        ),
        RbtTierSpec(
            modelId = MODEL_ID_INFINITY,
            displayName = "RBT Infinity",
            approxSizeLabel = "~3.5 GB+",
            ramTargetLabel = "16GB+ RAM",
            speedTag = "Flagship GPU/NPU",
            intelligenceTag = "Maximum Intelligence"
        )
    ).associateBy { it.modelId }

    val defaultModels: List<LocalModelEntity> = listOf(
        LocalModelEntity(
            modelId = MODEL_ID_LITE,
            displayName = "RBT Lite",
            family = "RBT",
            parameterCount = "Lite",
            quantization = "INT4",
            description = "Ultra-light 4-bit quantized Soren AI model tuned for instant, warm conversations on 3GB–4GB RAM phones.",
            huggingFaceRepo = "litert-community/Qwen3-0.6B",
            fileName = "rbt_lite.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm",
            estimatedSizeBytes = 900L * 1024L * 1024L,
            requiresHfToken = false,
            minRamGb = 3
        ),
        LocalModelEntity(
            modelId = MODEL_ID_CORE,
            displayName = "RBT Core",
            family = "RBT",
            parameterCount = "Core",
            quantization = "INT4",
            description = "Balanced 4-bit quantized Soren AI model delivering thoughtful empathy, fast GPU replies, and reliable reasoning on 6GB–8GB RAM phones.",
            huggingFaceRepo = "litert-community/Qwen2.5-1.5B-Instruct",
            fileName = "rbt_core.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q4_ekv4096.litertlm",
            estimatedSizeBytes = 1_540L * 1024L * 1024L,
            requiresHfToken = false,
            minRamGb = 6
        ),
        LocalModelEntity(
            modelId = MODEL_ID_PRO,
            displayName = "RBT Pro",
            family = "RBT",
            parameterCount = "Pro",
            quantization = "INT4",
            description = "High-intelligence 4-bit quantized Soren AI model engineered for nuanced emotional support and deep reasoning on 12GB RAM devices.",
            huggingFaceRepo = "litert-community/gemma-4-E2B-it-litert-lm",
            fileName = "rbt_pro.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
            estimatedSizeBytes = 2_560L * 1024L * 1024L,
            requiresHfToken = false,
            minRamGb = 12
        ),
        LocalModelEntity(
            modelId = MODEL_ID_INFINITY,
            displayName = "RBT Infinity",
            family = "RBT",
            parameterCount = "Infinity",
            quantization = "INT4",
            description = "Flagship 4-bit quantized Soren AI model with maximum nuance, rich memory, and GPU/NPU acceleration for 16GB+ RAM flagships.",
            huggingFaceRepo = "litert-community/gemma-4-E4B-it-litert-lm",
            fileName = "rbt_infinity.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it.litertlm",
            estimatedSizeBytes = 3_680L * 1024L * 1024L,
            requiresHfToken = false,
            minRamGb = 16
        )
    )

    fun displayNameForId(modelId: String): String =
        tierSpecsById[modelId]?.displayName ?: "RBT Core"

    fun tierSpecFor(modelId: String): RbtTierSpec? = tierSpecsById[modelId]
}
