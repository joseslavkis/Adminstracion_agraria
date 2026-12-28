import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.process.CommandLineArgumentProvider

class RoomSchemaArgProvider(
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    val schemaDir: File,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf("room.schemaLocation=${schemaDir.path}")
}

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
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
    namespace = "com.joseslavkis.agro.mobile.core.data"
    compileSdk =
        libs.versions.compileSdk
            .get()
            .toInt()
    compileSdkMinor =
        libs.versions.compileSdkMinor
            .get()
            .toInt()
    defaultConfig {
        minSdk =
            libs.versions.minSdk
                .get()
                .toInt()
    }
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

ksp {
    arg(RoomSchemaArgProvider(File(projectDir, "schemas")))
}

dependencies {
    implementation(project(":core:domain"))
    implementation(libs.coroutines.core)
    implementation(libs.room.runtime)
    ksp(libs.room.compiler)
    testImplementation(kotlin("test-junit"))
    testImplementation(libs.json.test)
    testImplementation(libs.robolectric)
    add(robolectricSdk.name, libs.robolectric.sdk)
}
