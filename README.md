# 聚合音乐（原万象点歌台 · WxMusic）v1.3.0

专门深度适配 **万象数据 API（api.vsaa.cn）** 的 Android 音乐播放器：手机原生客户端**直连**万象 API 搜索 / 解析 / 歌词，音频**直连 CDN** 播放，**不依赖任何自建服务器**。

- 设计语言「Nocturne · 夜曲」：墨黑底 + 暖琥珀主色，杂志编辑式大标题与细发丝线（Jetpack Compose + Material 3，中文界面）
- 产物：`dist/聚合音乐-v1.3.0.apk`（正式签名 v2，约 14.6 MB，应用名「聚合音乐」，包名 `com.wxmusic.app` 不变，可直接覆盖安装；minSdk 26 / targetSdk 35）
- v1.3.0 更新：
  - **酷狗播放修复**：酷狗声明的 `hires` 是最高真无损 FLAC（约 55 MB），此前被 `effectiveAvailable` 过滤掉导致选「母带」必然降级/播放失败；现 `hires → flac → 320k → 128k` 正确成链，读取响应 `ext` 字段、按大小/魔数校正假档（酷狗 master 实为 320k mp3 已从声明中剔除）；嗅探支持 ID3v2+fLaC、ftyp(m4a)、OggS；播放/下载失败提示带错误码（codeName · HTTP 状态 · 异常类）
  - **全平台音质修正**（2026-12-22 实测）：网易云 hires 与 flac 同源 → 列表归并显示为 FLAC；咪咕只显示 FLAC/320K/128K 三档真实档位；汽水 320K/128K 实为 m4a 容器（扩展名 .m4a）；B 站只走 320K/128K 视频音轨（探测/播放带 Referer）；列表角标与解析请求一致
  - **断点续播**：持久化上次播放的歌曲/队列/索引/模式/位置/音质（`playback_state.json`，每 5 秒或暂停/切歌/退后台写入）；冷启动后迷你条与播放页立即显示上次那首歌并停在原进度（「上次播放到 4:14 · 点播放继续」），点播放后重新解析并从该位置继续；上次已播完则从下一首开始；清除队列才清空记录
  - **最近播放 / 搜索历史持久化**；**听歌历史**（最近 200 首，含播放次数/完播/跳过，`history.json`）
  - **音质入口优化**：播放页封面下方新增显眼的「音质」胶囊按钮（如「音质 · 无损 FLAC · 26.8 MB ▾」），点击弹出**底部弹层**（spring 滑入 + 遮罩淡入，参考 QQ/Apple Music）；7 档均列出，不可用置灰+原因，当前档打勾，顶部可「跟随默认音质」；选档热切**保持当前进度**；搜索结果行点音质标签同样弹出该底部弹层；设置里默认音质精简为 4 档（最高无损/无损/高品质/标准）并立即生效
  - **歌词沉浸模式**（默认开，可在播放页歌词左上角切换「沉浸/逐行」或在设置关闭）：上一句（可点重听）/ 当前句大字暖金渐变 + 译文 + 句内进度条 / 下一句（可点跳转），AnimatedContent 上滑切换；保留逐行滚动居中模式
  - **发现页（新 Tab）**：猜你喜欢（基于听歌历史推荐，无历史时热门冷启动，可「加入后续播放」）+ 14 个分类（粤语金曲/华语经典/怀旧老歌/港台金曲/流行热歌/民谣/摇滚/轻音乐/古风/英文经典/日语/韩语/说唱/ACG）精选歌单横向卡片 + 榜单分组横向卡片（酷我/网易云/咪咕聚合，1h 缓存）→ 详情页（播放全部 / 加入队列 / 加入歌单 / 下载 / 歌手作品分页）
  - **搜索四分段**：单曲 / 专辑 / 歌单 / 歌手（专辑·歌单·歌手结果卡片 → 专辑页/歌单页/歌手页；结果来自酷我 0.5 分，空时回退网易云）
  - **本地歌单**：曲库 Tab 新增「歌单」统计与列表（新建/删除/播放全部/移除/一键下载）；任意歌曲行、专辑页、歌单页、榜单页「加入歌单」→ 选歌单或新建并一键添加整张专辑（去重、保序）
  - **智能续播（相似推荐）**：开启时（默认开，可在设置或队列抽屉关闭），队列剩余 ≤ 2 首且后面没有用户手动新加的歌曲时，自动以最近听过的歌为种子挑选相似歌曲（同歌手 +3 / 同专辑 +2 / 同语种 +2 / 已入库 +1，过滤变体/已在队列，同一歌手最多 2 首）追加到队尾并带「推荐」标记，队列抽屉显示「已为你追加相似推荐 · 基于《xxx》」；种子结果按天缓存，最多 1 次酷我搜索（约 0.5 积分）
  - **功耗/性能**：所有 UI 状态收集改为 `collectAsStateWithLifecycle`（后台不重组）；进度轮询 100ms/800ms、下载通知 700ms；音质弹层改为共享组件

