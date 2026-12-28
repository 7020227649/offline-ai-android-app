# Offline Ai

By **web4cause.com**

A lightweight, privacy-first Android app (`com.web4cause.offlineai`) targeting **Android 10+ (API 29+)** that runs local GGUF language models completely offline using **`llama.cpp`**.

## Features (`v1.1.0`)
- **Offline On-Device Inference:** Statically linked `llama.cpp` JNI engine (`libofflineai_llama.so`) for **64-bit `arm64-v8a`** and **32-bit `armeabi-v7a`** Android 10+ devices.
- **Live Token Streaming & Stop Button:** Streams UTF-8-safe tokens directly into chat bubbles with zero flicker and instant cancellation.
- **Multi-Turn Conversation Memory:** Sends up to 8 recent turns through `llama_chat_apply_template` (with ChatML fallback) and automatically trims oldest pairs to stay inside context limits.
- **Local Chat History:** Atomically persists up to 200 messages in `filesDir/chat_history.json` (zero cloud sync, `allowBackup="false"`).
- **3-Model Library & Storage Manager:**
  - `SmolLM2-135M-Instruct` (~105 MB — fastest, oldest phones)
  - `Qwen2.5-0.5B-Instruct` (~491 MB — smarter, still fast)
  - `Qwen2.5-1.5B-Instruct` (~1.12 GB — best quality for 4+ GB RAM)
  - Plus custom `.gguf` import via Android 10+ scoped storage (`OpenDocument`), free-space check before download, and one-tap **Delete**.
- **Generation Settings:** Adjust **Temperature** (`0.0`–`1.5`), **Max reply tokens** (`64`–`1024`), and **System Prompt**.
- **Chat Polish:** Long-press any message to **Copy**, **Share**, or **Retry**.
- **Production Polish:** Adaptive vector app icon, dark branded splash screen, and R8-shrunk signed release APK (`assembleRelease`).

## Build APK
### Option 1: GitHub Actions (Recommended)
Push to `main` — `.github/workflows/build-apk.yml` automatically builds and uploads **`Offline-Ai-release-apk`** (`app-release.apk`).

To sign with your own production keystore, add these repository secrets:
- `RELEASE_KEYSTORE_BASE64`
- `RELEASE_KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD`

*(If omitted, CI signs with the debug keystore so the release APK is still immediately installable.)*

### Option 2: Android Studio / Local
```bash
git clone --depth 1 https://github.com/ggml-org/llama.cpp.git third_party/llama.cpp
```
Open this folder in Android Studio (SDK 34, NDK, CMake `3.22.1`) and run **Build → Build APK(s)**.
