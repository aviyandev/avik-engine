plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.avik.engine.audio"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    api(project(":avik-core"))
    testImplementation(libs.junit)
}