import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

/**
 * Wireless CarPlay, phone side: the phone takes the iPhone's part toward a car's CarPlay head
 * unit (Bluetooth iAP2, then AirPlay over the car's Wi-Fi). Ported from CarDeck
 * (https://github.com/zz85/cardeck, MIT); see NOTICE.md at the repository root.
 *
 * Kept as its own module so the ported code, its license and its one extra dependency
 * (BouncyCastle, for Curve25519 and Ed25519) stay apart from the rest of Gearslip.
 */
plugins {
    alias(libs.plugins.android.library)
}

layout.buildDirectory.set(rootProject.layout.buildDirectory.dir("carplay"))

android {
    namespace = "app.seb3thehacker.gearslip.carplay"
    compileSdk = 37

    defaultConfig {
        minSdk = 31
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    // BouncyCastle (MIT-style license), lightweight API only: X25519 and Ed25519 for AirPlay
    // pairing. No security provider is registered.
    implementation(libs.bouncycastle.bcprov)
    testImplementation(libs.junit)
}

tasks.withType<KotlinJvmCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}
