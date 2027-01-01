## 聚合音乐 v2.3.3（versionCode 253）

代码层收尾 + 功耗实测尝试（原开发子会话因额度中断，由主会话接手完成）。

### 改动
- **Haze 省电**：全屏播放页 / 详情 / 队列完全盖住迷你条与底部导航时，停止底层实时模糊录制（`glassHazeSource(null)` + 底部列 alpha=0，Haze 子节点保持同一实例不切样式）；收起后恢复，不重现 v2.2.7 硬切闪色。
- **网络层单测补齐**：新增 `V233NetworkTest` 16 项（纯 ServerSocket 本地 HTTP 桩）—— 签名通道→musicu 回退、备用池健康度/冷却、超时/连接/HTTP/非 JSON 分类、checkLogin 三态 + `QqCheckException`、`peekCachedUrl` TTL/降级方向、`ApiCodec.checkError` errcode 文案。单测 127 → **143 全过**。
- **隐患清理**：`MediaHttpFactory` 去 `stream!!`（空响应明确 IOException）；`ApiClient.getJsonOnce` 显式 `withContext(IO)`；`QqLogin.qqAuthorize` 去 `runBlocking`；设置页 QQ 登录弹窗单一 `qqLoginMode` 状态。
- **图片解码尺寸**：新增 `coverPx(显示dp × 密度)`，迷你条/队列/歌曲行/曲库/详情/发现卡片/大封面按实际显示尺寸解码（不再写死 560px）；全屏页模糊背景 240 → 160px。
- **baseline-prof.txt 重写**：旧文件含已不存在的类名（MainActivityKt / AmbientBackgroundKt 等），按当前源码重写 38 条并打进 APK（`assets/dexopt/baseline.prof` 5278 B）。
- **功耗实测脚本**：`scripts/power_bench.sh`（三阶段：播放 / 暂停 / 息屏，各 120s；batterystats + gfxinfo 原始 dump）。
  > 本轮功耗实测**未完成**：本机模拟器在播放/联网操作后反复被宿主杀掉（qemu 进程消失，非应用崩溃），真机 adb 未连接。不编造数据；手机接上后 `ANDROID_SERIAL=<序列号> bash scripts/power_bench.sh` 即可跑出三阶段对比。

### 验证
- 单测 143/143（JVM 直跑 harness；Gradle test worker 受本机沙箱 `GradleWorkerMain` 环境限制）。
- 模拟器 720×1600：首次启动积分说明弹窗、首页、曲库三卡 + 本地 FLAC 扫描显示、重启恢复迷你条，截图正常。
- logcat 无应用 FATAL。

### 细节
见 `docs/总整理-v2.3.3.md`、`docs/验证记录.md §58`、`docs/评分记录.md`（自评 99/100，测试 15/15）。
