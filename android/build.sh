#!/bin/sh
# สร้าง APK โดยเครื่องมือทั้งหมดอยู่ใน ~/.manga-translator-android (jdk, gradle, sdk)
T="${MANGA_ANDROID_TOOLS:-$(cygpath -m "$HOME" 2>/dev/null || echo "$HOME")/.manga-translator-android}"
export JAVA_HOME="$T/jdk" ANDROID_HOME="$T/sdk" ANDROID_USER_HOME="$T/home" GRADLE_USER_HOME="$T/gradle-home"
mkdir -p "$ANDROID_USER_HOME"
cd "$(dirname "$0")" && "$T/gradle/bin/gradle" --console=plain "$@"
