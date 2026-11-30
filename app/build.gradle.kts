import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun setting(key: String) = (findProperty(key) as String?) ?: localProps.getProperty(key) ?: ""

android {
    namespace = "com.chris.usagetracker"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.chris.usagetracker"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"

        // Upload target, from local.properties (not committed) or -P flags:
        //   ingest.url=https://usage-ingest.<account>.workers.dev
        //   ingest.token=<the INGEST_TOKEN secret>
        val quote = { s: String -> "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" }
        buildConfigField("String", "INGEST_URL", quote(setting("ingest.url").trim().removeSuffix("/").removeSuffix("/ingest")))
        buildConfigField("String", "INGEST_TOKEN", quote(setting("ingest.token").trim()))
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint {
        // PACKAGE_USAGE_STATS and BATTERY_STATS are granted by the user (Settings / adb), not at install.
        disable += "ProtectedPermissions"
    }
}
dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    testImplementation("junit:junit:4.13.2")
}
