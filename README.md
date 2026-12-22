# 聚合音乐（原万象点歌台 · WxMusic）v2.1.5

专门深度适配 **万象数据 API（api.vsaa.cn）** 的 Android 音乐播放器：手机原生客户端**直连**万象 API 搜索 / 解析 / 歌词，音频**直连 CDN** 播放，**不依赖任何自建服务器**。

- 设计语言「Nocturne · 夜曲」：墨黑底 + 暖琥珀主色，杂志编辑式大标题与细发丝线（Jetpack Compose + Material 3，中文界面）
- 产物：`dist/聚合音乐-v2.1.5.apk`（正式签名 v2，约 **3.41 MB**（R8 压缩 + 资源压缩 + 基线 profile），应用名「聚合音乐」，包名 `com.wxmusic.app` 不变，可直接覆盖安装；minSdk 26 / targetSdk 35）
- v2.1.5 更新（评分 98，最终 QA）：
  - **功耗收尾**：播放中按需 30fps 时钟切换到最后一处跳动音柱（`PlayingBars`，封面/列表/队列共用）；此刻代码里已无任何 `rememberInfiniteTransition`，暂停/不可见时装饰动画零帧
  - **最终 QA**：回归 97 项单测全过、Release 干净构建；同步设计说明/目录导航/评分记录/验证记录 §28；仍只构建未跑真机（手势、进度条观感、GPU 占用待真机复测）
- v2.1.4 更新（评分 98）：
  - **性能/稳定性回归**：播放页进度（100ms ticker）订阅收敛到进度条/歌词面板/全屏歌词底栏三个子组件，不再每 100ms 重组整页（封面/标题/按钮）；JVM 单测 97 项全过
- v2.1.3 更新（评分 98）：
  - **极简文案第二轮 + 视觉细节**：曲库/搜索/本地歌单空态文案缩短；设置卡片圆角统一 24dp、内边距 18→15dp、标题层级收紧、分组间距 16→12dp，整页更紧凑
- v2.1.2 更新（评分 98）：
  - **功耗/流畅第一轮**：新增 `AmbientMotion` 30fps 按需时钟——封面呼吸/底光、播放按钮光环仅在播放中运行，BouncingDots/骨架屏 shimmer/下载不确定进度条改 30fps 节流；全屏播放页/队列/详情覆盖时暂停底层 Haze 实时模糊；播放页背景模糊半径 110→48dp、歌词页迷你进度统一 ColorOS 细线
- v2.1.1 更新（评分 98）：
  - **播放页手势**（设置 → 07 播放·歌词 可总开关，默认开）：双击封面播放/暂停；封面区左右滑切上一首/下一首；双击进度条左/右半区快退/快进 10 秒；单击封面仍是封面↔歌词；均带轻触觉，不影响整页下拉收起与歌词滚动
- v2.1.0 更新（评分 98）：
  - **ColorOS 风格进度条**：新增 `ui/ColorOSProgress.kt`（统一 token）——2.5dp 白 14% 细轨道 / 92% 已播放、拖动时才出现 5.5dp 白点、头部柔和光点（无大 thumb）、11sp 灰白时间；播放中 220ms 线性平滑跟随，暂停不空转动画；播放页与迷你条统一
  - **极简文案第一轮**：设置分区副标题精简/移除 6 处、来源营销描述删除、积分规则压成一句、积分弹窗一句化
- v2.0.5 更新（评分 98，P0 热修）：
  - **修复 v2.0.4 真机「一点播放就崩溃」**：根因是歌词加载（IO 线程）结束时调用元数据刷新，在后台线程直接访问 ExoPlayer → `IllegalStateException: Player is accessed on the wrong thread`；现统一 `onPlayerThread {}` 主线程守卫（refresh/ticker/restore/play/release），并加静态回归单测防再犯
  - **QQ 音乐账号 Cookie 导出/导入（换机免扫码）**：设置 02 区块新增默认折叠的「查看 / 复制登录 Cookie」，自包含刷新凭据字段（refresh_key/refresh_token/access_token/openid/unionid 等），复制后可在另一台手机粘贴导入；与 `parseCookie` 严格往返单测；明文仅在主动展开时显示并提示勿转发、不写日志
  - **设置页长说明默认折叠**：「自律省电说明」「缓存规则说明」改为点击展开，避免进入设置页被大段文字干扰
  - **修复 QQ 账号歌手页「加载更多作品」**：`do_search_v2` 翻页改为沿 `meta.nextpage_start` cursor（page_start）翻页，按歌手 mid 过滤去重累计、不足一页继续扫描，`isEnd` 正确；新增 QqArtistPager 纯逻辑与单测
- v2.0.4 更新（评分 98）：
  - **ColorOS 流体云 / 系统媒体卡「App 侧元数据」适配**（依据 docs/流体云调研.md §3/§5.1；系统白名单/policy 由真机侧处理）：`MediaMetadata` 增加 `setUserRating(HeartRating(已入库))`、`setDurationMs`、`setExtras` —— `ratingUri=wxmusic://media/like`、`lyricInfo`（QQ 同名字段 JSON：songName/artist/songId/lyricType/lyric/noLyric/transLyric/txtLyric，带时间轴 LRC）、兼容旧 key 的 `android.media.metadata.RATING`/`USER_RATING`（HeartRating）；`MediaItem.RequestMetadata` 同步携带同一 extras
  - **深链**：新增 `wxmusic://media/like`（系统心形 → 只对当前播放曲 `toggleRecord` 入库/取消，心形状态与入库一致）与 `wxmusic://media/lyrics`（打开全屏播放页）；`onCreate`/`onNewIntent` 都处理，无当前曲时忽略；Manifest 增加 VIEW intent-filter
  - **刷新时机**：切歌时随 MediaItem 构建；入库状态变化（含系统心形）与歌词加载完成时用 `replaceMediaItem` 原位刷新（保留进度），**不随每句歌词/每帧刷新**；歌词未加载/无歌词时 `noLyric:true`
