#!/usr/bin/env bash
set -euo pipefail

cd "$(cd -- "$(dirname -- "$0")/.." && pwd)"
cache="$HOME/.cache/memory-card-android"
export ANDROID_HOME="${ANDROID_HOME:-$cache/sdk}"
export ANDROID_AVD_HOME="${ANDROID_AVD_HOME:-$cache/avd}"
export JAVA_HOME="${JAVA_HOME:-$cache/temurin/Contents/Home}"

adb="$ANDROID_HOME/platform-tools/adb"
emulator="$ANDROID_HOME/emulator/emulator"
serial=emulator-5568
profile=memory_card_debug
apk=app/build/outputs/apk/debug/app-debug.apk

if [[ ! -x "$adb" || ! -x "$emulator" || ! -x "$JAVA_HOME/bin/java" ]]; then
    printf '%s\n' '缺少 Android SDK、模拟器或 JDK 17。请检查 ANDROID_HOME 和 JAVA_HOME。' >&2
    exit 1
fi
if ! "$adb" devices | awk -v serial="$serial" '$1 == serial { found = 1 } END { exit !found }'; then
    mkdir -p "$cache"
    nohup "$emulator" -avd "$profile" -port 5568 -no-audio -gpu swiftshader_indirect \
        > "$cache/emulator-debug.log" 2>&1 < /dev/null &
fi

./gradlew :app:assembleDebug

for ((attempt=0; attempt<90; attempt++)); do
    if [[ $("$adb" -s "$serial" shell getprop sys.boot_completed 2>/dev/null || true) == 1 ]]; then
        if [[ $("$adb" -s "$serial" emu avd name | head -n 1 | tr -d '\r') != "$profile" ]]; then
            printf '%s\n' '端口 5568 正由其他模拟器使用，停止安装。' >&2
            exit 1
        fi
        "$adb" -s "$serial" install -r "$apk"
        "$adb" -s "$serial" shell am start -n com.example.memorycalendar/.MainActivity
        exit 0
    fi
    sleep 2
done

printf '模拟器启动超时。日志在 %s/emulator-debug.log\n' "$cache" >&2
exit 1
