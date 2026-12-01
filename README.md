# Soren AI — by Rebitto

**Soren AI** is a privacy-first personal AI assistant for Android built by **Rebitto**. Conversations, prompts, file attachments, personal memories, and quantized **RBT** model inference run **100% locally on-device** with **AES-256-GCM** encryption — zero chat messages or memories are ever uploaded to the cloud.

---

## Direct Public APK Download URLs (Official Website)

Make sure this GitHub repository is set to **Public**, then replace `YOUR_USERNAME` and `YOUR_REPO` with your GitHub username and repository name:

### 1. Recommended — Auto-Updating Direct Download (GitHub Releases)
Always downloads the latest release APK immediately on click (no GitHub login, no `.zip`, URL never changes):

```text
https://github.com/YOUR_USERNAME/YOUR_REPO/releases/latest/download/Soren-AI-release.apk
```

### 2. Direct Repository Raw File Link
Works immediately right after pushing to `main`:

```text
https://github.com/YOUR_USERNAME/YOUR_REPO/raw/refs/heads/main/Soren-AI-release.apk
```

### 3. Ready-to-Use Website Download Button (HTML)
```html
<a
  href="https://github.com/YOUR_USERNAME/YOUR_REPO/releases/latest/download/Soren-AI-release.apk"
  download="Soren-AI-release.apk"
>
  Download Soren AI for Android (v2.1 APK)
</a>
```

### 4. Admin Panel In-App Update Config (`app_config/distribution`)
Use the same permanent release URL inside Firestore `app_config/distribution` so older installs automatically show the **Update Now** dialog:

```json
{
  "latestVersionCode": 3,
  "latestVersionName": "2.1",
  "minSupportedVersionCode": 1,
  "apkDownloadUrl": "https://github.com/YOUR_USERNAME/YOUR_REPO/releases/latest/download/Soren-AI-release.apk",
  "releaseNotes": "Soren AI v2.1: faster streaming Markdown, real-time Admin Panel sync, and on-device deep research improvements.",
  "forceUpdate": false
}
```

---

## Android Package & Release Details

| Property | Value |
| --- | --- |
| **App Name** | Soren AI |
| **Creator / Brand** | Rebitto |
| **Package Name (`applicationId`)** | `com.aistudio.rebitto.k7m4px` |
| **Current Version** | `2.1` (`versionCode: 3`) |
| **Min SDK / Target SDK** | Android 7.0 (`API 24`) / Android 16 (`API 36`) |
| **ABI (Release APK)** | `arm64-v8a` (~20 MB minified & resource-shrunk) |
| **Firebase Project ID** | `gen-lang-client-0877817072` |
| **Firestore Named Database** | `ai-studio-android-rebitto-cddc65f9-b09f-407c-b368-b58d7e4f3646` |
| **Signing Certificate SHA-1** | `87:AE:EA:71:77:2D:DB:C8:DE:25:81:EA:0A:EA:5B:86:31:A4:74:99` |
| **Signing Certificate SHA-256** | `E3:7B:AE:D9:F1:84:93:8D:F6:9E:AF:3B:F3:F7:31:74:C5:7C:0D:F4:D0:BC:66:7A:D4:8E:D4:88:2D:7F:D4:94` |

---

## Key Features

- **100% On-Device RBT AI Engine:** Runs quantized local LiteRT models (`RBT Lite`, `RBT Core`, `RBT Pro`, `RBT Infinity`) with automatic hardware/RAM profiling and idle memory release.
- **AES-256-GCM Encrypted Local Vault:** Chats, prompts, attachments, and personal memories stay strictly encrypted inside on-device Room storage backed by Android Keystore.
- **Autonomous Client-Side Web & Deep Research:** Rewrites follow-up queries using recent local context, searches multiple angles directly from the device, reads top pages cleanly, and renders clickable source citations.
- **Flagship Streaming Markdown UI:** Real-time token streaming with bold lead-ins, headings, tables, code blocks, lists, and hands-free voice talk.
- **Privacy-Safe Offline-First Sync:** Uses `WorkManager` (`NetworkType.CONNECTED`) to queue and atomically sync lightweight usage counts (`totalChats`), online presence, device RAM, active RBT model, and FCM token — never uploading chats or memories.
- **Real-Time Admin Panel Ads & 3:2 Merger (`app_config/ads`):**
  - `CUSTOM_ONLY`: Renders active custom house ads from Firestore with zero AdMob requests; opens `targetUrl` in Chrome Custom Tabs.
  - `HYBRID_3_2`: Rotates strictly **3 AdMob Native Ads** followed by **2 Custom House Ads**.
  - `ADMOB_ONLY`: Non-personalized (`npa = 1`) AdMob Native Ads.
  - Tracks per-ad and global impressions & clicks offline-safely back to Firestore.
- **FCM Push Notifications:** Displays broadcast notifications sent from the Admin Panel and opens attached links directly in Chrome Custom Tabs / browser.

---

## Firestore Schema & Security Summary

All collections live in the named Firestore database `ai-studio-android-rebitto-cddc65f9-b09f-407c-b368-b58d7e4f3646` (protected by `firestore.rules`):

- **`users/{uid}`**: Owner read/write + verified Admin read/manage. Stores only account contact details (`name`, `email`, `phone`, `marketingOptIn`) and lightweight telemetry (`activeRbtModel`, `deviceRamGb`, `fcmToken`, `isOnline`, `totalChats`, `lastActiveAt`).
- **`app_config/ads`**: Public read; Admin full write; authenticated app clients may only atomically increment impression/click counters.
- **`app_config/distribution`**: Public read; Admin-only write for in-app update prompts and website download links.
- **`blogs/{blogId}`**: Public read when `published == true`; Admin full CRUD.
- **`deletion_requests/{requestId}`**: Public validated create; Admin-only read/update/delete.

---

## Automated GitHub Actions Releases (CI/CD)

The workflow at `.github/workflows/build-apk.yml` runs automatically on every push to `main` or `master` (or manually from the **Actions** tab):

1. Restores the signing keystore (`UPLOAD_KEYSTORE_BASE64` secret if configured for Google Play uploads, otherwise the registered project keystore).
2. Builds the minified signed release APK (`Soren-AI-release.apk`) and Android App Bundle (`Soren-AI.aab`) with Gradle `9.3.1` and JDK `17`.
3. Publishes and updates the `latest` GitHub Release automatically so the `/releases/latest/download/Soren-AI-release.apk` URL always serves the newest build.

### Optional GitHub Secrets (for Google Play Upload Key)
If you want GitHub Actions to sign releases with your own Play Console upload keystore, add these repository secrets under **Settings → Secrets and variables → Actions**:
- `UPLOAD_KEYSTORE_BASE64` — Base64-encoded `.jks` file (`base64 -w 0 my-upload-key.jks`)
- `STORE_PASSWORD` — Keystore password
- `KEY_PASSWORD` — Key password (alias: `upload`)

---

## Building Locally

Requirements: **JDK 17**, **Android SDK (API 36)**, **Gradle 9.3.1**.

```bash
# Run unit tests
gradle :app:testDebugUnitTest

# Build debug APK
gradle :app:assembleDebug

# Build signed release APK & AAB using the project keystore
gradle :app:assembleRelease :app:bundleRelease \
  -Pandroid.injected.signing.store.file="$(pwd)/debug.keystore" \
  -Pandroid.injected.signing.store.password="android" \
  -Pandroid.injected.signing.key.alias="androiddebugkey" \
  -Pandroid.injected.signing.key.password="android"
```

---

© 2026 **Soren AI** by **Rebitto**. All rights reserved.