- v2.0.3 更新（评分 98）：
  - **QQ 歌单搜索结果与关键词真正相关**（用户反馈「搜任何词都看到同一批热门歌单」）：歌单广场候选改为本地相关性评分（名称完全等于 +8 / 名称含词 +4 / 创建者 +2 / 简介 +1，只保留命中并按分数排序、id 去重；全角半角与标点归一化）；没有命中时显示空态「没有找到与「xxx」相关的 QQ 歌单」+「查看热门歌单（与关键词无关）」按钮，热门单独展示并明确标注，不再混入搜索结果；歌单详情/播放不受影响（已复查可播）
  - **新增「最大播放缓存空间」设置**：设置 → 09 缓存与存储，可选 128MB / 256MB / 512MB / 1GB / 2GB（默认 256MB，clamp 64MB–4GB 并持久化），显示当前播放缓存占用/上限与「清理」；**只限制在线播放/封面/歌词缓存，下载到手机的音乐不设上限**；下载占用单独展示、不提供误删入口；修改后下次启动生效（播放中不热切换，避免缓存中断）
- v2.0.2 更新（评分 98）：
  - **QQ 账号音源支持专辑/歌单/歌手分段**（用户反馈「现在 QQ 账号不支持专辑歌单歌手，适配下」）：单曲搜索早已按来源，但 QQ 账号在专辑/歌单/歌手分段会报「该音源不支持」。现适配：① 专辑＝单曲搜索结果的 album 聚合 + QQ smartbox 联想，点开用 `AlbumSongList`+`AlbumDetail`（匿名可用）加载完整曲目/发行日期/简介；② 歌手＝单曲结果聚合 + smartbox 歌手联想（真实头像），点开按歌手名搜单曲并过滤 singer.mid 作为「作品」（分页）；③ 歌单＝QQ 官方已关闭匿名歌单搜索，改用「歌单广场 · 热门」按名称筛选（未命中展示热门榜，界面明确提示），点开 `uniform_get_Dissinfo` 分页取曲目；全程 0 积分、不登录也可用（登录后播放走官方 vkey）。新增 `core/QqDiscoverCodec.kt` 纯解析（8 组单测）
  - **分段搜索（专辑/歌单/歌手）跟随选中音源**（修复用户反馈「只有单曲遵循我选择的源搜索，其他都是默认走到酷我」）：`DiscoverRepository.searchCollections/searchArtists` 新增 `source` 参数（`core.SegmentedSearchSource.sourcesFor`：自动→酷我/网易云；具体音源→只用该源；QQ账号→明确提示只支持单曲并引导切换；缓存 key 含 source）；`DiscoverResults` 在 `source` 变化时重新搜索，缓存提示标注实际来源（「来自网易云 · 1 小时内再看 0 积分」/「来自自动（酷我/网易云）」）
  - **三页统一垂直 rubber-band 拉扯**（修复用户反馈「左右滑到边界有物理拉扯，曲库有首页没有，上下也加上」）：新增 `ui/StretchOverscroll.kt` 的 `Modifier.verticalStretchOverscroll(state)` 与 `core/StretchOverscroll.kt`（纯数值：越拉越难 0.5 增益、最大 72dp、位移 0.5×、缩放 1→1.06、边缘微光 0→8%）；首页 / 曲库 / 设置 三个 LazyColumn 统一接入（此前首页的 LazyColumn 带 `imePadding` 且在 Pager 嵌套滚动里，系统默认 overscroll 与曲库/设置不一致）；到顶下拉/到底上推跟手拉伸，拉至 92% 最大量时一次轻触觉，松手临界阻尼弹簧回弹（0.95），只改 `graphicsLayer` 不重组
- v2.0.0 更新（评分 98）：
  - **液态玻璃质感（全局升级）**：引入 Haze 真实背景模糊（仅用于底部导航与迷你播放条两层浮动玻璃，blur 22–24dp，低端机/性能模式自动回退静态玻璃）；玻璃面板低不透明（白 11.5%→3.5% / 深色 62%）+ 1.2dp 高光描边 + 顶部高光 + 底部内阴影 + 左上折射光斑 + 品牌色斑 + 细噪点；覆盖搜索框、来源 chips、统计卡、设置分区卡、弹层、Toast、迷你条、详情操作条与卡片封面
  - **Tab / 滑页动效**：底部导航改为「一块滑动玻璃 pill」跟随页面连续移动（图标缩放/琥珀高亮、文字淡入上移、无宽度跳变、跨页轻触觉）；左右滑页新增视差（-18% 宽）、淡入（alpha → 0.70）、缩放（→0.97），32% 位置阈值临界阻尼吸附，到边界时边缘微光替代系统拉伸
  - **配色统一**：全 App 单一「墨黑 + 暖琥珀」家族（三页共用同一环境底；导航栏不再随页变色，统一烟黑玻璃 + 琥珀光晕）
  - **音源自定义**：新设置页「03 音源管理」——首页显示开关（默认只显示 自动/酷我/网易云/咪咕/QQ账号，其余 JOOX/酷狗/汽水/B站/QQ音乐 默认隐藏）、上/下移排序、点击行设为默认音源（关闭默认源自动回落「自动」，至少保留 1 个）；首页来源行只渲染启用项，超过 6 个出现「更多」底部弹层，否则「管理」直达设置
  - **性能模式**：设置「07 后台播放」新增「性能模式（关闭实时模糊玻璃）」开关
