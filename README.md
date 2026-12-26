# Etched Plus

YouTube, Bilibili and local audio on [Etched](https://www.curseforge.com/minecraft/mc-mods/etched) discs.

Version: 0.17.0 (Beta) · Minecraft 1.20.1 Forge

## Content
- YouTube / Bilibili links → music discs; yt-dlp is downloaded automatically, with optional fallback sources
- Upload local audio (15 MB by default); m4a / AAC-LC, Opus, FLAC and AIFF work without ffmpeg
- Etching table with progress and a 20-second animation that carries on after the screen is closed
- Links and uploads for the radio
- Song library: search and reuse songs already on the server
- Loudness normalization between songs
- The jukebox is a vinyl record player: the disc turns with its own colours and patterns
- Vinyl pressing: coloured and clear vinyl, patterns, press templates
- One creative tab with everything from Etched and this mod
- Old audio cleanup with a recoverable trash: `/etchedplus cleanup`

## Requirements
- Etched 3.0.4
- Optional: JEI, Sodium Dynamic Lights, Oculus labPBR, Subtle Effects

Install the same version on both server and client.

## Build
JDK 17. Put `etched-3.0.4.jar`, `jei-api-15.75.0.244.jar`, `sodiumdynamiclights-api-1.0.10.jar` and `cinematic-0.18.30.jar` in `etched_plus/mod/libs/`, then run `etched_plus\mod\build-jar.bat`.

## License
GPL-3.0. Bundled libraries: `THIRD_PARTY_NOTICES.md`.

---

## 简介
Etched 附属：把 YouTube、Bilibili 和本地音频做成唱片。

- 自动下载 yt-dlp，支持上传 m4a、Opus、FLAC、AIFF
- 关闭蚀刻台后继续蚀刻，收音机也能用
- 歌曲库：搜索并重复使用服务器上的歌曲
- 统一各歌曲音量
- 原版唱片机改为黑胶唱机，播放时唱片会转动
- 黑胶压片、彩胶与纹路
- 创造模式专属分页，包含 Etched 与本模组的物品
- 前置：Etched 3.0.4，服务器与客户端都要安装
