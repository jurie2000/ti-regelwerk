// Modul tooling:gates: Gates für Code-PRs (docs/002-review.md, 3.1 und 6.3).
// - `./gradlew :tooling:gates:coverage [-Pbase=origin/main] [-Pmin=80]`: Abdeckung der geänderten Zeilen (braucht koverXmlReport).
// - `./gradlew :tooling:gates:bench [-Pout=build/bench.json]`: Build über die Fixtures und die fünf MCP-Tools messen.
// - `./gradlew :tooling:gates:benchCompare -Pbaseline=<json> -Pcurrent=<json> [-Plimit=20]`: höchstens 20 % langsamer.
plugins {
    application
}

dependencies {
    implementation(project(":tooling:build"))
    implementation(project(":tooling:mcp"))
}

application {
    mainClass.set("de.tiregelwerk.gates.MainKt")
}

tasks.named<JavaExec>("run") { workingDir = rootProject.projectDir }

fun gate(
    name: String,
    args: () -> List<String>,
) = tasks.register<JavaExec>(name) {
    group = "verification"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set(application.mainClass)
    workingDir = rootProject.projectDir
    argumentProviders += CommandLineArgumentProvider { args() }
}

fun prop(
    key: String,
    default: String,
) = providers.gradleProperty(key).getOrElse(default)

gate("coverage") {
    listOf(
        "coverage",
        "--base",
        prop("base", "origin/main"),
        "--report",
        "build/reports/kover/report.xml",
        "--min",
        prop("min", "80"),
    )
}.configure { dependsOn(":koverXmlReport") }

gate("bench") { listOf("bench", "--out", prop("out", "build/bench.json")) }

gate("benchCompare") {
    listOf("bench-compare", prop("baseline", "build/bench-main.json"), prop("current", "build/bench.json"), "--limit", prop("limit", "20"))
}
