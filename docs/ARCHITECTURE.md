# AMMusic 工程结构约定

面向「接手的人能在十分钟内找到东西在哪」而写。不是理论文档，是这个仓库的实际规矩。

## 一句话分层

```
data/       →  数据的唯一来源（网络、磁盘、数据库、缓存）     不认识 UI
playback/   →  播放状态机（队列、补料、恢复）                  不认识 UI，只吐 StateFlow
service/    →  常驻的 Android 组件（前台服务、悬浮窗、通知）
ui/<feature>/ → 一个页面一个包：Screen（画）+ ViewModel（算）
ui/components/ → 跨页面复用的纯展示组件（不知道业务）
ui/theme/、ui/navigation/、util/ → 横切关注点
```

依赖方向只能是 `ui → playback → data`，反向不允许。`data` 层不许 import `androidx.compose.*`。

## 页面包内的固定命名

| 文件 | 职责 |
| --- | --- |
| `<Feature>Screen.kt` | 编排：收集状态、决定布局顺序，不放具体绘制细节 |
| `<Feature>Stage.kt` / `<Feature>Panel.kt` | 页面里的一块「舞台」，自己管手势与动画 |
| `<Feature>ViewModel.kt` | 状态与动作；不写任何绘制代码 |
| `<Feature>Parts.kt` | 同页面内的小组件，多个时才拆 |

同一页面的拆法以「这块能不能独立存在」为准：能单独描述的一块（封面舞台、歌词舞台、传输条）就单独一个文件。

## 文件体量预算

- **单文件 400 行为上限**，超过就说明混了两件以上的事。
- 600 行以上必须在本文档的「待拆清单」里登记，并在拆完后移除。
- 一个文件只允许一个「主角」（一个 Screen / 一个类 / 一个舞台）。

## 当前拆分情况（0.6.94）

已完成：

- `ui/player/` 原先 774 行的单文件拆成 5 个：
  - `PlayerScreen.kt` — 编排 + 顶栏
  - `PlayerCoverStage.kt` — 封面、换歌手势、双击收藏
  - `PlayerLyricsStage.kt` — 歌词三态、回封面手势
  - `PlayerTransportBar.kt` — 进度条、时间、控制键、标题区
  - `ClearScreenPlayer.kt` — 清屏模式
- `ui/player/lyricmv/` — 播放页歌词 MV 入口：顶层独立路由 `Screen.LyricMv`（对齐参考项目 `AppPage.LYRIC_MV`，切入后播放页离开组合）；`LyricMvScreen.kt`（`LyricMvRoute` 入口/横屏锁定/时钟/生命周期/按 WebView 实际尺寸 resize+configure）、`LyricMvChrome.kt`（顶栏/底栏/提示/错误遮罩/效果库容器）、`LyricMvLibrary.kt`（效果网格与卡片）、`LyricMvUi.kt`（主题常量/封面 data URL/格式化）、`LyricMvModels.kt`（状态归约/配置/URL/虚拟域 `appassets.androidplatform.net`）、`LyricMvWeb.kt`（本地壳拦截/JS 桥/WebView 硬件层配置与控制台日志）。
- `ui/navigation/AppNavGraph.kt` — 全部路由与转场从根布局里独立出来；
  `ui/AMMusicRoot.kt` 只保留壳层（权限、系统栏、浮岛、启动弹窗、新手引导）。
- `data/onboarding/` + `ui/onboarding/` — 新手引导按「数据（看过没）+ 展示（遮罩层）」两层分开。
- `service/DynamicIslandService.kt` 原先 1420 行，拆成 `service/island/` 一组协作类：
  - `IslandOverlayFactory` — 胶囊 / 展开卡 / 定位点的视图树
  - `IslandBackdrop` — 图片 / 视频背景与 ExoPlayer 生命周期
  - `IslandGeometry` — 锚点、窗口宽高、圆角换算
  - `IslandWindowAnimator` — 展开 / 收起动画与窗口几何应用
  - `IslandGestures` — 按压回弹、轻点、三键点击
  - `IslandStatusRenderer` — 播放状态 → 视图（封面、进度、播放键、频谱）
  - `IslandLocateController` — 定位模式窗口与拖动
  - `IslandOverlay` / `IslandMetrics` / `IslandSpectrumAnimator` / `IslandLocateOverlay` — 视图引用、常量、频谱、定位点视图
  - 服务本体只留生命周期、窗口挂载与 200ms 轮询（553 行）。
