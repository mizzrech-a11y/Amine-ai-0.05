# Amine AI 0.4 — Android prototype

This is an experimental Android assistant prototype, not a complete Skydive clone and not a prebuilt APK.

## New in 0.4: user-controlled accessibility
- A button opens Android Accessibility Settings. The user must explicitly enable the Amine AI service.
- Read text exposed by the currently active app window.
- Take and preview a screenshot using Android Accessibility screenshot API (Android 11 / API 30 or newer).
- Click a visible, enabled UI element by matching text or content description that the user enters.
- All actions are initiated by explicit taps in Amine AI. There is no autonomous background clicking or hidden monitoring.

## Important limitations and safety
- Accessibility access is powerful. Enable it only if you trust this build. You can disable it any time in Android Settings → Accessibility → Amine AI.
- Some apps (especially banking, password, DRM, secure or protected screens) may hide their content or block screenshots/accessibility actions. The service cannot guarantee that every button can be found or clicked.
- Screenshot preview uses the Android Accessibility screenshot API and therefore requires Android 11 (API 30) or newer. On Android 8–10, text reading and user-triggered clicks may work, but screenshot capture is unavailable in this prototype.
- The screenshot is shown locally in the app; this version does not upload the screenshot to the AI provider.
- The app does not perform arbitrary taps, bypass authentication, or defeat app security restrictions.
- AI chat still requires your own compatible API endpoint, model, and API key; usage may cost money. The key is stored in ordinary app preferences, not encrypted storage. Use a dedicated key with a spending limit.

## Build on a Mac
1. Install Android Studio.
2. Extract this ZIP and open the `AmineAI` folder (the one containing `settings.gradle.kts`).
3. Allow Gradle sync and install Android SDK Platform 35 if prompted.
4. Choose Build → Build Bundle(s) / APK(s) → Build APK(s).
5. The debug APK is normally at `app/build/outputs/apk/debug/app-debug.apk`.

## Compatibility
- Minimum Android: 8.0 (API 26).
- Screenshot API: Android 11 (API 30) or newer.
- Target SDK: 35.

This project has not been compiled or tested on a physical device in this environment. Treat it as an experimental source project, not a production-ready app.
