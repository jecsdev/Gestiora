import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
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
    testImplementation(libs.junit)

    implementation(libs.androidx.activity.compose)
    implementation(libs.koin.core)

    implementation(libs.compose.uiToolingPreview)
    debugImplementation(libs.compose.uiTooling)
}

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
        create("production") { dimension = "distribution" }
        create("internal") {
            dimension = "distribution"
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }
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
    }
}

androidComponents {
    beforeVariants { variant ->
        val isInternal = variant.productFlavors.any { it == ("distribution" to "internal") }
        variant.enable = if (isInternal) variant.buildType == "debug" else variant.buildType == "release"
    }
}

dependencies {
    add("internalImplementation", libs.google.mobile.ads)
    add("internalImplementation", libs.google.ump)
}
