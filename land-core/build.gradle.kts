// Command orchestration, permissions, version checks, transactions and output ports.
// Allowed dependencies: land-domain, land-api (docs/architecture.md).
dependencies {
    api(project(":land-api"))
    implementation(project(":land-domain"))
}
