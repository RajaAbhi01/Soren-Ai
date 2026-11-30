package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.ads.IsolatedAdManager
import com.example.auth.signOut
import com.example.data.llm.LocalLlmEngineManager
import com.example.data.llm.ModelManagerRepository
import com.example.data.local.LocalVaultRepository
import com.example.data.local.RebittoLocalDatabase
import com.example.data.remote.AppConfigRepository
import com.example.data.remote.FirestoreProvider
import com.example.data.remote.UserAccountRepository
import com.example.notifications.SorenFirebaseMessagingService
import com.example.security.configureAppCheck
import com.example.sync.UserPresenceManager
import com.example.ui.components.SorenAnimatedSplashOverlay
import com.example.ui.components.SorenAvatarBadge
import com.example.ui.screens.AccountSetupScreen
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.LoginScreen
import com.example.ui.screens.ModelManagerScreen
import com.example.ui.screens.PersonalMemoryScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.RebittoTheme
import com.example.ui.viewmodel.AccountUiState
import com.example.ui.viewmodel.AccountViewModel
import com.example.ui.viewmodel.ChatViewModel
import com.example.ui.viewmodel.ModelManagerViewModel
import com.example.util.SafeUrlLauncher
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class AuthenticatedDestination {
    CHAT,
    MODEL_MANAGER,
    SETTINGS,
    PERSONAL_MEMORY
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1 (REQUIRED): Configure App Check with launch intent before any UI or Firebase calls
        configureAppCheck(this, intent)

        // Register ProcessLifecycleOwner observers for local LLM RAM release and online presence sync
        LocalLlmEngineManager.getInstance(applicationContext)
        UserPresenceManager.getInstance(applicationContext).registerProcessObserver()
        SorenFirebaseMessagingService.ensureNotificationChannel(applicationContext)

        // Handle any link attached to an Admin Panel FCM push notification tap
        handleNotificationLinkIntent(intent)

        enableEdgeToEdge()

        setContent {
            RebittoTheme {
                RebittoAppRoot()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNotificationLinkIntent(intent)
    }

    private fun handleNotificationLinkIntent(intent: Intent?) {
        val extras = intent?.extras ?: return
        val rawUrl = extras.getString(SorenFirebaseMessagingService.EXTRA_NOTIFICATION_URL)
            ?: extras.getString("url")
            ?: extras.getString("link")
            ?: extras.getString("targetUrl")
        if (!rawUrl.isNullOrBlank()) {
            // Clear extras so configuration changes do not re-open the same link
            intent.removeExtra(SorenFirebaseMessagingService.EXTRA_NOTIFICATION_URL)
            intent.removeExtra("url")
            intent.removeExtra("link")
            intent.removeExtra("targetUrl")
            SafeUrlLauncher.openInCustomTabOrBrowser(this, rawUrl)
        }
    }

    override fun onDestroy() {
        if (isFinishing) {
            IsolatedAdManager.clearAllCachedAds()
        }
        super.onDestroy()
    }
}

@Composable
fun RebittoAppRoot() {
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
    var showLaunchSplash by rememberSaveable { mutableStateOf(true) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        val user = currentUser
        if (user == null) {
            LoginScreen(
                onAuthSuccess = { currentUser = Firebase.auth.currentUser }
            )
        } else {
            val uid = user.uid
            key(uid) {
                AuthenticatedRebittoShell(
                    currentUserId = uid,
                    authEmail = user.email.orEmpty(),
                    authDisplayName = user.displayName.orEmpty(),
                    onSessionEnded = { currentUser = Firebase.auth.currentUser }
                )
            }
        }

        // Official Soren Ai animated SVG draw-on splash played once when the app opens
        SorenAnimatedSplashOverlay(
            visible = showLaunchSplash,
            onFinished = { showLaunchSplash = false }
        )
    }
}

@Composable
private fun AuthenticatedRebittoShell(
    currentUserId: String,
    authEmail: String,
    authDisplayName: String,
    onSessionEnded: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val appConfigRepository = remember(context) { AppConfigRepository.getInstance(context) }

    // Attach real-time Firestore snapshot listeners on app_config/ads & app_config/distribution
    // strictly while authenticated, and clean up automatically on sign-out or user switch.
    DisposableEffect(currentUserId) {
        appConfigRepository.startListening()
        onDispose {
            appConfigRepository.stopListening()
        }
    }

    val accountViewModel: AccountViewModel = viewModel(
        key = "account_$currentUserId",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val db = FirestoreProvider.getInstance(app)
                val localDb = RebittoLocalDatabase.getInstance(app)
                AccountViewModel(
                    appContext = app,
                    accountRepository = UserAccountRepository(db),
                    localVaultRepository = LocalVaultRepository(app, localDb.localVaultDao()),
                    currentUserId = currentUserId
                )
            }
        }
    )

    val modelManagerViewModel: ModelManagerViewModel = viewModel(
        key = "models_$currentUserId",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val localDb = RebittoLocalDatabase.getInstance(app)
                ModelManagerViewModel(
                    appContext = app,
                    modelRepository = ModelManagerRepository(app, localDb.localModelDao()),
                    engineManager = LocalLlmEngineManager.getInstance(app)
                )
            }
        }
    )

    val chatViewModel: ChatViewModel = viewModel(
        key = "chat_$currentUserId",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val localDb = RebittoLocalDatabase.getInstance(app)
                ChatViewModel(
                    appContext = app,
                    localVaultRepository = LocalVaultRepository(app, localDb.localVaultDao()),
                    modelManagerRepository = ModelManagerRepository(app, localDb.localModelDao()),
                    localLlmEngineManager = LocalLlmEngineManager.getInstance(app),
                    currentUserId = currentUserId
                )
            }
        }
    )

    val accountState by accountViewModel.accountState.collectAsStateWithLifecycle()
    val accountActionState by accountViewModel.actionState.collectAsStateWithLifecycle()
    val distributionConfig by appConfigRepository.distributionConfig.collectAsStateWithLifecycle()
    var destination by rememberSaveable { mutableStateOf(AuthenticatedDestination.CHAT) }
    var dismissedUpdateVersion by rememberSaveable { mutableStateOf(0) }
    var notificationPermissionRequested by rememberSaveable(currentUserId) { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* Granted or denied gracefully without blocking the user */ }

    val handleSignOut: () -> Unit = {
        destination = AuthenticatedDestination.CHAT
        LocalLlmEngineManager.getInstance(context).unloadNow("Signed out")
        scope.launch {
            withContext(NonCancellable) {
                appConfigRepository.stopListening()
                UserPresenceManager.getInstance(context).markOfflineBeforeSignOut()
            }
            signOut(
                credentialManager = credentialManager,
                scope = scope,
                onSignOutComplete = onSessionEnded
            )
        }
    }

    when (val state = accountState) {
        is AccountUiState.Loading -> {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        SorenAvatarBadge(size = 48.dp)
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        Text(
                            text = "Loading Soren AI account…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        is AccountUiState.Error -> {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(24.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(
                            text = "Could not load account record",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(onClick = handleSignOut) {
                            Text("Sign Out & Retry")
                        }
                    }
                }
            }
        }

        is AccountUiState.NeedsRegistration -> {
            AccountSetupScreen(
                initialEmail = authEmail,
                initialDisplayName = authDisplayName,
                actionState = accountActionState,
                onSubmit = { email, phone, name, optIn ->
                    accountViewModel.registerAccount(
                        email = email,
                        phoneNumber = phone,
                        displayName = name,
                        marketingOptIn = optIn
                    )
                },
                onSignOutClick = handleSignOut
            )
        }

        is AccountUiState.Ready -> {
            // Immediately profile device RAM/storage/GPU, sync presence + FCM token, and flush offline queue
            LaunchedEffect(currentUserId) {
                chatViewModel.triggerPostLoginHardwareSetup()
                UserPresenceManager.getInstance(context).syncOnlineAndFcmToken()
                if (!notificationPermissionRequested &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPermissionRequested = true
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            val sessions by chatViewModel.sessions.collectAsStateWithLifecycle()
            val activeSessionId by chatViewModel.activeSessionId.collectAsStateWithLifecycle()
            val messages by chatViewModel.messages.collectAsStateWithLifecycle()
            val localFiles by chatViewModel.localFiles.collectAsStateWithLifecycle()
            val userMemories by chatViewModel.userMemories.collectAsStateWithLifecycle()
            val vaultStats by chatViewModel.vaultStats.collectAsStateWithLifecycle()
            val composerState by chatViewModel.composerState.collectAsStateWithLifecycle()
            val activeLocalModel by chatViewModel.activeLocalModel.collectAsStateWithLifecycle()
            val activeDownloadModel by chatViewModel.activeDownloadModel.collectAsStateWithLifecycle()
            val engineState by chatViewModel.engineState.collectAsStateWithLifecycle()
            val hardwareProfile by chatViewModel.hardwareProfile.collectAsStateWithLifecycle()

            when (destination) {
                AuthenticatedDestination.CHAT -> {
                    ChatScreen(
                        account = state.account,
                        sessions = sessions,
                        activeSessionId = activeSessionId,
                        messages = messages,
                        vaultStats = vaultStats,
                        activeLocalModel = activeLocalModel,
                        activeDownloadModel = activeDownloadModel,
                        engineState = engineState,
                        hardwareProfile = hardwareProfile,
                        composerState = composerState,
                        streamingTextFlow = chatViewModel.streamingText,
                        ttsRepliesFlow = chatViewModel.ttsReplies,
                        onInputChanged = chatViewModel::onInputChanged,
                        onSendPrompt = { overridePrompt ->
                            chatViewModel.sendPrompt(
                                overridePrompt = overridePrompt,
                                deviceContext = context
                            )
                        },
                        onStopGeneration = chatViewModel::stopGeneration,
                        onStartNewChat = chatViewModel::startNewChat,
                        onSelectSession = chatViewModel::selectSession,
                        onRenameSession = chatViewModel::renameSession,
                        onTogglePinSession = chatViewModel::togglePinSession,
                        onDeleteSession = chatViewModel::deleteSession,
                        onAttachUri = chatViewModel::attachLocalUri,
                        onAttachCameraBitmap = chatViewModel::attachCameraBitmap,
                        onClearAttachment = chatViewModel::clearPendingAttachment,
                        onToggleForceDeepSearch = chatViewModel::toggleDeepResearch,
                        onClearSearchMode = chatViewModel::clearSearchMode,
                        onToggleHandsFreeVoice = chatViewModel::toggleHandsFreeVoice,
                        onFollowUpClick = { prompt, preferDeep ->
                            chatViewModel.sendFollowUp(
                                followUpPrompt = prompt,
                                preferDeepResearch = preferDeep,
                                deviceContext = context
                            )
                        },
                        onPauseModelDownload = chatViewModel::pauseModelDownload,
                        onPrewarmModel = chatViewModel::prewarmActiveModel,
                        onDismissError = chatViewModel::dismissError,
                        onChatScreenExited = chatViewModel::onChatScreenExited,
                        onOpenModelManager = {
                            modelManagerViewModel.refreshHardware()
                            modelManagerViewModel.clearBanner()
                            destination = AuthenticatedDestination.MODEL_MANAGER
                        },
                        onOpenSettings = {
                            accountViewModel.clearActionMessages()
                            destination = AuthenticatedDestination.SETTINGS
                        }
                    )
                }

                AuthenticatedDestination.MODEL_MANAGER -> {
                    val models by modelManagerViewModel.models.collectAsStateWithLifecycle()
                    val bannerState by modelManagerViewModel.bannerState.collectAsStateWithLifecycle()

                    ModelManagerScreen(
                        models = models,
                        hardwareProfile = hardwareProfile,
                        engineState = engineState,
                        bannerState = bannerState,
                        onBack = { destination = AuthenticatedDestination.CHAT },
                        onDownloadOrResume = modelManagerViewModel::startOrResumeDownload,
                        onPauseDownload = modelManagerViewModel::pauseDownload,
                        onActivateModel = modelManagerViewModel::activateModel,
                        onDeleteModel = modelManagerViewModel::deleteModel,
                        onWarmUpActive = modelManagerViewModel::warmUpActiveModel,
                        onUnloadNow = modelManagerViewModel::unloadModelNow,
                        onImportLocalModel = modelManagerViewModel::importLocalModel
                    )
                }

                AuthenticatedDestination.SETTINGS -> {
                    SettingsScreen(
                        account = state.account,
                        vaultStats = vaultStats,
                        localFiles = localFiles,
                        activeLocalModel = activeLocalModel,
                        hardwareProfile = hardwareProfile,
                        engineState = engineState,
                        actionState = accountActionState,
                        onBack = {
                            accountViewModel.clearActionMessages()
                            destination = AuthenticatedDestination.CHAT
                        },
                        onOpenModelManager = {
                            modelManagerViewModel.refreshHardware()
                            modelManagerViewModel.clearBanner()
                            destination = AuthenticatedDestination.MODEL_MANAGER
                        },
                        onOpenPersonalMemory = {
                            destination = AuthenticatedDestination.PERSONAL_MEMORY
                        },
                        onToggleMarketingOptIn = accountViewModel::toggleMarketingOptIn,
                        onUpdateContactProfile = accountViewModel::updateContactProfile,
                        onDeleteVaultFile = chatViewModel::deleteVaultFile,
                        onClearLocalVault = chatViewModel::clearAllLocalVault,
                        onSignOut = handleSignOut,
                        onConfirmDeleteAccount = {
                            LocalLlmEngineManager.getInstance(context).unloadNow("Account deleted")
                            appConfigRepository.stopListening()
                            accountViewModel.deleteAccountPermanently(
                                credentialManager = credentialManager,
                                onCompleted = {
                                    destination = AuthenticatedDestination.CHAT
                                    onSessionEnded()
                                }
                            )
                        }
                    )
                }

                AuthenticatedDestination.PERSONAL_MEMORY -> {
                    PersonalMemoryScreen(
                        memories = userMemories,
                        onBack = { destination = AuthenticatedDestination.SETTINGS },
                        onAddMemory = chatViewModel::addManualMemory,
                        onDeleteMemory = chatViewModel::deleteMemory,
                        onClearAllMemories = chatViewModel::clearAllMemories
                    )
                }
            }

            // Live app update prompt driven by Admin Panel `/app_config/distribution`
            val hasUpdate = distributionConfig.hasAvailableUpdate(BuildConfig.VERSION_CODE)
            val isMandatory = distributionConfig.isUpdateMandatory(BuildConfig.VERSION_CODE)
            if (hasUpdate && (isMandatory || dismissedUpdateVersion != distributionConfig.latestVersionCode)) {
                AlertDialog(
                    onDismissRequest = {
                        if (!isMandatory) {
                            dismissedUpdateVersion = distributionConfig.latestVersionCode
                        }
                    },
                    title = {
                        Text(
                            text = if (distributionConfig.latestVersionName.isNotBlank()) {
                                "Soren Ai ${distributionConfig.latestVersionName} Available"
                            } else {
                                "Update Available"
                            }
                        )
                    },
                    text = {
                        Text(
                            text = distributionConfig.releaseNotes.ifBlank {
                                "A newer version of Soren Ai is ready with performance and model improvements."
                            }
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                SafeUrlLauncher.openInCustomTabOrBrowser(
                                    context,
                                    distributionConfig.apkDownloadUrl
                                )
                            },
                            modifier = Modifier.testTag("distribution_update_now_button")
                        ) {
                            Text("Update Now")
                        }
                    },
                    dismissButton = if (!isMandatory) {
                        {
                            TextButton(
                                onClick = {
                                    dismissedUpdateVersion = distributionConfig.latestVersionCode
                                },
                                modifier = Modifier.testTag("distribution_update_later_button")
                            ) {
                                Text("Later")
                            }
                        }
                    } else null
                )
            }
        }
    }
}
