# 发布流程

## 版本

- Android：`androidApp/build.gradle.kts` 的 `versionCode` / `versionName`
- iOS：`iosApp/Yuji.xcodeproj` 的 `CURRENT_PROJECT_VERSION` / `MARKETING_VERSION`
- Git：`git tag -a vX.Y.Z -m "..."`，推 tag 后在 GitHub 建 Release

## 数据资产（不进 git）

```bash
# 数据包：223 段拆片 + 图层 + 知识层 + 地形瓦片 + 古琴 5 曲（约 56.7 MB / 549 文件，含音频）
python3 tools/release-data.py pack \
  --bundle composeApp/src/commonMain/composeResources/files/atlas \
  --version data-v1 --out dist
# 产出 dist/atlas-data-v1.zip 与 dist/atlas-data-v1.manifest.json（逐文件 sha256）
```

发布：`gh release create vX.Y.Z dist/atlas-data-v1.zip dist/atlas-data-v1.manifest.json`

> 古琴 5 曲随数据包发布、随 APK 内置：上游 mp3 转码为 48k 单声道 m4a（合计约 10.2MB，
> 见 `tools/build-data/transcode-audio.sh`），离线可播；音频仍不进 git（AGENTS.md 第 4 条）。
> 发布 workflow 构建发布包前会跑 `fetch-atlas.sh` 装配数据（需要仓库 Variable `ATLAS_URL`），
> 并校验 APK 里确有 `files/atlas/audio/*.m4a`。来源见 `DATA_PROVENANCE.md`。

## 扩展包目录（在线更新入口，可选）

设置页「检查更新」默认拉
`https://github.com/kexuejin/yuji/releases/latest/download/packs-catalog.json`。
该资产不随仓库分发，需要发布时生成并上传：

```bash
# 打包已审校草稿，同时生成远端目录（manifestSha256 由脚本按实际清单计算）
python3 tools/build-data/build_packs.py \
  --drafts-root data/drafts \
  --packs-root dist/packs \
  --emit-catalog dist/packs-catalog.json \
  --base-url https://github.com/kexuejin/yuji/releases/download/vX.Y.Z/packs
```

把 `dist/packs-catalog.json` 和各包目录一起作为 Release 资产上传；客户端安装前会校验
`manifestSha256` 与逐文件 sha256，同 id 且版本更高的包才会显示「更新」。没有上传时
「检查更新」会报 `HTTP 404`（这是预期：目录尚未发布，不是客户端错误）。


## Android 签名与 APK

签名材料**不入库**（`.gitignore` 已排除 `signing.properties`、`*.jks`、`*.keystore`）。构建时按顺序查找：

1. 环境变量 `YUJI_SIGNING_FILE` 指向的 properties（可复用 kapp-lib 的 `.keystore/kapp.properties`，字段 `STORE_FILE` / `STORE_PASSWORD` / `KEY_ALIAS` / `KEY_PASSWORD`，`STORE_FILE` 相对该文件所在目录解析）；
2. 仓库根目录的 `signing.properties`（同样字段，小写亦可）。

```bash
YUJI_SIGNING_FILE=../kapp-lib/.keystore/kapp.properties \
  ./gradlew :androidApp:assembleRelease
# 产物：androidApp/build/outputs/apk/release/androidApp-release.apk
# 校验：$ANDROID_HOME/build-tools/<ver>/apksigner verify --print-certs <apk>
```

没有签名配置时 release 产物不签名（构建不失败，但不能安装/上架）；CI 不持有发布密钥，只在本地或受保护的发布流水线签名。

APK 不包含整包 `atlas.json(.gz)`（构建期门禁用，运行期只读分片），由 `androidResources.ignoreAssetsPattern` 与 `packaging.resources.excludes` 排除；安装后首次启动只读 `snapshots/`、`layers/` 与文本层。

## GitHub Actions 自动发布

