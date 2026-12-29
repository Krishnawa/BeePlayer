plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// To release an update, raise this number and merge to main.
val version = "1.0.0"

// The release key. GitHub Actions writes it from the repository secret BEE_SIGNING.
val releaseKey = rootProject.file("release.p12")

android {
    namespace = "com.beeplayer.app"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.beeplayer.app"
        minSdk = 31
        targetSdk = 34
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionName = version
        versionCode = version.split(".").fold(0) { n, part -> n * 100 + part.toInt() }
        buildConfigField("String", "REPO", "\"${System.getenv("GITHUB_REPOSITORY") ?: "Krishnawa/BeePlayer"}\"")
    }
    signingConfigs {
        create("release") {
            storeFile = releaseKey
            storeType = "PKCS12"
            storePassword = "beeplayer"
            keyAlias = "beeplayer"
            keyPassword = "beeplayer"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (releaseKey.exists()) "release" else "debug")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    packaging { resources.excludes += setOf("META-INF/versions/**", "META-INF/*.md", "META-INF/LICENSE*", "META-INF/NOTICE*", "org/bouncycastle/pqc/**") }
}

tasks.register("printVersion") { val v = version; doLast { println(v) } }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("eu.agno3.jcifs:jcifs-ng:2.1.10")
    implementation("com.google.mlkit:translate:17.0.3")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
}
