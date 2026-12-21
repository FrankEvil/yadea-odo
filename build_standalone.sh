#!/bin/bash
# 无 Gradle / 无 Android Studio 的兜底构建（纯 SDK 命令行）
# 用法：bash build_standalone.sh
set -e
P="$(cd "$(dirname "$0")" && pwd)"
M=$P/app/src/main
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
BT=$ANDROID_HOME/build-tools/35.0.0
AJ=$ANDROID_HOME/platforms/android-34/android.jar
OUT=$P/build_standalone
mkdir -p $OUT

echo "== aapt2 compile =="
# 从环境变量或本地忽略的 local.properties 读取高德 Key，仅注入临时目录，不污染受控源码
# 设置 SKIP_AMAP_KEY=1 可显式跳过注入，用于构建不含个人 Key 的公开分发包
RES_DIR="$M/res"
KEY_VAL=""
if [ "${SKIP_AMAP_KEY:-0}" != "1" ]; then
  KEY_VAL="${AMAP_KEY:-}"
  if [ -z "$KEY_VAL" ] && [ -r "$P/local.properties" ]; then
    KEY_VAL=$(awk -F= '/^[[:space:]]*AMAP_KEY[[:space:]]*=/{sub(/^[^=]*=/, ""); gsub(/\r/, ""); gsub(/^[[:space:]]+|[[:space:]]+$/, ""); print; exit}' "$P/local.properties")
  fi
fi
if [ -n "$KEY_VAL" ]; then
  rm -rf "$OUT/res_merged"
  cp -R "$M/res" "$OUT/res_merged"
  AMAP_KEY_INJECT="$KEY_VAL" python3 - "$OUT/res_merged/values/strings.xml" <<'PY'
import os, re, sys
from xml.sax.saxutils import escape
path = sys.argv[1]
key = escape(os.environ["AMAP_KEY_INJECT"])
with open(path, "r", encoding="utf-8") as f:
    text = f.read()
text2, n = re.subn(
    r'(<string\s+name="amap_key"[^>]*>).*?(</string>)',
    lambda m: m.group(1) + key + m.group(2),
    text,
    count=1,
    flags=re.S,
)
if n != 1:
    sys.exit("未能在临时 strings.xml 中定位 amap_key 节点")
with open(path, "w", encoding="utf-8") as f:
    f.write(text2)
PY
  RES_DIR="$OUT/res_merged"
  echo "已从本地配置注入 amap_key（工作区源码保持脱敏）"
fi
$BT/aapt2 compile --dir "$RES_DIR" -o $OUT/res.zip

echo "== aapt2 link =="
SIGN="${SIGN:-debug}"
# BUILD_MODE=release（或 SIGN=release 且未显式指定）时不传 --debug-mode，关闭 android:debuggable
DEFAULT_MODE="debug"
[ "$SIGN" = "release" ] && DEFAULT_MODE="release"
BUILD_MODE="${BUILD_MODE:-$DEFAULT_MODE}"
LINK_FLAGS=""
[ "$BUILD_MODE" = "debug" ] && LINK_FLAGS="--debug-mode"
$BT/aapt2 link -o $OUT/base.apk \
  -I $AJ --manifest $M/AndroidManifest.xml -R $OUT/res.zip \
  --java $OUT/gen --min-sdk-version 26 --target-sdk-version 34 --auto-add-overlay $LINK_FLAGS

echo "== javac =="
rm -rf $OUT/classes && mkdir -p $OUT/classes
find $M/java -name "*.java" > $OUT/srcs.txt
echo "$OUT/gen/com/yadea/odo/R.java" >> $OUT/srcs.txt
# 第三方 jar（高德定位 SDK 等）一并进入编译与 dex 路径
LIBS=$(ls $P/app/libs/*.jar 2>/dev/null | tr '\n' ':')
javac --release 8 -Xlint:-options -classpath "$AJ:$LIBS" -d $OUT/classes @$OUT/srcs.txt

echo "== d8 =="
rm -rf $OUT/dex && mkdir -p $OUT/dex
find $OUT/classes -name "*.class" > $OUT/classlist.txt
$BT/d8 --lib $AJ --min-api 26 --output $OUT/dex @$OUT/classlist.txt $P/app/libs/*.jar

echo "== 打包 =="
cp $OUT/base.apk $OUT/unsigned.apk
(cd $OUT/dex && zip -q -j $OUT/unsigned.apk classes.dex)
# 原生库（高德 libapssdk.so）：只以 lib/<abi>/ 标准结构进包（System.loadLibrary 只认这个路径）
if [ -d "$M/jniLibs" ]; then
  rm -rf $OUT/libstage && mkdir -p $OUT/libstage
  cp -R "$M/jniLibs" $OUT/libstage/lib
  (cd $OUT/libstage && zip -q -r $OUT/unsigned.apk lib -x '*.DS_Store')
fi
# 高德 SDK 的 assets（GDRF 模型文件等）：保持 assets/ 目录结构
if [ -d "$M/assets" ]; then (cd $M && zip -q -r $OUT/unsigned.apk assets -x '*.DS_Store'); fi

echo "== zipalign =="
$BT/zipalign -f 4 $OUT/unsigned.apk $OUT/aligned.apk

echo "== 签名 =="
# SIGN=debug（默认，本地联调）/ SIGN=release（正式发版，需要 release.jks）
# 两者签名不同，高德 Key 按「包名 + 签名 SHA1」绑定，两个 SHA1 都要在控制台登记
SIGN="${SIGN:-debug}"
if [ "$SIGN" = "release" ]; then
  KS=$P/release.jks
  KSP="${RELEASE_STORE_PASS:-odoodo}"
  if [ ! -r "$KS" ]; then echo "缺少正式签名 $KS，先运行 tools/make_release_keystore.sh 生成" >&2; exit 1; fi
else
  KS=$P/debug.jks
  KSP="${DEBUG_STORE_PASS:-odoodo}"
  if [ ! -r "$KS" ]; then
    echo "未检测到本地 debug.jks，正在自动生成测试签名密钥库..."
    keytool -genkeypair -keystore "$KS" -alias odo -keyalg RSA -keysize 2048 \
      -validity 10950 -storepass "$KSP" -keypass "$KSP" \
      -dname "CN=YadeaOdo Debug, OU=Dev, O=YadeaOdo, L=Local, ST=Local, C=CN" >/dev/null 2>&1
  fi
fi
DEFAULT_OUTAPK=$P/YadeaOdo.apk
[ "$SIGN" = "release" ] && DEFAULT_OUTAPK=$P/YadeaOdo-release.apk
OUTAPK="${OUTAPK:-$DEFAULT_OUTAPK}"
$BT/apksigner sign --ks "$KS" --ks-pass "pass:$KSP" --key-pass "pass:$KSP" \
  --out "$OUTAPK" $OUT/aligned.apk

echo "== done: $OUTAPK [mode=$BUILD_MODE, sign=$SIGN] =="
ls -la "$OUTAPK"
