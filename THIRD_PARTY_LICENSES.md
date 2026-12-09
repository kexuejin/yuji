# 第三方组件与资产

本项目代码以 GPL-3.0 发布；下列组件按各自许可使用，均与 GPL-3.0 兼容。
新增依赖前先确认许可并更新本文件与 `NOTICE`。

## 运行库

| 组件 | 用途 | 许可 |
|---|---|---|
| Kotlin / kotlinx-coroutines / kotlinx-serialization | 语言与序列化 | Apache-2.0 |
| Compose Multiplatform (JetBrains) | UI | Apache-2.0 |
| KFlate (com.rafambn) | gzip 解压 | Apache-2.0 |
| compose-media-player (io.github.kdroidfilter) | 音频播放（Media3 / AVPlayer 后端） | MIT |
| AndroidContextProvider（同上，传递依赖） | 平台上下文 | MIT |
| Material3 window-size-class (dev.chrisbanes) | 自适应断点 | Apache-2.0 |
| Lucide 图标 | 界面图标 | ISC |
| Hearth (`io.github.kexuejin:hearth`，可选) | Rust/KMP Sans-IO AI 导游会话引擎（禁用时回退 `:atlasCore` 纯 Kotlin `AiSession`） | MIT OR Apache-2.0 |

## 字体

- `composeApp/src/commonMain/composeResources/font/lxgw_subset.ttf`
  是霞鹜文楷（LXGW WenKai，2021–2026 LXGW）的子集，**修改版**。
  保留字体名「霞鹜 / LXGW」；按 OFL-1.1 与上游附加许可，子集化用于 App 内嵌
  是允许的，但不得作为可安装的桌面字体再分发。
  许可全文：`licenses/OFL-1.1.txt`。上游：https://github.com/lxgw/LxgwWenKai

## 音频

- 古琴 5 首（流水、平沙落雁、阳关三叠、醉渔唱晚、酒狂）来自 Wikimedia
  Commons，标注为公有领域。**逐首的文件页、演奏者与录制年份仍待补录**；
  补录前不随包分发音频（见 DATA_PROVENANCE.md 的分发策略）。

## 地图底纹

- `relief_warped.webp` 由公开高程数据（SRTM/GMTED/ETOPO1，公有领域）渲染后
  做古地图风格处理，随项目以 GPL-3.0 提供。
