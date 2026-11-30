// Adion Terminal pour Android : la bibliotheque native.
// Encaissement en presentiel (Tap to Pay, lecteurs) sur un compte Adion Pay.

plugins {
    id("com.android.library") version "8.7.3"
    id("org.jetbrains.kotlin.android") version "2.0.21"
    `maven-publish`
}

group = "com.github.myadion"
version = "0.1.0"

android {
    namespace = "eu.myadion.terminal"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    publishing {
        singleVariant("release") {
            withSourcesJar()
        }
    }
}

kotlin {
    jvmToolchain(17)
}

/*
 * Le moteur de paiement en presentiel : le seul certifie pour la plateforme
 * d'Adion Pay. L'application ne le voit jamais : tout passe par AdionTerminal.
 */
val paymentEngineVersion = "5.8.0"

dependencies {
    api("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.stripe:stripeterminal-core:$paymentEngineVersion")
    implementation("com.stripe:stripeterminal-taptopay:$paymentEngineVersion")
}

publishing {
    publications {
        register<MavenPublication>("release") {
            // Servi par JitPack depuis le depot public myadion/sdk-terminal.
            groupId = "com.github.myadion"
            artifactId = "sdk-terminal"
            version = project.version.toString()
            afterEvaluate { from(components["release"]) }
            pom {
                name.set("Adion Terminal")
                description.set("Encaisser en présentiel (Tap to Pay) sur un compte Adion Pay.")
                url.set("https://docs.myadion.com/api/tap-to-pay")
                licenses { license { name.set("MIT") } }
            }
        }
    }
}
