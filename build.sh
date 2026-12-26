#!/bin/bash
# =============================================================================
# MD Reader (黑金版) — 无 Gradle 命令行构建脚本
# Copyright (c) 2026 YG. All rights reserved.
# License: see LICENSE file in the project root (commercial use requires permission).
#
# 依赖（均可通过环境变量覆盖路径）：
#   JAVA_HOME / javac / java / jarsigner / keytool（JDK 17 即可）
#   aapt2        — 编译资源并链接 AndroidManifest（可用 ANDROID_HOME/build-tools 里的）
#   android.jar  — 平台库，用于 javac/d8 的 classpath（ANDROID_JAR）
#   r8.jar       — 其中 D8 用于把 .class 转成 classes.dex（R8_JAR）
#   corelib.jar  — d8 的 --lib（CORELIB_JAR，可选）
# 产物：dist/MDReader.apk（zipalign 后使用 jarsigner 签名）
#
# 注意：如果使用自己的发布签名，请通过 KEYSTORE / KEY_ALIAS / KEY_PASS
#       传入，切勿把真实 keystore 提交到仓库（.gitignore 已忽略 *.keystore）。
# =============================================================================
set -e
cd "$(dirname "$0")"
ROOT="$PWD"

TOOLS="${TOOLS:-/root/apkbuild/tools}"
ANDROID_JAR="${ANDROID_JAR:-$TOOLS/android.jar}"
R8_JAR="${R8_JAR:-$TOOLS/r8.jar}"
CORELIB_JAR="${CORELIB_JAR:-$TOOLS/corelib.jar}"

KEYSTORE="${KEYSTORE:-$HOME/.android/debug.keystore}"
KEY_ALIAS="${KEY_ALIAS:-androiddebugkey}"
KEY_PASS="${KEY_PASS:-android}"
OUT_DIR="${OUT_DIR:-$ROOT/dist}"

echo "=== 1. aapt2 编译资源与 Manifest ==="
rm -rf compiled.flata res.apk gen && mkdir -p gen
aapt2 compile --dir res -o compiled.flata
aapt2 link -o res.apk -I "$ANDROID_JAR" --manifest AndroidManifest.xml \
  --java gen compiled.flata --min-sdk-version 21 --target-sdk-version 22

echo "=== 2. javac 编译 ==="
rm -rf classes && mkdir -p classes
javac -source 8 -target 8 -cp "$ANDROID_JAR" -d classes \
  src/com/dsh/mdreader/MarkdownRenderer.java \
  src/com/dsh/mdreader/MainActivity.java 2>&1 \
  | grep -v "bootstrap class path\|source value 8\|target value 8\|deprecated" || true
test -f classes/com/dsh/mdreader/MainActivity.class || { echo "编译失败"; exit 1; }

echo "=== 3. D8 转 dex ==="
rm -rf dexout && mkdir -p dexout
find classes -name '*.class' > classes.list
D8_LIBS="--lib $ANDROID_JAR"
if [ -f "$CORELIB_JAR" ]; then D8_LIBS="$D8_LIBS --lib $CORELIB_JAR"; fi
java -cp "$R8_JAR" com.android.tools.r8.D8 $D8_LIBS \
  --min-api 21 --output dexout @classes.list
ls -lh dexout/classes.dex

echo "=== 4. 组装 APK（dex + 资源 + Manifest） ==="
python3 - <<'PY'
import zipfile, os
out = 'mdreader.unsigned.apk'
if os.path.exists(out): os.remove(out)
with zipfile.ZipFile(out, 'w') as z:
    info = zipfile.ZipInfo('classes.dex')
    info.compress_type = zipfile.ZIP_DEFLATED
    info.external_attr = 0o644 << 16
    z.writestr(info, open('dexout/classes.dex', 'rb').read())
    with zipfile.ZipFile('res.apk') as zz:
        for n in zz.namelist():
            data = zz.read(n)
            ct = zipfile.ZIP_STORED if (n == 'resources.arsc' or n.endswith('.xml') or n.endswith('.png')) else zipfile.ZIP_DEFLATED
            zi = zipfile.ZipInfo(n)
            zi.compress_type = ct
            zi.external_attr = 0o644 << 16
            if ct == zipfile.ZIP_STORED:
                pad = (4 - ((z.fp.tell() + 30 + len(n)) % 4)) % 4
                zi.extra = b'\x00' * pad
            z.writestr(zi, data)
print('assembled', os.path.getsize(out))
PY

echo "=== 5. 签名 ==="
if [ ! -f "$KEYSTORE" ]; then
  mkdir -p "$(dirname "$KEYSTORE")"
  keytool -genkeypair -validity 10000 \
    -keystore "$KEYSTORE" -storepass android -keypass android \
    -alias "$KEY_ALIAS" -keyalg RSA -keysize 2048 \
    -dname "CN=MD Reader, OU=DSH, O=DSH, L=NA, ST=NA, C=CN" >/dev/null 2>&1
fi
rm -f mdreader.signed.apk mdreader.apk
jarsigner -keystore "$KEYSTORE" -storepass "$KEY_PASS" -keypass "$KEY_PASS" \
  -signedjar mdreader.signed.apk mdreader.unsigned.apk "$KEY_ALIAS" 2>&1 | tail -2

echo "=== 5b. 签名后 4 字节对齐（zipalign）==="
python3 - <<'PY'
import zipfile, os
src, dst = 'mdreader.signed.apk', 'mdreader.apk'
with zipfile.ZipFile(src) as zin, zipfile.ZipFile(dst, 'w') as zout:
    for info in zin.infolist():
        data = zin.read(info.filename)
        zi = zipfile.ZipInfo(info.filename, date_time=info.date_time)
        zi.compress_type = info.compress_type
        zi.external_attr = info.external_attr
        zi.create_system = info.create_system
        if info.compress_type == zipfile.ZIP_STORED:
            pad = (4 - ((zout.fp.tell() + 30 + len(info.filename)) % 4)) % 4
            zi.extra = b'\x00' * pad
        zout.writestr(zi, data)
print('aligned', os.path.getsize(dst))
PY

echo "=== 6. 验证 ==="
jarsigner -verify -keystore "$KEYSTORE" mdreader.apk 2>&1 | tail -2
aapt dump badging mdreader.apk | head -20

echo "=== 7. 输出 ==="
mkdir -p "$OUT_DIR"
cp mdreader.apk "$OUT_DIR/MDReader.apk"
ls -lh "$OUT_DIR/MDReader.apk"
echo DONE
