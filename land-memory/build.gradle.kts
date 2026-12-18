// First in-memory transactions, ledger, index and clock wiring.
// Allowed dependencies: land-core and the public types it exposes (docs/architecture.md).
dependencies {
    api(project(":land-core"))
}
