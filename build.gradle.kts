plugins {
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
}

subprojects {
    group = "com.cor925.donkey"
    version = providers.environmentVariable("DONKEY_VERSION").orNull ?: "0.1.0"
}