- v1.1.0 新增：**官方 QQ 音乐账号音源「QQ账号」**（直连腾讯接口、不走万象积分，支持 臻品母带 / 全景声 / Hi-Res / FLAC / OGG640 / 320K / 128K，QQ / 微信扫码登录 + Cookie 粘贴登录，自动降级提示）

## 功能一览

| 模块 | 说明 |
| --- | --- |
| 搜索 | 首页搜索框、**来源可选**（自动 = 酷我+网易云+咪咕并发，已登录可用时自动并行加入 QQ账号 源且不加积分；单源：酷我 / 网易云 / 咪咕 / JOOX / 酷狗 / 汽水 / B站 / QQ音乐（万象·维护中）/ **QQ账号（官方直连·0 积分）**），每个来源标注单次积分；热门搜索词、最近搜索；骨架屏 shimmer、空态、错误态带重试；**渐进式渲染**（先到先显示，其余到达后合并重排） |
| 音质/音效等级/大小 | 每首歌标注来源、可用音质角标（母带/FLAC/全景声/杜比/320K/192K/128K/96K）；标题下摘要「最高 FLAC · 无损 · 33.0 MB · 1.41 Mbps · 另含 320K/128K」；点击展开逐档明细（等级 · 码率 · 文件大小 · 将解析目标）；播放页显示**实际解析到的音质、等级与大小**。全部来自接口返回，不额外耗积分 |
| 播放 | Media3 ExoPlayer 直连 CDN（`usesCleartextTraffic`），`flac → 320k → 128k` 自动降级；地址按 (源,id,音质) 缓存 240 秒；播放失败自动强制重解析一次 → 仍失败则尝试队列里同名歌曲的其他来源候选 → toast 带错误信息；MediaSessionService 后台播放、通知栏/锁屏控制（上一首/播放暂停/下一首/进度/封面）；音频焦点、耳机拔出暂停、来电打断、Wifi 锁；边播边缓存（LRU ≤ 512 MB）；音量、倍速（0.5–2.0x） |
| 歌词 | LRC 解析（多时间标签、offset、翻译合并、纯文本兜底），逐行同步高亮、当前行放大、自动居中滚动、点击行跳转；缓存 1 小时（内存 + 磁盘） |
| 入库记录 | **只保存歌曲信息、不下载文件、0 积分**；搜索前先匹配本地入库记录 → 命中显示「已入库记录 · N 首（未消耗积分）」，并提供「仍要在线搜索（消耗积分）」；曲库页可播放 / 移除 / 下载 |
| 下载到手机 | FLAC 优先（按「默认下载音质」自动降级），保存到 `Music/聚合音乐/歌手 - 歌名.flac`（Android 10+ MediaStore 分区存储，下载中写临时文件支持断点续传，完成后一次性发布并清 IS_PENDING）；进度 / 速度 / 暂停 / 继续 / 取消 / 重试；通知栏进度 + 一键暂停/取消；封面离线缓存 |
| 本地文件 | 扫描 MediaStore + 私有目录兜底；本地文件播放 **0 积分**、离线可听；设置「优先播放本地文件」开关默认开启；曲库可删除本地文件 |
| 设置 | API Key（预填测试 Key，可改 / 显示隐藏 / 保存并验证）、**默认音源**、**默认播放音质**、**默认下载音质**（各三档 FLAC/320K/128K）、优先本地、积分规则说明、歌词字号、缓存管理（播放缓存/封面/歌词/地址缓存分别清理与统计）、本机积分估算、关于 |
| 动画/体验 | 封面主色提取（Palette）染色播放页背景与模糊封面；列表行整行弹性按压；迷你播放条为悬浮胶囊；全屏播放页从底部上滑展开、**下拉跟随手指 + spring 回弹收起**（封面区与歌词区均可下拉；上滑切歌词）；播放按钮呼吸光环；加载 shimmer；页面切换滑入淡入；自定义 Toast；预测性返回（全屏播放页/队列/其他 Tab 逐级返回）；Edge-to-Edge；启动即用不等网络 |
| 其他 | 积分消耗估算胶囊（点击看明细，命中缓存/本地记为省下）；首次在线搜索前积分提示；Key 无效时引导去设置；QQ 音乐标注维护中（errcode 11006）；离线提示条 |

