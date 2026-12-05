# 发布流程

## 版本

- Android：`androidApp/build.gradle.kts` 的 `versionCode` / `versionName`
- iOS：`iosApp/Yuji.xcodeproj` 的 `CURRENT_PROJECT_VERSION` / `MARKETING_VERSION`
- Git：`git tag -a vX.Y.Z -m "..."`，推 tag 后在 GitHub 建 Release

## 数据与音频资产（不进 git）

```bash
# 数据包：214 段拆片 + 图层 + 知识层（约 51 MB）
python3 tools/release-data.py pack \
  --bundle composeApp/src/commonMain/composeResources/files/atlas \
  --version data-v1 --out dist
# 产出 dist/atlas-data-v1.zip 与 dist/atlas-data-v1.manifest.json（逐文件 sha256）

# 古琴音频（5 首 public domain，约 19 MB）
# 来源逐首见 DATA_PROVENANCE.md
```

发布：`gh release create vX.Y.Z dist/atlas-data-v1.zip dist/atlas-data-v1.manifest.json dist/yuji-audio-v1.zip`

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

## CI

- push / PR：`.github/workflows/ci.yml` → jvmTest、assembleDebug、ingest 单测、发布包自测
- 数据门禁：仓库 Variables 配 `ATLAS_URL`（数据包下载地址）才会真跑；未配时输出 `::notice:: SKIP（未验证，不等于通过）`
- golden / 性能门禁需要真机，只在本地 `scripts/accept.sh` 跑（无设备时 SKIP）

## 发布前检查

```bash
bash scripts/accept.sh            # 11 项门禁全 PASS 或写明 SKIP 原因
git status                        # 工作区干净
```

## 已知阻塞（对外发布前解决）

- 上游 DeanChensj 的 App Store 书面许可（`LICENSE-EXCEPTION-APPSTORE.md` 只能覆盖本项目版权）
- 中国区上架需审图号（建议中国区不上架）
