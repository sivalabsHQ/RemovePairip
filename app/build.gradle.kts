plugins {
    id("com.android.application")
}

android {
    namespace = "com.sivalabs.rmpairip"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.sivalabs.rmpairip"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets {
        getByName("main") {
            java.srcDir("../stubs")
        }
    }
}

dependencies {
    implementation("com.android.tools.build:apksig:8.7.3")
    compileOnly(files("../tools/APKEditor-1.4.9.jar"))
}
