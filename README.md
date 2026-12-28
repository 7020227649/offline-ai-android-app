# Offline Ai

By **web4cause.com**

A lightweight Android app (`com.web4cause.offlineai`) targeting **Android 10+ (API 29+)** that runs local GGUF language models on-device using **`llama.cpp`**, with **image attachments (offline OCR)** and **optional live web search grounding**.

## Features (`v1.2.0`)
- **On-Device Inference:** Statically linked `llama.cpp` JNI engine (`libofflineai_llama.so`) for **64-bit `arm64-v8a`** and **32-bit `armeabi-v7a`**.
- **Image Attachments + Offline OCR:** Tap **`+ Image`** to attach photos, screenshots, or notes. Images are saved downsampled (safe for older Android 10 RAM), displayed inside chat bubbles, and read offline via **ML Kit Text Recognition** so text-only GGUF models can answer questions about them.
- **Live Web Search Grounding:** Toggle **`Web: ON / OFF`** to let the model search the internet (DuckDuckGo HTML Lite + Wikipedia API fallback, zero API keys needed), answer with up-to-date facts, and show clickable **Sources:** links. Falls back cleanly offline if there's no internet.
- **Live Token Streaming & Stop Button:** UTF-8-safe token streaming with instant cancellation.
- **Multi-Turn Conversation Memory:** Sends up to 8 recent turns through `llama_chat_apply_template` (with ChatML fallback).
- **Local Chat History:** Atomically persists up to 200 messages (plus attached thumbnails) in `filesDir/chat_history.json` (`allowBackup="false"`).
- **3-Model Library & Storage Manager:** `SmolLM2-135M-Instruct` (~105 MB), `Qwen2.5-0.5B-Instruct` (~491 MB), `Qwen2.5-1.5B-Instruct` (~1.12 GB), custom `.gguf` import, free-space check, and one-tap **Delete**.
- **Generation Settings:** Tune **Temperature** (`0.0`–`1.5`), **Max reply tokens** (`64`–`1024`), and **System Prompt**.
- **Chat & Release Polish:** Long-press **Copy / Share / Retry**, adaptive vector icon, dark splash screen, and R8-shrunk signed release APK.

## Build APK
Push to `main` — GitHub Actions builds and uploads **`Offline-Ai-release-apk`** (`app-release.apk`).
Add optional signing secrets (`RELEASE_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`) for a custom production keystore.
