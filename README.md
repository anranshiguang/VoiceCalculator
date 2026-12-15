# 语音计算器 · VoiceCalculator

**会说话、能改任意一步的 Android 计算器。** 每按一步都记在屏幕上，算错了直接点那个数字改，改完自动重算；内置真人语音播报，不用联网、不用登录、不看通讯录。

[![Release](https://img.shields.io/github/v/release/anranshiguang/VoiceCalculator?label=release)](https://github.com/anranshiguang/VoiceCalculator/releases/latest)
[![License](https://img.shields.io/github/license/anranshiguang/VoiceCalculator)](LICENSE)
![Platform](https://img.shields.io/badge/Android-5.0%2B-3ddc84)

## 截图

| 白天 | 夜间 | 护眼 |
| :---: | :---: | :---: |
| ![白天](docs/screenshots/day.png) | ![夜间](docs/screenshots/night.png) | ![护眼](docs/screenshots/eye.png) |

| 历史记录 | 设置 |
| :---: | :---: |
| ![历史](docs/screenshots/history.png) | ![设置](docs/screenshots/settings.png) |

## 它有什么不一样

- **每一步都看得见**：`23 + 25 + 66 + 31 − 25` 不会只剩一个结果，而是逐行记下每一步的累计过程。
- **点一下就能改**：算错了点任意一个数字（或运算符），整段选中直接重输，改完点空白处自动保存、后面各行自动重算。
- **真的会说话**：按键读数字、按等号读结果、点「播报」把整条算式连过程念一遍。内置 180+ 段真人语音，装好就能出声，不依赖手机自带朗读引擎。
- **不想要声音也能安静**：右上角喇叭一键静音，按键/结果播报可分别开关，语速 5 档可调。
- **历史记录**：自动保存最近的计算，按「今天 / 更早」分组；点「详情」能拆开看那一次的全部步骤，也能再播报一遍。
- **三套主题**：白天 / 夜间 / 护眼，一套颜色配置贯穿所有界面。
- **干净克制**：无广告、无后台、不联网、不要账号；只申请一个「震动」权限用于按键反馈，不碰麦克风、通讯录和存储。

## 下载安装

1. 打开 [Releases](https://github.com/anranshiguang/VoiceCalculator/releases/latest)，下载最新的 `VoiceCalculator-vX.X.apk`。
2. 传到手机（或直接用手机浏览器下载），点击安装；提示「未知来源」时选择允许即可。
3. 支持 Android 5.0（API 21）及以上。

> 安装包放在 Releases 里，仓库里不放二进制文件。

## 怎么用（三步）

1. **算**：点数字和运算符，点 `=` 出结果，过程一行行留在上面。
2. **改**：点某一行里的数字 → 直接输入新数字 → 点空白处保存，下面自动重算。
3. **听**：点结果卡右上角的「播报」听整条算式；右上角喇叭是总开关。

软件内「设置 → 使用说明」有更详细的大白话教程。

## 从源码构建

环境：JDK 17、Android SDK（compileSdk 34）、Gradle 8.7+。

```bash
git clone https://github.com/anranshiguang/VoiceCalculator.git
cd VoiceCalculator
./gradlew assembleDebug        # Windows 用 gradlew.bat
```

产物在 `app/build/outputs/apk/debug/app-debug.apk`。也可以用 Android Studio 直接打开项目，
点 **Build → Build Bundle(s)/APK(s) → Build APK(s)**。

> 首次构建前在项目根目录放一个 `local.properties`，写上本机 SDK 路径：`sdk.dir=/path/to/Android/sdk`（Windows 用正斜杠或转义反斜杠）。

## 项目结构

```
VoiceCalculator/
├─ app/src/main/
│  ├─ java/com/example/voicecalculator/
│  │  ├─ MainActivity.kt     # 界面与交互：键盘、过程区、历史、设置、主题
│  │  ├─ CalcEngine.kt       # 计算内核：解析、逐步累计、结果格式化
│  │  ├─ ZhNumber.kt         # 数字转中文读法，供语音播报使用
│  │  ├─ SpeechManager.kt    # 内置语音播放、语速、播报开关
│  │  ├─ HistoryStore.kt     # 本地历史记录（SharedPreferences）
│  │  ├─ CalcBadgeView.kt    # 左上角运算徽标（自绘）
│  │  ├─ VentView.kt         # 键盘下方散热格栅装饰
│  │  └─ KeyTextView.kt      # 带按压反馈的按键文字
│  └─ res/
│     ├─ layout/             # 主界面、历史条目、过程行
│     ├─ drawable/           # 图标、按键与卡片背景
│     ├─ values/             # 主题颜色（白天/夜间/护眼）、样式、文案
│     └─ raw/                # 内置语音片段
├─ docs/screenshots/         # 展示截图
└─ verify/                   # 计算正确性对拍（纯 JVM）
```

## 计算正确性

计算内核 `CalcEngine` 用 `BigDecimal` 做十进制运算，避免浮点误差（如 `0.1 + 0.2`）。
`verify/Verify.kt` 会把内核结果与一套独立的精确有理数实现逐项对拍，覆盖整数、小数、负数、连续运算、除零、超长数字等 8 万余组用例；另外还有边界场景自检（删空数字、未输完按等号、连按等号等）。

```bash
sh verify/run.sh   # 需要 PATH 里有 kotlinc 和 java
```

## 开源协议

本项目基于 [MIT License](LICENSE) 开源，欢迎自由使用、修改和分享。

---

**语音计算器** · by 安然（[@anranshiguang](https://github.com/anranshiguang)）
