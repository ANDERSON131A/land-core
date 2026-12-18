// Test support: virtual clock, scripted players, fixture loading, replay.
// May depend on all modules; Jackson is only allowed here (see docs/decisions/README.md).
dependencies {
    implementation(project(":land-core"))
    api("com.fasterxml.jackson.core:jackson-databind:2.23.1")

    testImplementation(project(":land-api"))
    testImplementation(project(":land-domain"))
    testImplementation(project(":land-memory"))

    tasks.test {
        systemProperty("landcore.examples", rootProject.file("examples").absolutePath)
    }
}
