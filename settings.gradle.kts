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
        // Only for sherpa-onnx, which finds where speech starts and ends.
        maven("https://jitpack.io") { content { includeGroup("com.github.k2-fsa") } }
    }
}

rootProject.name = "Tapprentice"
include(":shared")
include(":androidApp")
