# Offline Ai

By **web4cause.com**

A lightweight, smart Android app (`com.web4cause.offlineai`) targeting **Android 10+ (API 29+)** powered by **`llama.cpp`** with **10 verified mini offline models (≤ 1.5 GB)**, **Word (`.docx`) / Excel (`.xlsx`) / PowerPoint (`.pptx`) / Google Docs-Sheets-Slides compatibility**, **Local RAG**, **Smart Router**, **Deep Web Research**, **Persistent Memory**, **Think Mode**, **Voice Input & TTS**, **Image OCR**, and **Interactive Mind Map Studio**.

## Features (`v1.6.0`)
- **Word (`.docx`) & Excel (`.xlsx`) Import / Export:**
  - Import **`.docx`**, **`.xlsx`**, **`.csv`**, **`.pdf`**, **`.txt`**, **`.md`**, **`.json`** directly via **`Docs`** — AI reads, summarizes, and answers questions from them offline!
  - Long-press any AI response to **Export `.DOCX`** (Word / Google Docs) or **Export `.XLSX`** (Excel / Google Sheets, auto-detects markdown/CSV tables!).
  - Google Docs / Sheets / Slides interoperate seamlessly via `.docx` / `.xlsx` / `.pptx` open & share.
- **PPT Studio:** Generate, edit, and export real 16:9 OpenXML **`.pptx`** presentations.
- **Mind Map Studio:** Generate, pan/zoom/edit, expand with AI, save locally, and export **PNG** or text outline.
- **Local Document RAG (`Docs`) + Image OCR (`+ Image`):** BM25 document retrieval + offline ML Kit text recognition.
- **Smart Tool Router:** Exact math evaluator, local date/time, auto web search, and direct `"make a mind map of ..."` / `"create a ppt on ..."` commands.
- **Deep Web Research (`Web: ON / OFF`):** DuckDuckGo HTML Lite + Wikipedia fallback + full-page excerpt reader.
- **Long-Term Memory (`Memory`), Think Mode (`Think: ON / OFF`), & Voice (`Mic` / `Speak`).**
- **10-Model Library (all ≤ 1.5 GB):** `SmolLM2-135M`, `SmolLM2-360M`, `Qwen2.5-0.5B`, `Qwen2.5-Coder-0.5B`, `TinyLlama-1.1B`, `Llama-3.2-1B`, `SmolLM2-1.7B`, `Qwen2.5-1.5B`, `Qwen2.5-Coder-1.5B`, and `DeepSeek-R1-Distill-Qwen-1.5B`.

## Build APK
Push to `main` — GitHub Actions builds and uploads **`Offline-Ai-release-apk`** (`app-release.apk`).
