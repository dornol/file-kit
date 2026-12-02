plugins {
    id("java-library")
    id("jacoco")
    alias(libs.plugins.vanniktech.publish)
    id("signing")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

repositories {
    mavenCentral()
}

// Optional compatibility test line: `-PbootTestVersion=3.5.16` runs the starter
// tests against that Spring Boot BOM (enforced), while main classes stay
// compiled as published. Unset = tests run on the catalog's Spring Boot version.
val bootTestVersion: String? = providers.gradleProperty("bootTestVersion").orNull
val bootTestIsBoot3 = bootTestVersion?.startsWith("3.") == true
// Tika is compileOnly, so applications bring their own 3.x or 4.x:
// `-PtikaTestVersion=3.3.2` runs the tests against that version instead.
val tikaTestVersion: String? = providers.gradleProperty("tikaTestVersion").orNull

dependencies {
    api(project(":kit-core"))

    compileOnly(libs.slf4j.api)
    compileOnly(libs.jakarta.validation.api)
    compileOnly(libs.jspecify)
    compileOnly(libs.spring.web)
    compileOnly(libs.spring.webflux)
    compileOnly(libs.spring.boot.autoconfigure)
    compileOnly(libs.jackson.annotations)
    compileOnly(libs.tika.core)
    compileOnly(libs.micrometer.core)
    compileOnly("org.springframework.boot:spring-boot-actuator:${libs.versions.spring.boot.get()}")
    compileOnly("org.springframework.boot:spring-boot-health:${libs.versions.spring.boot.get()}")

    annotationProcessor(libs.spring.boot.configuration.processor)

    testImplementation(platform(libs.junit.bom))
    // Tests run on Spring Boot 4 (spring-core 7.x via spring-boot-test). Align the
    // whole Spring Framework test runtime to the Boot BOM so spring-web/webflux are
    // not left at the 6.x compile baseline (mixed 6.x/7.x jars break MediaType etc.).
    // The main compile classpath intentionally stays on the lowest supported version.
    if (bootTestVersion != null) {
        testImplementation(enforcedPlatform("org.springframework.boot:spring-boot-dependencies:$bootTestVersion"))
    } else {
        testImplementation(platform(libs.spring.boot.dependencies))
    }
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.slf4j.simple)
    testImplementation(libs.jakarta.validation.api)
    testImplementation(libs.hibernate.validator)
    testImplementation(libs.expressly)
    testImplementation(libs.mockito.core)
    testImplementation(libs.spring.web)
    testImplementation(libs.spring.webflux)
    testCompileOnly(libs.jackson.annotations)
    testImplementation(libs.spring.boot.autoconfigure)
    testImplementation("org.springframework.boot:spring-boot-actuator:${libs.versions.spring.boot.get()}")
    if (!bootTestIsBoot3) {
        // Boot 4-only module (org.springframework.boot.health); absent on Boot 3.
        testImplementation("org.springframework.boot:spring-boot-health:${libs.versions.spring.boot.get()}")
        // Boot 4 Micrometer auto-configuration (MeterRegistry), for ordering tests.
        testImplementation("org.springframework.boot:spring-boot-micrometer-metrics:${libs.versions.spring.boot.get()}")
    } else {
        // Boot 3 ships the metrics auto-configuration in actuator-autoconfigure.
        testImplementation("org.springframework.boot:spring-boot-actuator-autoconfigure")
    }
    testImplementation(libs.spring.boot.test)
    testImplementation(libs.assertj.core)
    if (tikaTestVersion != null) {
        testImplementation("org.apache.tika:tika-core") { version { strictly(tikaTestVersion) } }
    } else {
        testImplementation(libs.tika.core)
    }
    testImplementation(libs.pdfbox)
    testImplementation(libs.micrometer.core)
    testImplementation(libs.micrometer.test)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
    finalizedBy(tasks.jacocoTestReport)
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports {
        csv.required = true
    }
}

tasks.jacocoTestCoverageVerification {
    dependsOn(tasks.test)
    violationRules {
        rule {
            limit {
                counter = "LINE"
                value = "COVEREDRATIO"
                minimum = "0.90".toBigDecimal()
            }
            limit {
                counter = "BRANCH"
                value = "COVEREDRATIO"
                minimum = "0.80".toBigDecimal()
            }
        }
    }
}

tasks.check {
    dependsOn(tasks.jacocoTestCoverageVerification)
}

tasks.withType<Javadoc>().configureEach {
    options.encoding = "UTF-8"
    // Public API must stay fully documented: doclint warnings fail the build
    // (CI runs `./gradlew javadoc`). Xmaxwarns lifts javadoc's 100-warning cap
    // so a failure lists everything at once.
    (options as StandardJavadocDocletOptions).apply {
        addBooleanOption("Xwerror", true)
        addStringOption("Xmaxwarns", "10000")
    }
}

mavenPublishing {
    signAllPublications()
    publishToMavenCentral()

    coordinates("io.github.dornol", "file-kit-spring-boot-starter", project.version.toString())

    pom {
        name = "file-kit-spring-boot-starter"
        description = "Spring Boot starter for file-kit - auto-configured MultipartFile validation"
        url = "https://github.com/dornol/file-kit/"

        licenses {
            license {
                name = "MIT"
                url = "https://github.com/dornol/file-kit/blob/main/LICENSE"
            }
        }

        developers {
            developer {
                id = "dornol"
                name = "dhkim"
                email = "dhkim@dornol.dev"
                url = "https://github.com/dornol/"
            }
        }

        scm {
            url = "https://github.com/dornol/file-kit/"
            connection = "scm:git:git://github.com/dornol/file-kit.git"
            developerConnection = "scm:git:ssh://git@github.com/dornol/file-kit.git"
        }
    }
}

if (bootTestIsBoot3) {
    // Health integration targets the Boot 4 health API only; on Boot 3 it is
    // switched off by @ConditionalOnClass, so its unit tests cannot compile there.
    sourceSets.test {
        java.exclude("io/github/dornol/filekit/spring/actuate/**")
    }
}

signing {
    setRequired {
        gradle.taskGraph.allTasks.any { it.name == "publishAndReleaseToMavenCentral" }
    }
}
