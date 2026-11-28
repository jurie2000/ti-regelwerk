dependencies {
    api(rootProject.libs.jackson.kotlin)
    api(rootProject.libs.jackson.yaml)
    api(rootProject.libs.jackson.jsr310)
    testImplementation(rootProject.libs.json.schema.validator)
}