## 音质档位与「臻品母带」（v1.2.0）

- 设置「默认播放音质 / 默认下载音质」共四档：**臻品母带（最高）→ FLAC 无损 → 320K → 128K**；降级链 `Quality.order("master") = master → flac → 320k → 128k`，`flac → 320k → 128k`，`320k → 128k`。
- **只对该歌声明的真实音质尝试**：`QualityPlan.effectiveAvailable(source, …)` 按来源过滤假档（咪咕的 master/hires 一律是 128K 回退、网易云 hires 即同一 FLAC、酷我 hires/flac24bit 是降级回退——都隐藏/不请求）；解析前计划仅包含可用档位，避免白花积分。
- **解析后按文件魔数校正**：取首 2 KB（Range）嗅探 `fLaC / ID3 / OggS / ftyp`，声称 hires 实为 FLAC → 显示 FLAC；声称 FLAC 实为 MP3 → 按大小记 128K/320K；不再被接口 `quality` 回显误导。
- **臻品母带如何拿到**：万象 `musicSource?quality=master` 只返回加密 `.mflac`（无 ekey）；App 直连酷我旧接口 `nmobi.kuwo.cn/mobi.s?type=convert_url_with_sign&br=20900kmflac`（免费、不耗万象积分）拿 url + ekey（全景声 20201/20501 同理；接口失败自动降级 FLAC）。实测《晴天》→ 186,980,254 字节，解密后为 `fLaC` **192 kHz / 24 bit / 2ch**。
- **QMC 解密（纯 Kotlin `core/QmcCrypto.kt`，参考开源实现自行移植）**：ekey → 自定义 DES("ylzsxkwm") → rawKey → TC-TEA（含 EncV2 双层）→ 512 字节 key → Rc4Cipher（首 128 字节查表 + 5120 字节分段 RC4）；≤300 字节走 MapCipher。1:1 异或流、可任意偏移随机访问 → 拖动进度条无需整文件下载。
- **播放**：`MediaHttpFactory` 新增 `QmcDataSource`（`wxqmc://` scheme 路由）：按 ExoPlayer 请求位置 Range 拉密文、原地解密后喂给解码器，边下边播；普通地址仍走原 缓存/Referer 管道。
- **下载**：下载流的每个 64 KB 块先解密再落盘，`.part` 即明文；完成后直接发布为 `Music/聚合音乐/歌手 - 歌名.flac`（断点续传按已写偏移继续解密）。
- **逐曲音质选择**：歌曲行「音质摘要」展开后每档可点（首选/默认/选母带 标记）；播放页标签旁的「切换音质」弹出档位面板（大小/码率/是否加密）→ 选定即重新解析播放；选择持久化（`playback_prefs.json`），下载也沿用该曲所选音质。降级/加密/未登录等以 toast 与标签说明（如「已自动降级为 FLAC」「QMC·已解密」）。
- 局限：QQ 账号音源高档位若为加密容器且无 ekey 时自动跳过取可播明文档位并提示；酷我 母带/全景声 之外的来源不存在真实母带。

