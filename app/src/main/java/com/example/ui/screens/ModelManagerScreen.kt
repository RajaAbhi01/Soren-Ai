package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.llm.DeviceHardwareProfile
import com.example.data.llm.LocalEngineLifecycle
import com.example.data.llm.LocalEngineState
import com.example.data.llm.ModelCatalog
import com.example.data.local.LocalModelEntity
import com.example.data.local.ModelDownloadStatus
import com.example.ui.viewmodel.ModelManagerBannerState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModelManagerScreen(
    models: List<LocalModelEntity>,
    hardwareProfile: DeviceHardwareProfile,
    engineState: LocalEngineState,
    bannerState: ModelManagerBannerState,
    onBack: () -> Unit,
    onDownloadOrResume: (String) -> Unit,
    onPauseDownload: (String) -> Unit,
    onActivateModel: (LocalModelEntity) -> Unit,
    onDeleteModel: (LocalModelEntity) -> Unit,
    onWarmUpActive: () -> Unit,
    onUnloadNow: () -> Unit,
    onImportLocalModel: (Uri) -> Unit
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    var pendingDownloadModelId by remember { mutableStateOf<String?>(null) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        pendingDownloadModelId?.let { id ->
            pendingDownloadModelId = null
            onDownloadOrResume(id)
        }
    }

    val localModelPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onImportLocalModel(uri)
    }

    val triggerDownloadWithPermissionCheck: (String) -> Unit = { modelId ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingDownloadModelId = modelId
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            onDownloadOrResume(modelId)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("model_manager_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Column {
                    Text(
                        text = stringResource(R.string.rbt_models_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "Soren AI On-Device Intelligence • SHA-256 Verified",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (bannerState.errorMessage != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = bannerState.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                } else if (bannerState.statusMessage != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = bannerState.statusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                // 1. Hardware-Aware Auto-Profiler & 30s RAM Watchdog Card
                HardwareAdaptiveCard(
                    profile = hardwareProfile,
                    engineState = engineState,
                    hasActiveReadyModel = models.any { it.isActive && it.status == ModelDownloadStatus.READY },
                    onWarmUp = onWarmUpActive,
                    onUnloadNow = onUnloadNow
                )

                // 2. Proprietary 4-Tier RBT Model Lineup Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "RBT On-Device Lineup",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "100% Local • INT4",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                models.forEach { model ->
                    val isRecommended = model.modelId == hardwareProfile.recommendedRbtModelId
                    RbtModelCard(
                        model = model,
                        isRecommended = isRecommended,
                        deviceRamGb = hardwareProfile.totalRamGb,
                        onDownloadOrResume = { triggerDownloadWithPermissionCheck(model.modelId) },
                        onPause = { onPauseDownload(model.modelId) },
                        onActivate = { onActivateModel(model) },
                        onDelete = { onDeleteModel(model) }
                    )
                }

                // 3. Offline Weight Import (zero third-party or raw model branding)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant,
                            RoundedCornerShape(20.dp)
                        )
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Offline Backup Import",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Already transferred an RBT weight package to your phone? Import it directly from device storage with automatic SHA-256 verification.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    OutlinedButton(
                        onClick = { localModelPicker.launch(arrayOf("*/*")) },
                        enabled = !bannerState.isImporting,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("import_local_litertlm_button")
                    ) {
                        if (bannerState.isImporting) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Importing & verifying SHA-256…")
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.FileOpen,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Import Local Weight File")
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HardwareAdaptiveCard(
    profile: DeviceHardwareProfile,
    engineState: LocalEngineState,
    hasActiveReadyModel: Boolean,
    onWarmUp: () -> Unit,
    onUnloadNow: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Memory,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "Device Hardware Profile",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(50)
            ) {
                Text(
                    text = profile.recommendedRbtDisplayName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }

        Text(
            text = profile.tier.summary,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            HardwareMetricChip("RAM", String.format("%.1f / %.1f GB free", profile.availableRamGb, profile.totalRamGb))
            HardwareMetricChip("Storage", String.format("%.1f GB free", profile.freeStorageGb))
            HardwareMetricChip("KV-Cache", "${profile.recommendedContextTokens} tokens")
            HardwareMetricChip("Backend", (engineState.activeBackend ?: profile.preferredBackend).displayName)
            HardwareMetricChip("CPU Cap", "≤ ${profile.recommendedCpuThreads} threads")
            HardwareMetricChip("Streaming", if (profile.useMmap) "mmap direct" else "Heap")
            engineState.lastFirstTokenMs?.let { ttft ->
                HardwareMetricChip("First Token", "${ttft} ms")
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // RAM Monitor (silently frees memory after 180s idle or on minimize)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(
                            when (engineState.lifecycle) {
                                LocalEngineLifecycle.READY,
                                LocalEngineLifecycle.GENERATING -> MaterialTheme.colorScheme.primary
                                LocalEngineLifecycle.LOADING -> MaterialTheme.colorScheme.secondary
                                LocalEngineLifecycle.ERROR -> MaterialTheme.colorScheme.error
                                LocalEngineLifecycle.UNLOADED -> MaterialTheme.colorScheme.outline
                            }
                        )
                )
                Column {
                    Text(
                        text = when (engineState.lifecycle) {
                            LocalEngineLifecycle.UNLOADED -> "Model Unloaded (0 MB active RAM)"
                            LocalEngineLifecycle.LOADING -> "Loading ${engineState.loadedModelName.orEmpty()}…"
                            LocalEngineLifecycle.GENERATING -> "Running on ${engineState.activeBackend?.shortBadge ?: "Device"}…"
                            LocalEngineLifecycle.READY -> "Ready in RAM (${engineState.loadedModelName.orEmpty()})"
                            LocalEngineLifecycle.ERROR -> "Engine paused"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = engineState.lastUnloadReason
                            ?: "Thermal & RAM guard: automatically frees memory when idle or minimized.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (engineState.lifecycle == LocalEngineLifecycle.READY) {
                TextButton(
                    onClick = onUnloadNow,
                    modifier = Modifier.testTag("unload_ram_now_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CleaningServices,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Unload")
                }
            } else if (engineState.lifecycle == LocalEngineLifecycle.UNLOADED && hasActiveReadyModel) {
                TextButton(
                    onClick = onWarmUp,
                    modifier = Modifier.testTag("warm_up_model_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FlashOn,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Warm Up")
                }
            }
        }
    }
}

@Composable
private fun HardwareMetricChip(label: String, value: String) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RbtModelCard(
    model: LocalModelEntity,
    isRecommended: Boolean,
    deviceRamGb: Double,
    onDownloadOrResume: () -> Unit,
    onPause: () -> Unit,
    onActivate: () -> Unit,
    onDelete: () -> Unit
) {
    val tierSpec = ModelCatalog.tierSpecFor(model.modelId)
    val total = model.totalBytes.takeIf { it > 0L } ?: model.estimatedSizeBytes
    val progress = if (total > 0L) {
        (model.downloadedBytes.toFloat() / total.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val ramWarning = deviceRamGb + 0.5 < model.minRamGb

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(
                width = if (model.isActive || isRecommended) 1.5.dp else 1.dp,
                color = when {
                    model.isActive -> MaterialTheme.colorScheme.primary
                    isRecommended -> MaterialTheme.colorScheme.secondary
                    else -> MaterialTheme.colorScheme.outlineVariant
                },
                shape = RoundedCornerShape(20.dp)
            )
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (isRecommended) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                    .testTag("recommended_badge_${model.modelId}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = "Recommended for your phone",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = model.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = tierSpec?.approxSizeLabel ?: formatMegabytes(total),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = model.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (model.isActive && model.status == ModelDownloadStatus.READY) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = "Active RBT model",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "Active",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }

        // Speed, Intelligence & RAM target tags
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (tierSpec != null) {
                ModelTagPill(text = tierSpec.speedTag)
                ModelTagPill(text = tierSpec.intelligenceTag)
                ModelTagPill(
                    text = tierSpec.ramTargetLabel,
                    isWarning = ramWarning
                )
            } else {
                ModelTagPill(text = "INT4 Quantized")
                ModelTagPill(text = formatMegabytes(total))
            }
            if (model.verifiedSha256 != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VerifiedUser,
                        contentDescription = "SHA-256 verified",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "Verified",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        // Progress bar for active, queued, paused, or verifying states
        when (model.status) {
            ModelDownloadStatus.QUEUED -> {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = "Setting up ${model.displayName} (waiting for network)…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            ModelDownloadStatus.DOWNLOADING -> {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "Downloading ${formatMegabytes(model.downloadedBytes)} / ${formatMegabytes(total)} (${(progress * 100).toInt()}%)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            ModelDownloadStatus.PAUSED -> {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "Paused at ${formatMegabytes(model.downloadedBytes)} / ${formatMegabytes(total)} (${(progress * 100).toInt()}%)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            ModelDownloadStatus.VERIFYING -> {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = "Verifying cryptographic SHA-256 checksum…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            else -> Unit
        }

        if (!model.errorMessage.isNullOrBlank()) {
            Text(
                text = model.errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }

        // Action row: Download / Pause / Resume / Switch Active Model / Delete
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            when (model.status) {
                ModelDownloadStatus.NOT_DOWNLOADED, ModelDownloadStatus.FAILED -> {
                    Button(
                        onClick = onDownloadOrResume,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("download_model_${model.modelId}")
                    ) {
                        Icon(
                            imageVector = if (model.status == ModelDownloadStatus.FAILED) {
                                Icons.Outlined.Refresh
                            } else {
                                Icons.Outlined.Download
                            },
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (model.status == ModelDownloadStatus.FAILED) "Retry Download" else "Download ${model.displayName}")
                    }
                }

                ModelDownloadStatus.QUEUED, ModelDownloadStatus.DOWNLOADING -> {
                    OutlinedButton(
                        onClick = onPause,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pause_model_${model.modelId}")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Pause,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Pause")
                    }
                }

                ModelDownloadStatus.PAUSED -> {
                    Button(
                        onClick = onDownloadOrResume,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("resume_model_${model.modelId}")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Resume")
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.testTag("cancel_delete_model_${model.modelId}")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "Discard partial download",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                ModelDownloadStatus.VERIFYING -> {
                    OutlinedButton(
                        onClick = {},
                        enabled = false,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Verifying Integrity…")
                    }
                }

                ModelDownloadStatus.READY -> {
                    if (!model.isActive) {
                        Button(
                            onClick = onActivate,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("activate_model_${model.modelId}")
                        ) {
                            Text("Switch to ${model.displayName}")
                        }
                    } else {
                        OutlinedButton(
                            onClick = {},
                            enabled = false,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Active Model")
                        }
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.testTag("delete_model_${model.modelId}")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "Delete ${model.displayName} weights",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelTagPill(
    text: String,
    isWarning: Boolean = false
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = if (isWarning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (isWarning) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f)
                else MaterialTheme.colorScheme.surfaceContainer
            )
            .padding(horizontal = 8.dp, vertical = 4.dp)
    )
}

private fun formatMegabytes(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) String.format("%.2f GB", mb / 1024.0)
    else String.format("%.0f MB", mb)
}
