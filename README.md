# Etched Plus（唱片模組：附屬）

版本：0.5.5

Minecraft **Forge 1.20.1**（47.4.29）的 [Etched](https://www.curseforge.com/minecraft/mc-mods/etched) 3.0.4 附屬模組。

## 功能
- **YouTube／Bilibili 網址直接蝕刻成唱片**：伺服器自動下載官方 yt-dlp（SHA-256 校驗），抓原始音軌存進伺服器音訊倉庫；玩家不需要安裝或設定任何東西。支援 BV／av／b23.tv 短網址。
- **本機音訊檔上傳**：蝕刻台旁的上傳鈕可以選電腦裡的音檔，分段上傳到伺服器（多人可用）。預設上限 15 MB，可設定。
- **內建 Java 解碼器（不需要 ffmpeg）**：額外支援 m4a／AAC-LC（含分段式 fMP4）、Opus（Ogg／WebM）、FLAC、AIFF；mp3、ogg vorbis、wav 照用 Etched 原生解碼。播放時串流解碼，記憶體與 CPU 占用低。
- **蝕刻台改版**：分階段狀態（取得資訊 → 排隊 → 下載 % → 驗證 → 就緒／失敗原因）、就緒資訊卡；按「蝕刻」後關閉介面，桌上播約 20 秒的蝕刻動畫（最後 6 秒小聲試聽），最後唱片從桌上彈出（前 5 秒只有蝕刻者能撿）。
- 裝了 JEI 時，JEI 會自動避開本模組加在蝕刻台旁的按鈕與狀態卡。

## 安裝
- 伺服器與玩家都要安裝 Etched 3.0.4 與本模組（網路協定版本需一致）。
- 伺服器設定檔 `etched_plus-server.toml`（存檔的 `serverconfig/`）：上傳大小、配額、格式、權限、線上下載開關、yt-dlp 路徑、傳輸限速、蝕刻動畫長度等。
- 玩家端設定檔 `etched_plus-client.toml`：快取大小、解碼緩衝、試聽音量、粒子等。

## 指令
- `/etchedplus quota [玩家]`：查看上傳配額。
- `/etchedplus delete <hash>`（OP）：刪除倉庫中的音檔。
- `/etchedplus import <伺服器本機路徑>`（OP）：從伺服器本機匯入音檔。

## 結構
- `etched_plus/mod/`：Forge 模組（Gradle 專案），程式在 `src/main/java/com/chenjin/etchedplus/`，離線檢查在 `src/smoke/`。
- `docs/art/`：介面貼圖與蝕刻動畫素材的產生腳本與預覽。

## 打包
需要 JDK 17。另外要自行把下列 jar 放進 `etched_plus/mod/libs/`（不隨原始碼散布）：
- `etched-3.0.4.jar`（Etched 本體）
- `jei-api-15.75.0.244.jar`（只取 JEI 15.75.0.244 jar 中的 `mezz/jei/api/` 類別，編譯用）

```powershell
etched_plus\mod\build-jar.bat
```

成品在 `etched_plus/dist/etched_plus-0.5.5.jar`。

## 授權
GNU GPL v3.0（與 Etched 相同），見 `LICENSE`。內含的第三方函式庫見 `THIRD_PARTY_NOTICES.md`。
