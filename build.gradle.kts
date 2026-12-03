plugins {
    alias(libs.plugins.vanniktech.publish) apply false
    alias(libs.plugins.spring.boot) apply false
    alias(libs.plugins.spring.dependency.management) apply false
}

allprojects {

    group = "io.github.dornol"
    version = "0.2.3"

    repositories {
        mavenCentral()
    }

    if (tasks.names.none { it == "prepareKotlinBuildScriptModel" }) {
        tasks.register("prepareKotlinBuildScriptModel") {}
    }
}

// ── API compatibility check (japicmp) ───────────────────────────────────
// `./gradlew japicmp` compares each published module with the released
// baseline on Maven Central and fails on binary or source incompatibilities
// (CI runs it). After a release, set the baseline to that version and empty
// the accepted list.
val japicmpBaseline = "0.2.3"
// Incompatible changes since the baseline that are intended and listed in
// CHANGELOG.md. Format: package.Class#member(params), * as wildcard.
val japicmpAccepted = mapOf<String, List<String>>(
    "kit-core" to listOf(
        // skip(long) now declares IOException (source-incompatible only:
        // METHOD_NOW_THROWS_CHECKED_EXCEPTION).
        "io.github.dornol.filekit.io.ChecksumVerifyingInputStream#skip(long)",
    ),
    "kit-spring-boot-starter" to listOf(),
)
// Never API: auto-configuration @Bean factory methods are called by Spring only.
val japicmpExcluded = listOf(
    "io.github.dornol.filekit.spring.autoconfigure.*AutoConfiguration",
)
val japicmpArtifacts = mapOf(
    "kit-core" to "file-kit-core",
    "kit-spring-boot-starter" to "file-kit-spring-boot-starter",
)

val japicmpTool: Configuration by configurations.creating {
    isTransitive = false
}
dependencies {
    japicmpTool("com.github.siom79.japicmp:japicmp:0.23.1:jar-with-dependencies")
}

japicmpArtifacts.forEach { (path, artifact) ->
    project(":$path") {
        val baseline = configurations.create("japicmpBaseline") { isTransitive = false }
        dependencies.add(baseline.name, "io.github.dornol:$artifact:$japicmpBaseline@jar")

        plugins.withId("java") {
            val jar = tasks.named<Jar>("jar")
            val compileClasspath = configurations.named("compileClasspath")
            val excludes = japicmpExcluded + japicmpAccepted.getValue(path)
            val report = layout.buildDirectory.file("reports/japicmp/japicmp.html")
            tasks.register<JavaExec>("japicmp") {
                group = "verification"
                description = "Checks API compatibility with $artifact $japicmpBaseline."
                classpath = japicmpTool
                mainClass = "japicmp.JApiCmp"
                inputs.files(jar, baseline, compileClasspath)
                outputs.file(report)
                argumentProviders.add(CommandLineArgumentProvider {
                    val cp = compileClasspath.get().asPath
                    listOf(
                        "--old", baseline.singleFile.absolutePath,
                        "--new", jar.get().archiveFile.get().asFile.absolutePath,
                        "--old-classpath", cp,
                        "--new-classpath", cp,
                        "-a", "protected",
                        "--only-modified",
                        "--error-on-binary-incompatibility",
                        "--error-on-source-incompatibility",
                        "--html-file", report.get().asFile.absolutePath,
                    ) + (if (excludes.isEmpty()) emptyList() else listOf("--exclude", excludes.joinToString(";")))
                })
            }
        }
    }
}
