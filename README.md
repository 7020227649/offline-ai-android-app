# Offline Ai

By **web4cause.com**

A lightweight Android app (`com.web4cause.offlineai`) targeting **Android 10+ (API 29+)** designed to run tiny offline GGUF models such as **`SmolLM2-135M-Instruct-Q4_K_M.gguf`**.

## What's Included
- **App Name:** `Offline Ai`
- **Company:** `web4cause.com`
- **Package ID:** `com.web4cause.offlineai`
- **Min SDK:** `29` (Android 10) | **Target SDK:** `34`
- **One-Tap Model Download:** Built-in **Get SmolLM2** button downloads `SmolLM2-135M-Instruct-Q4_K_M.gguf` directly into app storage with live progress and auto-loads it on next launch.
- **Manual GGUF Picker:** **Load GGUF** uses Android 10+ Storage Access Framework (`OpenDocument`).
- **Native `llama.cpp` JNI Bridge:** Ready in `app/src/main/cpp/CMakeLists.txt` and `app/src/main/cpp/offlineai_llama.cpp`.

## Build the APK (with offline `llama.cpp`)
1. Clone `llama.cpp` into the project root:
   ```bash
   git clone https://github.com/ggml-org/llama.cpp.git third_party/llama.cpp
   ```
2. Open `/home/web4cause/.gemini/antigravity/scratch/offline-ai-android` in **Android Studio** (with Android SDK + NDK + CMake installed).
3. Sync Gradle and click **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
4. Install the APK on your Android 10+ phone, tap **Get SmolLM2** once, and chat completely offline.
