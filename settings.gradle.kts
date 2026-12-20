// Module layout follows docs/architecture.md. Order lists the dependency direction:
// domain and api depend on nothing, core depends on them, memory on core, testkit on all.
rootProject.name = "land-core"

include(
    "land-domain",
    "land-api",
    "land-core",
    "land-memory",
    "land-testkit",
    "land-web",
    "land-sqlite",
)
