# R8 / ProGuard rules for Rebitto ultra-lightweight release builds (<20 MB)

# Keep LiteRT-LM JNI bindings intact
-keep class com.google.ai.edge.litertlm.** { *; }
-dontwarn com.google.ai.edge.litertlm.**

# Keep WorkManager worker constructors
-keep class com.example.data.llm.ModelDownloadWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class com.example.sync.PendingSyncWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Keep Room database & entities
-keep class com.example.data.local.** { *; }
-keep class * extends androidx.room.RoomDatabase

# Keep Firestore remote models & FCM service
-keep class com.example.data.remote.** { *; }
-keep class com.example.notifications.SorenFirebaseMessagingService { *; }

# Keep Google Mobile Ads Lite & mediation adapter classes
-keep class com.google.android.gms.ads.** { *; }
-keep class com.google.ads.mediation.admob.** { *; }
-dontwarn com.google.android.gms.ads.**

# Keep AndroidX Credentials & Google ID classes
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }

# Keep OkHttp & Jsoup clean under R8 full minification
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.jsoup.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Keep Google ML Kit on-device Text Recognition (OCR)
-keep class com.google.mlkit.vision.text.** { *; }
-dontwarn com.google.mlkit.**

# Strip verbose debug logs in release builds
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}
