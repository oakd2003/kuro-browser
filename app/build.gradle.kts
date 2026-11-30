import java.io.File
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
}

// 署名の鍵は repo の外に置く（git へ合言葉を入れぬため）。
// 探す順: 環境変数 KURO_KEYSTORE_PROPERTIES → local.properties の keystore.properties → ~/.local/opt/kuro-build/keystore.properties。
// どれも無ければ debug 署名へ退避するゆえ、鍵を持たぬ者は assembleDebug で試せる。
fun loadProps(f: File): Properties = Properties().apply { f.inputStream().use { load(it) } }

val keystorePropsFile: File? = run {
    val fromEnv = System.getenv("KURO_KEYSTORE_PROPERTIES")?.let(::File)
    if (fromEnv != null && fromEnv.exists()) return@run fromEnv
    val localPropsFile = file("local.properties").takeIf { it.exists() }
    val fromLocal = localPropsFile
        ?.let { loadProps(it).getProperty("keystore.properties") }
        ?.let { file(it) }
    if (fromLocal != null && fromLocal.exists()) return@run fromLocal
    file("${System.getProperty("user.home")}/.local/opt/kuro-build/keystore.properties")
        .takeIf { it.exists() }
}
val keystoreProps = keystorePropsFile?.let(::loadProps) ?: Properties()

android {
    namespace = "com.ryoma.kurobrowser"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.ryoma.kurobrowser"
        minSdk = 30
        targetSdk = 35
        versionCode = 25
        versionName = "0.22.0"
    }

    signingConfigs {
        if (keystoreProps.isNotEmpty()) {
            create("release") {
                storeFile = run {
                    val raw = keystoreProps.getProperty("storeFile")
                    val direct = File(raw)
                    if (direct.isAbsolute) direct else keystorePropsFile!!.parentFile.resolve(raw)
                }
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (keystoreProps.isNotEmpty()) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        viewBinding = true
    }

    lint {
        // 手元は --offline で建てるゆえ lint-gradle の取り寄せが効かぬ。
        // 門番は人の目と実機で立てる（checkReleaseBuilds を切る）。
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.browser:browser:1.8.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    ksp("androidx.room:room-compiler:2.7.2")
}
