package com.example.data.remote

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.PropertyName
import com.google.firebase.firestore.ServerTimestamp

/**
 * Privacy-safe user account & lightweight Admin Panel telemetry stored at `/users/{userId}`.
 * Chat histories, prompts, attachments, and personal memories are NEVER uploaded to Firestore.
 */
@Keep
@IgnoreExtraProperties
data class UserAccount(
    @DocumentId val id: String = "",
    val userId: String = "",
    val email: String = "",
    val phoneNumber: String = "",
    val phone: String = "",
    val displayName: String = "",
    val name: String = "",
    val marketingOptIn: Boolean = false,
    val authMethod: String = AUTH_METHOD_GOOGLE,
    val activeRbtModel: String = "",
    val deviceRamGb: Double = 0.0,
    val fcmToken: String = "",
    @get:PropertyName("isOnline")
    @PropertyName("isOnline")
    val isOnline: Boolean = false,
    val totalChats: Long = 0L,
    @ServerTimestamp val lastActiveAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val resolvedName: String
        get() = name.ifBlank { displayName }

    val resolvedPhone: String
        get() = phone.ifBlank { phoneNumber }

    companion object {
        const val AUTH_METHOD_GOOGLE = "GOOGLE_ACCOUNT"
        const val AUTH_METHOD_PHONE_OTP_LINKED = "PHONE_OTP_LINKED"
    }
}
