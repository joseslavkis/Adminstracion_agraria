plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val robolectricSdk =
    configurations.create("robolectricSdk") {
        isCanBeResolved = true
        isCanBeConsumed = false
    }

val prepareRobolectricSdk =
    tasks.register<Copy>("prepareRobolectricSdk") {
        from(robolectricSdk)
        into(layout.buildDirectory.dir("robolectric-sdk"))
    }

android {
    namespace = "com.joseslavkis.agro.mobile"
    compileSdk =
        libs.versions.compileSdk
            .get()
            .toInt()
    compileSdkMinor =
        libs.versions.compileSdkMinor
            .get()
            .toInt()

    defaultConfig {
        applicationId = "com.joseslavkis.agro.mobile"
        minSdk =
            libs.versions.minSdk
                .get()
                .toInt()
        targetSdk =
            libs.versions.targetSdk
                .get()
                .toInt()
        versionCode = providers.gradleProperty("appVersionCode").get().toInt()
        versionName = providers.gradleProperty("appVersionName").get()
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isDebuggable = false
        }
    }

    buildFeatures { compose = true }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.dependsOn(prepareRobolectricSdk)
                it.systemProperty(
                    "robolectric.dependency.dir",
                    layout.buildDirectory
                        .dir("robolectric-sdk")
                        .get()
                        .asFile.absolutePath,
                )
            }
        }
    }
}

kotlin {
    jvmToolchain(
        libs.versions.jdk
            .get()
            .toInt(),
    )
}

dependencies {
    implementation(project(":core:domain"))
    implementation(project(":core:data"))
    implementation(project(":core:designsystem"))
    implementation(libs.androidx.work.runtime)
    implementation(libs.coroutines.core)
    implementation(libs.maplibre.android.opengl)
    implementation(libs.room.runtime)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.navigation.compose)
    testImplementation(kotlin("test-junit"))
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.json.test)
    testImplementation(libs.robolectric)
    add(robolectricSdk.name, libs.robolectric.sdk)
}