- `data/online/MusicApi.kt` 原先 999 行，拆成：
  - `MusicHttp` — 签名头、401 重签、单飞、超时
  - `MusicFeedSnapshots` — 首页型数据的进程内 + 磁盘快照口径
  - `MusicCatalogClient` — 搜索 / 取流 / 歌词 / 音质探测 / 相似 / 百科 / 识曲 / 视频解析 / 健康检查
  - `MusicDiscoveryClient` — 热词 / 推荐歌单 / 榜单 / 推荐流 / 每日推荐
  - `MusicPlaylistClient` — 歌单全量、快照与导入
  - `MusicPaths` — 路径短 ID 解析（给同包客户端共用）
  - `MusicApi` 只做门面转发（200 行），公开方法与默认参数不变
- `playback/PlaybackManager.kt` 原先 1707 行，拆成 `playback/` 一组协作类：
  - `PlaybackQueue` — virtual + window 两个坐标系与纯坐标换算
  - `PlaybackResolver` — 直链解析、LRU 缓存、并发去重与失败冷却
  - `QueueFiller` — 窗口补料（前向 / 后向 / 缺位）
  - `PlaybackQueueEditor` — 删除 / 拖动排序 / 外部整队 / 插队 / 批量续载
  - `PlaybackModes` — 播放模式与倍速
  - `PlaybackHealth` — 缓冲看门狗、健康判定与修复预算
  - `PlaybackFader` — 暂停淡出 / 恢复淡入
  - `PlaybackStarter` — 起播 / 切歌 / 重建窗口 / 封面刷新
  - `PlaybackStateSync` — 状态快照、实测时长回填、位置轮询与落盘
  - `PlaybackSessionRestore` — 启动恢复上次的歌、队列与位置
  - `PlaybackContinuation` — 播完推进与下载文件被删后的改道规则
  - 管理器本体只留装配、对外门面与播放器回调（470 行），对外 API 不变。

待拆清单（按收益排序）：

1. `data/online/OnlineMusicRepository.kt`（875 行）
   目标拆法：按「首页发现 / 搜索 / 歌单 / 艺人」拆成组合式委托，Repository 只留组装与状态暴露。
2. `ui/settings/SettingsScreen.kt`（587 行）
   目标拆法：按已存在的四组（播放 / 外观 / 存储 / 关于）各拆一个 `SettingsGroup` 文件，
   Screen 只负责拼装与滚动。

## 约定细则

- **状态只有一份**：播放相关的都在 `PlaybackManager.state`，页面不许自己再维护一份「当前歌」。
- **手势写在使用它的那一块里**（Stage），不要提到 Screen；Screen 只传回调。
- **动画常量集中在 `ui/theme/Motion`**，单页自定义的曲线放在该 Stage 文件顶部。
- **没有「按钮」能替代手势时就不要加按钮**：能用手势表达的（回封面、切歌、排序）用手势，
  但要给一次性的提示胶囊（3 秒淡出），不常驻。
- **每个 page 的数据入口只有一个**：`AppContainer` 注入，不接受静态单例。

## 交互反馈（0.6.97 起）

所有「能点的地方」都走同一套 `ui/theme/Motion.kt` 里的规格，不再各页各写：

| 档位 | 用法 | 手感 |
| --- | --- | --- |
| 行 / 卡片 | `pressFeedback(scale = 1f, dim = 0.05f)` | 整行泛一层淡色，文字不抖 |
| 图标 / 小按钮 | `pressFeedback(scale = 0.9f)` | 缩一下再弹回 |
| 主操作 | `pressFeedback(scale = 0.94f, haptic = true)` | 缩放 + 一下轻震 |

约束：只观察按下 / 抬起，一帧都不消费事件，`clickable` / 长按 / 拖动照常工作；
震动只在「主操作」上用（切 tab、播放、识曲、点小播放器、调色点），列表行不震。

## 视觉对齐（0.6.98 起）

页面的「骨骼」统一收在 `ui/theme/Layout.kt`，不再各页写 dp：

| 项 | 值 | 说明 |
| --- | --- | --- |
| `Layout.Gutter` | 24dp | 页面左右留白：标题、歌曲行、骨架、空态、网格都从这条线开始 |
| `Layout.HeaderTop` / `HeaderBottom` | 20dp / 6dp | 标题块上下留白 |
| `Layout.HeaderEnd` | 16dp | 标题右侧给按钮留的位置 |
| `Layout.RowVertical` | 9dp | 歌曲行上下留白，封面一律 48dp |
| `Layout.ArtRadius` | 2dp | 封面小图 / 网格缩略图 / 输入框圆角 |
| `Layout.SurfaceRadius` | 20dp | 浮起来的表面（浮岛、卡片） |

标题字号：所有页面（含二级页）一律 `headlineMedium` + `primary`；
返回型页面标题用 `titleMedium` 只允许出现在对话框与面板里。
空态：统一用 `components/EmptyState`（标题 + 说明 + 12dp 浮入），不再写裸 Text。
