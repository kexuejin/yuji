# App Store 上架清单

目标：iOS 版上架。分三块——许可、合规、工程。

## 1. 许可（已处理一半）

- [x] 本项目贡献者的 §7 商店例外：`LICENSE-EXCEPTION-APPSTORE.md`
- [x] 贡献者 CLA：`CONTRIBUTOR-LICENSE-AGREEMENT.md`（现在只有单人作者，越早越好）
- [ ] **上游书面许可（阻塞项）**：App 里 214 个快照与沿革数据来自
      `DeanChensj/jiangshan-map`（GPL-3.0）。商店分发会给接收者加额外限制，
      只有上游权利人能就这部分放弃追究。需要一封邮件/issue 回复，写明
      「允许含本项目数据的衍生作品经 App Store 分发，源码仍 GPL-3.0」。
      拿到后存进 `docs/legal/upstream-appstore-permission.md`。
- [x] 源码可得：商店描述里放仓库地址；Release 里放对应 tag 的源码包。

## 2. 中国区地图合规（未处理，可能是真正的墙）

- 历史疆域图在监管口径里属地图；《地图管理条例》要求测绘资质 + 审图号。
- 三条路：
  - **A. 中国区不上架**（最省事）：只上其他区；中国用户用 Web 版或自建。
  - B. 以「历史教育内容」申报，界面不出现现代国界/导航要素，尝试过审（不确定）。
  - C. 申请审图号（需要资质，个人基本不可行）。
- 决策前不要在中国区提交审核；被拒会留下记录。

## 3. 工程（已就绪）

- [x] 应用图标：`iosApp/Yuji/Assets.xcassets/AppIcon.appiconset`（1024 单尺寸）
- [x] 隐私清单：`iosApp/Yuji/PrivacyInfo.xcprivacy`（UserDefaults CA92.1）
- [x] 版本：`CFBundleShortVersionString 0.1.0` / `CFBundleVersion 1`
- [x] 加密声明：`ITSAppUsesNonExemptEncryption = false`
- [x] 深链 `yuji://` 注册
- [ ] 截图与预览：6.9"/6.5" 各 3–5 张（年谱、人物、寻址、设置）
- [ ] 隐私政策页面（无账号、无遥测时也要写「不收集」）
- [ ] 审核备注：说明是 GPL 开源项目、源码链接、数据来源与非官方身份
- [ ] 签名：Team ID 与描述文件（个人账号即可）
- [ ] 年龄分级：历史内容含战争事件，建议 9+/12+

## 审核时容易被问的三件事

1. **为什么 App 内有「数据更新」**：当前版本没有联网更新；若加，注明只下载
   公开数据包、不做用户追踪。
2. **地图资质**：准备好答案（中国区不上架 / 教育用途说明）。
3. **开源声明**：审核员可能要求证明 GPL 合规，附仓库链接与 LICENSE。