## QQ 音乐账号音源（官方直连，0 积分）

与万象 API 里维护中的「QQ音乐」是两个独立来源：**QQ账号** 直连腾讯 `u.y.qq.com/cgi-bin/musicu.fcg`，不消耗万象积分。

- **搜索**（无需登录）：`music.adaptor.SearchAdaptor / do_search_v2`，结果标「QQ账号（绿）」与音质角标（母带 / 全景声 / Hi-Res / FLAC / OGG640 / 320K / 128K，来自接口 `file.size_*` / `size_new`），支持「加载更多」翻页（携带 `next_page_start`）。
- **登录**（设置 → 02 QQ 音乐账号）：
  1. **扫码登录（推荐）**：弹窗内选「QQ 扫码」或「微信扫码」，二维码实时拉取并轮询状态（未扫 / 已扫码待确认 / 已确认 / 已过期可点刷新），确认后自动换取 `musicid + musickey + refresh_key` 并加密保存。
  2. **粘贴 Cookie**：电脑浏览器登录 y.qq.com → F12 → Application → Cookies，复制 `uin`（或 `p_uin`，前缀 o 自动去掉）与 `qqmusic_key`（或 `qm_keyst` / `p_skey` / `skey`），粘贴整段或 `uin=…; qqmusic_key=…` 均可；点「保存并验证登录」会调用 `GetLoginUserInfo` 校验。
  - 登录态用 **Android Keystore AES-GCM** 加密后存本机 SharedPreferences，不写日志、不外传；启动时后台校验一次，到期前 30 分钟自动用 `refresh_key` 刷新，失败则提示重新登录。设置页可查看状态/到期时间，点「校验 / 刷新」「更换账号」「退出登录」。
- **播放解析**：一次 `music.vkey.GetVkey / UrlGetVkey` 请求带上整条探测链文件名（`AI00` 臻品母带、`Q000/Q001` 臻品全景声、`F000{media_mid}` Hi-Res/SQ 无损、`O801` OGG 640K、`M800` 320K、`M500` 128K；无 `media_mid` 时用 `songmid` 双写），并用 `GetCdnDispatch` 取调度 CDN；按权限取第一个 `purl` 非空的结果，`cdn + purl` 即直链。默认音质 320K 时只探测 320K→128K，128K 只探 128K。未登录或权限不足时自动降级并 toast 提示（如「未登录，已降级为 128K 试听」/「无 臻品母带 权限，已自动降级为 SQ无损」）；全部被拒（104003 等）时提示去登录。未登录点播会引导到「设置 → QQ 音乐账号」。
- **歌词**：`music.musichallSong.PlayLyricInfo / GetPlayLyricInfo`（LRC 明文，base64 自动解码），复用现有逐行同步歌词面板与缓存。
- 入库、播放队列、后台/锁屏控制、下载到手机（真实 .flac/.ogg/.mp3 扩展名）与万象来源体验一致；QQ 曲目解析、搜索均 **0 万象积分**。

## 省积分逻辑

