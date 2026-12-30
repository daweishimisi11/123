#!/usr/bin/env bash
# Release 签名包冒烟脚本（CI 的 device-tests.yml 使用）：
# 在模拟器/真机上安装 release APK，验证冷启动、首屏渲染、底部导航、无崩溃，并留存截图与诊断产物。
# 用法：bash scripts/android-release-smoke.sh <apk> [out-dir]
set -uo pipefail

APK="${1:?用法: android-release-smoke.sh <apk> [out-dir]}"
OUT_DIR="${2:-release-smoke-artifacts}"
PKG="${SMOKE_PACKAGE:-com.av123.video.glass}"
ACTIVITY="$PKG/com.av123.video.MainActivity"
WAIT_SECONDS="${SMOKE_WAIT_SECONDS:-8}"

mkdir -p "$OUT_DIR"
FAILED=0
fail() {
  echo "::error::$*"
  FAILED=1
}

adb start-server >/dev/null 2>&1 || true

echo "== 安装 release APK: $APK"
adb install -r -t "$APK" 2>&1 | tee "$OUT_DIR/install.log"
if ! grep -q "Success" "$OUT_DIR/install.log"; then
  echo "::error::APK 安装失败"
  exit 1
fi

adb logcat -b all -c >/dev/null 2>&1 || adb logcat -c >/dev/null 2>&1 || true
adb shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
adb shell wm dismiss-keyguard >/dev/null 2>&1 || true
adb shell am force-stop "$PKG" >/dev/null 2>&1 || true

echo "== 冷启动 $ACTIVITY"
adb shell am start -W -n "$ACTIVITY" 2>&1 | tee "$OUT_DIR/launch.log"
if grep -Eq '^Error:' "$OUT_DIR/launch.log"; then
  fail "冷启动命令返回错误"
fi
if ! grep -q 'TotalTime' "$OUT_DIR/launch.log"; then
  fail "冷启动未返回 TotalTime"
fi
# 首帧后再等待数据加载与过渡动画收敛
sleep "$WAIT_SECONDS"

echo "== 进程存活检查"
PID="$(adb shell pidof "$PKG" | tr -d '\r\n')"
if [ -z "$PID" ]; then
  fail "应用进程不存在（启动后崩溃或被杀）"
else
  echo "pid=$PID"
fi

echo "== 前台 Activity 检查"
adb shell dumpsys activity activities > "$OUT_DIR/activities.txt"
if ! grep -Eq "topResumedActivity.*$PKG|ResumedActivity.*$PKG" "$OUT_DIR/activities.txt"; then
  fail "前台未停留在 $PKG"
fi

echo "== 首屏截图与非黑屏校验"
adb exec-out screencap -p > "$OUT_DIR/home.png"
ls -l "$OUT_DIR/home.png"
python3 - "$OUT_DIR/home.png" <<'PY'
import struct
import sys
import zlib

path = sys.argv[1]
data = open(path, 'rb').read()
if not data.startswith(b'\x89PNG\r\n\x1a\n'):
    print('不是合法 PNG')
    sys.exit(1)
pos, idat, width, height = 8, b'', 0, 0
while pos < len(data):
    length = struct.unpack('>I', data[pos:pos + 4])[0]
    kind = data[pos + 4:pos + 8]
    body = data[pos + 8:pos + 8 + length]
    pos += 12 + length
    if kind == b'IHDR':
        width, height = struct.unpack('>II', body[:8])
    elif kind == b'IDAT':
        idat += body
raw = zlib.decompress(idat)
# 纯黑/纯色截图的解压字节种类极少；真实界面会同时出现背景、文字、图标的多种采样值
values = {raw[i] for i in range(0, len(raw), 997)}
print(f'{width}x{height} bytes={len(data)} distinct_sample_values={len(values)}')
sys.exit(0 if width > 0 and height > 0 and len(values) >= 8 else 1)
PY
if [ "$?" -ne 0 ]; then
  fail "首屏截图疑似黑屏/纯色（防截屏未关闭或渲染异常）"
fi

echo "== 底部导航标记检查（uiautomator dump）"
UI_XML="$OUT_DIR/ui.xml"
DUMP_OK=0
for attempt in 1 2; do
  if adb shell uiautomator dump /sdcard/release-smoke.xml >/dev/null 2>&1 && \
     adb pull /sdcard/release-smoke.xml "$UI_XML" >/dev/null 2>&1; then
    DUMP_OK=1
    break
  fi
  sleep 1
done
adb shell rm -f /sdcard/release-smoke.xml >/dev/null 2>&1 || true
if [ "$DUMP_OK" -ne 1 ]; then
  fail "uiautomator dump 失败，无法校验首屏界面"
else
  for marker in '首页' '我的'; do
    if ! grep -Eq "(text|content-desc)=\"$marker\"" "$UI_XML"; then
      fail "首屏界面缺少底部导航标记：$marker"
    fi
  done
fi

echo "== 崩溃日志检查"
adb logcat -b crash -d > "$OUT_DIR/crash.log" 2>/dev/null || true
if grep -F "$PKG" "$OUT_DIR/crash.log" >/dev/null; then
  fail "crash 日志中出现 $PKG"
fi

echo "== 热启动存活检查"
adb shell am start -W -n "$ACTIVITY" >/dev/null 2>&1 || true
sleep 2
if [ -z "$(adb shell pidof "$PKG" | tr -d '\r\n')" ]; then
  fail "二次启动后进程不存在"
fi

echo "== 版本信息"
adb shell dumpsys package "$PKG" 2>/dev/null | grep -m1 'versionName=' > "$OUT_DIR/version.txt" || true
cat "$OUT_DIR/version.txt" 2>/dev/null || true

if [ "$FAILED" -ne 0 ]; then
  echo "Release 冒烟失败，诊断产物见 $OUT_DIR"
  exit 1
fi
echo "PASS：release 安装、冷启动、首屏截图、底部导航与崩溃检查均通过。"
