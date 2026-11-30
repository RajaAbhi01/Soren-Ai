package com.example.sync

import android.content.Context
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.example.data.remote.UserAccountRepository
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Lifecycle-driven presence & FCM token synchronizer for `/users/{uid}`.
 *
 * - Sets `isOnline = true` + `lastActiveAt` whenever Soren AI enters foreground and triggers
 *   `AdminSyncScheduler.enqueueFlush(...)` to drain any offline-queued chat or ad metrics.
 * - Sets `isOnline = false` + `lastActiveAt` when the app moves to background or before sign-out.
 */
class UserPresenceManager private constructor(
    private val appContext: Context
) : DefaultLifecycleObserver {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var registered = false

    fun registerProcessObserver() {
        if (registered) return
        synchronized(this) {
            if (registered) return
            ProcessLifecycleOwner.get().lifecycle.addObserver(this)
            registered = true
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        syncOnlineAndFcmToken()
    }

    override fun onStop(owner: LifecycleOwner) {
        val uid = Firebase.auth.currentUser?.uid
        if (uid.isNullOrBlank()) return
        scope.launch {
            UserAccountRepository(appContext).updatePresence(isOnline = false)
        }
    }

    fun syncOnlineAndFcmToken() {
        val uid = Firebase.auth.currentUser?.uid
        if (uid.isNullOrBlank()) return

        scope.launch {
            UserAccountRepository(appContext).updatePresence(isOnline = true)

            runCatching {
                val token = FirebaseMessaging.getInstance().token.await()
                if (!token.isNullOrBlank()) {
                    AdminSyncScheduler.queueDeviceMetadata(
                        context = appContext,
                        fcmToken = token
                    )
                }
            }.onFailure { e ->
                Log.d(TAG, "FCM token fetch deferred: ${e.message}")
            }

            AdminSyncScheduler.enqueueFlush(appContext)
        }
    }

    /**
     * Must be invoked inside `withContext(NonCancellable)` BEFORE `Firebase.auth.signOut()`
     * so the presence update completes while the user's auth token is still valid.
     */
    suspend fun markOfflineBeforeSignOut() {
        val uid = Firebase.auth.currentUser?.uid
        if (uid.isNullOrBlank()) return
        runCatching {
            UserAccountRepository(appContext).updatePresence(isOnline = false)
        }
    }

    companion object {
        private const val TAG = "UserPresenceManager"

        @Volatile
        private var instance: UserPresenceManager? = null

        fun getInstance(context: Context): UserPresenceManager {
            return instance ?: synchronized(this) {
                instance ?: UserPresenceManager(context.applicationContext).also { instance = it }
            }
        }
    }
}