`.github/workflows/release.yml` 在推送 `v*` 标签时自动完成：单测 → 签名 → 构建 APK → 打运行期数据包 → 创建 Release 并上传资产（含 `SHA256SUMS`）。也可在 Actions 页手动 `Run workflow`，默认 `dry_run=true`（不上传 Release，只留构建产物）。

### 仓库 Secret（缺任何一个都会 fail closed，不产出未签名 APK）

| Secret | 内容 |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | `base64 -i <keystore>.jks \| pbcopy` 的结果 |
| `ANDROID_KEYSTORE_PASSWORD` | keystore 口令 |
| `ANDROID_KEY_ALIAS` | key alias |
| `ANDROID_KEY_PASSWORD` | key 口令 |

推荐用脚本一次写完（本机运行，密钥只在本机内存与 gh 的 TLS 连接里出现，不落盘、不进 git；可在任意目录运行——脚本会按自身位置定位仓库和 keystore）：

```bash
scripts/set-signing-secrets.sh                  # 交互式：自动找 keystore，没找到会提示路径
scripts/set-signing-secrets.sh --dry-run        # 只检查，不写任何 Secret
scripts/set-signing-secrets.sh --verify-only    # 看远端已有哪些 Secret
```

脚本会顺带生成本地 `signing.properties`（已 gitignore，权限 600），让 `assembleRelease` 在命令行也能签名；加 `--no-properties` 可跳过。

也可以手工逐条写：

```bash
gh secret set ANDROID_KEYSTORE_BASE64 < <(base64 -i ../kapp-lib/.keystore/kapp.jks | tr -d '\n')
gh secret set ANDROID_KEYSTORE_PASSWORD
gh secret set ANDROID_KEY_ALIAS
gh secret set ANDROID_KEY_PASSWORD
```

> 为什么这一步必须由人来做：AI 代理侧的安全网对 keystore/私钥类路径有硬 deny 规则（连在命令里出现路径都会被整条拦下），这是有意的设计，不是缺权限。脚本因此设计为“在本机跑、值不出本机”。

### 发布步骤

```bash
# 1) 先改版本号（androidApp versionCode/versionName、iOS MARKETING_VERSION）
git commit -am "chore(release): 0.3.0"
git tag -a v0.3.0 -m "禹迹 0.3.0" && git push origin main v0.3.0
# 2) Actions 自动构建并创建 Release；完成后检查资产与 SHA256SUMS
```

数据包说明：CI 产出的是**运行期包**（不含 56MB 整包 `atlas.json.gz`），App 只需分片；构建期门禁用的整包仍由维护者本地 `scripts/fetch-atlas.sh` 装配。iOS 构建不在 CI（需要 macOS runner），目前仍本地出包。

## CI

- push / PR：`.github/workflows/ci.yml` → jvmTest、assembleDebug、ingest 单测、发布包自测
- 数据门禁：仓库 Variables 配 `ATLAS_URL`（数据包下载地址）才会真跑；未配时输出 `::notice:: SKIP（未验证，不等于通过）`
- golden / 性能门禁需要真机，只在本地 `scripts/accept.sh` 跑（无设备时 SKIP）；平板 golden 另需 `TABLET_SERIAL` 指定录基线时的测试设备（`--fresh` 会清应用数据，别指向日常用机）

## 发布前检查

```bash
bash scripts/accept.sh            # 各项门禁全 PASS 或写明 SKIP 原因
git status                        # 工作区干净
```

## 已知阻塞（对外发布前解决）

- 剩余第三方上游版权边界：`DeanChensj` 个人独立版权部分的 App Store §7 例外已取得（见 `docs/legal/upstream-appstore-permission.md`），但仍未覆盖 `aourednik/historical-basemaps` 及 `jiangshan-map` 非 CLA 社区贡献者；在 IPA 剥离上游 GPL 数据或解决授权前，勿将含上游数据包的构建上架 App Store
- 中国区上架需审图号（建议中国区不上架）
