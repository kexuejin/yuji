import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

// 发布签名：不落库。
// 优先读环境变量 YUJI_SIGNING_FILE 指向的 properties，
// 其次读仓库根目录的 signing.properties（已 gitignore）。STORE_FILE 相对该 properties 所在目录解析。
// 两者都没有时 release 产物不签名，构建仍可通过（便于先跑门禁）。
val skipSigning: Boolean = providers.environmentVariable("YUJI_SKIP_SIGNING")
    .map { it.toBoolean() }
    .orElse(false)
    .get()

val signingProperties: File? = if (skipSigning) null else listOfNotNull(
    providers.environmentVariable("YUJI_SIGNING_FILE").orNull?.let(::File),
    rootProject.file("signing.properties"),
).firstOrNull { it.isFile }

val signingValues: Map<String, String>? = signingProperties?.let { file ->
    val props = Properties().apply { file.inputStream().use { load(it) } }
    val storeName = props.getProperty("STORE_FILE") ?: props.getProperty("storeFile")
        ?: error("签名配置缺少 STORE_FILE：$file")
    val store = File(storeName).let { if (it.isAbsolute) it else File(file.parentFile, storeName) }
    check(store.isFile) { "签名文件不存在：$store（来自 $file）" }
    mapOf(
        "storeFile" to store.absolutePath,
        "storePassword" to (props.getProperty("STORE_PASSWORD") ?: props.getProperty("storePassword") ?: ""),
        "keyAlias" to (props.getProperty("KEY_ALIAS") ?: props.getProperty("keyAlias") ?: ""),
        "keyPassword" to (props.getProperty("KEY_PASSWORD") ?: props.getProperty("keyPassword") ?: ""),
    )
}

android {
    namespace = "app.yuji.atlas"
    compileSdk = libs.versions.android.compileSdk.get().toInt()
    defaultConfig {
        applicationId = "app.yuji.atlas"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 4
        versionName = "0.3.1"
    }
    signingConfigs {
        signingValues?.let { values ->
            create("release") {
                storeFile = File(values.getValue("storeFile"))
                storePassword = values["storePassword"]
                keyAlias = values["keyAlias"]
                keyPassword = values["keyPassword"]
            }
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (signingValues != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        // 基线档案（Baseline Profile）生成专用：与 release 行为一致，但用 debug 签名，
        // 让 :baselineprofile 测试模块能直接装到设备上采样（生成产物提交后由 release 使用）。
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            versionNameSuffix = "-benchmark"
        }
    }
    // 整包（解压 56MB / 压缩 15MB）只用于构建期门禁，运行期只读分片；不随 APK 分发。
    androidResources {
        // 整包只用于构建期门禁，不随 APK 分发（运行期只读分片）；音频随包内置，不能过滤。
        ignoreAssetsPattern = "atlas.json"
    }
    packaging {
        resources {
            // 数据只留一份：compose 插件已把 composeResources 拷进 assets/（AGP 会把 .gz 资源
            // 改名并读取时透明解压），APK 根目录那份 java-res 副本是同一批文件的重复（约 51MB），排掉。
            excludes += "composeResources/**"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(project(":composeApp"))
    implementation(libs.androidx.profileinstaller)
}