- v1.9.0 更新（评分 98）：
  - **播放页下拉更易收起**：收起阈值从「下拉 35% 屏高 / 1200px/s」放宽到 **14% 屏高（p<0.86）/ 600px/s**，快速轻扫短拖也收起；跟手增益 1.15、下拉圆角反馈 32dp；上滑切歌词仅当页面几乎未下拉（p>0.98）时触发；开合统一临界阻尼弹簧（无过冲，约 220–280ms）
  - **移除发现页**：底部 Tab 4→3（首页/曲库/设置），删除发现页与全部推荐模块（每日推荐/热门榜单/新歌速递/热门歌手/场景电台）及发现专用仓库方法；搜索页「单曲/专辑/歌单/歌手」四分段与详情覆盖层（专辑/歌单/榜单/歌手）保留；「猜你喜欢/智能续播」仍在播放页/队列
  - **全局毛玻璃质感**：新增 `ui/Glass.kt` 设计令牌与组件（玻璃面板渐变、1dp 高光描边、顶部 1px 高光、深色玻璃条、品牌色玻璃），应用到导航栏/搜索框/设置卡片/弹层/迷你播放条/Toast/详情操作条/卡片封面；不使用实时 backdrop blur（性能安全），APK 3.31 MB
  - **按钮弹性反馈**：所有按钮/卡片按压缩放弹簧 dampingRatio 0.42（松开轻微回弹），点击更「弹」
> 注：v1.9.0 起已按用户反馈移除「发现」Tab（下文 v1.3–v1.5 关于发现页的描述为历史版本说明）。
- v1.8.0 更新（评分 98）：
  - **左右滑页更顺滑**：去掉滑动时对 AppRoot 的每帧重组（连续偏移只在底部 Tab 栏内以 derivedStateOf 读取，仅 4 个轻量 NavItem 重组）；相邻页预组合（`beyondViewportPageCount = 1`），开始滑动时下一屏已就绪；发现页加载由「停稳在发现页（settledPage==1）」门控 —— 预组合不发起任何请求、停在首页积分始终 ≈0；`PagerDefaults.flingBehavior`（一次最多 1 页、临界阻尼无过冲）；`SaveableStateHolder` 保留各页滚动位置；Tab 点击单任务去重
  - **全屏播放页整页下拉收起**：任意非交互区域（封面/标题/进度区/控制区/沉浸歌词/背景）向下拖都跟手（位移/缩放/圆角/透明度联动，全部在 graphicsLayer 计算、不参与布局、无过冲负值风险）；逐行歌词滚到顶部后继续下拉自动接管为收页；松手超过 1/3 屏或速度 >1200px/s 收起，否则弹簧回弹；收起（下滑/收起键/返回键）统一先播「滑回底部+缩小+淡出」动画再销毁；打开时页面滑入 + 内容 60ms 错峰淡入
