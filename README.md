# Offline Ai

By **web4cause.com**

A fast, rock-solid, modern Android AI app (`com.web4cause.offlineai`) targeting **Android 10+ (API 29+)** powered by **`llama.cpp`** — engineered for older and budget phones with **zero lag and zero animation glitches**.

## Features (`v2.6.4`)
- **19 Verified Offline GGUF Models (`<= 2.5 GB`)** including **Google Gemma 3 (270M, 1B, 4B)** and **Gemma 2 (2B)**, Qwen 2.5, Llama 3.2, SmolLM2, DeepSeek-R1, Granite, and Phi-3.5 — plus **live Hugging Face GGUF search** (no app updates needed).
- **Zero-jank streaming chat:** In-place ViewHolder updates, Stop button, multi-turn memory, `tok/s` meter, `<think>` formatting, Voice input + TTS, and empty default system prompt.
- **Docs, Media & Creation:** Offline ML Kit OCR (EXIF-aware) for images, `.docx`/`.xlsx`/`.pdf`/`.txt`/`.md`/`.csv` BM25 RAG & `.docx`/`.xlsx` export, interactive Mind Map Studio (PNG/outline export), PPT Studio (`.pptx` export), and DuckDuckGo/Wikipedia web grounding.
- **PicoClaw Hub & Local OpenAI API Bridge:** Auto-started `http://127.0.0.1:8080/v1` server (with chunked-encoding support + one-tap `Downloads/picoclaw_config.json`), plus 12+ zero-root Android phone automations.
- **Jarvis WhatsApp Business Auto-Reply:** Strictly locked to `com.whatsapp.w4b` + User `0` (ignores Xiaomi Dual App clones), grounded in verified offline knowledge for **web4cause.com** and **globalsocialworkjobs.com**, with **60-second delayed takeover**, **message batching**, **per-contact multi-turn memory**, and **15-minute auto-pause when you reply**.

