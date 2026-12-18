// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

import org.gradle.api.publish.maven.MavenPublication
import org.gradle.api.publish.maven.tasks.AbstractPublishToMaven
import org.gradle.plugins.signing.Sign

plugins {
    `java-library`
    alias(libs.plugins.vanniktech.publish)
    alias(libs.plugins.spring.dependency.management)
    alias(libs.plugins.cyclonedx)
    alias(libs.plugins.spotless)
    alias(libs.plugins.shadow)
}

group = "app.epistola.valtimo"
version = rootProject.version

dependencyManagement {
    imports {
        mavenBom("${libs.valtimo.bom.get()}")
    }
    // Override Valtimo BOM's testcontainers version (1.20.6) with 2.0.3 for Docker Desktop compatibility
    dependencies {
        dependencySet("org.testcontainers:${libs.versions.testcontainers.get()}") {
            entry("testcontainers")
            entry("testcontainers-postgresql")
            entry("testcontainers-junit-jupiter")
            entry("testcontainers-jdbc")
            entry("testcontainers-database-commons")
        }
    }
}

// json-schema-validator is shaded: bundled into the plugin jar under a relocated package, and
// left out of the published POM, so the plugin never forces a version on the host application.
// Valtimo 13.47 added `external-plugin` to `valtimo-dependencies`, which needs the 1.x API
// (`ValidationMessage`), while this plugin is written against 2.x (`SchemaRegistry`, `Error`).
// Both share the `com.networknt.schema` package, so only one can sit on the classpath unshaded,
// and Gradle's highest-version-wins resolution broke Valtimo's startup.
//
// Keep the relocated types internal: never put them in a public or protected signature, or the
// shaded package becomes plugin API and dropping the shading a breaking change.
//
// TODO: drop the shading (back to a plain `implementation` dependency) once the Valtimo floor in
//  COMPATIBILITY.md ships a json-schema-validator whose API matches ours (2.x or later), or no
//  longer ships it at all. That floor is now 13.58.0, which ships 3.0.9, the version shaded here;
//  dropping it also drops the relocated message bundle. Check with:
//  ./gradlew :test-app:backend:dependencyInsight --dependency json-schema-validator --configuration runtimeClasspath
val shaded: Configuration by configurations.creating
configurations {
    compileOnly { extendsFrom(shaded) }
    testImplementation { extendsFrom(shaded) }
}

dependencies {
    // Epistola client
    api(libs.epistola.client)

    // JSONata (JSON transformation language)
    api(libs.jsonata)

    // Validate custom-function result schemas against bundled JSON Schema meta-schemas.
    // Shaded (relocated into the plugin jar), not a regular dependency — see `shaded` below.
    shaded(libs.json.schema.validator)
    // Left unshaded: a stable Jackson module whose version the host's Spring Boot BOM manages.
    implementation(libs.jackson.dataformat.yaml)

    // Rich text (ADR 0008): parsing HTML and markdown. Both pure Java with no dependencies of their
    // own. Deliberately not shaded: shading is for a clash we have seen (json-schema-validator, semver4j), and
    // a shaded copy would hide these from the host's vulnerability scanning and patching. jsoup is
    // already on Valtimo's classpath through Tika, and resolves to this version there.
    implementation(libs.jsoup)
    implementation(libs.commonmark)
    implementation(libs.commonmark.ext.strikethrough)

    // Catalog version ranges: a process link may pin a release or a range of them, in npm's SemVer
    // range grammar (contract 2.0, "Versions and version ranges"). The server resolves a range when
    // rendering; the plugin matches the same range to read the release a configurator shows.
    // Shaded, because the clash is real: Valtimo's `contract` module needs 5.6.0 (every 13.x so far)
    // and resolves its case-definition versions through it, while `VersionRanges` needs 6.x (the
    // processor API that keeps ranges to npm's grammar). Unshaded, ours replaced Valtimo's, and
    // 6.1.0 broke Valtimo's case-definition query. Still listed in the published SBOM, as
    // json-schema-validator is, so scanning sees it.
    shaded(libs.semver4j)

    // Valtimo dependencies (compileOnly - provided by implementing application)
    compileOnly(libs.valtimo.core)
    compileOnly(libs.valtimo.contract)
    compileOnly(libs.valtimo.audit)
    compileOnly(libs.valtimo.outbox)
    compileOnly(libs.valtimo.plugin)
    compileOnly(libs.valtimo.value.resolver)
    compileOnly(libs.valtimo.process.link)
    compileOnly(libs.valtimo.case)
    compileOnly(libs.valtimo.process.document)
    compileOnly(libs.valtimo.form)
    // The letter composer reads its configuration from a form flow's steps as well as a task's form.
    compileOnly(libs.valtimo.form.flow)
    compileOnly(libs.valtimo.importer)
    compileOnly(libs.valtimo.temporary.resource.storage)
    compileOnly(libs.spring.boot.starter.aspectj)
    compileOnly(libs.spring.boot.starter.security)

    // Lombok
    compileOnly(libs.lombok)
    annotationProcessor(libs.lombok)

    // Test dependencies
    testImplementation(libs.valtimo.form.flow)
    testImplementation(libs.valtimo.core)
    testImplementation(libs.valtimo.audit)
    testImplementation(libs.valtimo.contract)
    testImplementation(libs.valtimo.plugin)
    testImplementation(libs.valtimo.outbox)
    testImplementation(libs.valtimo.value.resolver)
    testImplementation(libs.valtimo.process.link)
    testImplementation(libs.valtimo.case)
    testImplementation(libs.valtimo.process.document)
    testImplementation(libs.valtimo.form)
    testImplementation(libs.valtimo.importer)
    testImplementation(libs.valtimo.temporary.resource.storage)
    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.valtimo.test.utils.common)
    testImplementation(libs.junit.jupiter)
    // Epistola's own rich-text schemas, which every converter's output is validated against — read
    // from the contract artifact rather than copied, so a contract bump re-tests against its schemas.
    // Only its schema files are read, never its code, so none of its dependencies are wanted.
    testImplementation(libs.epistola.catalog) { isTransitive = false }
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    // In-memory DB for the standalone Operaton engine used by the correlation integration test
    testImplementation("com.h2database:h2")

    // Testcontainers
    testImplementation(libs.testcontainers)
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.testcontainers.junit.jupiter)

    // Test Lombok
    testCompileOnly(libs.lombok)
    testAnnotationProcessor(libs.lombok)
}

