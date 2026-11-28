import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.options.Option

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

// `./gradlew :tooling:validate:archive [--dry] [--today <JJJJ-MM-TT>]` (Abschnitt 5.5). Eigene Task-Optionen,
// damit kein Gradle-eigener Schalter greift: `--dry-run` (auch `-m`) fängt Gradle selbst ab und führt dann gar nichts aus.
abstract class ArchiveTask : JavaExec() {
    @get:Input
    @get:Optional
    @get:Option(option = "dry", description = "Nur auflisten, nichts verschieben")
    abstract val dryRun: Property<Boolean>

    @get:Input
    @get:Optional
    @get:Option(option = "today", description = "Stichtag JJJJ-MM-TT (Standard: heute)")
    abstract val today: Property<String>
}

tasks.register<ArchiveTask>("archive") {
    group = "application"
    description = "Verschiebt Abgelaufenes nach archive/ (5.5)"
    mainClass.set("de.tiregelwerk.validate.ArchiveKt")
    classpath = sourceSets["main"].runtimeClasspath
    workingDir = rootProject.projectDir
    argumentProviders.add(
        CommandLineArgumentProvider {
            buildList {
                if (dryRun.getOrElse(false)) add("--dry-run")
                today.orNull?.let { addAll(listOf("--today", it)) }
            }
        },
    )
}
