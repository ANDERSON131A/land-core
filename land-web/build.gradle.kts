plugins { application }

dependencies {
    implementation(project(":land-memory"))
    implementation(project(":land-testkit"))
    implementation("com.fasterxml.jackson.core:jackson-databind:2.23.1")
}

application { mainClass.set("io.github.anderson131a.landcore.web.LandWeb") }
