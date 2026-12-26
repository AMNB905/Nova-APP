# 歌词卡片

本目录内容基于开源项目 `lyric-card-generator`（https://github.com/spacedge/lyric-card-generator ，AGPL-3.0）移植并修改，用于 Nova 内置的歌词卡片生成页面。

主要修改：

- 接入 Nova 原生宿主（当前歌曲、封面、歌词、时长/进度自动带入，保存到相册与系统分享）。
- 页面入口改由 Nova 播放页 / 歌词页提供，移除应用内 GitHub 跳转与 PWA 注册。
- 导出默认不添加署名，保留用户手动开启的选项。
- 歌词解析默认使用单语模式，避免单语歌词被误判为双语。

完整许可证见同目录 `LICENSE`，第三方组件声明见 `THIRD_PARTY_NOTICES.md`。