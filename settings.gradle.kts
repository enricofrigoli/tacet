pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
        // Tinfoil publishes only here. Nothing else may come from JitPack.
        exclusiveContent {
            forRepository { maven("https://jitpack.io") }
            filter {
                includeModule("com.github.tinfoilsh.tinfoil-kotlin", "tinfoil")
                includeModule("com.github.tinfoilsh", "encrypted-http-body-protocol")
            }
        }
    }
}

rootProject.name = "tacet"
include(":app")
