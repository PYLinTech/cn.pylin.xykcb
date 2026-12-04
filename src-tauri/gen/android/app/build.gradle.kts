@file:Suppress("DEPRECATION")
import groovy.json.JsonSlurper
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("rust")
}

val tauriProperties = Properties().apply {
    val propFile = file("tauri.properties")
    if (propFile.exists()) {
        propFile.inputStream().use { load(it) }
    }
}

@Suppress("UNCHECKED_CAST")
val tauriConfig = providers.fileContents(
    layout.projectDirectory.file("../../../tauri.conf.json")
).asText.orNull
    ?.let { JsonSlurper().parseText(it) as? Map<String, Any?> }
    .orEmpty()
@Suppress("UNCHECKED_CAST")
val tauriAndroidBundle = (tauriConfig["bundle"] as? Map<String, Any?>)
    ?.get("android") as? Map<String, Any?>
val appVersionName = (tauriConfig["version"] as? String)?.takeIf { it.isNotBlank() }
    ?: tauriProperties.getProperty("tauri.android.versionName")
    ?: error("Missing version in tauri.conf.json")
val appVersionCode = (tauriAndroidBundle?.get("versionCode") as? Number)?.toInt()
    ?: tauriProperties.getProperty("tauri.android.versionCode")?.toIntOrNull()
    ?: error("Missing bundle.android.versionCode in tauri.conf.json")

val releaseKeystoreProperties = Properties().apply {
    val propFile = file("keystore.properties")
    if (propFile.isFile) {
        propFile.inputStream().use { load(it) }
    }
}
val releaseKeystoreFile = releaseKeystoreProperties.getProperty("storeFile")
    ?.takeIf { it.isNotBlank() }
    ?.let { file(it) }
    ?.takeIf { it.isFile }

android {
    compileSdk = 36
    namespace = "cn.pylin.xykcb"
    defaultConfig {
        manifestPlaceholders["usesCleartextTraffic"] = "false"
        applicationId = "cn.pylin.xykcb"
        minSdk = 24
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
        buildConfigField("String", "APP_URL", "\"https://xykcb.pylin.cn/\"")
        buildConfigField("String", "UPDATE_API_URL", "\"https://api.pylin.cn/xykcb_config.json\"")
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }
    androidResources {
        localeFilters.addAll(listOf("zh", "en", "fr", "ru", "es", "ar"))
    }
    signingConfigs {
        if (releaseKeystoreProperties.isNotEmpty() && releaseKeystoreFile != null) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = releaseKeystoreProperties.getProperty("storePassword")
                keyAlias = releaseKeystoreProperties.getProperty("keyAlias")
                keyPassword = releaseKeystoreProperties.getProperty("keyPassword")
            }
        }
    }
    packaging {
        jniLibs.useLegacyPackaging = true
        resources.excludes += setOf(
            "META-INF/*.kotlin_module",
            "META-INF/*.version",
            "META-INF/{AL2.0,LGPL2.1}",
            "META-INF/LICENSE*",
            "META-INF/NOTICE*",
            "META-INF/DEPENDENCIES",
            "META-INF/androidx/**",
            "META-INF/FastDoubleParser-*",
            "DebugProbesKt.bin",
            "kotlin-tooling-metadata.json",
        )
    }
    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".debug"
        }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfigs.findByName("release")?.let { signingConfig = it }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                *fileTree(".") {
                    include("**/*.pro")
                    exclude("build/**")
                }.files.toTypedArray()
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
    lint {
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
    }
}

rust {
    rootDirRel = "../../../"
}

dependencies {
    implementation("androidx.webkit:webkit:1.14.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation(platform("androidx.compose:compose-bom:2025.05.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

apply(from = file("tauri.build.gradle.kts"))
