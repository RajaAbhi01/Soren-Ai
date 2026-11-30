package com.example.ui.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.llm.DeviceHardwareProfile
import com.example.data.llm.LocalEngineState
import com.example.data.llm.LocalLlmEngineManager
import com.example.data.llm.ModelManagerRepository
import com.example.data.local.LocalModelEntity
import com.example.data.local.ModelDownloadStatus
import com.example.sync.AdminSyncScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ModelManagerBannerState(
    val isImporting: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

class ModelManagerViewModel(
    private val appContext: Context,
    private val modelRepository: ModelManagerRepository,
    private val engineManager: LocalLlmEngineManager
) : ViewModel() {

    val models: StateFlow<List<LocalModelEntity>> = modelRepository.models
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = emptyList()
        )

    val activeModel: StateFlow<LocalModelEntity?> = modelRepository.activeModel
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = null
        )

    val hardwareProfile: StateFlow<DeviceHardwareProfile> = engineManager.hardwareProfile
    val engineState: StateFlow<LocalEngineState> = engineManager.engineState

    private val _bannerState = MutableStateFlow(ModelManagerBannerState())
    val bannerState: StateFlow<ModelManagerBannerState> = _bannerState.asStateFlow()

    init {
        viewModelScope.launch {
            modelRepository.ensureCatalogSeeded()
            engineManager.refreshHardwareProfile()
        }
    }

    fun refreshHardware() {
        engineManager.refreshHardwareProfile()
    }

    fun startOrResumeDownload(modelId: String) {
        viewModelScope.launch {
            _bannerState.value = ModelManagerBannerState()
            modelRepository.startOrResumeDownload(modelId)
        }
    }

    fun pauseDownload(modelId: String) {
        viewModelScope.launch {
            modelRepository.pauseDownload(modelId)
        }
    }

    fun activateModel(model: LocalModelEntity) {
        if (model.status != ModelDownloadStatus.READY || model.localFilePath.isNullOrBlank()) return
        viewModelScope.launch {
            modelRepository.selectActiveModel(model.modelId)
            AdminSyncScheduler.queueDeviceMetadata(
                context = appContext,
                activeRbtModel = model.displayName,
                deviceRamGb = hardwareProfile.value.totalRamGb
            )
            _bannerState.value = ModelManagerBannerState(
                statusMessage = "${model.displayName} is now active for Soren AI."
            )
        }
    }

    fun warmUpActiveModel() {
        val model = activeModel.value ?: return
        val path = model.localFilePath ?: return
        engineManager.preloadModel(model.modelId, model.displayName, path)
    }

    fun unloadModelNow() {
        engineManager.unloadNow("Manually unloaded from RAM")
    }

    fun deleteModel(model: LocalModelEntity) {
        viewModelScope.launch {
            if (engineState.value.loadedModelId == model.modelId) {
                engineManager.unloadNow("Model deleted from device")
            }
            modelRepository.deleteModelFiles(model.modelId)
            _bannerState.value = ModelManagerBannerState(
                statusMessage = "Deleted ${model.displayName} weights from this phone."
            )
        }
    }

    fun importLocalModel(uri: Uri) {
        viewModelScope.launch {
            _bannerState.value = ModelManagerBannerState(isImporting = true)
            val result = modelRepository.importLocalModelFile(uri)
            _bannerState.value = result.fold(
                onSuccess = { imported ->
                    ModelManagerBannerState(
                        statusMessage = "Imported & SHA-256 verified ${imported.displayName}."
                    )
                },
                onFailure = { e ->
                    ModelManagerBannerState(
                        errorMessage = e.localizedMessage ?: "Failed to import local RBT weights."
                    )
                }
            )
        }
    }

    fun clearBanner() {
        _bannerState.value = ModelManagerBannerState()
    }
}
