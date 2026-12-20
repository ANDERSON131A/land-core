dependencies {
    api(project(":land-core"))
    testImplementation(project(":land-memory"))
    runtimeOnly("org.xerial:sqlite-jdbc:3.55.0.0")
}

tasks.test {
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    // The crash fixture must run in an isolated JVM, not the Gradle worker.
    systemProperty("land.crash.classpath", sourceSets.test.get().runtimeClasspath.asPath)
}

// Opt-in probes stay out of the runtime adapter and the portable archive.
val compileLoad = tasks.register<JavaCompile>("compileLoad") {
    source(rootProject.files("tools/MixedLoad.java", "tools/SqliteLoad.java", "tools/LiveRecovery.java"))
    classpath = sourceSets.test.get().runtimeClasspath
    destinationDirectory.set(layout.buildDirectory.dir("load-classes"))
}

tasks.register<JavaExec>("sqliteLoad") {
    group = "verification"
    classpath(compileLoad, sourceSets.test.get().runtimeClasspath)
    mainClass.set("SqliteLoad")
    maxHeapSize = "512m"
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}

tasks.register<JavaExec>("liveRecovery") {
    group = "verification"
    classpath(compileLoad, sourceSets.test.get().runtimeClasspath)
    mainClass.set("LiveRecovery")
    args(providers.gradleProperty("seconds").getOrElse("180"))
    maxHeapSize = "512m"
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}
