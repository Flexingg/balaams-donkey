plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
    `maven-publish`
}

android {
    namespace = "com.cor925.donkey.engine.play"
    compileSdk = 37
    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    publishing {
        singleVariant("release") { withSourcesJar() }
    }
}

dependencies {
    api(project(":core"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.mediapipe.tasks.genai) {
        exclude(group = "com.google.auto.value", module = "auto-value")
    }
    implementation(libs.mlkit.genai.prompt)
}

publishing {
    publications {
        register<MavenPublication>("release") {
            artifactId = "engine-play"
            afterEvaluate { from(components["release"]) }
        }
    }
}
