# GlowMusic 歌词舞台（Nova 内置 WebGL2 歌词页）

来源：[GlowMusic](https://github.com/yulongc659-del/GlowMusic) 的 iOS 离线 Web 舞台
（`src/ios-stage` + `src/renderer/LyricEngineGL.ts` 等），由项目自己的 `ios-stage/build.mjs`
打包成单文件 `ios-stage/dist/stage-ios.html`，Nova 把它作为歌词页的绘制引擎内置在
`app/src/main/assets/glow_stage/stage.html`，通过 `WebView` + `AmStageNative` 桥驱动，
界面上的顶栏 / 歌名 / 播放条仍是 Nova 原生的；封面入场页（`PlayerCoverStage`）保持原样。

## 资源和代码的对应关系

| 位置 | 作用 |
| --- | --- |
| `app/src/main/assets/glow_stage/stage.html` | 离线舞台单页（GlowMusic 产物 + Android 桥垫片） |
| `ui/player/glow/GlowStageLrc.kt` | Nova 歌词模型 → 舞台认的「增强 LRC」（逐字/分段 → `<mm:ss.mmm>字`） |
| `ui/player/glow/GlowStageController.kt` | WebView 宿主：`__AM_STAGE__.loadTrack / syncClock / updateOptions` 与 `ready / seek / palette / browsingChanged / error` 消息 |
| `ui/player/glow/GlowLyricsStage.kt` | Compose 宿主：封面 dataURL、时钟同步、前后台暂停/恢复、insets |
| `ui/player/PlayerScreen.kt` | 只在歌词页挂载舞台（整页底层），insets 取自顶栏/歌名实测位置 |
| `ui/player/PlayerLyricsStage.kt` | 舞台 ready 后让出歌词绘制与手势，保留对齐面板/提示；舞台失败自动退回旧歌词页 |

## 相对上游的唯一改动：播放倍速

GlowMusic 的外部时钟恒按 1.0x 推进；Nova 播放页有 0.75x–2x 倍速，不补的话 PLL 追不上、
歌词会每 0.5 秒跳一下。补丁见 `glowmusic-playback-speed.patch`：

- `PlaybackClock.setPlaybackRate(rate)`，外部时钟目标与实际推进都乘以倍率；
- 舞台 `syncClock` 载荷新增可选 `playbackRate`（缺省 1.0，上游 iOS 调用不受影响）。

## 重建舞台资源

```powershell
# 1) 准备带补丁的 GlowMusic 源码（任一目录）
git clone https://github.com/yulongc659-del/GlowMusic.git C:\build\GlowMusic
cd C:\build\GlowMusic
git apply C:\build\AM-music\tools\glow_stage\glowmusic-playback-speed.patch
npm install --registry=https://registry.npmmirror.com
node ios-stage/build.mjs            # 产出 ios-stage/dist/stage-ios.html

# 2) 注入 Android 桥垫片并写入 Nova assets
cd C:\build\AM-music
node tools/glow_stage/build_stage.mjs C:\build\GlowMusic\ios-stage\dist\stage-ios.html
```

`build_stage.mjs` 只在主脚本前插入一段垫片：把舞台调用的
`window.webkit.messageHandlers.amBridge.postMessage(msg)` 转发成
`window.AmStageNative.postMessage(JSON.stringify(msg))`，不改舞台逻辑。