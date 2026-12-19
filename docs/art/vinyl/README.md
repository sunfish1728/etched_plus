# 彩色黑膠貼圖

在專案根目錄用已安裝 Pillow 的 Python 執行 `python docs/art/vinyl/gen_vinyl.py`。腳本讀取四張黑色原圖與 Etched 3.0.4 的唱片底圖，使用固定種子 71。

| 貼圖 | 用途 |
| --- | --- |
| resin_pellets.png | 淡琥珀色透明樹脂顆粒 |
| dyed_vinyl_pellets.png | 可染色的灰階顆粒 |
| vinyl_puck_tint.png | 可染色的灰階冷膠餅，也用作熱膠餅底圖 |
| hot_vinyl_puck_overlay.png | 熱膠餅的橙黃亮邊與裂紋 |
| clear_vinyl_puck.png | 透明膠餅底圖 |
| rough_vinyl_disc_tint.png | 可染色的灰階粗胚唱片 |
| clear_rough_vinyl_disc.png | 透明粗胚唱片 |
| clear_blank_music_disc.png | 透明空白唱片，保留原版中心孔 |
| clear_etched_music_disc.png | 透明刻錄唱片底圖，不含標籤 |

只有三張灰階圖在 layer0 乘上染料色。熱膠餅的 layer0 使用 vinyl_puck_tint 或 clear_vinyl_puck，layer1 疊上不染色的 hot_vinyl_puck_overlay。刻錄唱片的 layer0 使用 clear_etched_music_disc，layer1 和 layer2 沿用 Etched 的上、下標籤。

每張均為 16×16 RGBA。背景與孔洞的 Alpha 為 0，透明材質主體約 150–210，深色輪廓與亮點為 255。灰階圖及熱紋的可見像素均為 255。

`previews/sheet.png` 以 8 倍顯示原圖、透明版、灰階或熱紋圖層，以及紅、橙、黃、黃綠、淺藍、紫六色試染。最下排比較兩種唱片底圖。
