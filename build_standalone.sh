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
$BT/aapt2 compile --dir $M/res -o $OUT/res.zip

echo "== aapt2 link =="
$BT/aapt2 link -o $OUT/base.apk \
  -I $AJ --manifest $M/AndroidManifest.xml -R $OUT/res.zip \
  --java $OUT/gen --min-sdk-version 26 --target-sdk-version 34 --auto-add-overlay --debug-mode

echo "== javac =="
rm -rf $OUT/classes && mkdir -p $OUT/classes
find $M/java -name "*.java" > $OUT/srcs.txt
echo "$OUT/gen/com/yadea/odo/R.java" >> $OUT/srcs.txt
javac --release 8 -Xlint:-options -classpath $AJ -d $OUT/classes @$OUT/srcs.txt

echo "== d8 =="
rm -rf $OUT/dex && mkdir -p $OUT/dex
find $OUT/classes -name "*.class" > $OUT/classlist.txt
$BT/d8 --lib $AJ --min-api 26 --output $OUT/dex @$OUT/classlist.txt

echo "== 打包 =="
cp $OUT/base.apk $OUT/unsigned.apk
(cd $OUT/dex && zip -q -j $OUT/unsigned.apk classes.dex)

echo "== zipalign =="
$BT/zipalign -f 4 $OUT/unsigned.apk $OUT/aligned.apk

echo "== 签名 =="
$BT/apksigner sign --ks $P/debug.jks --ks-pass pass:odoodo --key-pass pass:odoodo \
  --out $P/YadeaOdo.apk $OUT/aligned.apk

echo "== 完成: $P/YadeaOdo.apk =="
ls -la $P/YadeaOdo.apk
