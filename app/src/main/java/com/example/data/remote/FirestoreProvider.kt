package com.example.data.remote

import android.content.Context
import android.util.Log
import com.example.R
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.PersistentCacheSettings

/**
 * Centralized single-named-database Firestore provider with local offline disk persistence
 * explicitly enabled so `app_config/ads`, `app_config/distribution`, and `users/{uid}` stay
 * responsive online and offline.
 *
 * Always resolves `R.string.firestore_database_id` (never parameterless `(default)`).
 */
object FirestoreProvider {

    private const val TAG = "FirestoreProvider"
    private const val LOCAL_CACHE_BYTES = 40L * 1024L * 1024L // 40 MB lightweight disk cache

    @Volatile
    private var configured = false

    fun getInstance(context: Context): FirebaseFirestore {
        val appContext = context.applicationContext
        val databaseId = appContext.getString(R.string.firestore_database_id)
        val db = FirebaseFirestore.getInstance(databaseId)
        if (!configured) {
            synchronized(this) {
                if (!configured) {
                    runCatching {
                        val settings = FirebaseFirestoreSettings.Builder()
                            .setLocalCacheSettings(
                                PersistentCacheSettings.newBuilder()
                                    .setSizeBytes(LOCAL_CACHE_BYTES)
                                    .build()
                            )
                            .build()
                        db.firestoreSettings = settings
                    }.onFailure { e ->
                        // Already initialized by an earlier Firestore call; default persistent cache remains active.
                        Log.d(TAG, "Firestore settings already locked: ${e.message}")
                    }
                    configured = true
                }
            }
        }
        return db
    }
}
