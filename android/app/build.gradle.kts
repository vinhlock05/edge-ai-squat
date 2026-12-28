import java.nio.file.Files
import java.util.jar.Attributes
import java.util.jar.JarOutputStream
import java.util.jar.Manifest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// C04 Room schema is exported and committed, so schema changes show up in review.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

android {
    namespace = "vn.edu.se405.edgeaisquat"
    compileSdk = 35

    defaultConfig {
        applicationId = "vn.edu.se405.edgeaisquat"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "1.0.1"
        buildConfigField(
            "boolean",
            "COLLECT_POSE_TRACE",
            providers.gradleProperty("collectPoseTrace").map { it == "true" }.orElse(false).get().toString(),
        )
        buildConfigField(
            "boolean",
            "SHOW_POSE_DIAGNOSTICS",
            providers.gradleProperty("showPoseDiagnostics").map { it == "true" }.orElse(false).get().toString(),
        )
    }

    buildTypes {
        release {
            // Course build, not a store build: signed with the local debug key so it installs
            // directly and keeps the history of an earlier debug install on the same machine.
            signingConfig = signingConfigs.getByName("debug")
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
    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        // Robolectric runs the Room constraint tests on the JVM.
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.04.01")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.10.1")
    val cameraXVersion = "1.4.2"
    implementation("androidx.camera:camera-core:$cameraXVersion")
    implementation("androidx.camera:camera-camera2:$cameraXVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraXVersion")
    implementation("androidx.camera:camera-view:$cameraXVersion")
    implementation("com.google.mediapipe:tasks-vision:1.0.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    val roomVersion = "2.6.1"
    implementation("androidx.room:room-runtime:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.google.code.gson:gson:2.10.1")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
}

// JVM test workers can misdecode non-ASCII Windows classpaths in argument files.
// A manifest JAR contains percent-encoded file URIs and leaves other platforms unchanged.
tasks.withType<Test>().configureEach {
    if (System.getProperty("os.name").startsWith("Windows") && rootDir.path.any { it.code > 127 }) {
        doFirst {
            val manifest = Manifest().apply {
                mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
                mainAttributes[Attributes.Name.CLASS_PATH] =
                    classpath.files.joinToString(" ") { it.toURI().toASCIIString() }
            }
            val classpathJar = Files.createTempFile("edge-squat-test-cp-", ".jar").toFile()
            classpathJar.deleteOnExit()
            JarOutputStream(classpathJar.outputStream(), manifest).use { }
            classpath = files(classpathJar)
        }
    }
}