- 入库 / 命中入库记录的搜索 / 240 秒内重播命中地址缓存 / 播放已下载本地文件 / QQ账号音源搜索与解析：**0 积分**
- 单源搜索只调用一个平台的搜索接口（酷我/咪咕/JOOX/B站 ≈0.5，网易云/酷狗/汽水 ≈1）；自动搜索并发 3 源（约 1.5–2）
- 解析按偏好音质 → flac → 320k → 128k 依次尝试，首个有 `url` 即停止；并发的相同解析请求合并为一次

## 构建方法

```powershell
# 在项目目录执行；脚本自动向上找 .android_build_tools 与工作区 .gradle-home，不写死任何绝对路径
powershell -ExecutionPolicy Bypass -File .\build_release.ps1            # 签名 release → dist\聚合音乐-v<版本>.apk（构建后按需重命名）
powershell -ExecutionPolicy Bypass -File .\build_release.ps1 -Debug     # debug 包
```

- 工具链：`开发工具链\.android_build_tools\`（JDK 17、Gradle 8.7、Android SDK 35）；AGP 8.6.1、Kotlin 2.0.21、Compose BOM 2025.03.01、Media3 1.5.1、Coil 2.7.0。
- 签名：`keystore/wxmusic-release.jks` + `signing.properties`（仅本机，已在 `.gitignore`）。
- 环境注意：Gradle 临时目录指向工作区 `_cache\gradle-tmp`（系统 Temp 在本机对 Java 子进程不可写）；Kotlin 编译使用 `in-process` 策略。`build\`、`.gradle\`、`.build-tmp\`、`.scratch\` 均为可重建缓存，交付后已清理。

## 测试

- JVM 单测 `app/src/test/java/com/wxmusic/app/CoreLogicTest.kt`（28 个用例，全部通过）：用真实接口样本验证搜索解析（各平台字段差异、qualities 对象/缺失默认、artist 多形态、错误码 11006/11002）、评分与去重排序、入库记录匹配、LRC 解析/二分定位、音质降级顺序、URL 编码、格式化。
- 模拟器（Android 14 x86_64）实测通过：启动 → 首次积分提示 → 自动三源搜索「周杰伦 晴天」59 首且《晴天/周杰伦》排第一 → 单源酷我搜索（≈0.5 积分）→ 展开音质明细 → 播放 FLAC 52.8 MB 正常出声 → 播放页（Palette 染色、下拉手势）→ 歌词同步 → 入库后再次搜索命中「已入库记录 · 1 首（未消耗积分）」→ 下载 FLAC 52.8 MB（暂停/继续/进度/速度）→ 发布到 `Music/万象点歌台/` → 本地文件 0 积分播放 → 后台/通知栏控制（晴天/周杰伦，PlaybackService 进入前台）→ 播放队列抽屉 → 设置页（默认播放音质 / 默认下载音质）。
- 真实接口命令行探测：8 个平台搜索响应、7 个平台解析响应（含各 CDN 对 UA/Referer 的实测：B站必须带 `Referer: https://www.bilibili.com/`，其余任意 UA 可直连）。

详细记录见 [docs/验证记录.md](docs/验证记录.md) 与 [docs/设计说明.md](docs/设计说明.md)。

## 截图

| 首页 | 自动搜索（三源合并） | 音质等级与大小明细 |
| --- | --- | --- |
| ![首页](docs/screenshots/01-首页.png) | ![自动搜索](docs/screenshots/02-自动搜索(三源合并).png) | ![音质明细](docs/screenshots/03-音质等级与大小明细.png) |

| 入库命中（0 积分） | 播放页 | 歌词同步 |
| --- | --- | --- |
| ![入库命中](docs/screenshots/04-入库命中(0积分).png) | ![播放页](docs/screenshots/05-播放页.png) | ![歌词](docs/screenshots/06-歌词同步.png) |

| 设置 · 默认播放音质 | 设置 · 默认下载音质 | 下载任务 |
| --- | --- | --- |
| ![播放音质](docs/screenshots/07-设置-默认播放音质.png) | ![下载音质](docs/screenshots/08-设置-默认下载音质.png) | ![下载任务](docs/screenshots/09-下载任务.png) |

