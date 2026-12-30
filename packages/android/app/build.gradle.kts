import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// gateway-dev.properties and gateway-pro.properties hold the url of each gateway and the user's name. Git ignores them.
fun gateway(environment: String) = Properties().apply {
    rootProject.file("gateway-$environment.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}

android {
    namespace = "dev.odinseye.app"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "dev.odinseye.app"
        minSdk = 36
        targetSdk = 36
        // Grows with each commit, because Android refuses an update with a lower one.
        val commits = providers.exec { commandLine("git", "-C", rootDir.path, "rev-list", "--count", "HEAD") }
        versionCode = commits.standardOutput.asText.get().trim().toInt()
        versionName = "0.1.$versionCode"
    }
    flavorDimensions += "environment"
    productFlavors {
        create("dev") { applicationIdSuffix = ".dev" }
        create("pro")
        configureEach {
            val gateway = gateway(name)
            buildConfigField("String", "GATEWAY_URL", "\"${gateway.getProperty("url", "")}\"")
            buildConfigField("String", "USER_NAME", "\"${gateway.getProperty("name", "")}\"")
        }
    }
    buildTypes {
        // shortcut: signed with the home server's debug key, move it off the server so that who controls it cannot sign updates.
        release { signingConfig = signingConfigs.getByName("debug") }
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.core:core:1.20.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517") // Android's own is a stub in local tests.
}
