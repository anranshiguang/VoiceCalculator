#!/bin/sh
# 计算正确性对拍（纯 JVM，不需要模拟器 / 安卓设备）
# 依赖：PATH 里有 kotlinc（Kotlin 1.9+）和 java（JDK 17+）
set -e
cd "$(dirname "$0")/.."

if ! command -v kotlinc >/dev/null 2>&1; then
  echo "没有找到 kotlinc，请先安装 Kotlin 编译器（或直接用 Android Studio 的 Kotlin 插件）"
  exit 1
fi

rm -rf verify/out && mkdir -p verify/out
kotlinc app/src/main/java/com/example/voicecalculator/CalcEngine.kt \
        app/src/main/java/com/example/voicecalculator/ZhNumber.kt \
        verify/Verify.kt \
        -include-runtime -d verify/out/verify.jar
java -jar verify/out/verify.jar
