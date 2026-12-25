plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.joseslavkis.agro.mobile.core.designsystem"
    compileSdk =
        libs.versions.compileSdk
            .get()
            .toInt()
    defaultConfig {
        minSdk =
            libs.versions.minSdk
                .get()
                .toInt()
    }
}

kotlin {
    jvmToolchain(
        libs.versions.jdk
            .get()
            .toInt(),
    )
}