- v1.7.0 更新（评分 97 → 98）：
  - **后台/锁屏保活**：新增 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`；首次启动一次性「允许后台运行」引导（«去设置» 直达系统忽略电池优化弹窗，取消也记住）；设置页新增「07 后台播放」区块（实时状态：已允许后台无限制 / 受系统限制 + 允许后台运行 + 电池优化列表 + 应用信息 + 按厂商显示的自启动/后台管理指引（ColorOS 等 2–3 行）+ 自律省电说明）；未豁免时首次播放发一条低优先级通知（仅一次，点击直达授权）；`PlaybackService.onStartCommand` 返回 `START_STICKY`
  - **自律省电**：暂停/空闲时进度 ticker 直接挂起不轮询（旧版每 1s 空转）；暂停时跳动音柱改静态不动画；暂停后唤醒锁立即全部释放（实测 `Wake Locks: size=0`）；被系统冻结断网后静默退避重试 1s→2s→4s（最多 3 次，原地址重试不花积分），解锁回前台若播放器被冻结回 IDLE 自动 prepare 恢复
- v1.6.0 更新（评分 97）：
  - **修复真机闪退**：全屏播放页右上角「播放队列」图标点击闪退 —— 根因是队列抽屉开合弹簧 `dampingRatio = 0.86` 欠阻尼过冲（progress ≈ 1.005）使 `padding(bottom = (1f - p) * heightPx)` 为负 → Compose `IllegalArgumentException: Padding must be non-negative`；修复：抽屉位移改 `graphicsLayer.translationY` 不参与布局 + 所有弹层（队列/音质/更多/名称输入/全屏播放页）弹簧改临界阻尼 `dampingRatio = 1f` 并 clamp；QueueSheet 状态收集与副作用提升到顶层、列表 key 去重、滚动加索引保护
  - **首页瘦身**：去掉「今夜，听点什么」大标题；底部 Tab 图标 21 → 28dp（选中 31dp），4 个等宽 Tab 不再空荡
  - **积分统计持久化**：旧版纯内存重启清零 → 现持久化到 `point_stats.json`；统计范围可选「一天 / 一个月 / 永久」，积分胶囊弹窗与设置页均可切换；新增「清空统计 / 手动清空积分统计」（二次确认）
  - **迷你播放条歌词行**：播放中迷你条第二行显示当前歌词（琥珀金高亮），未播放/无歌词退回歌名或「上次播放到 … · 点播放继续」
- v1.5.0 更新（评分 93 → 97）：
  - **左右滑动切换主菜单**：首页/发现/曲库/设置 四页改用 `HorizontalPager`，点 Tab 动画滚到对应页、滑到某页 Tab 高亮/下划线/颜色平滑跟随（`rememberPagerState` 保存页状态）；全屏播放页/队列/详情覆盖层/弹层打开时禁用横滑；页面内横向卡片正常消费横滑；滑到页边界轻微触觉反馈；返回键逻辑保持（非首页 Tab 先回首页）
  - **发现页仿 QQ 音乐「推荐」模块（懒加载省积分）**：DAILY 每日推荐（带日期，保留来源徽标）→ CHARTS 热门榜单（酷我热歌榜/飙升榜/新歌榜、网易云热歌/飙升/新歌、咪咕抖音热歌/全网热歌 精选卡片 + 前 3 首预览；「更多 >」展开全部榜单分组）→ NEW 新歌速递（新歌榜前 10 首，点播即加入队列）→ ARTISTS 热门歌手（18 位渐变首字头像，点开才查 id 约 0.5 积分、当天缓存，「更多 >」展开全部）→ 分类歌单（14 类，点选才加载）→ SCENES 场景电台（通勤/睡前/学习/运动/咖啡/雨天/深夜/治愈/咖啡馆/旅行，0.5 积分、当天缓存）；每个模块只有滚动到可视区才请求，带缓存命中「0 积分」标注、渐隐边缘横向卡片、shimmer/空错态重试
  - **修复酷我榜单歌曲不支持母带**：榜单 `musicList` 的 `qualities: []` 现按「未声明/未知」处理（不再默认只有 FLAC/320K/128K）；酷我未声明歌曲母带/全景声可选（QMC 实时解密），解析链 `master → flac → 320k → 128k`，取不到 ekey 自动降级 FLAC；「无该档位」不再触发全局熔断
  - **播放模式按钮移到迷你播放条**：底部导航去掉中央顺序/单曲/随机圆键，只留 4 个等宽 Tab；迷你条歌名与播放键之间新增模式按钮（Repeat / RepeatOne / Shuffle 图标随状态变色，点击循环切换并 toast，无障碍描述「播放模式：…」，无歌曲时随迷你条隐藏），全屏播放页保持同步
- v1.4.0 更新（冲刺可上架，评分 84 → 93「优秀/可上架」）：
  - **冷启动**：分段打点 `core/Startup.kt`（logcat `WxStartup`：Application/Activity/首帧/首帧组合）；`WxApp` 除 settings 外全部懒加载；`PlaybackController` 磁盘恢复改 IO 异步；`AmbientBackground` 去掉 30 秒无限动画改静态；手写启动基线 Profile（APK 内含 `assets/dexopt/baseline.prof`）；模拟器 `am start -W` 1905 ms → 1592–1940 ms（中位约 1.74 s，软件渲染环境；AOT 后 1502–1620 ms），App/Activity 初始化仅约 70 ms
  - **首播延迟打点**：点击/切歌 → `STATE_READY` → 真正出声，logcat `first_play_ready / first_play_audio latency=…ms`；模拟器实测 2095 ms（首次冷播）/ 1088 ms（切歌）/ 404 ms（地址缓存命中）
  - **歌曲行操作收拢**：行尾只保留 ☆ 收藏 / ▶ 播放 / ⋯ 更多（≥48dp 触控）；下载（暂停/继续/重下/换音质）、下一首播放、切换音质、加入歌单 收进「更多」底部弹层
  - **轮询节拍**：全屏播放页可见且播放中 100 ms；仅迷你条/列表 250 ms；缓冲 400 ms；暂停 1000 ms；退后台 500/1500 ms
  - **发现页**：首次进入弹「发现页 · 积分说明」（不再提示）；分类默认不加载（点选才请求，省 0.5 积分）；榜单/分类/详情/搜索/猜你喜欢均显示「缓存命中 · 0 积分」或「首次约 0.5 积分 · 当天缓存」；失败给可行动错误（Key 无效→去设置 / 网络→检查网络重试 / 其他带原因可重试）
  - **推荐**：热门榜兜底（topLists → topListDetail 热歌榜 1 小时缓存）；同语种门槛 + 年代约束（70s–10s/经典/新歌 跨组过滤）；推荐来源标注（同歌手 / 同语种歌单 / 同专辑 / 热门）显示在猜你喜欢卡片角标与队列标签
  - **曲库**：歌单重命名（歌单行铅笔按钮 + 详情页重命名弹层）
  - **歌词/无障碍**：沉浸歌词长句自动降字号（>18 字 24sp、>26 字 21sp、>34 字 18sp）；关键图标按钮补 contentDescription
  - **结构**：拆分 `DiscoverPage → DiscoverPage + DiscoverCards`、`SearchPage → SearchPage + SearchController + SearchWidgets + SongRow`、`PlaybackController` 抽出 `PlayLatency / TrackError / UiCadence` 纯逻辑；JVM 单测 63 → **71**
- v1.3.1 更新（性能/体验迭代，评分 70 → 84）：
  - **首页去掉 TRENDING 热门搜索**：搜索框下方只保留「RECENT 最近搜索」（有历史才显示，带清空）；清理 `HotWords` 与全部热门词入口，首页更干净
  - **共享 OkHttp**：新增 `data/Http.kt` 全局唯一 `OkHttpClient`，各模块用 `newBuilder()` 派生共享连接池与 Dispatcher（6 套 → 1 套）
  - **R8 + 资源压缩**：release 开启 `minifyEnabled` + `shrinkResources` + `proguard-rules.pro`，APK **15.27 MB → 3.44 MB**；`am start -W` 实测冷启动 TotalTime 1905 ms（模拟器软件渲染）
  - **发现页重排与省积分**：顺序改为 猜你喜欢 → **排行榜分组（官方/特色/语言/全球）** → 分类 chips（去掉语义不一致的「🔥 热门榜单」伪 chip）→ 精选歌单；分类结果**按天缓存**并标注「首次加载约 0.5 积分 · 当天缓存」，榜单标注「1 小时缓存」；加载失败给可行动重试文案
  - **推荐质量**：新增质量门槛 `RecommendLogic.eligible`（非同名歌手须同专辑/标题相关/已入库/可信语种歌单才合格）、权重常量 `W`；种子为粤语/日语/韩语/英文歌手时自动召回酷我对应语种歌单前 80 首作候选（按天缓存）；新增大量单测断言
  - **体验/稳定性**：万象 API 非鉴权/非 4xx 的瞬时网络错误自动短重试 1 次；`HistoryStore` 改异步加载不阻塞启动；圆形图标按钮触控区 ≥ 44dp；发现页/详情 Coil 图片统一 `size()`；边播边缓存 512 → 256 MB；修复 `runCatching` 吞掉取消异常导致的发现页 “coroutine scope left the composition” 报错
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
| 搜索 | 首页搜索框、**来源可选**（自动 = 酷我+网易云+咪咕并发，已登录可用时自动并行加入 QQ账号 源且不加积分；单源：酷我 / 网易云 / 咪咕 / JOOX / 酷狗 / 汽水 / B站 / QQ音乐（万象·维护中）/ **QQ账号（官方直连·0 积分）**），每个来源标注单次积分；仅保留最近搜索（非空才显示，v1.3.1 起移除热门搜索/TRENDING）；骨架屏 shimmer、空态、错误态带重试；**渐进式渲染**（先到先显示，其余到达后合并重排） |
| 音质/音效等级/大小 | 每首歌标注来源、可用音质角标（母带/FLAC/全景声/杜比/320K/192K/128K/96K）；标题下摘要「最高 FLAC · 无损 · 33.0 MB · 1.41 Mbps · 另含 320K/128K」；点击展开逐档明细（等级 · 码率 · 文件大小 · 将解析目标）；播放页显示**实际解析到的音质、等级与大小**。全部来自接口返回，不额外耗积分 |
| 播放 | Media3 ExoPlayer 直连 CDN（`usesCleartextTraffic`），`flac → 320k → 128k` 自动降级；地址按 (源,id,音质) 缓存 240 秒；播放失败自动强制重解析一次 → 仍失败则尝试队列里同名歌曲的其他来源候选 → toast 带错误信息；MediaSessionService 后台播放、通知栏/锁屏控制（上一首/播放暂停/下一首/进度/封面）；音频焦点、耳机拔出暂停、来电打断、Wifi 锁；边播边缓存（LRU ≤ 256 MB）；音量、倍速（0.5–2.0x）；音频缓存上限 256 MB |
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

- JVM 单测（共 **97 个用例全部通过**；`V150LogicTest` 12 项（新增 `sourcesCustomization`：首页来源默认集合/顺序归一化/自定义顺序与启用过滤/全关兜底/默认源回落；`stretchOverscroll_rubberBand`：越拉越难/上下限 clamp/NaN 防护/位移缩放微光派生/触觉阈值只触发一次；`segmentedSearchSourcesMapping`：auto→酷我+网易云、具体源→仅该源、qq_acct→null 引导）：空 qualities=未声明、各源空声明兜底、酷我未声明母带可选与解析链、其它来源不变、队列 key 唯一/动画值 clamp、积分范围统计、迷你条歌词行、后台保活退避与厂商指引；`V140LogicTest` 8 项）：`CoreLogicTest.kt`（核心逻辑 + `V130LogicTest` 11 项：酷狗 hires 链/嗅探/假档校正/解析 ext/PlaybackSnapshot 续播边界/RecommendLogic 评分与多样性 + `DiscoverCodecTest` 5 项：专辑/歌单/歌手/榜单编解码）与 `QmcCryptoTest.kt`、`QqCodecTest.kt`；用真实接口样本验证搜索解析（各平台字段差异、qualities 对象/缺失默认、artist 多形态、错误码 11006/11002）、评分与去重排序、入库记录匹配、LRC 解析/二分定位、音质降级顺序、URL 编码、格式化。v1.3.1 更新了推荐测试：断言 `eligible` 质量门槛（无关歌手李克勤/五月天被过滤，同歌手/同专辑/标题相关合格）与多样性补位。
- 模拟器 v1.5.0 追加实测：横滑切页/Tab 高亮跟随、发现页 6 个模块（DAILY 带日期与来源徽标、热门榜单前 3 预览、新歌速递、热门歌手 18 位与点开周杰伦、场景 #睡前 歌单、分类歌单）、覆盖层禁滑与返回、迷你条播放模式三态切换（截图 66–79）；酷我热歌榜详情行显示母带标签，音质弹层母带/全景声可选，选母带后 `quality=master` QMC 实时解密播放；真实接口直连：热歌榜前 5、新歌榜前 12 首 `resolve(master)` 全部 master QMC。
- 模拟器 v1.3.1 追加实测：首页无 TRENDING（无历史不显示 RECENT；搜索后仅 RECENT chips）；发现页榜单提前、分类按天缓存标注、酷我热歌榜详情 80 首；搜索四分段（单曲 70 首 / 专辑网格 / 歌手作品数）；专辑详情《即兴曲》与歌手页周杰伦（30 首）点按播放；通知栏 MediaStyle 媒体控制（`dumpsys notification`：`channel=wx_playback category=transport actions=2`；`dumpsys media_session`：`PLAYING` + 元数据「晴天, 周杰伦, 叶惠美」）。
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

- GitHub 仓库（private）：<https://github.com/2909272751/wxmusic-player>（分支 `main`，最新 tag `v2.1.5`）
- Release v2.1.5：<https://github.com/2909272751/wxmusic-player/releases/tag/v2.1.5>，附件 `juhe-music-v2.1.5.apk`；历史 v2.1.4 / v2.1.3 / v2.1.2 / v2.1.1 / v2.1.0 / v2.0.5 / v2.0.4 / v2.0.3 / v2.0.2 / v2.0.0 / v1.9.0 / v1.8.0 / v1.7.0 / v1.6.0 / v1.5.0 / v1.4.0 / v1.3.1 / v1.3.0 / v1.2.1 / v1.2.0 / v1.1.0 同仓库
- 评分机制：从 v1.3.0 起每版在 [docs/评分记录.md](docs/评分记录.md) 追加评分卡并据扣分项持续迭代（v1.3.0 70 → v1.3.1 84 → v1.4.0 93 → v1.5.0 97 → v1.6.0 97 → v1.7.0 98 → v1.8.0 98 → v1.9.0 98 → v2.0.0 98 → v2.0.2 98 → v2.0.3 98 → v2.0.4 98 → **v2.0.5 98「可上架/优秀」（P0 播放崩溃热修、Cookie 导出、歌手作品翻页）**）
- 仓库未收录 `keystore/`、`signing.properties`、`.scratch/`、构建缓存；源码内 `SettingsStore.DEFAULT_KEY` 为开发测试用万象 Key，如需公开仓库请先移除或换成占位符。

## 目录结构

```
万象点歌台\
├─ app\src\main\java\com\wxmusic\app\
│  ├─ core\        Models / Text / SearchLogic / Lrc / ApiCodec / UrlCodec / ApiModels / QqCodec / QmcCrypto / PlaybackSnapshot / RecommendLogic / DiscoverModels / Startup(启动打点) / PlayLatency(首播打点·错误文案) / UiCadence(ticker 节拍·迷你条歌词) / PointStats(积分范围统计) / BgPolicy(后台保活·退避重试·厂商指引) / SheetMotion(播放页下拉收起数值) / BgPolicy; ui/Glass(Haze 实时模糊 + 玻璃令牌) / ColorOSProgress(进度条令牌·细轨道·光点) / AmbientMotion(30fps 按需动画时钟)
│  ├─ data\        Http(全局共享 OkHttpClient) / PointLedger(积分持久化) / BatteryHelper(电池优化白名单) / ApiClient / SearchRepository(240s 地址缓存·1h 歌词缓存·并发合并) / RecommendRepository(相似推荐·语种歌单召回) / DiscoverRepository(搜索分段·详情，1h/30min 缓存) / LibraryStore / PlaybackStore(快照·HistoryStore) / DownloadManager+DownloadService / MediaHttpFactory(Referer+边播边缓存) / SettingsStore / QqClient / QqAccount(Keystore 加密) / QqLogin(扫码会话) / KuwoClient
│  ├─ player\      PlaybackController(队列·模式·解析·失败重试·候选源·断点续播·智能续播) / PlaybackService(MediaSessionService)
│  ├─ ui\          Theme / Glass(玻璃令牌/组件) / Components / SearchPage + SearchController + SearchWidgets + SongRow / Details + DiscoverCards / PlayerUi / QueueSheet / LibraryPage / SettingsPage / QqLoginDialog
│  ├─ WxApp.kt     Application 级单例容器
│  └─ MainActivity.kt  底部导航（首页/曲库/设置，v1.9.0 移除发现）+ 迷你条 + 全屏播放页 + 队列 + Toast + 引导弹窗
│  └─ res\         自适应图标、通知小图标、主题
├─ app\src\test\   CoreLogicTest.kt（含 V130LogicTest / DiscoverCodecTest）+ V140LogicTest.kt + V150LogicTest.kt + QmcCryptoTest.kt + QqCodecTest.kt + QqDiscoverCodecTest.kt（共 97 用例）
├─ app\proguard-rules.pro  R8 keep 规则（v1.3.1）
├─ app\src\main\baseline-prof.txt  手写启动基线 Profile（v1.4.0）
├─ dist\           聚合音乐-v2.1.5.apk（当前版本，3.41 MB；历史版本见 GitHub Releases）
├─ docs\           设计说明.md、验证记录.md、评分记录.md、screenshots\
├─ keystore\       wxmusic-release.jks（不进仓库）
├─ signing.properties（不进仓库）
├─ build_release.ps1
└─ README.md
```

## 安装

1. 把 `dist\聚合音乐-v2.1.5.apk` 传到 Android 手机（Android 8.0 及以上），点击安装并允许「安装未知应用」（可覆盖安装旧版「万象点歌台」，数据保留）。
2. 首次启动按提示允许通知权限（用于播放控制与下载进度通知）。
3. 默认已填入开发测试 Key，可在「设置 → 万象数据 API Key」换成你自己的 Key 并点「验证 Key」。
4. 想用官方 QQ 音乐（SVIP 音质）：首页来源条向右滑到「QQ账号」，或在「设置 → 02 QQ 音乐账号」点「扫码登录（QQ / 微信）」用手机 QQ/微信扫码，或「粘贴 Cookie」。登录成功后回到首页选择「QQ账号」搜索即可播放。

**v1.3.0 · 酷狗修复 · 断点续播 · 音质弹层 · 歌词沉浸模式 · 歌单 · 智能续播**（发现页已于 v1.9.0 移除）

| 断点续播（冷启动） | 点播放从上次进度继续 | 播放页音质胶囊 |
| --- | --- | --- |
| ![断点](docs/screenshots/28-v1.3-断点续播(冷启动).png) | ![继续](docs/screenshots/29-v1.3-点播放从上次进度继续.png) | ![音质胶囊](docs/screenshots/30-v1.3-播放页音质胶囊.png) |

| 音质底部弹层（7 档） | 歌词沉浸模式 |  |
| --- | --- | --- |
| ![底部弹层](docs/screenshots/31-v1.3-音质底部弹层.png) | ![沉浸歌词](docs/screenshots/33-v1.3-歌词沉浸模式.png) |  |

| 歌单详情（粤语金曲 · 481 首） | 加入歌单弹层 | 曲库 · 我的歌单 |
| --- | --- | --- |
| ![歌单详情](docs/screenshots/36-v1.3-歌单详情(粤语金曲).png) | ![加入歌单](docs/screenshots/37-v1.3-加入歌单弹层.png) | ![歌单](docs/screenshots/38-v1.3-曲库我的歌单.png) |

| 队列 · 智能续播（含 4 首「推荐」自动追加） | 酷狗 FLAC 播放（点播放从 4:14 继续） |
| --- | --- |
| ![智能续播](docs/screenshots/39-v1.3-队列智能续播.png) | ![酷狗](docs/screenshots/29-v1.3-点播放从上次进度继续.png) |

**v2.0.5 · ColorOS 流体云锁屏卡（真机）· 歌词主标题 · 心形深链**

| 锁屏流体云：当前歌词为主标题 · 空心心形 | 点击 `wxmusic://media/like` 后心形实心 |
| --- | --- |
| ![流体云锁屏](docs/screenshots/101-v2.0.5-coloros-fluidcloud-lock.png) | ![心形已入库](docs/screenshots/102-v2.0.5-coloros-fluidcloud-heart.png) |

