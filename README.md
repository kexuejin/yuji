# 禹迹 · Tracks of Yu

在手机上按年份看中国疆域变迁：一个可拖动缩放的历史地图，加一条时间轴。离线可用，数据可更新。

- **年谱**：疆域随年份变化，点任意地名看沿革
- **人物**：按年份检索历史人物，看他们的行迹
- **寻址**：把「某年某地」变成一道可玩的地理题
- **设置**：数据版本、许可归属、语言

## 构建

```bash
git clone <repo> && cd yuji
bash scripts/fetch-atlas.sh      # 数据不进 git，先装配（见 data/atlas.manifest.json）
./gradlew :androidApp:installDebug   # Android
open iosApp/Yuji.xcodeproj           # iOS（Xcode 26+）
```


## 许可

代码与自建数据 GPL-3.0；上游数据与第三方资产见 `NOTICE` 与 `THIRD_PARTY_LICENSES`。
本项目是第三方衍生作品，与任何同名机构无关。
