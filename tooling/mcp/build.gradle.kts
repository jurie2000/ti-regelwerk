// Modul tooling:mcp: stdio-MCP-Server (Abschnitt 8), als Fat JAR `ti-regelwerk-mcp.jar`.
plugins {
    application
    alias(libs.plugins.shadow)
}

dependencies {
    implementation(rootProject.libs.mcp.sdk.server)
    implementation(rootProject.libs.sqlite.jdbc)
    // Nur für Tests: Fixture-Datenbank mit SqliteBuilder bauen. Nicht im Produktiv-JAR.
    testImplementation(project(":tooling:build"))
}

application {
    mainClass.set("de.tiregelwerk.mcp.MainKt")
}

tasks.shadowJar {
    archiveFileName.set("ti-regelwerk-mcp.jar")
    mergeServiceFiles()
}
