import java.io.File
import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

/*
 * Release signing.
 *
 * A fixed key is what lets the next APK install over the last one: the debug
 * key is generated per machine, so every CI build used to be a different app
 * that had to be uninstalled first. The key itself never lives in this
 * repository (it is public). The workflow writes it from the KEYSTORE_BASE64
 * secret into a temp file and leaves the four values in the environment
 * (KEYSTORE_FILE / KEYSTORE_BASE64, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD),
 * which is also how a local build can use it:
 *
 *     KEYSTORE_FILE=~/release.jks KEYSTORE_PASSWORD=… KEY_ALIAS=… KEY_PASSWORD=… \
 *         ./gradlew assembleRelease
 *
 * When they are absent — a local build, a fork's pull request that has no
 * secrets — nothing fails: the release build keeps the debug signature it has
 * always used.
 */
fun signingValue(name: String): String =
    (project.findProperty(name) as String?)?.trim()?.takeIf { it.isNotEmpty() }
        ?: System.getenv(name)?.trim()?.takeIf { it.isNotEmpty() }
        ?: ""

/** The keystore file, from a path or from the base64 secret. Null when neither is set. */
val releaseKeystoreFile: File? = run {
    val path = signingValue("KEYSTORE_FILE")
    if (path.isNotEmpty()) return@run File(path).takeIf { it.isFile }
    val encoded = signingValue("KEYSTORE_BASE64")
    if (encoded.isEmpty()) return@run null
    runCatching {
        val out = File(project.layout.buildDirectory.asFile.get(), "signing/release.jks")
        out.parentFile.mkdirs()
        out.writeBytes(Base64.getMimeDecoder().decode(encoded))
        out.takeIf { it.length() > 0L }
    }.getOrNull()
}

android {
    namespace = "com.taekyeong.phonelink"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.taekyeong.phonelink"
        minSdk = 30
        targetSdk = 34
        versionCode = 64
        versionName = "5.0.12"
        resourceConfigurations += listOf("ko", "en")
    }

    /**
     * The fixed key when the secrets are present, null otherwise. The password
     * and alias are read here and never written anywhere: no property file, no
     * build output, no log line.
     */
    val fixedSigning = releaseKeystoreFile?.let { keyFile ->
        val storePass = signingValue("KEYSTORE_PASSWORD")
        val aliasValue = signingValue("KEY_ALIAS")
        val keyPass = signingValue("KEY_PASSWORD").ifEmpty { storePass }
        if (storePass.isEmpty() || aliasValue.isEmpty()) {
            logger.lifecycle("release: KEYSTORE_PASSWORD/KEY_ALIAS 가 없어 debug 키로 서명합니다.")
            null
        } else {
            signingConfigs.create("releaseFixed") {
                storeFile = keyFile
                storePassword = storePass
                keyAlias = aliasValue
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            // A fixed signature when CI has the keystore secrets, the debug key
            // otherwise — so a build never stops for a missing secret.
            signingConfig = fixedSigning ?: signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources.excludes += setOf(
            "/META-INF/{AL2.0,LGPL2.1}",
            "/META-INF/DEPENDENCIES",
            "/META-INF/LICENSE*",
            "/META-INF/NOTICE*"
        )
    }

    /**
     * 단위 테스트는 안드로이드 기기 없이 돈다. 방 JSON 파싱·멘션·오류 문구가
     * 순수 함수([com.taekyeong.phonelink.RoomJson])라서 JUnit 테스트가 그대로 부를 수 있다.
     */
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

if (releaseKeystoreFile != null) {
    logger.lifecycle("release: 고정 키스토어(${releaseKeystoreFile.name})를 찾았습니다.")
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // 가계부 탭: BUDGET_TOKEN 을 문서 시작 스크립트로 같은 origin 의 /api 요청에만 붙인다 (v5.0.0)
    implementation("androidx.webkit:webkit:1.12.1")

    // 방 JSON 파싱 테스트: JVM에서 org.json을 쓸 수 있게 같은 구현을 넣는다
    // (안드로이드의 org.json은 스텁이라 단위 테스트에서 그대로 쓸 수 없다).
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
