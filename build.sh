#!/usr/bin/env bash
# 学习桌 StudyDesk · 无 Gradle 手工打包
#   aapt2 compile/link → javac → d8 → zip → zipalign → apksigner
# 依赖：Android SDK（platforms;android-33 + build-tools;34.0.0）+ JDK 17+
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_SDK_ROOT:-$HOME/android-sdk}"
BT="$SDK/build-tools/34.0.0"
PLATFORM_JAR="$SDK/platforms/android-33/android.jar"
: "${JAVA_HOME:?set JAVA_HOME to a JDK 17+ (e.g. export JAVA_HOME=\$(/usr/libexec/java_home -v 21))}"
export PATH="$JAVA_HOME/bin:$PATH"

SRC="$ROOT/android/app/src/main/java"
RES="$ROOT/android/app/src/main/res"
ASSETS="$ROOT/android/app/src/main/assets"
MANIFEST="$ROOT/android/AndroidManifest.xml"
OUT="$ROOT/build"
KS="$ROOT/android/studydesk.keystore"
KS_PASS="desk1234"   # 示例签名口令；正式发布请换成自己的 keystore
APK="$OUT/studydesk.apk"

rm -rf "$OUT"; mkdir -p "$OUT/classes" "$OUT/dex" "$ASSETS"

echo "1) 桌面页 → assets"
cp "$ROOT/desk/desk.html" "$ASSETS/desk.html"

echo "1.5) aapt2 compile（res）"
"$BT/aapt2" compile --dir "$RES" -o "$OUT/res.zip"

echo "2) aapt2 link（manifest + assets + res）"
"$BT/aapt2" link \
  -o "$OUT/base.apk" \
  --manifest "$MANIFEST" \
  -A "$ASSETS" \
  -I "$PLATFORM_JAR" \
  "$OUT/res.zip"

echo "3) javac"
javac --release 11 -encoding UTF-8 -Xlint:-options -parameters \
  -classpath "$PLATFORM_JAR" -d "$OUT/classes" \
  $(find "$SRC" -name '*.java')

echo "4) d8 → classes.dex"
"$BT/d8" --lib "$PLATFORM_JAR" --min-api 24 --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class')

echo "5) classes.dex 塞进 APK + zipalign"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
( cd "$OUT/dex" && zip -q -j "$OUT/unsigned.apk" classes.dex )
"$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

echo "6) 签名"
"$BT/apksigner" sign --ks "$KS" --ks-key-alias desk \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --out "$APK" "$OUT/aligned.apk"

echo "7) 校验"
"$BT/apksigner" verify --verbose "$APK" | head -6
ls -lh "$APK"
echo "装：adb install -r $APK"
