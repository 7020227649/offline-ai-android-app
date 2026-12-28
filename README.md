# Offline Ai

By **web4cause.com**

A lightweight Android app (`com.web4cause.offlineai`) targeting **Android 10+ (API 29+)** that runs local GGUF language models on-device using **`llama.cpp`**, with **interactive Mind Maps**, **image attachments (offline OCR)**, and **optional live web search grounding**.

## Features (`v1.3.0`)
- **Mind Map Studio (Generate, Edit & Export):**
  - Tap **`Mind Map`** (or long-press any chat message → **Open as Mind Map**).
  - Generate structured visual mind maps from any topic (optionally grounded with **Web Search**).
  - Interactive **pan, pinch-to-zoom, and tap-to-select** horizontal Bezier tree canvas.
  - Work on any node: **`+ Child`**, **`Rename`**, **`Expand AI`** (adds 3–5 AI-generated sub-branches), **`Delete`**, and **`Fit`**.
  - Save & manage multiple mind maps locally (`filesDir/mind_maps.json`), and **Export as PNG image** or **Text Outline**.
- **On-Device Inference:** Statically linked `llama.cpp` JNI engine (`libofflineai_llama.so`) for **64-bit `arm64-v8a`** and **32-bit `armeabi-v7a`**. Shared via `EngineHolder` across chat & Mind Map Studio.
- **Image Attachments + Offline OCR:** Tap **`+ Image`** to attach photos/screenshots/notes; read offline via **ML Kit Text Recognition** so text-only GGUF models can answer questions about them.
- **Live Web Search Grounding:** Toggle **`Web: ON / OFF`** (DuckDuckGo HTML Lite + Wikipedia API fallback, zero API keys). Falls back cleanly offline.
- **Streaming + Stop + Multi-Turn Memory + History:** UTF-8-safe token streaming, instant cancel, up to 8 turns context, atomic local JSON history (`allowBackup="false"`).
- **3-Model Library & Settings:** `SmolLM2-135M-Instruct` (~105 MB), `Qwen2.5-0.5B-Instruct` (~491 MB), `Qwen2.5-1.5B-Instruct` (~1.12 GB), custom `.gguf` import, free-space check, **Delete**, and **Temperature / Max Tokens / System Prompt** controls.
- **Release Polish:** Long-press **Copy / Share / Open as Mind Map / Retry**, adaptive vector icon, dark splash screen, and R8-shrunk signed release APK.

## Build APK
Push to `main` — GitHub Actions builds and uploads **`Offline-Ai-release-apk`** (`app-release.apk`).
Add optional signing secrets (`RELEASE_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`) for a custom production keystore.