> 真机 RMX5060（ColorOS 17，系统媒体流体云白名单已配置）：播放中锁屏卡片主标题为当前歌词、副标题「歌名 - 歌手」，系统心形随入库状态变化（`RATING`/`ratingUri`）；同版本修复了 v2.0.4 一点播放即崩溃的播放线程问题（详见验证记录 §21/§22）。

**v2.0.0 · 液态玻璃（Haze 模糊 + 高光）· 滑动玻璃 pill · 配色统一 · 音源自定义**

| 首页（统一墨黑+琥珀 · 烟黑玻璃导航 + 琥珀滑动 pill） | 曲库（同一暖色环境底 · pill 跟随） | 设置 · 03 音源管理（开关/排序/默认/首页隐藏） |
| --- | --- | --- |
| ![首页](docs/screenshots/97-v2.0.0-home-unified-pill.png) | ![曲库](docs/screenshots/98-v2.0.0-library-unified.png) | ![音源管理](docs/screenshots/99-v2.0.0-settings-source-manager.png) |

| 首页默认 5 个来源（横滑可见 QQ账号 + 管理入口） |  |  |
| --- | --- | --- |
| ![来源](docs/screenshots/100-v2.0.0-home-source-chips-5.png) |  |  |

**v1.9.0 · 播放页下拉手感 · 移除发现页（3 Tab）· 全局玻璃质感**

