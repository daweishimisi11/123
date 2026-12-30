#!/usr/bin/env bash
# Release 签名包冒烟脚本（CI 的 device-tests.yml 使用）：
# 在模拟器/真机上安装 release APK，验证冷启动、首屏渲染、底部导航、无崩溃，并留存截图与诊断产物。
# 用法：bash scripts/android-release-smoke.sh <apk> [out-dir]
set -uo pipefail

APK="${1:?用法: android-release-smoke.sh <apk> [out-dir]}"
OUT_DIR="${2:-release-smoke-artifacts}"
PKG="${SMOKE_PACKAGE:-com.av123.video.glass}"
ACTIVITY="$PKG/com.av123.video.MainActivity"
UI_TIMEOUT_SECONDS="${SMOKE_UI_TIMEOUT_SECONDS:-40}"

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

# 模拟器为软件渲染且冷启动较慢：轮询 uiautomator dump 直到首页底部导航标记出现（或超时），
# 避免在启动过渡/首帧尚未稳定时截图得到黑屏。
echo "== 等待首屏就绪（底部导航标记）"
UI_XML="$OUT_DIR/ui.xml"
UI_READY=0
ELAPSED=0
while [ "$ELAPSED" -lt "$UI_TIMEOUT_SECONDS" ]; do
  if adb shell uiautomator dump /sdcard/release-smoke.xml >/dev/null 2>&1 && \
     adb pull /sdcard/release-smoke.xml "$UI_XML" >/dev/null 2>&1; then
    if grep -Eq 'text="首页"|content-desc="首页"' "$UI_XML" && \
       grep -Eq 'text="我的"|content-desc="我的"' "$UI_XML"; then
      UI_READY=1
      break
    fi
  fi
  sleep 2
  ELAPSED=$((ELAPSED + 2))
done
adb shell rm -f /sdcard/release-smoke.xml >/dev/null 2>&1 || true
if [ "$UI_READY" -ne 1 ]; then
  fail "首屏在 ${UI_TIMEOUT_SECONDS}s 内未出现底部导航标记（首页/我的）"
fi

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

echo "== 设备状态诊断（亮屏 / 窗口标志）"
adb shell dumpsys power > "$OUT_DIR/power.txt" 2>/dev/null || true
adb shell dumpsys window windows > "$OUT_DIR/windows.txt" 2>/dev/null || true
grep -E 'mWakefulness=|mScreenOn|Display Power' "$OUT_DIR/power.txt" | head -5 || true
grep -E "Window #[0-9]+ Window\{.*$PKG" "$OUT_DIR/windows.txt" | head -5 || true
# 截图前再次确保屏幕点亮且无锁屏遮挡（无窗口模拟器偶发处于熄屏态，截图会全黑）
adb shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
adb shell wm dismiss-keyguard >/dev/null 2>&1 || true
sleep 1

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
  fail "首屏截图疑似黑屏/纯色（防截屏未关闭、熄屏或渲染异常）"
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
