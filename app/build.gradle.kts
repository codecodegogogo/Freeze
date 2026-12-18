plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

// Unit tests can opt out before any release credential file is resolved or read.
val skipReleaseSigning = providers.gradleProperty("skipReleaseSigning")
    .map { it.toBooleanStrict() }
    .getOrElse(false)
val useDefaultDebugReleaseSigning = providers.gradleProperty("useDefaultDebugReleaseSigning")
    .map { it.toBooleanStrict() }
    .getOrElse(false)

android {
    val signingProps = if (skipReleaseSigning || useDefaultDebugReleaseSigning) {
        null
    } else {
        file("../signing.properties")
    }
    val commitHash = providers.exec {
        workingDir = rootDir
        commandLine = "git rev-parse --short HEAD".split(" ")
    }.standardOutput.asText.get().trim()
    val commitSubject = providers.exec {
        workingDir = rootDir
        commandLine = "git log -1 --pretty=%s".split(" ")
    }.standardOutput.asText.get().trim()

    namespace = "com.aistra.hail"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.aistra.calendar"
        minSdk = 24
        targetSdk = 36
        versionCode = 20805
        versionName = "2.8.5"
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-g$commitHash"
            if (skipReleaseSigning) signingConfig = null
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (!commitSubject.startsWith("[release]")) versionNameSuffix = "-g$commitHash"
            signingConfig = if (useDefaultDebugReleaseSigning) {
                signingConfigs.getByName("debug")
            } else if (skipReleaseSigning) {
                null
            } else if (signingProps != null && signingProps.exists()) {
                val props = `java.util`.Properties().apply { load(signingProps.reader()) }
                signingConfigs.create("release") {
                    storeFile = file(props.getProperty("storeFile"))
                    storePassword = props.getProperty("storePassword")
                    keyAlias = props.getProperty("keyAlias")
                    keyPassword = props.getProperty("keyPassword")
                }
            } else signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro"
            )
        }
    }
    androidResources {
        generateLocaleConfig = true
        // Do not compress the dex files, so the apk can be imported as a privileged app
        noCompress += "dex"
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    testOptions {
        unitTests.all {
            // Gradle's --offline does not otherwise stop Robolectric's own resolver.
            if (gradle.startParameter.isOffline) {
                it.systemProperty("robolectric.offline", "true")
            }
            providers.gradleProperty("robolectricDependencyDir").orNull?.let { directory ->
                it.systemProperty("robolectric.dependency.dir", directory)
            }
        }
    }
}
androidComponents {
    onVariants { variant ->
        variant.outputs.forEach {
            if (it is com.android.build.api.variant.impl.VariantOutputImpl) {
                val debugSigningSuffix = if (useDefaultDebugReleaseSigning && variant.buildType == "release") "-debug-signed" else ""
                it.outputFileName = "Calendar-v${it.versionName.get()}$debugSigningSuffix.apk"
            }
        }
    }
}
java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}
kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.ui.tooling.preview)
    debugImplementation(libs.androidx.ui.tooling)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.biometric.ktx)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.preference.ktx)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.pinyin4j)
    implementation(libs.material)
    implementation(libs.miuix.preference)
    implementation(libs.miuix.ui)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    implementation(libs.dhizuku.api)
    implementation(libs.appiconloader)
    implementation(libs.commons.text)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.hiddenapibypass)
    compileOnly(libs.xposed.api)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.xposed.api)
}
