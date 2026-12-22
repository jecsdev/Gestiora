import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.impl.VariantOutputImpl
import java.io.StringReader
import java.util.Properties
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

val gestioraProperties = Properties()
providers.fileContents(rootProject.layout.projectDirectory.file("gestiora.properties"))
    .asText.orNull?.let { gestioraProperties.load(StringReader(it)) }

fun gestioraSetting(key: String, legacyKey: String? = null): String? =
    providers.gradleProperty("gestiora.$key").orNull
        ?: gestioraProperties.getProperty("gestiora.$key")
        ?: legacyKey?.let { providers.gradleProperty("gestiora.$it").orNull }

fun com.android.build.api.dsl.ApplicationProductFlavor.premiumBackend(
    profile: String,
    environment: String,
    defaultOrigin: String,
) {
    fun setting(key: String, fallback: String = ""): String {
        val legacyKey = "sandbox.$key".takeIf {
            environment == "sandbox" && (profile != "debug" || key != "checkout")
        }
        return gestioraSetting("$profile.$key", legacyKey) ?: fallback
    }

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
    val checkout = setting("checkout").toBooleanStrictOrNull() == true
    buildConfigField("boolean", "PREMIUM_CHECKOUT", checkout.toString())
    buildConfigField("boolean", "PREMIUM_MANAGEMENT", (setting("management", checkout.toString()).toBooleanStrictOrNull() == true).toString())
}

val enableLicenseTest = gestioraSetting("enableLicenseTestVariant") == "true"

android {
    namespace = "com.jecsdev.gestiora"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.jecsdev.gestiora"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = libs.versions.android.versionCode.get().toInt()
        buildConfigField("boolean", "PREMIUM_INTEGRITY_DIAGNOSTICS", "false")
        versionName = libs.versions.android.versionName.get()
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
            premiumBackend("production", "production", "https://api.gestiora.jecsdev.com")
        }
        create("licenseTest") {
            dimension = "distribution"
            versionNameSuffix = "-license-test"
            if (gestioraSetting("licenseTest.diagnosticVersionCode") == libs.versions.android.versionCode.get()) {
                buildConfigField("boolean", "PREMIUM_INTEGRITY_DIAGNOSTICS", "true")
            }
            premiumBackend("licenseTest", "sandbox", "")
        }
        create("internal") {
            dimension = "distribution"
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            premiumBackend("debug", "sandbox", "")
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

abstract class NameBundle : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val sourceBundle: RegularFileProperty

    @get:OutputFile
    abstract val namedBundle: RegularFileProperty

    @TaskAction
    fun copyBundle() {
        sourceBundle.get().asFile.copyTo(namedBundle.get().asFile, overwrite = true)
    }
}

androidComponents {
    onVariants { variant ->
        val flavor = variant.productFlavors.single { it.first == "distribution" }.second
        val variantName = variant.name
        val taskSuffix = variantName.replaceFirstChar { it.uppercaseChar() }
        // Use the base version because the flavor already identifies debug and license tests.
        val version = libs.versions.android.versionName.get()
        val code = libs.versions.android.versionCode.get()
        val baseName = "Gestiora-$flavor-${variant.buildType}-v$version-$code"

        // AGP 9.1 exposes the APK filename only on its output implementation.
        (variant.outputs.single() as VariantOutputImpl).outputFileName.set("$baseName.apk")

        // Let AGP resolve the final destination, including Android Studio's signing wizard.
        val nameBundle = tasks.register<NameBundle>("name${taskSuffix}Bundle") {
            // With an IDE destination, the APK task owns the directory shared by both formats.
            mustRunAfter("package$taskSuffix")
        }
        variant.artifacts.use(nameBundle)
            .wiredWithFiles(NameBundle::sourceBundle, NameBundle::namedBundle)
            .withName("$baseName.aab")
            .toTransform(SingleArtifact.BUNDLE)

        // Keep the existing export paths for CI.
        fun exportArtifact(extension: String, source: Provider<*>, lifecycle: String) {
            val export = tasks.register<Sync>("export$taskSuffix${extension.uppercase()}") {
                from(source)
                include("$baseName.$extension")
                into(layout.buildDirectory.dir("outputs/named/$variantName/$extension"))
            }
            tasks.matching { it.name == "$lifecycle$taskSuffix" }.configureEach {
                dependsOn(export)
            }
        }

        exportArtifact("apk", variant.artifacts.get(SingleArtifact.APK), "assemble")
        exportArtifact("aab", variant.artifacts.get(SingleArtifact.BUNDLE), "bundle")
    }

    beforeVariants { variant ->
        val distribution = variant.productFlavors.single { it.first == "distribution" }.second
        variant.enable = when (distribution) {
            "internal" -> variant.buildType == "debug"
            "licenseTest" -> enableLicenseTest && variant.buildType == "release"
            else -> variant.buildType == "release"
        }
    }
}
