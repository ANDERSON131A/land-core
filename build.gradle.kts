// Root build. Module dependency direction is enforced by `checkModuleDeps`
// (docs/architecture.md); the dependency decision is recorded in
// docs/decisions/README.md (D02 and the P0 record).

import java.io.PrintWriter
import java.io.StringWriter
import java.util.spi.ToolProvider

plugins {
    id("base")
}

allprojects {
    group = "io.github.anderson131a"
    version = "0.1.0-SNAPSHOT"

    repositories {
        mavenCentral()
    }
}

subprojects {
    apply(plugin = "java-library")

    // D02: compile with --release 21 so any JDK 21+ can build; no toolchain download.
    tasks.withType<JavaCompile>().configureEach {
        options.release.set(21)
        options.encoding = "UTF-8"
    }

    tasks.withType<Javadoc>().configureEach {
        options.encoding = "UTF-8"
        (options as StandardJavadocDocletOptions).addBooleanOption("Xdoclint:-missing", true)
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        testLogging {
            events("failed", "skipped")
            showExceptions = true
            showStackTraces = true
        }
    }

    // Shared test dependencies; module build files only declare project dependencies.
    dependencies {
        add("testImplementation", platform("org.junit:junit-bom:6.1.3"))
        add("testImplementation", "org.junit.jupiter:junit-jupiter")
        add("testRuntimeOnly", "org.junit.platform:junit-platform-launcher")
    }

    tasks.matching { it.name == "check" }.configureEach {
        dependsOn(rootProject.tasks.named("checkModuleDeps"))
    }
}

// Allowed project dependencies per module. Anything outside this table fails the build,
// so an accidental reverse dependency (domain -> core, memory -> domain, ...) is rejected.
val allowedDependencies = mapOf(
    "land-domain" to emptySet<String>(),
    "land-api" to emptySet<String>(),
    "land-core" to setOf("land-api", "land-domain"),
    "land-memory" to setOf("land-core"),
    "land-sqlite" to setOf("land-core"),
    "land-testkit" to setOf("land-api", "land-core", "land-domain", "land-memory"),
    "land-web" to setOf("land-api", "land-core", "land-memory", "land-testkit"),
)

tasks.register("checkModuleDeps") {
    group = "verification"
    description = "Fails the build when a module depends on a project outside its allowlist."
    doLast {
        for (module in subprojects) {
            val expected = allowedDependencies[module.name]
                ?: throw GradleException("module ${module.name} is missing from the dependency allowlist")
            val found = mutableSetOf<String>()
            for (configuration in module.configurations) {
                // Read declared dependencies from every configuration: in Gradle 9 the
                // declaration-only configurations (api, implementation, ...) are not
                // resolvable, but they are exactly where project dependencies live.
                for (dependency in configuration.dependencies) {
                    if (dependency is ProjectDependency) {
                        // The same contract trace runs against both stores in tests only.
                        if (module.name == "land-sqlite" && configuration.name == "testImplementation"
                            && dependency.name == "land-memory") continue
                        if (module.name == "land-testkit" && configuration.name == "testImplementation"
                            && dependency.name == "land-sqlite") continue
                        found += dependency.name
                    }
                }
            }
            val illegal = found - expected
            if (illegal.isNotEmpty()) {
                throw GradleException(
                    "illegal module dependency: ${module.name} -> " +
                        illegal.sorted().joinToString(", ") +
                        " (allowed: " + expected.sorted().joinToString(", ") + ")"
                )
            }
        }
    }
}

// Analyze compiled classes, including fully qualified references that bypass import checks.
val portableModules = listOf("land-api", "land-domain", "land-core").map { project(":$it") }
val checkPortableCore = tasks.register("checkPortableCore") {
    group = "verification"
    val jars = portableModules.map { it.tasks.named<Jar>("jar").flatMap { jar -> jar.archiveFile } }
    inputs.files(jars)
    dependsOn(jars)
    doLast {
        val jdeps = ToolProvider.findFirst("jdeps").orElseThrow()
        val output = StringWriter()
        val writer = PrintWriter(output)
        val result = jdeps.run(writer, writer, "-verbose:class", "-filter:none",
            *jars.map { it.get().asFile.absolutePath }.toTypedArray())
        check(result == 0) { output.toString() }
        val forbidden = Regex("""\s-> (java\.(net|sql|awt|nio\.file)\.|javax\.(net|sql|swing)\.|com\.sun\.net\.|org\.bukkit\.|net\.minecraft\.)|-> .* not found$""")
        val violations = output.toString().lineSequence().filter { forbidden.containsMatchIn(it.trimEnd()) }.toList()
        check(violations.isEmpty()) { "Non-portable core references:\n" + violations.joinToString("\n") }
    }
}
tasks.check { dependsOn(checkPortableCore) }

// P6.3: stage only the Java library, excluding the sandbox and database drivers.
tasks.register<Sync>("stagePortable") {
    dependsOn(checkPortableCore, "checkModuleDeps")
    into(layout.buildDirectory.dir("portable/lib"))
    for (module in portableModules + project(":land-memory")) {
        from(module.tasks.named<Jar>("jar"))
    }
}

tasks.register<Zip>("portableZip") {
    group = "distribution"
    archiveFileName.set("land-core-${project.version}-portable.zip")
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    from(tasks.named("stagePortable")) { into("lib") }
    from("docs/portable.md") { rename { "README.md" } }
    from(rootDir) {
        include("examples/consumer/Expand.java", "examples/contracts/expand.json",
                "tools/check_consumer.py", "docs/contracts.md", "docs/consistency.md")
    }
}


