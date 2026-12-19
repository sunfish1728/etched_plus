# 彩膠紋路遮罩與壓紋模板圖示

`gen_patterns.py` 以 Pillow 產生（固定亂數種子 1029，重跑結果相同）。在任何位置執行：

```
python docs/art/patterns/gen_patterns.py
```

會覆寫下列檔案並跑自我檢查（印出 `mask checks passed`），再輸出 `previews/sheet.png`。

## 產出檔案
| 路徑（`assets/etched_plus/textures/` 底下） | 尺寸 | 用途 |
|---|---|---|
| `vinyl_pattern/disc/<id>.png` | 16×16 | 空白唱片、蝕刻唱片、毛邊唱片物品圖示的紋路層 |
| `vinyl_pattern/puck/<id>.png` | 16×16 | 黑膠餅（`vinyl_puck_tint.png` 輪廓）的紋路層 |
| `vinyl_pattern/top/<id>.png` | 32×32 | 世界內俯視圓盤（壓片機、蝕刻動畫） |
| `item/<id>_press_template.png` | 16×16 | 五種壓紋模板物品 |

`<id>`：`marble`、`splatter`、`swirl`、`split`、`rings`、`sunburst`、`gradient`、`stars`。
模板只有 `split`、`rings`、`sunburst`、`gradient`、`stars` 五種。

## 遮罩慣例
- 顏色一律白色，只看 alpha：255＝塗上該層顏色，0＝保留底下顏色；`gradient` 與 `top/*` 邊緣有中間值（柔邊）。
- 建議繪製方式（預覽圖就是這樣算的）：`最終色 = 底圖灰階 × lerp(底色, 層色, 遮罩alpha)`，也就是層色也要乘上原本的灰階明暗，外框與立體感才會保留。多層依順序疊上去。
- `disc/`：只落在 Etched `blank_music_disc` **與** `etched_music_disc` 兩張圖都不透明的像素上，所以兩種唱片中央孔（蝕刻唱片的孔比較大）都保持空白。
- 毛邊唱片 `rough_vinyl_disc` 的輪廓比空白唱片大一圈且是圓形；套用 `disc/` 遮罩時，超出部分不會有紋路（規格指定共用 disc 遮罩）。
- `puck/`：完全落在 `vinyl_puck_tint.png` 輪廓內。
- `top/`：直徑 32 的正圓，圓心 (16,16)，半徑 2 以內（中心孔）一律透明。

## 紋路說明
| id | 名稱 | 外觀 |
|---|---|---|
| marble | 大理石紋 | 兩條蜿蜒斜向的粗紋；俯視圖多一條細支紋交叉 |
| splatter | 潑濺點 | 隨機分散的單點與兩格點；俯視圖為大小不一的圓點 |
| swirl | 漩渦 | 兩條自中心捲出的螺旋臂 |
| split | 半半 | 左半邊整片上色 |
| rings | 同心圓 | 中圈一環＋外緣一環（俯視圖兩環） |
| sunburst | 放射 | 8 等分（俯視圖 12 等分）交錯扇形 |
| gradient | 漸層 | 左淡右濃（圖示 5 階、俯視圖 9 階） |
| stars | 星點 | 十字星＋零星亮點 |

## 模板圖示
同一塊深色鐵壓模板（倒角、左上亮邊、四角鉚釘、中央圓形凹槽），凹槽裡用黃銅色刻出該紋路；色票沿用 `docs/art/press/gen_press.py` 的 iron／gold。

## 預覽
`previews/sheet.png`：每列一種紋路，三組配色（A 碳黑底＋白、B 白底＋紅、C 淺藍底＋黃），依序是唱片圖示、黑膠餅圖示（8 倍）與俯視圖（8 倍），最下方是五個模板圖示。