tasks.withType<JavaCompile> {
    options.compilerArgs.add("-parameters")
}

// EUPL-1.2 license headers, applied with `spotlessApply` and gated by `spotlessCheck`
// (which `build` already depends on via `check`). Shares the canonical header text with
// the frontend (config/license-header.txt) so the two never diverge. The two
// Ritense-attributed, Valtimo-derived test files keep their original copyright notice.
spotless {
    java {
        target("src/**/*.java")
        targetExclude(
            "src/test/java/app/epistola/valtimo/BaseIntegrationTest.java",
            "src/test/java/app/epistola/valtimo/PostgresTestContainerConfig.java",
        )
        licenseHeaderFile(rootProject.file("config/license-header.txt"))
    }
}

// Populate the jar manifest so EpistolaAdminService.getPluginVersion() can read
// Implementation-Version at runtime. Without this Gradle emits no version
// attribute and the admin page always falls back to "development".
tasks.jar {
    manifest {
        attributes(
            "Implementation-Title" to "Epistola Valtimo Plugin",
            "Implementation-Version" to project.version,
        )
    }
}

shadow {
    // The regular apiElements/runtimeElements already carry the shaded jar (wired below).
    addShadowVariantIntoJavaComponent.set(false)
}

tasks.shadowJar {
    // Replaces the plain jar as the published / consumed artifact (see the outgoing wiring below).
    archiveClassifier.set("")
    configurations = listOf(shaded)
    dependencies {
        // Bundle only the validator, its date-time library and semver4j; Jackson and SnakeYAML come
        // from the host. semver4j's JSpecify nullness annotations are not needed at runtime.
        exclude(dependency("com.fasterxml.jackson.core:.*"))
        exclude(dependency("tools.jackson.core:.*"))
        exclude(dependency("tools.jackson.dataformat:.*"))
        exclude(dependency("org.yaml:.*"))
        exclude(dependency("org.jspecify:.*"))
    }
    val prefix = "app.epistola.valtimo.shaded"
    relocate("com.networknt", "$prefix.networknt")
    relocate("com.ethlo.time", "$prefix.ethlo.time")
    relocate("org.semver4j", "$prefix.semver4j")
    // The validator's message bundle sits at the jar root under a name the host's copy shares, and
    // whichever comes first on the classpath wins. 1.x messages carry a "{0}: " prefix 2.x does
    // not expect and lack 2.x-only keys, so relocate ours to be found regardless of order.
    // (Its meta-schemas and Unicode tables also sit at the root, but are standard, versioned
    // spec files that are identical in both copies, so sharing them is harmless.)
    relocate("jsv-messages", "epistola-shaded-jsv-messages")
    exclude("META-INF/maven/**", "META-INF/native-image/**")
    manifest {
        attributes(
            "Implementation-Title" to "Epistola Valtimo Plugin",
            "Implementation-Version" to project.version,
        )
    }
}

tasks.jar {
    // Keep the unshaded jar out of the way of the shaded one, which takes the plain file name.
    archiveClassifier.set("plain")
}

// Publish and hand project consumers (the test-app) the shaded jar instead of the plain one.
listOf(configurations.apiElements, configurations.runtimeElements).forEach { elements ->
    elements.configure {
        outgoing.artifacts.clear()
        outgoing.artifact(tasks.shadowJar)
        // Drop the classes-dir secondary variants: they would expose the unrelocated bytecode.
        outgoing.variants.clear()
    }
}

