rootProject.name = "yuji"
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
        maven {
            url = uri("https://maven.aliyun.com/repository/google")
            content {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
            }
        }
        google {
            content {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
            }
        }
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // 共享静态 Maven 仓（kexuejin/maven-repo，GitHub Pages 托管，免登录、无 Maven Central 上传额度限制）；
        // 稳定大版本同步至 Maven Central，两处坐标一致。
        maven {
            name = "KexuejinMavenRepo"
            url = uri(
                providers.gradleProperty("yuji.mavenRepoUrl")
                    .orElse(providers.gradleProperty("yuji.hearthRepoUrl"))
                    .orNull
                    ?: "https://kexuejin.github.io/maven-repo",
            )
            content {
                includeGroup("io.github.kexuejin")
            }
        }
        mavenCentral()
        mavenLocal()
        maven {
            url = uri("https://maven.aliyun.com/repository/google")
            content {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
            }
        }
        google {
            content {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
            }
        }
    }
}

// 本地联调：传 -Pyuji.useLocalHearth=true 且同级存在 ../hearth 时直连源码，免手动 publishToMavenLocal
if (providers.gradleProperty("yuji.useLocalHearth").map { it.toBoolean() }.getOrElse(false)) {
    val localHearth = file("../hearth/bindings/hearth-kmp")
    if (localHearth.isDirectory) {
        includeBuild(localHearth)
    }
}

include(":atlasCore")
include(":composeApp")
include(":androidApp")
include(":baselineprofile")
