#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# FCL 一键安装器 —— 从源码到签名 APK 的完整构建脚本
# 依赖: openjdk-17+, aapt, zipalign, apksigner, curl
# 环境变量（都可选）: KS=签名文件 KS_PASS=密码 KS_ALIAS=别名 KEY_PASS=key密码
set -e
cd "$(dirname "$0")"

SDK_API=${SDK_API:-26}
SDK_JAR=libs/android.jar
R8_JAR=libs/r8.jar
KS=${KS:-fcl.keystore}
KS_ALIAS=${KS_ALIAS:-fclinstaller}
KS_PASS=${KS_PASS:-fcl123456}
KEY_PASS=${KEY_PASS:-$KS_PASS}

fetch() {  # fetch <直接地址> <镜像地址> <输出>
  curl -fsSL --retry 3 -o "$3" "$1" 2>/dev/null || curl -fsSL --retry 3 -o "$3" "$2"
}

echo "[0/6] 准备构建依赖 (android.jar / r8.jar)"
mkdir -p libs
if [ ! -f "$SDK_JAR" ]; then
  fetch "https://raw.githubusercontent.com/Sable/android-platforms/master/android-$SDK_API/android.jar" \
        "https://gh-proxy.com/https://raw.githubusercontent.com/Sable/android-platforms/master/android-$SDK_API/android.jar" \
        "$SDK_JAR"
fi
if [ ! -f "$R8_JAR" ]; then
  fetch "https://maven.aliyun.com/repository/google/com/android/tools/r8/9.6.3/r8-9.6.3.jar" \
        "https://repo1.maven.org/maven2/com/android/tools/r8/9.6.3/r8-9.6.3.jar" \
        "$R8_JAR"
fi
VERSION_NAME=$(grep -o 'android:versionName="[^"]*"' AndroidManifest.xml | cut -d'"' -f2)

rm -rf build && mkdir -p build/gen build/classes build/dex out

echo "[1/6] aapt 编译资源 + 生成 R.java"
aapt package -f -m -J build/gen -M AndroidManifest.xml -S res -I "$SDK_JAR" -F build/base.apk

echo "[2/6] javac 编译 Java (Java 8 字节码)"
javac -source 8 -target 8 -encoding UTF-8 -nowarn -bootclasspath "$SDK_JAR" \
      -d build/classes $(find src build/gen -name '*.java')

echo "[3/6] D8 生成 classes.dex"
java -Xmx512m -cp "$R8_JAR" com.android.tools.r8.D8 --release --min-api 26 \
     --lib "$SDK_JAR" --output build/dex $(find build/classes -name '*.class')

echo "[4/6] 打包并 zipalign"
cp build/base.apk build/work.apk
(cd build/dex && aapt add ../work.apk classes.dex >/dev/null)
zipalign -f 4 build/work.apk build/aligned.apk

echo "[5/6] 签名 (v2+v3)"
if [ ! -f "$KS" ]; then
  echo "    未找到 $KS，自动生成一个新的密钥库（记住密码：$KS_PASS）"
  keytool -genkeypair -keystore "$KS" -storepass "$KS_PASS" -keypass "$KEY_PASS" \
          -alias "$KS_ALIAS" -keyalg RSA -keysize 2048 -validity 10950 \
          -dname "CN=FCL Installer,OU=Zongzi,O=Zongzi,L=CN,C=CN" >/dev/null 2>&1
fi
apksigner sign --ks "$KS" --ks-key-alias "$KS_ALIAS" \
          --ks-pass "pass:$KS_PASS" --key-pass "pass:$KEY_PASS" \
          --min-sdk-version 26 --v2-signing-enabled true --v3-signing-enabled true \
          --out "out/FCL-installer-v$VERSION_NAME.apk" build/aligned.apk

echo "[6/6] 校验"
apksigner verify --verbose "out/FCL-installer-v$VERSION_NAME.apk" | head -6
aapt dump badging "out/FCL-installer-v$VERSION_NAME.apk" | head -3
echo "DONE -> out/FCL-installer-v$VERSION_NAME.apk"
