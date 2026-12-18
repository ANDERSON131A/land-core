// Root build. Module dependency direction is enforced by `checkModuleDeps`
// (docs/architecture.md); the dependency decision is recorded in
// docs/decisions/README.md (D02 and the P0 record).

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
    "land-testkit" to setOf("land-api", "land-core", "land-domain", "land-memory"),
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


