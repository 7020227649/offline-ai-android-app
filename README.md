# Offline Ai

By **web4cause.com**

A lightweight Android app (`com.web4cause.offlineai`) targeting **Android 10+ (API 29+)** that runs local GGUF language models on-device using **`llama.cpp`**, with **PPT Studio (`.pptx` export)**, **interactive Mind Map Studio**, **image attachments (offline OCR)**, and **optional live web search grounding**.

## Features (`v1.4.0`)
- **PPT Studio (Real `.pptx` Generator):**
  - Tap **`PPT`** in the chat bar (or **long-press any chat message → Create PPT**).
  - Choose **4 / 6 / 8 slides**, enter any topic, and generate slides (with optional **Web Search** grounding).
  - Edit deck title, slide titles, bullets, add or delete slides, then tap **`Export .PPTX`** to generate a genuine 16:9 OpenXML PowerPoint file compatible with **Microsoft PowerPoint, Google Slides, LibreOffice Impress, and WPS Office**.
- **Mind Map Studio:** Generate visual mind maps with AI, pan/pinch-zoom/tap nodes, **`+ Child`**, **`Rename`**, **`Expand AI`**, **`Delete`**, save multiple maps locally, and export as **PNG** or **Text Outline**.
- **On-Device Inference:** Statically linked `llama.cpp` JNI engine (`libofflineai_llama.so`) for **64-bit `arm64-v8a`** and **32-bit `armeabi-v7a`**.
- **Image Attachments + Offline OCR:** Tap **`+ Image`** to attach photos/screenshots/notes; read offline via **ML Kit Text Recognition**.
- **Live Web Search Grounding:** Toggle **`Web: ON / OFF`** (DuckDuckGo HTML Lite + Wikipedia API fallback, zero API keys).
- **Streaming + Stop + Multi-Turn Memory + History:** UTF-8-safe token streaming, instant cancel, up to 8 turns context, atomic local JSON history (`allowBackup="false"`).
- **10-Model Library (all ≤ 1.5 GB) & Storage Manager:** `SmolLM2-135M` (105 MB), `SmolLM2-360M` (271 MB), `Qwen2.5-0.5B` (491 MB), `Qwen2.5-Coder-0.5B` (491 MB), `TinyLlama-1.1B` (669 MB), `Llama-3.2-1B` (808 MB), `SmolLM2-1.7B` (1.06 GB), `Qwen2.5-1.5B` (1.12 GB), `Qwen2.5-Coder-1.5B` (1.12 GB), and `DeepSeek-R1-Distill-Qwen-1.5B` (1.12 GB) — plus custom `.gguf` import, free-space check, **Delete**, and **Temperature / Max Tokens / System Prompt** controls.
- **Release Polish:** Long-press **Copy / Share / Open as Mind Map / Create PPT / Retry**, adaptive vector icon, dark splash screen, and R8-shrunk signed release APK.

## Build APK
Push to `main` — GitHub Actions builds and uploads **`Offline-Ai-release-apk`** (`app-release.apk`).
