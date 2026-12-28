#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT_DIR"

if [ ! -d "third_party/llama.cpp" ]; then
    echo "Cloning llama.cpp into third_party/llama.cpp..."
    mkdir -p third_party
    git clone --depth 1 https://github.com/ggml-org/llama.cpp.git third_party/llama.cpp
fi

if ! command -v gradle >/dev/null 2>&1 && [ ! -f "./gradlew" ]; then
    echo "Error: Gradle / Android Studio not found."
    echo "Open $ROOT_DIR in Android Studio and click Build -> Build APK(s)."
    exit 1
fi

if [ -f "./gradlew" ]; then
    ./gradlew assembleDebug
else
    gradle assembleDebug
fi

echo "APK built: app/build/outputs/apk/debug/app-debug.apk"