## What's New in `v2.13.0` (AntiGem-Inspired UX & Bridge)
- **Light / Dark / System Theme Switcher:** Full DayNight palettes (`values/colors.xml` + `values-night/colors.xml`) with semantic drawable tokens—defaults to Obsidian Dark and switches cleanly in **Settings**.
- **Token & Cost Counter per Reply (`TokenStatsHelper.kt`):** Compact footer beneath every AI reply showing total/in/out tokens, speed (`tok/s`), elapsed time, and **`$0.00 offline`**.
- **Collapsible Tool-Step Cards:** Live expandable `🔧 Tool: <name> ✓` card above replies whenever an AI tool runs (like AntiGem's agent step cards), persisted across app restarts.
- **AntiGem / OpenCode One-Tap Config:** Added **Copy AntiGem / OpenCode Config** inside **PicoClaw Hub** so AntiGem's OpenCode agent can use Offline Ai (`http://127.0.0.1:8080/v1`) as its free offline brain.

## What's New in `v2.12.0` (Coding Mode)
- **Live Offline HTML / CSS / JS Preview (`WebPreviewActivity.kt`):** One-tap **`▶ Run HTML`** button under any HTML/SVG code block opens a 100% offline sandboxed `WebView` (`blockNetworkLoads = true`, file access disabled) with **Reload**, **Save `.html`**, and a live **JS Console Error** bar.
- **Syntax Highlighting (`MarkdownHelper.kt`):** Single-pass non-overlapping color coding for comments, strings, keywords (Kotlin, Python, JS/TS, Java, SQL), HTML tags, and numbers inside fenced code blocks.
- **Save Code Block to Downloads (`CodeFileHelper.kt`):** One-tap **`Save .py / .js / .kt / .html / .sql / …`** button right underneath code blocks (auto-detects extension from fence tag or content and saves cleanly via Android 10+ `MediaStore.Downloads`).

## What's New in `v2.11.1` (Bug Audit & Fixes)
- **Fixed Home-Screen Widget `<ripple>` crash risk:** Replaced `<ripple>` drawables in `widget_offline_ai.xml` with plain `<shape>` drawables (`bg_widget_primary.xml`, `bg_widget_chip.xml`) so Xiaomi HyperOS & Android 10 launchers never fail to inflate the widget.
- **Fixed thread-safety races in `JarvisStore` & `ChatThreadStore`:** Synchronized all JSON reads/writes so background Jarvis replies and chat persistence never clobber concurrent UI edits.
- **Fixed live `"💭 Thinking…"` streaming indicator:** Stopped pre-replacing `<think>` before `MarkdownHelper.splitThinking()` so active thinking displays `"💭 Thinking…"` until `</think>` closes.
- **Fixed `AgentToolExecutor` edge cases:** Persisted `mind_map`/`create_ppt` assistant notices (no orphan user turns), wrapped `startActivity` in `runCatching`, and avoided duplicate `web_search` calls on the same turn.
- **Fixed Always-On notification staleness:** Added `JarvisForegroundService.refreshNotification()` on model load/delete.
- **Fixed `ModelDownloader` HTTP `416` edge case:** Cleanly resets truncated/corrupt `.part` files below `MIN_MODEL_BYTES`.
- **Fixed stale `collapsedThinkingIds` & `Edit & Re-run` position lookup:** Cleared removed IDs on `truncateFrom`/`replaceAll` and resolved the edited message by stable `id`.
- Cleaned unused imports in `MainActivity.kt` and `GgufMetadataReader.kt`.

## What's New in `v2.11.0`
- **Real Local AI Tool-Calling (`AgentToolExecutor.kt`):** Tool-capable models (`Qwen2.5`, `Qwen3`, `Llama-3.2`, `Granite-3`, etc.) can autonomously invoke `web_search`, `calc`, `device_status`, `docs_search`, `flashlight`, `open_app`, `set_alarm`, `set_timer`, `mind_map`, and `create_ppt` (single-hop, safely skipped on casual/creative chat, toggleable via **AI Tools: ON/OFF** in **Settings**).
- **Capability Filter Pills in Models:** One-tap filters for **`All / ⚡ Fast / 🧠 Think / 💻 Code / 👁 Vision / 📚 RAG`**.
- **First-Launch Quick Setup:** 2-step onboarding dialog recommending the **`★ Best for phone`** model plus optional Jarvis setup (never nags again once dismissed).
- **Production Release Signing Guide:** Added [RELEASE_SIGNING.md](RELEASE_SIGNING.md) for setting up GitHub Secrets securely without committing private keystores.

## What's New in `v2.10.0`
- **Smart Binary GGUF Metadata Reader (`GgufMetadataReader.kt`):** Reads architecture, model name, size label, context length, and `tokenizer.chat_template` directly from any `.gguf` v2/v3 header in `< 5 ms` (zero external libraries).
- **Automatic Model Capability Detection (`ModelCapabilities.kt`):** Detects **Native Thinking** (`DeepSeek-R1`, `Qwen3`, `QwQ`, or `<think>` in `chat_template`), **Coding**, **Vision-family (`mmproj` / Gemma-3-4B / VL / SmolVLM)**, **Tools**, **RAG**, and **Fast Tier** for both built-in models AND any future Hugging Face model!
- **Smart Prompt Auto-Adaptation:** Avoids double-prompting `<think>` on native reasoning models (and bumps `maxTokens` floor to `512`), while adding concise `<think>` guidance only for general models.
- **Live Capability Badges** inside **Models**, **Hugging Face search results** (auto-detecting companion `mmproj*.gguf` projectors), and loaded-model status messages.

## What's New in `v2.9.0`
- **Share-to-Offline-Ai (`ACTION_SEND`):** Share text, URLs, images, PDFs, `.docx`, or `.xlsx` from any Android app directly into Offline Ai.
- **Quick Settings Tile (`Jarvis AI`):** Toggle Jarvis WhatsApp Business auto-reply ON/OFF with one swipe from the notification shade.
- **Home-Screen Widget:** Sleek dark-glass widget with one-tap **Ask AI**, **Mic**, and live **Jarvis: ON/OFF** shortcut.
- **Optional Biometric / PIN App Lock:** Protect private chats, docs, and leads using Fingerprint / Face / Device PIN inside **Settings**.
- **Smarter RAG Recall:** Pure-Kotlin stemming + synonym expansion (`ngo ↔ nonprofit ↔ charity`, `salary ↔ compensation`, `job ↔ vacancy`, `remote ↔ wfh`, `80g ↔ tax`).
- **Rotation Safety:** Added `configChanges` so active streaming replies survive screen rotation without restarting.
- **Automated GitHub Releases:** Pushing a `v*` tag automatically publishes a GitHub Release with all split APKs attached for the in-app **Check Updates** button.

## What's New in `v2.8.0`
- **Performance & Memory Safety:** CPU thread tuner (`Auto / 2 / 4 / 6 / 8`), 1-tap **Benchmark** button (saves `tok/s` per model in **Models**), live RAM indicator, `onTrimMemory()` low-memory protection, and **split per-ABI APKs** (`arm64-v8a` / `armeabi-v7a` nearly half the size + universal APK).
- **Rich Chat UX:** **Edit & Re-run** user prompts, **Pin / Unpin** messages (`⭐`), **View Pinned**, **Export full chat thread** (`.md` / `.docx`), aligned **Markdown tables**, 1-tap **Copy Code Block**, and optional **Prompt Templates** (default stays blank `""`).
- **Jarvis Business Power Suite:** **Lead Digest**, **Export Leads to Excel (`.xlsx`)**, **Media / Voice-Note Auto-Ack**, **Backup / Restore FAQs & Blocklist (`.json`)**, and **multi-language Voice & TTS** (`Auto / English / हिन्दी / मराठी`).
- **In-App Update Checker:** Manual **Check Updates** button inside **Settings** via GitHub Releases API.

## What's New in `v2.7.0`
- **Collapsible Thinking Card + Markdown Rendering:** Live reasoning renders in a sleek collapsible `💭 Thinking` card (tap to hide/show), while replies render bold, italic, headings, bullets, inline code, and fenced code blocks.
- **Multiple Chat Threads:** New **Chats** button with **+ New Chat**, live **Search**, **Switch**, **Rename**, and **Delete** (automatically migrates your previous chat).
- **Auto-Speak Voice Mode (`TTS: ON/OFF`):** Reads final answers aloud automatically (stripping thinking traces & sources).
- **KV-Cache Prefix Reuse (`offlineai_llama.cpp`):** Reuses matching prompt token prefixes between turns via `llama_memory_seq_rm` (with automatic fallback for hybrid/recurrent models) for much faster follow-up replies.
- **Resumable Model Downloads & RAM Hints:** HTTP `Range` resume keeps `.part` files on network drops with a **Resume (%)** button, download progress notification, `GGUF` magic-header validation, and **`★ Best for phone`** RAM recommendations.
- **Jarvis Pro Suite:** Optional **Always-On Foreground Service**, **Editable Custom Business FAQs** (no APK rebuild needed!), **Contact Blocklist**, **Scheduled Active Hours** (supports overnight windows like `21:00 → 09:00`), and persistent reply log & contact topics.
- **Compressed PDF Reading (`FlateDecode`):** Pure-Kotlin `Inflater` stream decompression in `LocalRagEngine`.
- **Automated JVM Unit Tests in CI:** Added `CoreLogicTest.kt` running in GitHub Actions (`gradle testDebugUnitTest`) before every APK build.

## What's New in `v2.6.5`
- **Fixed dictionary-like replies on casual chat (`"hi"`, `"hello"`, etc.):** Previously `Web: ON` searched DuckDuckGo/Wikipedia on every message (so saying `"hi"` injected word etymology + `Sources:` into every model!). Now **Web: Auto** is the default (with one-time upgrade migration), and `SmartRouter.shouldSkipWebSearch()` blocks greetings, small talk, 1-word chat, and creative writing even when `Web: ON`.
- **Visible AI Thinking by default (`Think: ON`):** Streams the model's reasoning live inside a clean `💭 Thinking:` block followed by `Answer:` across all models (with one-time migration and a `448`-token floor). Prior thinking traces & `Sources:` footers are automatically stripped from multi-turn LLM context so conversations stay fast and natural.
- **Greeting stop-words in `LocalRagEngine`:** Prevents uploaded documents from matching `"hi"`, `"hello"`, `"hey"`, `"ok"`, etc.

## What's New in `v2.6.4`
- **60s "Human First" Delayed Takeover:** Configurable delay (`0s / 30s / 60s / 120s`, default `60s`) inside **Setup Jarvis**. Cancels automatically if you open the chat, reply yourself, or dismiss the notification within the delay window.
- **Smart Message Batching:** Combines rapid back-to-back messages from the same sender into one thoughtful reply (with an 8s grace extension when a new message lands right before firing).
- **Per-Contact Multi-Turn Memory & Topic Continuity:** Remembers the last 8 turns per contact in LLM mode and tracks the active business topic (`pricing`, `registration`, `web4cause`, `jobs`) in fallback mode so follow-ups like *"how much is it?"* stay on topic.
- **Auto-Pause on Human Takeover:** Detects when you open the chat or reply from the notification shade and pauses Jarvis for that contact for 15 minutes so it never talks over you.

## Bug Fixes in `v2.6.3`
- Fixed unclosed `<think>` chain-of-thought leak, ongoing-call triggers, premature greeted/cooldown state, and unbounded caches in `JarvisAutoReplyService`.
- Added `<end_of_turn>`, `<|end_of_turn|>`, and `<|end|>` stop markers in `offlineai_llama.cpp` for Gemma 2/3 & Phi-3.5.
- Fixed chunked HTTP bodies, SSE error reporting, thread synchronization, and JSON escaping in `LocalOpenAiServer`.
- Fixed word-boundary & strict domain gating in `BusinessKnowledge` and `SmartRouter` (stops unrelated chat prompts from triggering false business context, web searches, or math parsing).
- Added EXIF orientation correction in `ImageAttachmentHelper`, XML tag-boundary fixes + zip-bomb cap in `OfficeFileUtils`, 10 MB file cap + lifecycle/UI-race/thread fixes in `MainActivity`, block-aligned DuckDuckGo scraping + `Content-Type` guard in `WebSearchClient`, TorchCallback + timer shorthand (`s`/`m`/`h`) in `PicoClawActions`, exact `ComponentName` notification-access check in `PicoClawActivity`, and safe atomic storage writes.

## Build APK
Push to `main` — GitHub Actions builds and uploads **`Offline-Ai-release-apk`** (`app-release.apk`).
