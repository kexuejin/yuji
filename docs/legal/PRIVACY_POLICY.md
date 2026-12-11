# 隐私政策 · Privacy Policy

**生效日期 / Effective Date:** 2026-12-11

---

## 中文（简体）

**禹迹（Tracks of Yu）** 是一款离线优先的开源中国历史地图应用。我们尊重你的隐私，并遵循最小化原则：

1. **零账号、零遥测、零广告**
   - 本应用不需要注册或登录，不收集姓名、邮箱、设备标识符、精确位置、使用习惯或崩溃日志。
   - 不集成任何第三方广告 SDK 或数据分析统计 SDK。
2. **本地存储的数据**
   - 你的偏好设置（如语言、上次浏览年份、扩展包启停状态）仅保存在本机（Android `SharedPreferences` / iOS `UserDefaults`）。
   - 若你自行配置了 AI 历史导游的大模型 API Key，该密钥仅保存在本机安全存储区（Android Keystore / iOS Keychain），不会被上传到禹迹开发者的任何服务器。
3. **可选的网络请求（仅在你主动触发时）**
   - **扩展包在线更新 / 下载**：当你主动点击「检查更新」或安装扩展包时，应用会向你配置的公开数据包源（默认 GitHub Releases）发起只读下载请求并校验 SHA-256，不附带任何个人身份信息。
   - **AI 历史导游（BYOK）**：仅当你主动填写自己的大模型接口与 Key 并发起提问时，应用会直接向你填写的 API 服务商发送当前对话与本地史料引用片段。相关数据处理受你所选 API 服务商的隐私政策约束。
4. **开源与联系方式**
   - 本应用源代码以 GPL-3.0 协议公开于 [https://github.com/kexuejin/yuji](https://github.com/kexuejin/yuji)。如有隐私相关疑问，请通过仓库 Issues 或 `SECURITY.md` 中列出的方式联系。

---

## English

**Tracks of Yu (禹迹)** is an offline-first, open-source Chinese historical atlas app. We respect your privacy by design:

1. **No Accounts, No Telemetry, No Ads**
   - The app requires no account or sign-in and collects no personal information, device identifiers, location data, analytics, or crash telemetry.
   - No third-party advertising or analytics SDKs are included.
2. **On-Device Storage**
   - Preferences (such as language, last viewed year, and enabled/disabled expansion packs) are stored locally on your device (`SharedPreferences` on Android, `UserDefaults` on iOS).
   - If you choose to configure your own LLM API key for the optional AI Guide, it is stored solely in your device's secure storage (Android Keystore / iOS Keychain) and is never sent to the app's developers.
3. **Optional Network Requests (User-Initiated Only)**
   - **Expansion Pack Updates / Downloads**: When you manually check for updates or install a pack, the app downloads public data files from your configured catalog URL (default: GitHub Releases) and verifies SHA-256 checksums without transmitting personal data.
   - **AI Guide (Bring Your Own Key)**: Only when you explicitly configure an LLM endpoint and ask a question does the app send your prompt and local historical citations directly to your chosen provider. That traffic is governed by your chosen provider's privacy policy.
4. **Open Source & Contact**
   - Source code is available under GPL-3.0 at [https://github.com/kexuejin/yuji](https://github.com/kexuejin/yuji). For privacy questions, please open an issue or follow the contact instructions in `SECURITY.md`.
