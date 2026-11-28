plugins {
    application
}

dependencies {
    api(project(":tooling:model"))
    implementation(rootProject.libs.json.schema.validator)
}

application {
    mainClass.set("de.tiregelwerk.validate.MainKt")
}

// `./gradlew :tooling:validate:run` prüft standardmäßig das Repo (Wurzel), nicht das Modulverzeichnis.
tasks.named<JavaExec>("run") { workingDir = rootProject.projectDir }
