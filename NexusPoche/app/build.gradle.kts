import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Signature : par GitHub Actions, avec la même clé que Tableau de bord. Sans elle, clé d'essai.
val cle = System.getenv("TDB_KEYSTORE_FILE")?.takeIf { it.isNotBlank() }
val numero = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

android {
    namespace = "fr.rbb.nexuspoche"
    compileSdk = 35
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "fr.rbb.nexuspoche"
        minSdk = 26
        targetSdk = 35
        versionCode = numero
        versionName = "0.1.$numero"
        ndk {
            abiFilters += "arm64-v8a"
            // L'émulateur d'un PC : ./gradlew assembleDebug -PavecX86
            if (project.hasProperty("avecX86")) abiFilters += "x86_64"
        }
        externalNativeBuild {
            cmake {
                targets += "nexuspoche"
                arguments += listOf("-DANDROID_STL=c++_static", "-DCMAKE_BUILD_TYPE=Release")
                // Un exemplaire de llama.cpp déjà présent évite de le retélécharger.
                System.getenv("LLAMA_CPP")?.let { arguments += "-DFETCHCONTENT_SOURCE_DIR_LLAMA=$it" }
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    signingConfigs {
        if (cle != null) create("release") {
            storeFile = file(cle)
            storePassword = System.getenv("TDB_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("TDB_KEY_ALIAS")
            keyPassword = System.getenv("TDB_KEY_PASSWORD")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName(if (cle != null) "release" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // Captures d'écran (Paparazzi) : sources à part, ajoutées seulement avec -Pcaptures.
    if (project.hasProperty("captures")) sourceSets["test"].java.srcDir("src/captures/java")
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        jniLibs.excludes += listOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so")      // pour d'autres langages
    }
    testOptions.unitTests.all { t ->
        // Essai avec un vrai modèle sur un PC : voir README.md.
        for (nom in listOf("nexus.moteur", "nexus.modele", "nexus.voix", "nexus.sons", "nexus.fils")) System.getProperty(nom)?.let { v -> t.systemProperty(nom, v) }
        System.getProperty("nexus.sherpa")?.let { t.systemProperty("java.library.path", it) }
        t.testLogging { showStandardStreams = true }
    }
}

dependencies {
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.kotlinx.coroutines.android)
    implementation("k2fsa:sherpa-onnx:1.12.21@aar")
    testImplementation(libs.junit)
    testImplementation(libs.json)                   // le vrai org.json : celui du kit Android n'est qu'une coquille hors d'un téléphone
}

// Rien de cette bibliothèque n'est compilé si ce n'est pas exactement celle qui a été essayée.
val verifierSherpa by tasks.registering {
    val aar = configurations.detachedConfiguration(dependencies.create("k2fsa:sherpa-onnx:1.12.21@aar"))
    inputs.files(aar)
    doLast {
        val h = MessageDigest.getInstance("SHA-256").digest(aar.singleFile.readBytes()).joinToString("") { "%02x".format(it) }
        check(h == "4ce353cda9ab9e4c2e398dfd45aeb43cca1b5f97279051d354ebcdbd043e74ef") { "sherpa-onnx : empreinte inattendue $h" }
    }
}
tasks.named("preBuild") { dependsOn(verifierSherpa) }

if (project.hasProperty("captures")) apply(plugin = "app.cash.paparazzi")
