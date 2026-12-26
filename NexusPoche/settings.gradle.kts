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
        // sherpa-onnx (écoute et voix) n'est pas sur Maven : son auteur le publie sur Hugging Face, à une version figée ici.
        ivy {
            url = uri("https://huggingface.co/csukuangfj/sherpa-onnx-libs/resolve/da78432ea90a1fda33002e933825e3cbf3a5ac78/android/aar")
            patternLayout { artifact("[artifact]-[revision].[ext]") }
            metadataSources { artifact() }
            content { includeGroup("k2fsa") }
        }
    }
}

rootProject.name = "NexusPoche"
include(":app")
