plugins {
    application
}

dependencies {
    api(project(":tooling:model"))
    implementation(project(":tooling:validate"))
    implementation(rootProject.libs.sqlite.jdbc)
}

application {
    mainClass.set("de.tiregelwerk.build.MainKt")
}

// `./gradlew :tooling:build:run` baut das Repo (Wurzel) nach `site/`, nicht das Modulverzeichnis.
tasks.named<JavaExec>("run") { workingDir = rootProject.projectDir }