| 首页（3 Tab · 玻璃导航栏） | 设置页（玻璃分区卡） |  |
| --- | --- | --- |
| ![首页](docs/screenshots/95-v1.9.0-home-3tabs-glass.png) | ![设置](docs/screenshots/96-v1.9.0-settings-glass.png) |  |

**v1.7.0 · 后台/锁屏保活（电池优化白名单 + 厂商指引）· 自律省电**

| 首次启动 · 允许后台运行引导 | 系统忽略电池优化弹窗 | 设置 · 后台播放（受系统限制） |
| --- | --- | --- |
| ![引导](docs/screenshots/88-v1.7.0-首次启动-允许后台运行引导.png) | ![系统弹窗](docs/screenshots/89-v1.7.0-系统忽略电池优化弹窗.png) | ![受限制](docs/screenshots/90-v1.7.0-设置-后台播放(受系统限制).png) |

| 设置 · 后台播放（已允许后台无限制） | 通知栏 · 后台保活提示（仅一次） |  |
| --- | --- | --- |
| ![已允许](docs/screenshots/91-v1.7.0-设置-后台播放(已允许后台无限制).png) | ![通知](docs/screenshots/92-v1.7.0-通知栏-后台保活提示(仅一次).png) |  |

**v1.6.0 · 闪退修复（队列抽屉）· 首页瘦身/大图标 Tab · 积分统计持久化+范围+清空 · 迷你条歌词行**