// Bundle the repo CHANGELOG into the plugin jar so the admin page can serve it
// at runtime (classpath: epistola/CHANGELOG.md).
tasks.processResources {
    from(rootProject.file("CHANGELOG.md")) {
        into("epistola")
    }
}

tasks.processTestResources {
    from(rootProject.file("test-fixtures")) {
        into("compatibility-fixtures")
    }
}

tasks.test {
    // Don't fail if there are no tests yet
    failOnNoDiscoveredTests.set(false)
    // The mock-server integration test runs against the contract the client is pinned to. A client
    // built locally, ahead of its release, has no image yet: -Pepistola.mockServerVersion names the
    // released contract to run it against instead.
    systemProperty(
        "epistola.mock-server.version",
        providers.gradleProperty("epistola.mockServerVersion").getOrElse(libs.versions.epistola.client.get()),
    )
    // ShadedJarHostBoundaryTest reads the shaded jar: relocation can rewrite a call into Valtimo to a
    // signature Valtimo does not have, which only the relocated bytecode shows.
    dependsOn(tasks.shadowJar)
    val shadedJar = tasks.shadowJar.flatMap { it.archiveFile }
    inputs.file(shadedJar).withPropertyName("shadedJar")
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Depistola.shaded-jar=${shadedJar.get().asFile.absolutePath}") })
}

// The contract client has to keep reading servers older than the contract it was generated from.
// Contract 1.3.0's client could not: it made a response field that older servers never send
// required. So the mock-server integration test also runs against the oldest contract a supported
// Epistola Suite serves (COMPATIBILITY.md). Since contract 2.0 that is a 2.x contract: the client
// sends the v2 media type, which every 1.x server refuses, so no 1.x Suite is supported. The floor
// is contract 2.0.0 itself, the same as the client for now, so this run repeats `test`; it starts to
// earn its keep at the first 2.x client bump, and stays at 2.0.0 until the oldest supported Suite
// serves something newer. Part of `check`, so `build` runs it; `test` alone does not.
val oldestSupportedServerTest by tasks.registering(Test::class) {
    description = "Runs the mock-server integration test against the oldest supported Epistola contract."
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    filter { includeTestsMatching("app.epistola.valtimo.service.EpistolaServiceImplTest") }
    systemProperty("epistola.mock-server.version", "2.0.0")
}

tasks.check {
    dependsOn(oldestSupportedServerTest)
}

tasks.named<org.cyclonedx.gradle.CycloneDxTask>("cyclonedxBom") {
    outputFormat.set("json")
    outputName.set("bom")
    projectType.set("library")
    includeBomSerialNumber.set(true)
    includeLicenseText.set(false)
    schemaVersion.set("1.5")
}

val sbomFile = layout.buildDirectory.file("reports/bom.json")

afterEvaluate {
    publishing.publications.withType<MavenPublication>().configureEach {
        artifact(sbomFile) {
            classifier = "cyclonedx"
            extension = "json"
            builtBy(tasks.named("cyclonedxBom"))
        }
    }
    tasks.withType<AbstractPublishToMaven>().configureEach {
        dependsOn("cyclonedxBom")
    }
    tasks.withType<Sign>().configureEach {
        dependsOn("cyclonedxBom")
    }
}

// A pre-release goes here, not to Maven Central: Central counts every release against the
// organization's monthly limit (see the release workflow).
publishing {
    repositories {
        maven {
            name = "GitHubPackages"
            url = uri("https://maven.pkg.github.com/epistola-app/valtimo-epistola-plugin")
            credentials {
                username = System.getenv("GITHUB_ACTOR") ?: ""
                password = System.getenv("GITHUB_TOKEN") ?: ""
            }
        }
    }
}

mavenPublishing {
    publishToMavenCentral(automaticRelease = true)
    signAllPublications()
    coordinates("app.epistola.valtimo", "epistola-plugin", version.toString())

    pom {
        name.set("Epistola Valtimo Plugin")
        description.set("Document generation plugin for Valtimo using Epistola")
        url.set("https://github.com/epistola-app/valtimo-epistola-plugin")
        licenses {
            license {
                name.set("European Union Public Licence 1.2")
                url.set("https://joinup.ec.europa.eu/collection/eupl/eupl-text-eupl-12")
            }
        }
        developers {
            developer {
                id.set("epistola")
                name.set("Epistola")
                url.set("https://epistola.app")
            }
        }
        scm {
            url.set("https://github.com/epistola-app/valtimo-epistola-plugin")
            connection.set("scm:git:git://github.com/epistola-app/valtimo-epistola-plugin.git")
            developerConnection.set("scm:git:ssh://github.com/epistola-app/valtimo-epistola-plugin.git")
        }
    }
}
