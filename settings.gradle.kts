pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "BangniDraw"
include(":app")
include(":engine-core")
include(":engine-gl")
include(":desktop")

// The iOS app (ios/README.md). Kotlin/Native links Apple targets only on a
// Mac, so other hosts never see the module: Android and Linux builds stay
// independent of Xcode.
if (System.getProperty("os.name").startsWith("Mac")) include(":ios")
