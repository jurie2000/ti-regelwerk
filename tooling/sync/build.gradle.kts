// Modul tooling:sync: Werkzeuge der Pflege-Pipeline spec-sync.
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

// Die Tests lesen Playbook und .claude: ohne diese Eingaben bliebe `test` nach einer Änderung dort UP-TO-DATE.
tasks.named<Test>("test") {
    inputs
        .files(
            rootProject.file("playbooks/spec-sync.yaml"),
            rootProject.fileTree(".claude") { exclude("worktrees/**", "settings.local.json") },
        ).withPathSensitivity(PathSensitivity.RELATIVE)
}