| 已下载本地文件 | 本地文件播放（0 积分） | 播放队列 |
| --- | --- | --- |
| ![本地文件](docs/screenshots/10-已下载本地文件.png) | ![本地播放](docs/screenshots/11-本地文件播放(0积分).png) | ![队列](docs/screenshots/12-播放队列.png) |

**v1.1.0 · QQ 音乐账号音源**

| QQ 扫码登录 | 微信扫码登录 | 粘贴 Cookie |
| --- | --- | --- |
| ![QQ扫码](docs/screenshots/13-QQ账号-扫码登录(QQ).png) | ![微信扫码](docs/screenshots/14-QQ账号-扫码登录(微信).png) | ![Cookie](docs/screenshots/15-QQ账号-粘贴Cookie.png) |

| QQ账号搜索结果（0 积分） | 翻页加载更多 | 设置 · QQ 音乐账号 |
| --- | --- | --- |
| ![QQ搜索](docs/screenshots/16-QQ账号音源-搜索结果(0积分).png) | ![翻页](docs/screenshots/17-QQ账号-翻页加载更多.png) | ![QQ账号](docs/screenshots/18-设置-QQ音乐账号.png) |

**v1.2.1 · 改名「聚合音乐」· 7 档音质 · 精简界面 · 歌词重做**

| 搜索行直接点音质切换 | 音质弹层（不可用置灰+原因） | 播放页 · 母带 QMC 实时解密 |
| --- | --- | --- |
| ![行内切换](docs/screenshots/19-搜索行直接切换音质.png) | ![音质弹层](docs/screenshots/20-音质选择弹层(7档-不可用置灰说明).png) | ![母带解密](docs/screenshots/21-播放页-母带QMC实时解密.png) |

| 歌词 · 当前行居中 | 歌词 · 全屏展开 | 歌词 · 手动滚动暂停跟随 |
| --- | --- | --- |
| ![歌词居中](docs/screenshots/22-歌词-当前行居中自动滚动.png) | ![全屏歌词](docs/screenshots/23-歌词-全屏展开.png) | ![手动滚动](docs/screenshots/24-歌词-手动滚动暂停跟随.png) |

| 设置 · 精简版 | 设置 · 7 档默认播放音质 | 下载音质选择（7 档） |
| --- | --- | --- |
| ![设置](docs/screenshots/25-设置-精简版.png) | ![播放音质](docs/screenshots/26-设置-7档默认播放音质.png) | ![下载音质](docs/screenshots/27-下载音质选择弹层(7档).png) |

## 发布

- GitHub 仓库（private）：<https://github.com/2909272751/wxmusic-player>（分支 `main`，tag `v1.1.0`）
- Release v1.3.0：<https://github.com/2909272751/wxmusic-player/releases/tag/v1.3.0>，附件 `juhe-music-v1.3.0.apk`；历史 v1.2.1 / v1.2.0 / v1.1.0 同仓库
- 评分机制：从 v1.3.0 起每版在 [docs/评分记录.md](docs/评分记录.md) 追加评分卡并据扣分项持续迭代
- 仓库未收录 `keystore/`、`signing.properties`、`.scratch/`、构建缓存；源码内 `SettingsStore.DEFAULT_KEY` 为开发测试用万象 Key，如需公开仓库请先移除或换成占位符。

## 目录结构

