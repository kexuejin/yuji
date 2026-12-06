plugins {
    // 独立的「测试模块」：不自带界面，只负责对 :androidApp 生成基准档案
    alias(libs.plugins.android.test)  // AGP 9 内置 Kotlin 支持，无需 kotlin-android 插件
}

// 基线档案（Baseline Profile）生成模块。
// 它把集成测试作为「自插桩」APK 装到设备上，驱动 :androidApp 的真实启动与地图交互，
// 用 ART 采到的热点规则生成 baseline-prof，构建时由 AGP 嵌进 release 包。
// 只在生成档案时使用，不参与日常构建（:baselineprofile:connectedBenchmarkAndroidTest）。
android {
    namespace = "app.yuji.atlas.baselineprofile"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    targetProjectPath = ":androidApp"
    // 设备上已经装了 release/androidTest 时不要互相覆盖
    experimentalProperties["android.experimental.self-instrumenting"] = true

    buildTypes {
        create("benchmark") {
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }
}

dependencies {
    implementation(libs.androidx.benchmark.macro.junit4)
    implementation(libs.junit)
    implementation("androidx.test.ext:junit:1.2.1")
    implementation("androidx.test.uiautomator:uiautomator:2.3.0")
}
