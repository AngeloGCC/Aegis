#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
TOOLCHAIN="$HOME/.local/share/android-toolchain"
export JAVA_HOME="$TOOLCHAIN/jdk"
export ANDROID_HOME="$TOOLCHAIN/sdk"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/build-tools/34.0.0:$TOOLCHAIN/gradle/bin:$PATH"

# Sync latest offline web files into Android assets
mkdir -p "$PROJECT_DIR/android/app/src/main/assets/assets"
cp "$PROJECT_DIR/src/index.html" "$PROJECT_DIR/android/app/src/main/assets/index.html"
cp -r "$PROJECT_DIR/src/assets/"* "$PROJECT_DIR/android/app/src/main/assets/assets/"

# Build signed release APK
cd "$PROJECT_DIR/android"
gradle assembleRelease --no-daemon

mkdir -p "$PROJECT_DIR/dist"
cp "$PROJECT_DIR/android/app/build/outputs/apk/release/app-release.apk" "$PROJECT_DIR/dist/AEGIS-RPG.apk"
echo "Built: $PROJECT_DIR/dist/AEGIS-RPG.apk"
