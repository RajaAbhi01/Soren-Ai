package com.example.ui.viewmodel

import android.content.Context
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.llm.HardwareProfileDetector
import com.example.data.local.LocalVaultRepository
import com.example.data.remote.UserAccount
import com.example.data.remote.UserAccountRepository
import com.example.sync.OfflineSyncStore
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

sealed interface AccountUiState {
    data object Loading : AccountUiState
    data object NeedsRegistration : AccountUiState
    data class Ready(val account: UserAccount) : AccountUiState
    data class Error(val message: String) : AccountUiState
}

data class AccountActionState(
    val isSubmitting: Boolean = false,
    val isDeleting: Boolean = false,
    val errorMessage: String? = null,
    val statusMessage: String? = null
)

class AccountViewModel(
    private val appContext: Context,
    private val accountRepository: UserAccountRepository,
    private val localVaultRepository: LocalVaultRepository,
    private val currentUserId: String
) : ViewModel() {

    val accountState: StateFlow<AccountUiState> = accountRepository.observeAccount(currentUserId)
        .map<UserAccount?, AccountUiState> { account ->
            if (account == null) AccountUiState.NeedsRegistration
            else AccountUiState.Ready(account)
        }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing account document", rootError)
            emit(AccountUiState.Error(rootError.message ?: "Failed to load account profile."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = AccountUiState.Loading
        )

    private val _actionState = MutableStateFlow(AccountActionState())
    val actionState: StateFlow<AccountActionState> = _actionState.asStateFlow()

    fun clearActionMessages() {
        _actionState.value = _actionState.value.copy(errorMessage = null, statusMessage = null)
    }

    fun registerAccount(
        email: String,
        phoneNumber: String,
        displayName: String,
        marketingOptIn: Boolean
    ) {
        if (!UserAccountRepository.isValidEmail(email)) {
            _actionState.value = AccountActionState(errorMessage = "Enter a valid email address.")
            return
        }
        if (!UserAccountRepository.isValidPhone(phoneNumber)) {
            _actionState.value = AccountActionState(
                errorMessage = "Enter a valid phone number with 7–20 digits (e.g. +1 555 010 2030)."
            )
            return
        }

        viewModelScope.launch {
            _actionState.value = AccountActionState(isSubmitting = true)
            val hardware = HardwareProfileDetector.detect(appContext)
            val pendingSnapshot = OfflineSyncStore.getInstance(appContext).snapshotUserSync(currentUserId)
            val result = accountRepository.createAccount(
                email = email,
                phoneNumber = phoneNumber,
                displayName = displayName,
                marketingOptIn = marketingOptIn,
                activeRbtModel = pendingSnapshot.activeRbtModel ?: hardware.recommendedRbtDisplayName,
                deviceRamGb = hardware.totalRamGb,
                fcmToken = pendingSnapshot.fcmToken
            )
            _actionState.value = result.fold(
                onSuccess = { AccountActionState(statusMessage = "Account activated.") },
                onFailure = { e ->
                    AccountActionState(
                        errorMessage = e.localizedMessage ?: "Failed to save account record."
                    )
                }
            )
        }
    }

    fun toggleMarketingOptIn(enabled: Boolean) {
        viewModelScope.launch {
            _actionState.value = _actionState.value.copy(isSubmitting = true, errorMessage = null)
            val result = accountRepository.updateMarketingOptIn(enabled)
            _actionState.value = result.fold(
                onSuccess = {
                    AccountActionState(
                        statusMessage = if (enabled) {
                            "Subscribed to Soren AI & Rebitto product updates."
                        } else {
                            "Unsubscribed from Soren AI & Rebitto marketing emails."
                        }
                    )
                },
                onFailure = { e ->
                    AccountActionState(
                        errorMessage = e.localizedMessage ?: "Could not update email preference."
                    )
                }
            )
        }
    }

    fun updateContactProfile(phoneNumber: String, displayName: String) {
        if (!UserAccountRepository.isValidPhone(phoneNumber)) {
            _actionState.value = AccountActionState(
                errorMessage = "Enter a valid phone number (7–20 digits)."
            )
            return
        }
        viewModelScope.launch {
            _actionState.value = _actionState.value.copy(isSubmitting = true, errorMessage = null)
            val result = accountRepository.updateContactProfile(phoneNumber, displayName)
            _actionState.value = result.fold(
                onSuccess = { AccountActionState(statusMessage = "Contact profile saved.") },
                onFailure = { e ->
                    AccountActionState(
                        errorMessage = e.localizedMessage ?: "Failed to update contact profile."
                    )
                }
            )
        }
    }

    /**
     * Permanently deletes the user's account record from Firestore, erases all locally
     * encrypted chats/files on-device, deletes the Firebase Auth account, and signs out cleanly.
     */
    fun deleteAccountPermanently(
        credentialManager: CredentialManager,
        onCompleted: () -> Unit
    ) {
        viewModelScope.launch {
            _actionState.value = AccountActionState(isDeleting = true)
            withContext(NonCancellable) {
                val deleteDocResult = accountRepository.deleteAccountRecord()
                if (deleteDocResult.isFailure) {
                    _actionState.value = AccountActionState(
                        isDeleting = false,
                        errorMessage = deleteDocResult.exceptionOrNull()?.localizedMessage
                            ?: "Could not delete backend account record."
                    )
                    return@withContext
                }

                // Erase 100% of local encrypted chats, messages, and vault files for this user
                try {
                    localVaultRepository.wipeAllLocalDataForUser(currentUserId)
                } catch (e: Exception) {
                    Log.w(TAG, "Local vault wipe encountered an error", e)
                }

                // Attempt to delete the Firebase Auth user as well
                try {
                    Firebase.auth.currentUser?.delete()?.await()
                } catch (e: FirebaseAuthRecentLoginRequiredException) {
                    Log.w(TAG, "Auth user delete requires recent sign-in; backend record already removed.", e)
                } catch (e: Exception) {
                    Log.w(TAG, "Firebase Auth user deletion warning: ${e.message}")
                }

                try {
                    credentialManager.clearCredentialState(ClearCredentialStateRequest())
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to clear credential state on delete: ${e.message}")
                } finally {
                    Firebase.auth.signOut()
                    _actionState.value = AccountActionState()
                    onCompleted()
                }
            }
        }
    }

    companion object {
        private const val TAG = "AccountViewModel"
        private const val STOP_TIMEOUT_MS = 5000L
    }
}
