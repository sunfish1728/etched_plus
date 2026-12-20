# Etched Plus

An addon for [Etched](https://www.curseforge.com/minecraft/mc-mods/etched) 3.0.4 on Minecraft **Forge 1.20.1**.
Version: 0.13.2 (Beta)

## Features
- **YouTube / Bilibili links → music discs.** The server downloads and verifies yt-dlp and Deno automatically; players install nothing extra. Supports BV / av / b23.tv links.
- **Upload local audio files** from the etching table (works in multiplayer, 15 MB limit by default).
- **Built-in decoders, no ffmpeg:** adds m4a / AAC-LC, Opus (Ogg / WebM), FLAC and AIFF on top of Etched's mp3 / ogg / wav.
- **Reworked etching table:** status steps with progress, tool status lights and a settings panel, then a 20-second etching animation with a short preview at the end.
- **Radio support:** paste links or upload audio into the radio; downloads finish in the background.
- **Vinyl pressing:** pellets → hot vinyl puck → record press → shears → blank disc. Coloured and clear vinyl, patterns and press templates. Discs can be melted back in a blast furnace.
- **Record volume** raised to 1.5× by default (client config `[audio] recordVolumeMultiplier`).
- **Optional compat:** JEI, Sodium Dynamic Lights, Oculus labPBR, Subtle Effects.

## Install
- Server and clients both need Etched 3.0.4 and this mod, on the same version.
- Tested with Forge 47.4.28 / 47.4.29. If Etched's internals don't match, the affected features turn off instead of crashing the game.
- Configs: `etched_plus-server.toml` (uploads, quotas, online downloads, yt-dlp), `etched_plus-common.toml`, `etched_plus-client.toml`.

## Commands
- `/etchedplus quota [player]` – show upload quota
- `/etchedplus delete <hash>` (OP) – delete a stored audio file
- `/etchedplus import <path>` (OP) – import a file from the server's disk

## Building
JDK 17. Put these compile-only jars in `etched_plus/mod/libs/` (not distributed): `etched-3.0.4.jar`, `jei-api-15.75.0.244.jar`, `sodiumdynamiclights-api-1.0.10.jar`, `cinematic-0.18.30.jar`. Then run `etched_plus\mod\build-jar.bat`; the jar is written to `etched_plus/dist/`.

## License
GPL-3.0, same as Etched. See `LICENSE` and `THIRD_PARTY_NOTICES.md`.

---

## 中文簡介
Etched 3.0.4 的附屬模組（Forge 1.20.1，Beta 版）。
- YouTube、Bilibili 連結可以直接蝕刻成唱片；伺服器會自動下載 yt-dlp，玩家不用另外安裝。
- 可以上傳本機音檔，內建解碼器支援 m4a、Opus、FLAC、AIFF，不需要 ffmpeg。
- 蝕刻台有進度、工具狀態與設定面板，收音機也能貼連結或上傳音檔。
- 新增黑膠壓片、彩膠與紋路，唱片音量預設放大 1.5 倍。
- 伺服器與玩家都要安裝 Etched 3.0.4 和本模組，而且版本要一致。
