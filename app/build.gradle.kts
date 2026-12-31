import java.util.Properties

plugins {
    alias(libs.plugins.agp.app)
}

val localProperties = Properties().apply {
    rootProject.file("local.properties")
        .takeIf { it.exists() }
        ?.inputStream()
        ?.use { load(it) }
}

fun localProperty(name: String): String? =
    localProperties.getProperty(name)?.takeIf { it.isNotBlank() }

fun String.escapeBuildConfig(): String =
    replace("\\", "\\\\").replace("\"", "\\\"")

val hasSigningConfig = localProperty("androidStoreFile") != null
val googleOAuthClientId = (localProperty("googleOAuthClientId") ?: "").escapeBuildConfig()
val googleOAuthClientSecret = (localProperty("googleOAuthClientSecret") ?: "").escapeBuildConfig()

android {
    namespace = "icu.nullptr.polyglot"

    defaultConfig {
        applicationId = "io.github.xlhsy.polysub"
        versionCode = 111
        versionName = "1.1.1"
        minSdk = 28
        targetSdk = 37
        compileSdk = 37
        buildConfigField("String", "GOOGLE_OAUTH_CLIENT_ID", "\"$googleOAuthClientId\"")
        buildConfigField("String", "GOOGLE_OAUTH_CLIENT_SECRET", "\"$googleOAuthClientSecret\"")
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        if (hasSigningConfig) {
            create("release") {
                storeFile = file(localProperty("androidStoreFile")!!)
                storePassword = localProperty("androidStorePassword")
                keyAlias = localProperty("androidKeyAlias")
                keyPassword = localProperty("androidKeyPassword")
            }
        }
    }

    buildTypes {
        if (hasSigningConfig) {
            all {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    compileOnly(libs.libxposed.api)
    implementation(libs.dexkit)
    implementation(libs.gson)
    implementation(libs.mmkv)
    implementation(libs.play.services.auth)
    testImplementation("junit:junit:4.13.2")
}
