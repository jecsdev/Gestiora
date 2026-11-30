import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
    }
}
dependencies {
    implementation(project(":shared:presentation:ui"))
    implementation(project(":shared:core:di"))
    implementation(project(":shared:core:common"))
    implementation(project(":shared:domain:models"))
    implementation(project(":shared:domain:repository"))
    implementation(project(":shared:data:datasources"))
    implementation(project(":shared:data:datasources-core"))
    implementation(project(":shared:data:repository"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.compose.material3)
    implementation(libs.compose.foundation)
    implementation(libs.bouncycastle.provider)
    implementation(libs.google.play.billing)
    implementation(libs.google.play.integrity)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.junit)

    implementation(libs.androidx.activity.compose)
    implementation(libs.koin.core)

    implementation(libs.compose.uiToolingPreview)
    debugImplementation(libs.compose.uiTooling)
}

fun com.android.build.api.dsl.ApplicationProductFlavor.premiumBackend(environment: String, defaultOrigin: String) {
    fun setting(key: String, fallback: String = ""): String =
        providers.gradleProperty("gestiora.$environment.$key").orElse(fallback).get()

    fun stringField(name: String, value: String) {
        val escaped = value.replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\r", "\\r").replace("\n", "\\n")
        buildConfigField("String", name, "\"$escaped\"")
    }

    stringField("PREMIUM_ORIGIN", setting("origin", defaultOrigin))
    stringField("PREMIUM_ENVIRONMENT", environment)
    stringField("PREMIUM_ISSUER", setting("issuer"))
    stringField("PREMIUM_AUDIENCE", setting("audience", "com.jecsdev.gestiora"))
    stringField("PREMIUM_PUBLIC_KEYS", setting("publicKeys"))
    buildConfigField("long", "PREMIUM_PROJECT_NUMBER", "${setting("projectNumber").toLongOrNull() ?: 0}L")
    buildConfigField("boolean", "PREMIUM_REMOTE", (setting("remote").toBooleanStrictOrNull() == true).toString())
    buildConfigField("boolean", "PREMIUM_CHECKOUT", (setting("checkout").toBooleanStrictOrNull() == true).toString())
}

val enableLicenseTest = providers.gradleProperty("gestiora.enableLicenseTestVariant").orElse("false").map { it == "true" }

android {
    namespace = "com.jecsdev.gestiora"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.jecsdev.gestiora"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 2
        versionName = "1.0"
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    flavorDimensions += "distribution"
    productFlavors {
        create("production") {
            dimension = "distribution"
            premiumBackend("production", "https://api.gestiora.jecsdev.com")
        }
        create("licenseTest") {
            dimension = "distribution"
            versionNameSuffix = "-license-test"
            premiumBackend("sandbox", "")
        }
        create("internal") {
            dimension = "distribution"
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            premiumBackend("sandbox", "")
        }
    }
    // Both Play variants have the same package, and both compile the real, preview-free entry points.
    sourceSets.named("licenseTest") { kotlin.directories.add("src/production/kotlin") }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

androidComponents {
    beforeVariants { variant ->
        val distribution = variant.productFlavors.single { it.first == "distribution" }.second
        variant.enable = when (distribution) {
            "internal" -> variant.buildType == "debug"
            "licenseTest" -> enableLicenseTest.get() && variant.buildType == "release"
            else -> variant.buildType == "release"
        }
    }
}

dependencies {
    add("internalImplementation", libs.google.mobile.ads)
    add("internalImplementation", libs.google.ump)
}