```
万象点歌台\
├─ app\src\main\java\com\wxmusic\app\
│  ├─ core\        Models / Text(评分·格式化) / SearchLogic(合并·入库匹配) / Lrc / ApiCodec / UrlCodec / ApiModels / QqCodec(QQ 协议映射·音质链·Cookie)
│  ├─ data\        ApiClient(OkHttp) / SearchRepository(240s 地址缓存·1h 歌词缓存·并发合并) / LibraryStore(入库·本地扫描) / DownloadManager+DownloadService / MediaHttpFactory(Referer+边播边缓存) / SettingsStore / QqClient / QqAccount(Keystore 加密) / QqLogin(扫码会话)
│  ├─ player\      PlaybackController(队列·模式·解析·失败重试·候选源) / PlaybackService(MediaSessionService)
│  ├─ ui\          Theme / Components / SearchPage / PlayerUi / QueueSheet / LibraryPage / SettingsPage / QqLoginDialog
│  ├─ WxApp.kt     Application 级单例容器
│  └─ MainActivity.kt  底部导航 + 迷你条 + 全屏播放页 + 队列 + Toast + 引导弹窗
│  └─ res\         自适应图标、通知小图标、主题
├─ app\src\test\   CoreLogicTest.kt（28 用例） + QqCodecTest.kt（8 用例）
├─ dist\           聚合音乐-v1.3.0.apk（当前版本；历史版本见 GitHub Releases）
├─ docs\           设计说明.md、验证记录.md、screenshots\
├─ keystore\       wxmusic-release.jks（不进仓库）
├─ signing.properties（不进仓库）
├─ build_release.ps1
└─ README.md
```

## 安装

1. 把 `dist\聚合音乐-v1.3.0.apk` 传到 Android 手机（Android 8.0 及以上），点击安装并允许「安装未知应用」（可覆盖安装旧版「万象点歌台」，数据保留）。
2. 首次启动按提示允许通知权限（用于播放控制与下载进度通知）。
3. 默认已填入开发测试 Key，可在「设置 → 万象数据 API Key」换成你自己的 Key 并点「验证 Key」。
4. 想用官方 QQ 音乐（SVIP 音质）：首页来源条向右滑到「QQ账号」，或在「设置 → 02 QQ 音乐账号」点「扫码登录（QQ / 微信）」用手机 QQ/微信扫码，或「粘贴 Cookie」。登录成功后回到首页选择「QQ账号」搜索即可播放。

**v1.3.0 · 酷狗修复 · 断点续播 · 音质弹层 · 歌词沉浸模式 · 发现页 · 歌单 · 智能续播**

| 断点续播（冷启动） | 点播放从上次进度继续 | 播放页音质胶囊 |
| --- | --- | --- |
| ![断点](docs/screenshots/28-v1.3-断点续播(冷启动).png) | ![继续](docs/screenshots/29-v1.3-点播放从上次进度继续.png) | ![音质胶囊](docs/screenshots/30-v1.3-播放页音质胶囊.png) |

| 音质底部弹层（7 档） | 歌词沉浸模式 | 发现页（榜单+分类歌单） |
| --- | --- | --- |
| ![底部弹层](docs/screenshots/31-v1.3-音质底部弹层.png) | ![沉浸歌词](docs/screenshots/33-v1.3-歌词沉浸模式.png) | ![发现](docs/screenshots/34-v1.3-发现页.png) |

| 歌单详情（粤语金曲 · 481 首） | 加入歌单弹层 | 曲库 · 我的歌单 |
| --- | --- | --- |
| ![歌单详情](docs/screenshots/36-v1.3-歌单详情(粤语金曲).png) | ![加入歌单](docs/screenshots/37-v1.3-加入歌单弹层.png) | ![歌单](docs/screenshots/38-v1.3-曲库我的歌单.png) |

| 队列 · 智能续播（含 4 首「推荐」自动追加） | 搜索四分段（单曲/专辑/歌单/歌手） | 酷狗 FLAC 播放（点播放从 4:14 继续） |
| --- | --- | --- |
| ![智能续播](docs/screenshots/39-v1.3-队列智能续播.png) | ![分段](docs/screenshots/35-v1.3-搜索专辑分段.png) | ![酷狗](docs/screenshots/29-v1.3-点播放从上次进度继续.png) |

