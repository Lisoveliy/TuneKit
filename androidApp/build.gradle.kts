import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.ktlint)
}

val appVersionBase = "v0.1.1"
val gitCommitHash = runCatching {
    providers.exec {
        commandLine("git", "rev-parse", "--short=7", "HEAD")
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim()
}.getOrDefault("").ifEmpty { "unknown" }
val gitDirty = runCatching {
    providers.exec {
        commandLine("git", "status", "--porcelain")
        isIgnoreExitValue = true
    }.standardOutput.asText.get().isNotBlank()
}.getOrDefault(false)
val appVersionName = buildString {
    append(appVersionBase)
    append('-')
    append(gitCommitHash)
    if (gitDirty) append("-dirty")
}
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) {
        file.inputStream().use(::load)
    }
}
val releaseStoreFile = localProperties.getProperty("tunekit.release.storeFile")
val hasReleaseSigning = !releaseStoreFile.isNullOrBlank()

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
    }
}
dependencies {
    implementation(project(":shared"))

    implementation(libs.androidx.activity.compose)

    implementation(libs.compose.uiToolingPreview)
    debugImplementation(libs.compose.uiTooling)
}

androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            val variantOutput = output as? com.android.build.api.variant.impl.VariantOutputImpl ?: return@forEach
            variantOutput.outputFileName.set("TuneKit-$appVersionName-${variant.name}.apk")
        }
    }
}

android {
    namespace = "org.lisdev.tunekit"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "org.lisdev.tunekit"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 2
        versionName = appVersionName
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(releaseStoreFile!!)
                storePassword = localProperties.getProperty("tunekit.release.storePassword")
                keyAlias = localProperties.getProperty("tunekit.release.keyAlias")
                keyPassword = localProperties.getProperty("tunekit.release.keyPassword")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}

ktlint {
    version.set(libs.versions.ktlint.get())
    filter {
        exclude { element -> element.relativePath.pathString.contains("generated") }
    }
}
