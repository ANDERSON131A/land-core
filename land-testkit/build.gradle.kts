import java.nio.file.Files

// Test support: virtual clock, scripted players, fixture loading, replay.
// May depend on all modules; Jackson is only allowed here (see docs/decisions/README.md).
tasks.register<JavaExec>("mixedReplay") {
    group = "verification"
    description = "Replay all mixed scenarios and export the scripts and audited frames."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("io.github.anderson131a.landcore.testkit.MixedReplay")
    val reports = layout.buildDirectory.dir("reports/mixed-replay")
    doFirst {
        val directory = reports.get().asFile.toPath()
        Files.createDirectories(directory)
        val run = Files.createTempDirectory(directory, "run-")
        logger.lifecycle("Mixed replay reports: $run")
        args(run.toString())
    }
}

tasks.register<JavaExec>("mixedStress") {
    group = "verification"
    description = "Check seeded mixed auctions against an independent accounting model."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("io.github.anderson131a.landcore.testkit.MixedStress")
    maxHeapSize = "512m"
    val replay = providers.gradleProperty("stressTrace").orNull
    if (replay != null) args(rootProject.file(replay).absolutePath)
    else args(providers.gradleProperty("seed").getOrElse("808"),
        providers.gradleProperty("rounds").getOrElse("1000"),
        layout.buildDirectory.dir("reproducers").get().asFile.absolutePath)
}

tasks.register<Test>("storeStress") {
    group = "verification"
    description = "Compare randomized memory and SQLite auctions with terminal write failures."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    filter { includeTestsMatching("*StoreStressTest") }
    systemProperty("stress.seed", providers.gradleProperty("seed").getOrElse("808"))
    systemProperty("stress.rounds", providers.gradleProperty("rounds").getOrElse("60"))
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    maxHeapSize = "512m"
    testLogging.showStandardStreams = true
    outputs.upToDateWhen { false }
}

tasks.processResources {
    from(rootProject.file("examples/scenarios/auction.json")) { into("scenarios") }
}

dependencies {
    implementation(project(":land-core"))
    implementation(project(":land-memory"))
    api("com.fasterxml.jackson.core:jackson-databind:2.23.1")

    testImplementation(project(":land-api"))
    testImplementation(project(":land-domain"))
    testImplementation(project(":land-sqlite"))

    tasks.test {
        jvmArgs("--enable-native-access=ALL-UNNAMED")
        systemProperty("landcore.examples", rootProject.file("examples").absolutePath)
    }
}
