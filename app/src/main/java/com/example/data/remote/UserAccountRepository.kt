package com.example.data.remote

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlin.math.roundToInt

/**
 * Manages ONLY the user's privacy-safe account record & usage telemetry in Firestore (`/users/{userId}`).
 * Never stores chats, prompts, attachments, or personal memories in Firestore.
 */
class UserAccountRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(FirestoreProvider.getInstance(context))

    private fun requireUserId(): String {
        val uid = auth.currentUser?.uid
        check(!uid.isNullOrBlank()) {
            "User must be signed in with Google before accessing Firestore."
        }
        return uid
    }

    fun observeAccount(userId: String): Flow<UserAccount?> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Refusing cross-user account observation." }
        val docPath = "users/$uid"
        emitAll(
            db.collection(COLLECTION_USERS).document(uid)
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            UserAccount::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else {
                        null
                    }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, docPath)
                    }
                    throw error
                }
        )
    }

    suspend fun createAccount(
        email: String,
        phoneNumber: String,
        displayName: String,
        marketingOptIn: Boolean,
        activeRbtModel: String? = null,
        deviceRamGb: Double? = null,
        fcmToken: String? = null
    ): Result<Unit> {
        val cleanEmail = email.trim()
        val cleanPhone = phoneNumber.trim()
        val cleanName = displayName.trim().take(MAX_DISPLAY_NAME_LENGTH)
        val cleanModel = activeRbtModel?.trim()?.take(MAX_MODEL_NAME_LENGTH)?.takeIf { it.isNotEmpty() }
        val cleanToken = fcmToken?.trim()?.take(MAX_FCM_TOKEN_LENGTH)?.takeIf { it.isNotEmpty() }
        val cleanRam = deviceRamGb?.takeIf { it in 0.0..128.0 }?.let { (it * 10.0).roundToInt() / 10.0 }

        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
            require(isValidEmail(cleanEmail)) { "Please enter a valid email address." }
            require(isValidPhone(cleanPhone)) { "Please enter a valid phone number (7–20 digits)." }

            val docRef = db.collection(COLLECTION_USERS).document(uid)
            docPath = docRef.path

            val payload = mapOf<String, Any?>(
                "userId" to uid,
                "email" to cleanEmail,
                "phoneNumber" to cleanPhone,
                "phone" to cleanPhone,
                "displayName" to cleanName.takeIf { it.isNotEmpty() },
                "name" to cleanName.takeIf { it.isNotEmpty() },
                "marketingOptIn" to marketingOptIn,
                "authMethod" to UserAccount.AUTH_METHOD_GOOGLE,
                "activeRbtModel" to cleanModel,
                "deviceRamGb" to cleanRam,
                "fcmToken" to cleanToken,
                "isOnline" to true,
                "totalChats" to 0L,
                "lastActiveAt" to FieldValue.serverTimestamp(),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateMarketingOptIn(marketingOptIn: Boolean): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
            val docRef = db.collection(COLLECTION_USERS).document(uid)
            docPath = docRef.path
            docRef.update(
                mapOf(
                    "marketingOptIn" to marketingOptIn,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateContactProfile(
        phoneNumber: String,
        displayName: String
    ): Result<Unit> {
        val cleanPhone = phoneNumber.trim()
        val cleanName = displayName.trim().take(MAX_DISPLAY_NAME_LENGTH)
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
            require(isValidPhone(cleanPhone)) { "Please enter a valid phone number (7–20 digits)." }
            val docRef = db.collection(COLLECTION_USERS).document(uid)
            docPath = docRef.path
            docRef.update(
                mapOf(
                    "phoneNumber" to cleanPhone,
                    "phone" to cleanPhone,
                    "displayName" to cleanName,
                    "name" to cleanName,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    /**
     * Updates lightweight lifecycle presence (`isOnline` + `lastActiveAt`) on `/users/{uid}`.
     * Safely fails as `Result.failure` if user has not completed registration yet or is offline.
     */
    suspend fun updatePresence(isOnline: Boolean): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
            val docRef = db.collection(COLLECTION_USERS).document(uid)
            docPath = docRef.path
            docRef.update(
                mapOf(
                    "isOnline" to isOnline,
                    "lastActiveAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    /**
     * Atomically syncs offline/online queued usage counts (`totalChats`), active RBT model,
     * device RAM, FCM token, and optional Admin Panel alias backfill (`name` / `phone`) on `/users/{uid}`.
     * Zero chat content or personal memories are ever included.
     */
    suspend fun syncTelemetryBatch(
        chatDelta: Long = 0L,
        activeRbtModel: String? = null,
        deviceRamGb: Double? = null,
        fcmToken: String? = null,
        isOnline: Boolean? = null
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
            val docRef = db.collection(COLLECTION_USERS).document(uid)
            docPath = docRef.path

            val updates = LinkedHashMap<String, Any>()
            if (chatDelta > 0L) {
                updates["totalChats"] = FieldValue.increment(chatDelta)
            }
            activeRbtModel?.trim()?.take(MAX_MODEL_NAME_LENGTH)?.takeIf { it.isNotEmpty() }?.let {
                updates["activeRbtModel"] = it
            }
            deviceRamGb?.takeIf { it in 0.0..128.0 }?.let {
                updates["deviceRamGb"] = (it * 10.0).roundToInt() / 10.0
            }
            fcmToken?.trim()?.take(MAX_FCM_TOKEN_LENGTH)?.takeIf { it.isNotEmpty() }?.let {
                updates["fcmToken"] = it
            }
            if (isOnline != null) {
                updates["isOnline"] = isOnline
            }
            if (updates.isEmpty()) {
                return Result.success(Unit)
            }
            updates["lastActiveAt"] = FieldValue.serverTimestamp()
            updates["updatedAt"] = FieldValue.serverTimestamp()

            docRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteAccountRecord(): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
            val docRef = db.collection(COLLECTION_USERS).document(uid)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    companion object {
        const val COLLECTION_USERS = "users"
        const val MAX_DISPLAY_NAME_LENGTH = 100
        const val MAX_MODEL_NAME_LENGTH = 80
        const val MAX_FCM_TOKEN_LENGTH = 512
        private val EMAIL_REGEX = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
        private val PHONE_REGEX = Regex("^\\+?[0-9\\-\\s()]{7,20}$")

        fun isValidEmail(email: String): Boolean {
            val trimmed = email.trim()
            return trimmed.length in 5..254 && EMAIL_REGEX.matches(trimmed)
        }

        fun isValidPhone(phone: String): Boolean {
            val trimmed = phone.trim()
            val digits = trimmed.count { it.isDigit() }
            return trimmed.length in 7..20 && digits >= 7 && PHONE_REGEX.matches(trimmed)
        }
    }
}
