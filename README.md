# 聚合音乐（Juhe Music）

一款 Jetpack Compose 编写的 Android 音乐播放器：聚合多个在线音源搜索与播放，支持歌词、下载、歌单、播放页手势与系统媒体控制。纯客户端实现，不依赖自建服务器。

当前版本：**v2.3.3**

> 仅供学习与技术交流。在线数据来自第三方 API，请自行配置你自己的 API Key；请支持正版音乐。

## 功能

- **多音源搜索**：自动 / 酷我 / 网易云 / 咪咕 / 官方 QQ 音乐账号等来源，可在设置中开关与排序；专辑、歌单、歌手分段搜索跟随所选来源。
- **在线播放**：多档音质选择（母带 / 全景声 / Hi-Res / FLAC / 320K / 128K，按可用性降级），播放缓存可设上限。
- **歌词**：逐行同步、沉浸式全屏歌词、手动滚动暂离、当前行居中；系统媒体卡 / 流体云可显示歌词。
- **本地曲库**：入库记录（0 积分匹配播放）、本地歌单、听歌历史与断点续播。
- **下载**：后台下载到手机（MediaStore），通知栏进度，断点续传。
- **播放页手势**：封面左右滑切歌、双击进度条快退/快进 10 秒（可在设置关闭）。
- **界面**：墨黑 + 暖琥珀配色、液态玻璃质感、ColorOS 17 风格「凝光」进度条（播放页与迷你条均可点按/拖动跳转）。
- **后台与锁屏**：前台服务持续播放，通知栏 / 锁屏 / 蓝牙媒体控制。
- **隐私**：API Key 与 QQ 登录 Cookie 仅保存在本机（SharedPreferences / Keystore），不写入日志、不上传。

## 截图

| 首页 | 曲库 | 设置 |
| --- | --- | --- |
| ![首页](docs/screenshots/97-v2.0.0-home-unified-pill.png) | ![曲库](docs/screenshots/98-v2.0.0-library-unified.png) | ![设置](docs/screenshots/99-v2.0.0-settings-source-manager.png) |

| 系统媒体卡（歌词 / 心形深链） |
| --- |
| ![媒体卡](docs/screenshots/101-v2.0.5-coloros-fluidcloud-lock.png) |

## 安装

1. 在 [Releases](https://github.com/2909272751/wxmusic-player/releases) 下载最新 `juhe-music-v*.apk`（Android 8.0 及以上），允许「安装未知应用」后安装。
2. 首次启动进入「设置 → 万象数据 API Key」，填写你自己的 `sk-` 开头 Key 并点「验证 Key」。
3. 未填写 Key 时在线搜索与解析不可用，首页会提示去设置；入库记录与已下载文件仍可离线播放。

## 使用

- **搜索**：首页输入关键词，选择来源与「单曲 / 专辑 / 歌单 / 歌手」分段。
- **音质**：搜索结果行内或播放页音质胶囊可切换；设置中可分别设置默认播放音质与默认下载音质。
- **QQ 音乐账号（可选）**：设置 →「QQ 音乐账号」扫码登录，或从另一台设备粘贴 Cookie；切换首页来源到「QQ账号」即可直连官方曲库（0 积分，母带 / 全景声 / Hi-Res / FLAC 等档位可用；需登录）。Cookie 仅保存在本机，请勿转发。
- **迷你播放条**：点击展开全屏播放页；底部进度线可直接点按或拖动跳转。

## 构建

环境：JDK 17、Android SDK 35、Gradle 8.7（或 Android Studio Ladybug 及以上）。

```bash
# Debug
./gradlew assembleDebug

# Release（未配置签名时产出未签名 APK）
./gradlew assembleRelease
```

签名：在项目根目录创建 `signing.properties`（`storeFile` / `storePassword` / `keyAlias` / `keyPassword`）并把 keystore 放在 `keystore/` 下；两者均已在 `.gitignore` 中，不会进入仓库。

单元测试：

```bash
./gradlew testDebugUnitTest
```

> 本仓库未附带 Gradle Wrapper；用 Android Studio 打开即可，或使用本机 Gradle 8.7+。

## 目录结构

```
app/src/main/java/com/wxmusic/app/
├─ core/    数据模型、纯逻辑（搜索/歌词/解析/播放快照/编解码/动画时钟等）
├─ data/    网络与本地存储（API、仓库、缓存、下载、设置、QQ 账号）
├─ player/  ExoPlayer 播放控制与 MediaSession 服务
├─ ui/      Compose 界面（首页/曲库/设置/播放页/歌词/玻璃与进度条组件）
├─ WxApp.kt 应用级单例
└─ MainActivity.kt
docs/       设计说明、验证记录、评分记录、截图
```

## 文档

- [设计说明](docs/设计说明.md)
- [验证记录](docs/验证记录.md)
- [评分记录](docs/评分记录.md)
- 总整理系列：v2.3.0 / v2.3.1 / [v2.3.3](docs/总整理-v2.3.3.md)（Haze 暂停、网络层单测 143 项、功耗实测脚本 `scripts/power_bench.sh`）

每个版本的具体改动见 [Releases](https://github.com/2909272751/wxmusic-player/releases) 的 Release notes。

## 致谢与许可

- 基于 [Jetpack Compose](https://developer.android.com/jetpack/compose)、[Media3](https://developer.android.com/media/media3)、[Haze](https://github.com/chrisbanes/haze)、[OkHttp](https://square.github.io/okhttp/)、[Coil](https://coil-kt.github.io/coil/)、[kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization) 等开源项目构建，遵循各自许可（Apache-2.0 等）。
- 本项目暂未附带 `LICENSE` 文件，默认保留所有权利；如需再分发或商用请先联系作者。
- 应用内所有音乐内容版权归各唱片公司与版权方所有，本项目不提供任何音频存储或分发。
