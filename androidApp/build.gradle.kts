import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

// 发布签名：不落库。
// 优先读环境变量 YUJI_SIGNING_FILE 指向的 properties（可复用 kapp-lib 的 .keystore/kapp.properties），
// 其次读仓库根目录的 signing.properties（已 gitignore）。STORE_FILE 相对该 properties 所在目录解析。
// 两者都没有时 release 产物不签名，构建仍可通过（便于先跑门禁）。
val signingProperties: File? = listOfNotNull(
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
        versionCode = 2
        versionName = "0.2.0"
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
            if (signingValues != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    // 整包（解压 56MB / 压缩 15MB）只用于构建期门禁，运行期只读分片；不随 APK 分发。
    androidResources {
        // 整包只用于构建期门禁，不随 APK 分发（运行期只读分片）
        ignoreAssetsPattern = "atlas.json"
    }
    packaging {
        resources {
            excludes += "composeResources/**/files/atlas/atlas.json.gz"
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
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("org.jetbrains.compose.ui:ui-tooling-preview:1.9.3")
    debugImplementation("org.jetbrains.compose.ui:ui-tooling:1.9.3")
    implementation(project(":composeApp"))
}
