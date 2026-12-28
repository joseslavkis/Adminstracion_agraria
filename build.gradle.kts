plugins {
    base
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

val formatTools =
    configurations.create("formatTools") {
        attributes.attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.SHADOWED))
    }
val analysisTools = configurations.create("analysisTools")

dependencies {
    formatTools(libs.ktlint)
    analysisTools(libs.detekt)
}

listOf("ktlintCheck", "ktlintFormat").forEach { taskName ->
    tasks.register<JavaExec>(taskName) {
        group = "verification"
        classpath = formatTools
        mainClass.set("com.pinterest.ktlint.Main")
        if (taskName == "ktlintFormat") args("--format")
        args("**/*.kt", "**/*.kts", "!**/build/**")
    }
}

tasks.register<JavaExec>("detekt") {
    group = "verification"
    classpath = analysisTools
    mainClass.set("io.gitlab.arturbosch.detekt.cli.Main")
    args(
        "--input",
        "app,core,build.gradle.kts,settings.gradle.kts",
        "--excludes",
        "**/build/**",
        "--build-upon-default-config",
        "--config",
        "config/quality/detekt.yml",
        "--report",
        "html:build/reports/detekt.html",
    )
}

tasks.check {
    dependsOn("ktlintCheck", "detekt")
}

tasks.register("resolveDependencies") {
    description = "Resolve the quality tools and all module runtime classpaths."
    inputs.files(formatTools, analysisTools)
    project.subprojects.forEach { module ->
        val classpaths = setOf("runtimeClasspath", "debugRuntimeClasspath", "releaseRuntimeClasspath")
        module.configurations.matching { it.name in classpaths }.all {
            val external =
                incoming.artifactView {
                    componentFilter { id -> id is ModuleComponentIdentifier }
                }
            inputs.files(external.files)
        }
    }
    doLast {
        logger.lifecycle("Resolved ${inputs.files.files.size} external artifacts")
    }
}
