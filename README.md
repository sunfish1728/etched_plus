# Etched Plus（唱片模組：附屬）

版本：0.13.1（Beta）

Minecraft **Forge 1.20.1**（47.4.29）的 [Etched](https://www.curseforge.com/minecraft/mc-mods/etched) 3.0.4 附屬模組。

## 功能
- **收音機與傳送門收音機**可貼上 YouTube、Bilibili 連結或上傳本機音訊。按 Enter 送出並查看進度，按「完成」送出變更並關閉。電台串流和音檔直連照常播放。任一端缺少收音機擴充時沿用 Etched 原介面。
  - 線上匯入受理後可以走遠或登出。區塊卸載時，伺服器會保留工作或下載結果，等原收音機自然載入再調台。從送出起最多等 30 分鐘，下載本身仍受下載時限約束。拆除、換機、重新送出或停服會取消舊工作。
  - 匯入失敗時，線上的提交者會收到聊天提示。重開收音機可查看失敗原因和手動上傳引導。失敗紀錄最多保留 30 分鐘。每台限一筆，全服共 128 筆，額滿時優先移除失敗紀錄。原始連結可能顯示給其他玩家，請勿貼入含私人憑證的網址。
  - 線上匯入沿用蝕刻台的下載佇列與配額。送出時確認玩家權限及下載時限，管理員仍可隨時關閉線上匯入或個別來源以停止工作。新音檔入庫就計入提交者配額，即使後來取消或未調台也會保留。重用相同音檔不重複計算。
  - 本機上傳完成時會在聊天欄提供可複製的音訊網址。若要自動調台，請留在收音機畫面直到上傳完成。
- **YouTube／Bilibili 網址直接蝕刻成唱片**。伺服器會自動下載官方 yt-dlp 和 Deno，核對 SHA-256 後使用。支援 BV／av／b23.tv 短網址。下載時會顯示進度，失敗時可在伺服器記錄查看原因。玩家端不用另裝工具。
- 蝕刻台可查看伺服器工具狀態。單人世界擁有者或權限等級 3 以上的管理員可檢查更新或重新下載，每 10 秒限一次。自訂路徑由管理員維護，Deno 自動下載受 `online.autoDownloadJsRuntime` 控制。等待 yt-dlp 與 YouTube 備用播放器重試共用 `online.downloadTimeoutSeconds` 的時間上限。
- **本機音訊檔上傳**：蝕刻台旁的上傳鈕可以選電腦裡的音檔，分段上傳到伺服器（多人可用）。預設上限 15 MB，可設定。
- **內建 Java 解碼器（不需要 ffmpeg）**：額外支援 m4a／AAC-LC（含分段式 fMP4）、Opus（Ogg／WebM）、FLAC、AIFF；mp3、ogg vorbis、wav 照用 Etched 原生解碼。播放時串流解碼，記憶體與 CPU 占用低。
- **蝕刻台改版**：上傳鈕、蝕刻鈕、狀態列都收在蝕刻台面板內；按下「蝕刻」前不顯示成品。狀態分階段（取得資訊 → 排隊 → 下載 % → 驗證 → 就緒／失敗原因），下載中切換標籤圖樣或材料不會重來。按「蝕刻」後關閉介面，桌上播約 20 秒的蝕刻動畫（最後 6 秒小聲試聽），最後唱片從桌上彈出（前 5 秒只有蝕刻者能撿）。
- **黑膠壓片**：黑膠粒（煤／木炭＋黑染料＋史萊姆球）→ 熔爐 → 熱黑膠餅（會冷卻，冷了回爐）→ **唱片壓片機**（世界內右鍵，連按壓桿）→ 毛邊唱片 → 剪刀修邊 → Etched 空白唱片。高爐可把唱片熔回熱餅。
- **彩膠與透明膠**：樹脂膠粒（史萊姆球＋蜜脾）壓出半透明唱片；樹脂膠粒加染料成彩膠粒（混色方式同原版皮革）。顏色一路保留到蝕刻後的唱片。黑膠（碳黑）熱餅冷卻 90 秒，彩膠／透明膠 60 秒。
- **紋路與壓紋模板**：壓片機放好熱餅、壓桿壓下前可加料做紋路（加熱餅＝大理石紋、加膠粒＝潑濺點、加染料＝漩渦），預設最多 3 層。5 種壓紋模板（半半、同心圓、放射、漸層、星點）裝在壓片機上不消耗，可向吟遊詩人買、在寶箱找到，或用鐵錠＋樹脂膠粒複製。高爐回收時依面積混成平均色。
- **沉浸顯示相容（皆為選配）**：裝了 Sodium Dynamic Lights 時，手持或掉落的熱黑膠餅會發光並隨冷卻變暗，壓片瞬間閃光；Oculus 光影包開啟 labPBR 時，黑膠有光澤、熱餅裂紋自發光；裝了 Subtle Effects 時，熱餅與壓片會冒蒸氣。玩家端設定 `[compat]` 可分別關閉。
- **Cinematic Interactions 相容（選配）**：裝了 Cinematic Interactions 時，蝕刻台與專輯唱片機變成第一人稱場景——用手把唱片和標籤放上桌、在場景裡貼網址、選標籤圖樣、按蝕刻；專輯唱片機頂上 3×3 唱片架用手插拔。上傳與選曲仍在一般介面。玩家端設定 `[compat] cinematicInteractions` 可關閉。
- **唱片音量**：唱片與唱片機的聲音（RECORDS 類別中的原版唱片、Etched 唱片、專輯唱片機、蝕刻動畫試聽）預設放大 1.5 倍，不改變聽得到的距離；音符盒不受影響。玩家端設定 `[audio] recordVolumeMultiplier`（0.0–4.0，預設 1.5，1.0＝原版音量）。
- **JEI**：所有配方可查，另有「唱片壓製」「唱片蝕刻」分類。

## 安裝
- 伺服器與玩家都要安裝 Etched 3.0.4 與本模組（網路協定版本需一致）。
- **已測試組合**：Forge 47.4.28／47.4.29 ＋ Etched 3.0.4。`mods.toml` 接受的範圍較寬（Forge `[47,48)`、Etched `[3.0.4,4)`），但範圍內其他版本未實測；Etched 內部結構不符時，本模組的 Mixin 會自動降級停用對應功能而不是讓遊戲崩潰。
- 伺服器設定檔 `etched_plus-server.toml`（存檔的 `serverconfig/`）：上傳大小、配額、格式、權限、線上下載開關、yt-dlp 路徑、傳輸限速、蝕刻動畫長度、壓片（冷卻秒數、壓桿次數）等。
  - 在 `[online]` 中，`jsRuntime = "auto"`（留空亦同）優先使用模組管理的 Deno，尚未就緒時依序尋找伺服器 PATH 中的 Deno、Node.js、Bun。也可指定可信任的執行檔絕對路徑，例如 `jsRuntime = "C:/Program Files/nodejs/node.exe"`，或填 `"none"` 停用。沒有執行環境仍可嘗試匯入，部分 YouTube 影片可能受限。
  - `autoDownloadJsRuntime = true` 會在自動模式下於背景下載 Deno 至遊戲目錄的 `etched_plus/bin/`。設為 `false` 仍可使用已驗證的本機副本。更新間隔沿用 `[ytdlp]` 的 `autoUpdateHours`，設為 0 可停用定期更新。變更執行環境設定後請重開世界或伺服器。
  - `[online]` 的 `downloadTimeoutSeconds` 預設為 180 秒，包含排隊與重試。
- 共用設定檔 `etched_plus-common.toml`：`pressing.allowDiscSmelting` 可關掉 Etched 原本「熔爐燒唱片得空白唱片」的配方。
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
- `sodiumdynamiclights-api-1.0.10.jar`（只取 Sodium Dynamic Lights 1.0.10 的 ItemLightSource、ItemLightSources、DynamicLightHandler、DynamicLightHandlers 類別，編譯用）
- `cinematic-0.18.30.jar`（Cinematic Interactions 0.18.30 原 jar 改名，只用其附屬 API `dev.dyslexic.cinematic.api` 與場景基底類別，編譯用）

```powershell
etched_plus\mod\build-jar.bat
```

成品在 `etched_plus/dist/etched_plus-0.11.1.jar`。

## 授權
GNU GPL v3.0（與 Etched 相同），見 `LICENSE`。內含的第三方函式庫見 `THIRD_PARTY_NOTICES.md`。