| 首页（去大标题 · 大图标 Tab） | 迷你条歌词行（播放时显示当前歌词） | 积分统计（持久化 · 一天/一个月/永久 · 清空） |
| --- | --- | --- |
| ![首页](docs/screenshots/80-v1.6.0-首页(去掉今夜听点什么-大图标Tab).png) | ![歌词行](docs/screenshots/81-v1.6.0-迷你条歌词行(播放时显示当前歌词).png) | ![积分统计](docs/screenshots/82-v1.6.0-积分统计(持久化-一天一个月永久-清空).png) |

| 清空积分二次确认 | 清空后重启仍为 0 | 队列抽屉（闪退修复 · 断点恢复态） |
| --- | --- | --- |
| ![清空确认](docs/screenshots/83-v1.6.0-清空积分确认.png) | ![清空持久化](docs/screenshots/84-v1.6.0-清空后重启仍为0(清空已持久化).png) | ![队列恢复态](docs/screenshots/85-v1.6.0-队列抽屉(闪退修复-断点恢复态).png) |

| 队列抽屉（播放/解析中） | 队列抽屉（后台返回后） |  |
| --- | --- | --- |
| ![队列播放中](docs/screenshots/86-v1.6.0-队列抽屉(播放解析中).png) | ![队列后台返回](docs/screenshots/87-v1.6.0-队列抽屉(后台返回后).png) |  |

