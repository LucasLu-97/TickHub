import java.util.Base64

plugins {
    alias(libs.plugins.android.application)
    // AGP 9.x has built-in Kotlin support; org.jetbrains.kotlin.android must NOT be applied.
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// 手动 workflow_dispatch 走 dev 路径：release variant 使用 debug 签名。
// 正式签名密钥只用于 tag push，避免手动触发冒充正式发布。
val isDevBuild = project.findProperty("tickhubDevBuild") == "true"
if (isDevBuild) {
    logger.lifecycle("TickHub DEV BUILD: release variant uses the DEBUG signing key (tickhubDevBuild=true)")
}

// Public OAuth client ID (GitHub CLI's official one) is bundled by default so
// end users can sign in straight from the app with zero setup.
// OAuth client IDs are public by design; no secret is embedded.
val defaultGithubClientId = "178c6fc778ccc68e1d6a"
val githubClientId = (project.findProperty("githubClientId") as? String)
    ?.takeIf { it.isNotBlank() }
    ?: defaultGithubClientId

android {
    namespace = "com.lucas.tickhub"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.lucas.tickhub"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        // versionCode/versionName are injected by CI, with local fallback.
        // 显式传入的 versionCode 必须能解析为十进制 Int，否则直接失败，
        // 绝不静默回退到 1（会污染升级链路）。
        versionCode = (project.findProperty("versionCode") as? String)?.let {
            it.toIntOrNull() ?: throw GradleException("Invalid versionCode '$it': expected a decimal Int")
        } ?: 1
        versionName = (project.findProperty("versionName") as? String) ?: "0.0.1-local"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // GitHub OAuth App client ID is public by design (no secret).
        // Inject via -PgithubClientId=... at build time; empty = not configured.
        buildConfigField("String", "GITHUB_CLIENT_ID", "\"$githubClientId\"")

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        create("release") {
            // 只记录路径，不在配置阶段解码写盘。真正的 writeBytes 推迟到签名
            // 产物任务执行前（见 prepareReleaseKeystore），这样 ./gradlew test
            // 等普通调用不会落盘，也不会被非法 base64 阻断。
            storeFile = layout.buildDirectory.file("tickhub-release.p12").get().asFile
            storePassword = System.getenv("KEYSTORE_PASSWORD") ?: ""
            keyAlias = System.getenv("KEY_ALIAS") ?: "tickhub"
            keyPassword = System.getenv("KEY_PASSWORD") ?: ""
            storeType = System.getenv("KEYSTORE_TYPE")?.takeIf { it.isNotBlank() } ?: "PKCS12"
        }
    }

    buildTypes {
        getByName("debug") {
            isMinifyEnabled = false
        }
        getByName("release") {
            // Shrink-only release build: smaller APK without obfuscation, so
            // stack traces stay readable. Reflection-heavy libraries and
            // serialized models are covered by explicit keep rules.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // dev 构建用 debug 签名（产物仅供调试）；tag push 用正式密钥。
            // 密钥缺失/非法的检查放在签名产物任务执行前（见下方），
            // 让 `./gradlew test` 等非产物任务仍能正常配置与执行。
            signingConfig = if (isDevBuild) {
                signingConfigs.getByName("debug")
            } else {
                signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

// keystore 解码只发生在真正签名产物前：dev 构建跳过（用 debug 签名），
// 普通 Gradle 调用（test / lint / testReleaseUnitTest 等）不写文件、不要求密钥。
val prepareReleaseKeystore = tasks.register("prepareReleaseKeystore") {
    onlyIf { !isDevBuild }
    doLast {
        val keystoreBase64 = System.getenv("KEYSTORE_BASE64")
        if (keystoreBase64.isNullOrBlank()) {
            throw GradleException("KEYSTORE_BASE64 missing: release artifact requires the signing key")
        }
        val ksFile = layout.buildDirectory.file("tickhub-release.p12").get().asFile
        ksFile.parentFile.mkdirs()
        val decoded = try {
            Base64.getDecoder().decode(keystoreBase64)
        } catch (e: IllegalArgumentException) {
            throw GradleException("KEYSTORE_BASE64 is not valid base64", e)
        }
        ksFile.writeBytes(decoded)
    }
}

// 只守 assembleRelease / bundleRelease 两个产物任务（及其签名打包任务
// packageRelease：签名在它内部完成，必须在它执行前把 keystore 落盘）。
// testReleaseUnitTest 等非产物任务不参与签名，不得要求 KEYSTORE_BASE64。
tasks.matching {
    it.name == "assembleRelease" || it.name == "bundleRelease" || it.name == "packageRelease"
}.configureEach {
    dependsOn(prepareReleaseKeystore)
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.reorderable)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.tooling.preview)
}
