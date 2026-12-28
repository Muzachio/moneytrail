import net.ltgt.gradle.errorprone.CheckSeverity
import net.ltgt.gradle.errorprone.errorprone

plugins {
    java
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.spring.dependency.management)
    alias(libs.plugins.spotless)
    alias(libs.plugins.errorprone)
    alias(libs.plugins.openapi.generator)
}

group = "io.github.muzachio"
version = "0.3.0-SNAPSHOT"
description = "MoneyTrail backend"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
}

dependencyManagement {
    imports {
        mavenBom(libs.spring.modulith.bom.get().toString())
    }
}

dependencies {
    implementation(libs.spring.boot.starter.webmvc)
    implementation(libs.spring.boot.starter.validation)
    implementation(libs.spring.boot.starter.actuator)
    implementation(libs.spring.boot.starter.opentelemetry)
    implementation(libs.opentelemetry.logback.appender)
    implementation(libs.spring.boot.starter.jdbc)
    implementation(libs.spring.boot.starter.data.jpa)
    implementation(libs.spring.boot.starter.flyway)
    implementation(libs.flyway.database.postgresql)
    implementation(libs.spring.boot.starter.security.oauth2.client)
    implementation(libs.spring.boot.starter.session.jdbc)
    implementation(libs.spring.modulith.starter.core)
    implementation(libs.spring.modulith.starter.jdbc)
    implementation(libs.spring.modulith.events.core)
    implementation(libs.shedlock.spring)
    implementation(libs.shedlock.provider.jdbc.template)
    implementation(libs.jspecify)
    runtimeOnly(libs.postgresql)
    developmentOnly(libs.spring.boot.docker.compose)

    errorprone(libs.errorprone.core)
    errorprone(libs.nullaway)

    testImplementation(libs.spring.boot.starter.webmvc.test)
    testImplementation(libs.spring.modulith.starter.test)
    testImplementation(libs.spring.boot.starter.jdbc.test)
    testImplementation(libs.spring.boot.starter.data.jpa.test)
    testImplementation(libs.spring.boot.starter.flyway.test)
    testImplementation(libs.spring.boot.starter.actuator.test)
    testImplementation(libs.spring.boot.starter.opentelemetry.test)
    testImplementation(libs.spring.boot.starter.security.oauth2.client.test)
    testImplementation(libs.spring.boot.starter.session.jdbc.test)
    testImplementation(libs.spring.boot.testcontainers)
    testImplementation(libs.testcontainers.junit.jupiter)
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.jqwik)
    testRuntimeOnly(libs.junit.platform.launcher)
}

// Spec-first API (ADR-0006): the Spring interfaces are generated from api/openapi.yaml on every
// build and never committed, so they cannot drift from the spec.
val generatedOpenApiDir = layout.buildDirectory.dir("generated/openapi")

openApiGenerate {
    generatorName = "spring"
    inputSpec = layout.projectDirectory.file("../api/openapi.yaml")
    outputDir = generatedOpenApiDir
    // Inside the open `shared` module, so every module may implement the interfaces without
    // Spring Modulith seeing a separate module.
    apiPackage = "io.github.muzachio.moneytrail.shared.api"
    modelPackage = "io.github.muzachio.moneytrail.shared.api.model"
    generateApiTests = false
    generateModelTests = false
    generateApiDocumentation = false
    generateModelDocumentation = false
    // The CSV export (#146) is written while it is sent, from one snapshot of the ledger, so its
    // controller answers a body that writes to the response rather than a Resource to read from.
    schemaMappings = mapOf(
        "TransactionsCsv" to "org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody",
    )
    // A binary body, an uploaded statement (#147), comes as a stream the controller stops reading at
    // 1 MB. As the default, Resource, it is read whole into memory first, however large it is.
    typeMappings = mapOf(
        "file" to "org.springframework.core.io.InputStreamResource",
    )
    configOptions = mapOf(
        // The generator also writes converters from each enum's value in the spec, such as
        // groupBy=category, to its constant (CATEGORY). Under the application's package Spring finds
        // them; its own converter only knows the constants' names.
        "configPackage" to "io.github.muzachio.moneytrail.shared.api.configuration",
        "interfaceOnly" to "true",
        "useSpringBoot4" to "true",
        "useTags" to "true",
        "skipDefaultInterface" to "true",
        "useResponseEntity" to "true",
        "openApiNullable" to "false",
        "documentationProvider" to "none",
        "annotationLibrary" to "none",
        // Without it every build writes a new date into the sources and recompiles them.
        "hideGenerationTimestamp" to "true",
        // Explicit defaults: JSON inclusion and null handling stay with the global ObjectMapper.
        "generateJsonIncludeAnnotations" to "false",
        "generateJsonSetterNullsAnnotations" to "false",
        // An optional list starts as null instead of empty, so one that is not set is left out of
        // the JSON like any other optional property, not sent as [].
        "containerDefaultToNull" to "true",
    )
}

sourceSets {
    main {
        java.srcDir(generatedOpenApiDir.map { it.dir("src/main/java") })
    }
}

tasks.compileJava {
    dependsOn(tasks.openApiGenerate)
}

tasks.withType<JavaCompile>().configureEach {
    options.errorprone {
        disableWarningsInGeneratedCode = true
        excludedPaths = ".*/build/generated/.*"
        // Null-safety is enforced at compile time for packages annotated with @NullMarked,
        // so a missing null check fails the build instead of failing in production.
        check("NullAway", CheckSeverity.ERROR)
        option("NullAway:OnlyNullMarked", "true")
        option("NullAway:JSpecifyMode", "true")
        // NullAway knows that JUnit's @BeforeEach sets fields before a test runs. jqwik's
        // equivalents are told here.
        option(
            "NullAway:CustomInitializerAnnotations",
            "net.jqwik.api.lifecycle.BeforeProperty,net.jqwik.api.lifecycle.BeforeTry",
        )
    }
}

tasks.withType<Test> {
    useJUnitPlatform()
    // One line per test in the build output, so CI logs show which tests ran.
    testLogging {
        events("passed", "skipped", "failed")
    }
}

// Logback is configured once per JVM, so a test that needs the production log format (JSON)
// cannot run after other Spring tests have set up logging. It gets a fresh JVM of its own.
val structuredLoggingTest = tasks.register<Test>("structuredLoggingTest") {
    description = "Checks the production (JSON) log format in a fresh JVM."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    filter { includeTestsMatching("*StructuredLoggingTests") }
}

tasks.test {
    filter { excludeTestsMatching("*StructuredLoggingTests") }
    // ReleaseCommandTests starts the production jar, the way Fly.io's release_command does.
    dependsOn(tasks.bootJar)
}

tasks.check {
    dependsOn(structuredLoggingTest)
}

// One artifact with a fixed name, so backend/Dockerfile and ReleaseCommandTests do not depend on
// the version.
tasks.jar {
    enabled = false
}

tasks.bootJar {
    archiveFileName = "moneytrail.jar"
}

// Locally the app only listens on this machine: no firewall prompt and nothing exposed on the
// network. Only bootRun is affected; the production jar keeps listening on all interfaces.
tasks.bootRun {
    systemProperty("server.address", "127.0.0.1")
    // ./gradlew bootRun -Pobservability also starts the local Grafana stack (compose.yaml).
    if (project.hasProperty("observability")) {
        systemProperty("spring.profiles.active", "observability")
    }
}

spotless {
    java {
        // Only hand-written code; generated sources follow the generator's own style.
        target("src/**/*.java")
        palantirJavaFormat(libs.versions.palantir.java.format.get())
        removeUnusedImports()
        formatAnnotations()
    }
}