**v1.5.0 · 滑动切页 · 酷我榜单母带 · 播放模式移到迷你条**（发现页已于 v1.9.0 移除）

| 滑动切到设置页（Tab 高亮跟随） |  |  |
| --- | --- | --- |
| ![切页](docs/screenshots/71-v1.5.0-滑动切到设置页(Tab高亮跟随).png) |  |  |

| 迷你条播放模式 · 单曲循环 | 随机播放 | 顺序播放（底部 4 等宽 Tab 无顺序键） |
| --- | --- | --- |
| ![单曲](docs/screenshots/72-v1.5.0-迷你条播放模式-单曲循环.png) | ![随机](docs/screenshots/73-v1.5.0-迷你条播放模式-随机播放.png) | ![顺序](docs/screenshots/74-v1.5.0-迷你条播放模式-顺序播放.png) |

| 榜单详情（酷我空 qualities 歌显示母带可选） | 音质弹层（母带/全景声可选） | 榜单歌曲 · 母带 QMC 实时解密播放中 |
| --- | --- | --- |
| ![榜单详情](docs/screenshots/76-v1.5.0-榜单详情(酷我空qualities歌显示母带可选).png) | ![音质弹层](docs/screenshots/77-v1.5.0-榜单歌曲音质弹层(母带-全景声可选).png) | ![母带播放](docs/screenshots/78-v1.5.0-榜单歌曲母带QMC解密播放中.png) |

| 详情覆盖层打开时横滑不切页 | 返回回首页 Tab |  |
| --- | --- | --- |
| ![覆盖层禁滑](docs/screenshots/79-v1.5.0-详情覆盖层打开时横滑不切页.png) | ![返回](docs/screenshots/75-v1.5.0-返回回首页Tab(底部4等宽Tab无顺序键).png) |  |

**v1.4.0 · 行操作收拢 · 发现页缓存提示 · 推荐来源标注 · 锁屏媒体控制**

| 首页 | 搜索结果行收拢（☆ 收藏 / ▶ 播放 / ⋯ 更多） | 行尾「更多」底部弹层 |
| --- | --- | --- |
| ![首页](docs/screenshots/65-v1.4.0-首页.png) | ![行收拢](docs/screenshots/54-v1.4.0-搜索结果行收拢(收藏-播放-更多).png) | ![更多](docs/screenshots/55-v1.4.0-行尾更多底部菜单.png) |

| 播放中（行内律动 + 迷你条） |  |  |
| --- | --- | --- |
| ![播放中](docs/screenshots/63-v1.4.0-播放中(行内律动+迷你条).png) |  |  |

| 歌单详情（行收拢） | 锁屏媒体控制 |  |
| --- | --- | --- |
| ![歌单详情](docs/screenshots/64-v1.4.0-歌单详情(行收拢).png) | ![锁屏](docs/screenshots/59-v1.4.0-锁屏媒体控制.png) |  |

| 重命名歌单弹层 | 歌单重命名结果 | 异步恢复断点续播 |
| --- | --- | --- |
| ![重命名](docs/screenshots/60-v1.4.0-重命名歌单弹层.png) | ![重命名结果](docs/screenshots/61-v1.4.0-歌单重命名结果.png) | ![异步恢复](docs/screenshots/62-v1.4.0-异步恢复断点续播.png) |

**v1.3.1 · 首页去 TRENDING · R8 瘦身 3.44 MB · 发现页榜单提前 · 推荐质量门槛**

| 首页（无 TRENDING，无历史不显示 RECENT） | 首页仅 RECENT 最近搜索 |  |
| --- | --- | --- |
| ![首页无TRENDING](docs/screenshots/44-v1.3.1-首页无TRENDING(无历史).png) | ![仅RECENT](docs/screenshots/45-v1.3.1-首页仅RECENT最近搜索.png) |  |


| 搜索 · 单曲（Jay 70 首） | 搜索 · 专辑分段 | 专辑详情（即兴曲） |
| --- | --- | --- |
| ![单曲](docs/screenshots/51-v1.3.1-搜索单曲结果(Jay 70首).png) | ![专辑分段](docs/screenshots/46-v1.3.1-搜索专辑分段.png) | ![专辑详情](docs/screenshots/47-v1.3.1-专辑详情(即兴曲).png) |

| 搜索 · 歌手分段 | 歌手页（周杰伦 30 首） | 播放中 · 通知栏媒体控制 |
| --- | --- | --- |
| ![歌手分段](docs/screenshots/52-v1.3.1-搜索歌手分段.png) | ![歌手页](docs/screenshots/49-v1.3.1-歌手页播放中.png) | ![通知栏](docs/screenshots/50-v1.3.1-通知栏媒体控制.png) |

