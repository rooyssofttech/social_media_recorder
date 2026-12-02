# Social Media Recorder (`com.socialmedia.recorder`)

Production Android native application built strictly in **Java + Gradle + Material 3 (Dark Studio UI)** using MVVM and cleanly separated Foreground Services for real-time screen + internal audio live broadcasting.

---

## Core Architecture & Strict Policies

1. **Stream-Only Engine (Zero Local Recording)**
   - Screen frames (`MediaProjection` + `VirtualDisplay`) and internal playback audio (`AudioPlaybackCaptureConfiguration` + `AudioRecord`) flow into hardware/framework `MediaCodec` (`H.264/AVC` + `AAC-LC`) and directly into the pure-Java `RtmpStreamingTransport` queue.
   - `MediaMuxer` and local MP4/audio/screenshot storage are intentionally excluded.
2. **Internal Device Audio Only (Microphone Disabled)**
   - Uses Android 10+ (`API 29`) `AudioPlaybackCaptureConfiguration` (`USAGE_MEDIA`, `USAGE_GAME`, `USAGE_UNKNOWN`).
   - `RECORD_AUDIO` permission is **not** declared or requested.
   - Respects `FLAG_SECURE`, DRM playback, and apps that opt out of playback audio capture (`Internal audio capture is unavailable for this application or media source.`).
3. **Android 14 / 15 Foreground Service & Privacy Compliance**
   - `RecordingForegroundService` declares `foregroundServiceType="mediaProjection"`, registers `MediaProjection.Callback`, and requests fresh user consent per broadcast session.
   - `LiveStreamingService` declares `foregroundServiceType="dataSync"` for continuous RTMP/RTMPS transport and network monitoring.
   - `FloatingOverlayService` declares `foregroundServiceType="specialUse"` and manages a draggable, resizable, minimizable, orientation-aware `WindowManager` controller.
   - OAuth access tokens and stream keys are encrypted via Android Keystore (`AES/GCM/NoPadding`) in `SecureCredentialManager` and never logged.

---

## Package Structure

- `activities/`: `MainActivity`, `DashboardActivity`, `PlatformSelectionActivity`, `StreamingSettingsActivity`, `StreamingStatusActivity`, `PermissionActivity`, `StreamingHistoryActivity`, `PrivacyAboutActivity`
- `fragments/`: `DashboardFragment`, `PlatformFragment`, `SettingsFragment`
- `viewmodels/`: `DashboardViewModel`, `PlatformViewModel`, `SettingsViewModel`, `StatusViewModel`, `HistoryViewModel`
- `services/`: `RecordingForegroundService`, `LiveStreamingService`, `FloatingOverlayService`
- `overlay/`: `FloatingOverlayController`, `OverlayWindowManager`
- `recording/`: `ScreenCaptureManager`, `ScreenRecordingConfig`
- `audio/`: `InternalAudioCaptureManager`, `AudioEncoder`
- `encoder/`: `VideoEncoder`, `MediaEncoderManager`
- `streaming/`: `LiveStreamingManager`, `StreamingTransport`, `RtmpStreamingTransport`, `StreamingConfig`, `StreamingStatus`
- `platforms/`: `FacebookLiveManager`, `InstagramLiveManager`, `CustomRtmpManager`
- `authentication/`: `OAuthManager`, `SecureCredentialManager`
- `models/`: `StreamingPlatform`, `StreamingSession`, `PlatformAccount`, `UserSettings`, `StreamingTelemetry`
- `database/`: `AppDatabaseHelper`, `StreamingHistoryRepository`
- `repositories/`: `SettingsRepository`, `StreamingStateRepository`
- `utils/`: `PermissionManager`, `NotificationHelper`, `NetworkMonitor`, `DeviceCapabilityHelper`

---

## Official Facebook Live & Instagram Live Requirements

- **Official Workflows Only**: This application never collects Meta/Instagram passwords or calls private endpoints.
- **Facebook Live**:
  - Official OAuth (`v19.0/dialog/oauth`, redirect URI `socialmediarecorder://oauth/callback`) requires a registered Meta App ID with approved `publish_video` / `pages_show_list` permissions and Page eligibility to create `/live_videos`.
  - Alternatively, configure your official **Facebook Live Producer** `rtmps://live-api-s.facebook.com:443/rtmp/` URL and Stream Key directly in the **Platforms** tab.
- **Instagram Live**:
  - Meta restricts third-party Instagram Live streaming to **Instagram Professional (Creator / Business)** accounts via official **Instagram Live Producer** (`rtmps://live-upload.instagram.com:443/rtmp/`) or Meta-approved Graph API partners.
  - Enter your official Instagram Live Producer Stream Key in the **Platforms** tab; keys are encrypted in Android Keystore.
- **Custom RTMP / RTMPS**:
  - Supports any standard `rtmp://` or `rtmps://` ingest URL (e.g., Restream, SRS, Nginx-RTMP, Wowza).

---

## Build & Verification

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```

Generated APK output:
`app\build\outputs\apk\debug\app-debug.apk`
