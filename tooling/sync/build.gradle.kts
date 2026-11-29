// Modul tooling:sync: Werkzeuge der Pflege-Pipeline spec-sync (docs/001-pflege.md, Abschnitt 5).
plugins {
    application
}

dependencies {
    api(project(":tooling:model"))
    implementation(project(":tooling:validate"))
    implementation(rootProject.libs.pdfbox)
    implementation(rootProject.libs.jsoup)
}

application {
    mainClass.set("de.tiregelwerk.sync.MainKt")
}

// `./gradlew :tooling:sync:run --args="run-state ..."` arbeitet im Repo (Wurzel), nicht im Modulverzeichnis.
tasks.named<JavaExec>("run") { workingDir = rootProject.projectDir }
