# Offline Ai

By **web4cause.com**

A fast, rock-solid, modern Android AI app (`com.web4cause.offlineai`) targeting **Android 10+ (API 29+)** powered by **`llama.cpp`** — engineered for older and budget phones with **zero lag and zero animation glitches**.

## What's New in `v2.1.0`
- **Zero-jank in-place token streaming:** Updates the visible bubble `TextView` directly instead of rebinding RecyclerView every chunk, and only auto-scrolls if you're at the bottom (never fights you when reading up).
- **Upgraded `llama.cpp` sampler chain:** `top_k(40) → top_p(0.9) → min_p(0.05) → penalties(1.12, last_n=64) → temp → random seed` — eliminates repetitive loops and makes **Retry** produce genuinely fresh answers!
- **Live `tok/s` speed meter:** Shows generation speed right in the status bar after every reply so you can benchmark the 10 models on your phone.
- **DeepSeek-R1 `<think>` block formatting:** Cleanly formats reasoning blocks into readable `Thinking:` / `Answer:` sections.
- **Tappable quick-starter prompts** on empty chats + safe share-sheet error handling across Android 10 ROMs.

## Build APK
Push to `main` — GitHub Actions builds and uploads **`Offline-Ai-release-apk`** (`app-release.apk`).
