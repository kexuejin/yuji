@file:OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
}

compose.resources {
    packageOfResClass = "app.yuji.atlas.generated.resources"
}

// Hearth Rust/KMP 导游引擎开关：默认开启；设 -Pyuji.enableHearth=false（或 YUJI_ENABLE_HEARTH=false）
// 可零外部原生依赖构建，自动回退到 :atlasCore 纯 Kotlin AiOrchestrator + AiSession。
val enableHearth: Boolean = providers.gradleProperty("yuji.enableHearth")
    .orElse(providers.environmentVariable("YUJI_ENABLE_HEARTH"))
    .map { it.toBoolean() }
    .orElse(true)
    .get()

// App Store 瘦身构建开关：设 -Pyuji.appStoreSlim=true（或 YUJI_APPSTORE_SLIM=true）时，
// 剔除上游第三方 GPL-3.0 数据分片（snapshots/layers/lore/event_sources/atlas.json.gz），
// 仅随包内置自有代码、字体、UI 词条、自有扩展包与公版古琴音频，由用户启动后按需拉取基础包。
val appStoreSlim: Boolean = providers.gradleProperty("yuji.appStoreSlim")
    .orElse(providers.environmentVariable("YUJI_APPSTORE_SLIM"))
    .map { it.toBoolean() }
    .orElse(false)
    .get()

if (appStoreSlim) {
    tasks.withType(org.gradle.api.tasks.AbstractCopyTask::class.java).configureEach {
        if (name.contains("Resource", ignoreCase = true)) {
            exclude(
                "**/files/atlas/snapshots/**",
                "**/files/atlas/layers/**",
                "**/files/atlas/lore.json.gz",
                "**/files/atlas/atlas.json.gz",
                "**/files/atlas/event_sources.json",
                "**/files/atlas/manifest_split.json",
            )
        }
    }
}

kotlin {
    jvm()  // 供 commonTest 在 JVM 上跑单测（引擎逻辑验证）

    androidLibrary {
        namespace = "app.yuji.atlas.shared"  // 与 androidApp 的 applicationId 区分，避免 manifest merger 冲突
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        androidResources.enable = true
        withJava()
    }

    // 仅 Apple Silicon：真机 arm64 + 模拟器 arm64。iosX64（Intel Mac 模拟器）用不到，
    // 且 composemediaplayer-audio 不提供 iosX64 产物——声明它会让依赖解析失败。
    listOf(
        iosArm64(),
        iosSimulatorArm64(),
    ).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = "YujiKit"  // 与 iOS app target 名区分，避免 Swift import 同名冲突
            // review 验证修复：必须是动态 framework。isStatic=true 产出的是 ar 静态归档，
            // 无法作为 embedded framework 装进 iOS App（install 报 "Failed to iterate on macho slices"）
            isStatic = false
        }
    }

    sourceSets {
        commonMain {
            if (enableHearth) {
                kotlin.srcDir("src/hearthMain/kotlin")
            } else {
                kotlin.exclude("**/HearthGuideBridge.kt")
                kotlin.srcDir("src/noHearthMain/kotlin")
            }
            dependencies {
                api(projects.atlasCore)
                implementation(libs.compose.runtime)
                implementation(libs.compose.foundation)
                implementation(libs.compose.material3)
                implementation(libs.compose.ui)
                implementation(libs.compose.backhandler)
                implementation(libs.compose.animation)
                implementation(libs.compose.components.resources)
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kflate)
                implementation(libs.compose.media.player)
                implementation(libs.windowsizeclass)
                implementation(libs.lucide.icons)
                if (enableHearth) {
                    implementation(libs.hearth)
                }
            }
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
        jvmTest {
            if (!enableHearth) {
                kotlin.exclude("**/HearthYujiIntegrationTest.kt")
            }
            dependencies {
                implementation(compose.uiTest)
                implementation(compose.desktop.currentOs)
            }
        }
    }
}

// 真实数据包解析测试需要较大堆（56MB JSON → 全量对象树）
tasks.named<org.gradle.api.tasks.testing.Test>("jvmTest") {
    maxHeapSize = "2g"
    // 把 committed 数据分片目录传给测试，避免工作目录猜测；
    // 不依赖 data/baseline（整包不入库，CI 上不存在）。
    systemProperty("yuji.prefs.memory", "true")
    systemProperty(
        "jsmap.shards",
        project.file("src/commonMain/composeResources/files/atlas/snapshots").absolutePath,
    )
    if (enableHearth) {
        val hearthHostLib = rootProject.file("../hearth/bindings/hearth-kmp/build/native/host")
        if (hearthHostLib.isDirectory) {
            systemProperty("jna.library.path", hearthHostLib.absolutePath)
        }
    }
}
