plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
    application
}

kotlin {
    jvmToolchain(17)
}

application {
    mainClass.set("com.universalruntime.sync.UpstreamSyncKt")
}

dependencies {
    implementation(project(":universal-runtime-core"))
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    testImplementation(kotlin("test"))
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}

val repoRoot = rootProject.layout.projectDirectory
val upstreamDir = repoRoot.dir("upstream")
val lockFile = upstreamDir.file("upstream.lock.json")
val contractFile = upstreamDir.file("contract.json")

/** Check upstream for a new release/relevant API change and write upstream/reports/latest.md. */
tasks.register<JavaExec>("checkUpstream") {
    group = "upstream"
    description = "Compare the pinned upstream artifact with the latest upstream release (no files are modified)."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.universalruntime.sync.UpstreamSyncKt")
    args(
        "--check",
        "--lock", lockFile.asFile.absolutePath,
        "--contract", contractFile.asFile.absolutePath,
        "--report", upstreamDir.file("reports/latest.md").asFile.absolutePath,
    )
}

/** Adopt a compatible upstream update: lock + contract + generated pin, with rollback copies. */
tasks.register<JavaExec>("syncUpstream") {
    group = "upstream"
    description = "Adopt a new upstream release when the API change is compatible; reports breaking changes instead."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.universalruntime.sync.UpstreamSyncKt")
    args(
        "--apply",
        "--lock", lockFile.asFile.absolutePath,
        "--contract", contractFile.asFile.absolutePath,
        "--pin", repoRoot.file("upstream-adapter/src/main/kotlin/com/universalruntime/adapter/generated/UpstreamPin.kt").asFile.absolutePath,
        "--rollback-dir", upstreamDir.dir("rollback").asFile.absolutePath,
        "--report", upstreamDir.file("reports/latest.md").asFile.absolutePath,
    )
}

/** Offline verification of the checked-in pin, used by CI and release builds. */
tasks.register<JavaExec>("verifyUpstream") {
    group = "upstream"
    description = "Fail when the lock/contract/generated pin disagree (offline)."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.universalruntime.sync.UpstreamSyncKt")
    args(
        "--verify",
        "--lock", lockFile.asFile.absolutePath,
        "--contract", contractFile.asFile.absolutePath,
        "--pin", repoRoot.file("upstream-adapter/src/main/kotlin/com/universalruntime/adapter/generated/UpstreamPin.kt").asFile.absolutePath,
    )
}

/** Download + verify the pinned APK into the adapter assets so apps can ship it offline. */
tasks.register<JavaExec>("fetchArtifact") {
    group = "upstream"
    description = "Download the pinned upstream APK into upstream-adapter/src/main/assets (checksum verified)."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.universalruntime.sync.UpstreamSyncKt")
    args(
        "--fetch-artifact",
        "--lock", lockFile.asFile.absolutePath,
        "--asset-out", repoRoot.file("upstream-adapter/src/main/assets/anymex_runtime_host.apk").asFile.absolutePath,
    )
}

/** Measure the adapter's reflective-dispatch and conversion overhead. */
tasks.register<JavaExec>("benchmarkAdapter") {
    group = "verification"
    description = "Micro-benchmark of cached reflection dispatch and map-to-model conversion."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.universalruntime.sync.UpstreamSyncKt")
    args("--benchmark-reflection")
}

/** Analyse a locally built upstream APK and write a report (no network access). */
tasks.register<JavaExec>("analyseUpstreamApk") {
    group = "upstream"
    description = "Analyse a local APK: -Papk=/path/to/anymex_runtime_host.apk"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.universalruntime.sync.UpstreamSyncKt")
    doFirst {
        val apk = (project.findProperty("apk") as String?)
            ?: throw GradleException("Pass -Papk=/path/to/anymex_runtime_host.apk")
        args(
            "--check",
            "--offline", apk,
            "--lock", lockFile.asFile.absolutePath,
            "--contract", contractFile.asFile.absolutePath,
            "--report", upstreamDir.file("reports/latest.md").asFile.absolutePath,
        )
    }
}
