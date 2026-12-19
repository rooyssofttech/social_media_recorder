# Social Media Screen Recorder (`com.example.screenrecorder`)

A creator-focused Android screen recorder, RTMP live streamer, and media studio built with **Java**, **Material 3 Indigo**, **MediaProjection**, and **MediaCodec** (`H.264/AVC` + `AAC-LC`).

## ✨ Key Functionality
- **HD Screen & Audio Recording** (`ScreenRecordService`, `VideoCaptureEncoder`, `AudioCaptureEncoder`, `MediaMuxerWrapper`):
  - Captures screen video with internal playback audio (`AudioPlaybackCaptureConfiguration` on Android 10+), microphone audio, or both—with automatic microphone fallback on Android 7.0–9.0.
  - Floating overlay controls (`FloatingOverlayManager`) for pause/resume/stop during capture.
- **RTMP Live Streaming** (`RtmpLiveStreamer`, `SocialAccountsActivity`): Stream directly to social platforms or custom RTMP endpoints.
- **Creator Video Studio**:
  - **Image & Text-to-Video** (`ImageTextToVideoActivity`, `ImageTextVideoEncoder`): Convert images and text scripts into narrated MP4 videos using on-device Android TTS.
  - **Video Trimmer & Cropper** (`VideoTrimActivity`, `VideoTrimHelper`, `VideoCropOverlayView`): Trim and crop recorded clips locally.
  - **Custom Watermarks** (`WatermarkRenderer`, `WatermarkSettings`): Brand videos with custom text/overlay watermarks.
- **100% On-Device Creator AI (Zero Third-Party APIs)**:
  - **Voice Tone Analyzer (`VoiceToneAnalyzer`)**: Local audio DSP/pitch & tone analysis on-device.
  - **Content & Encoding AI (`LocalContentAiHelper`)**: Recommends optimal resolution/FPS/bitrate profiles for live vs. studio recording and generates smart Reel/Short/Tutorial titles locally.
- **Instant Cold Start**: Launches `MainActivity` immediately with zero artificial splash delay.

## 🎨 Theme & Compatibility
- **Unified Material 3 Indigo Theme**: Dark Material 3 palette (`#8C9EFF` / `#3B50DF`, `#111216` background) unified with Gallery.
- **Android Compatibility**: `minSdk 24` (Android 7.0) to `targetSdk 35` (Android 15), signed with **v1** and **v2** APK schemes.

## 🛠️ Build & Test
```bash
./gradlew assembleDebug testDebugUnitTest
```
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`
