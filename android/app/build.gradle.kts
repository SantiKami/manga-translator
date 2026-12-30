plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// เลขเวอร์ชันและสคริปต์หน้าเว็บใช้ไฟล์เดียวกับโปรแกรมบนคอม
val version3 = file("../../app/VERSION").readText().trim()
val pageScript = tasks.register<Copy>("pageScript") { from("../../app/inject.js"); into(layout.buildDirectory.dir("page")) }
tasks.named("preBuild") { dependsOn(pageScript) }

android {
    namespace = "io.github.santikami.manga"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "io.github.santikami.manga"
        minSdk = 28
        targetSdk = 34
        versionCode = version3.split(".").fold(0) { a, n -> a * 100 + n.toInt() }
        versionName = version3
        ndk { abiFilters += "arm64-v8a" }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("page"))
    // กุญแจเดิมทุกครั้ง ไม่อย่างนั้นมือถือไม่ยอมให้อัปเดตทับ
    buildTypes { release { signingConfig = signingConfigs["debug"] } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    packaging { jniLibs { useLegacyPackaging = true } }  // บีบไลบรารีใน APK ให้ไฟล์เล็กลงราวครึ่งหนึ่ง
}

dependencies {
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.21.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    implementation("org.opencv:opencv:4.14.0")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }
