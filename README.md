# Offline Ai

By **web4cause.com**

A lightweight, smart Android app (`com.web4cause.offlineai`) targeting **Android 10+ (API 29+)** powered by **`llama.cpp`** with **10 verified mini offline models (≤ 1.5 GB)**, **Local Document RAG**, **Smart Tool Router**, **Deep Web Research**, **Persistent Memory**, **Think Mode**, **Voice Input & TTS**, **Image OCR**, **Mind Map Studio**, and **PPT Studio (`.pptx`)**.

## Features (`v1.5.0`)
- **Local Document RAG (`Docs`):** Attach `.txt`, `.md`, `.csv`, `.json`, `.log`, or plain-text PDFs — indexed on-device using BM25 chunk retrieval.
- **Smart Tool Router:** Exact math evaluator (`+ - * / ^ % () sqrt()`), local date/time, auto web search for live queries, and direct chat commands (`"make a mind map of ..."`, `"create a ppt on ..."`).
- **Deep Web Research (`Web: ON / OFF`):** DuckDuckGo HTML Lite + Wikipedia fallback **plus** full-page text excerpt reader for accurate grounded answers with clickable sources.
- **Persistent User Memory (`Memory`):** Auto-captures `"remember that ..."` / `"my name is ..."` and lets you view, add, or delete remembered facts injected into the system prompt.
- **Think / Verify Mode (`Think: ON / OFF`):** Adds structured step-by-step reasoning and self-checking before answering (works best with `DeepSeek-R1-Distill-Qwen-1.5B` or `Qwen2.5-1.5B`).
- **Voice Input & Read-Aloud (`Mic` + long-press `Speak`):** Uses Android's built-in SpeechRecognizer and TextToSpeech with zero extra downloads.
- **Image Attachments + Offline OCR (`+ Image`):** ML Kit offline text recognition reads screenshots/notes/photos.
- **Mind Map Studio & PPT Studio:** Generate, edit, save, and export PNG mind maps and real 16:9 OpenXML `.pptx` presentations.
- **10-Model Library (all ≤ 1.5 GB):** `SmolLM2-135M`, `SmolLM2-360M`, `Qwen2.5-0.5B`, `Qwen2.5-Coder-0.5B`, `TinyLlama-1.1B`, `Llama-3.2-1B`, `SmolLM2-1.7B`, `Qwen2.5-1.5B`, `Qwen2.5-Coder-1.5B`, and `DeepSeek-R1-Distill-Qwen-1.5B`.

## Build APK
Push to `main` — GitHub Actions builds and uploads **`Offline-Ai-release-apk`** (`app-release.apk`).
