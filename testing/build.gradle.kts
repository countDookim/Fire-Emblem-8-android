// Verification module: mGBA reference-data access, differential tests, allocation meter, frame benchmark.
import com.sun.management.OperatingSystemMXBean
import java.lang.management.ManagementFactory

plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":game"))
    api(project(":gba:testkit"))
    // Round-trip tests of the extraction path (IndexedPng); test scope only, the app never ships it.
    testImplementation(project(":tools:extract"))
}

/** JVM frame-time benchmark of the game loop; fails on regression. CI runs it on every push. */
tasks.register<JavaExec>("benchmark") {
    group = "verification"
    description = "Runs the JVM frame-time benchmark and writes build/reports/benchmark/frame_time.json"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("fe8.testing.FrameTimeBenchmarkKt")
    args(layout.buildDirectory.file("reports/benchmark/frame_time.json").get().asFile.absolutePath)
    jvmArgs("-XX:+UseSerialGC")
}

// Load-sensitive allocation-metering tests carry JUnit 5 `@Tag("serial")` (guarded by
// `tools/tests/test_serial_tags.py`): they run alone in `serialTest` (1 fork), while everything
// else runs in `test` on parallel forks. Reference-dump tests are I/O- and page-cache-bound:
// >3 forks on <=12 GB RAM thrashes disk/swap, while 16 GB CI runners handle 4 forks cleanly.
val totalRamGb: Long = (
    ManagementFactory.getOperatingSystemMXBean() as? OperatingSystemMXBean
)?.totalMemorySize?.div(1024L * 1024L * 1024L) ?: 8L
val parallelForks: Int = Runtime.getRuntime().availableProcessors()
    .coerceIn(1, if (totalRamGb >= 14L) 4 else 3)

// Named subsystem suites (`./gradlew :testing:test -Pfe8.suite=savemenu` or comma-separated).
val testSuites: Map<String, List<String>> = mapOf(
    "audio" to listOf("*M4a*", "*Sound*", "*Tone*", "*Audio*"),
    "savemenu" to listOf("*Save*", "*Title*", "*Difficulty*", "*HelpBox*", "*HelpPrompt*", "*BoxDialogue*"),
    "tutorial" to listOf("*EasyTutorial*", "*BoxDialogue*", "*ForecastTutorial*", "*EventShinningCursor*"),
    "battle-anim" to listOf("*BattleAnim*", "*Ekr*", "*Efx*", "*Banim*", "*BattleAis*", "*PostBattle*"),
    "events" to listOf("*Event*", "*Talk*", "*Face*", "*Chapter1*", "*Prologue*", "*GameOver*"),
    "enemy-phase" to listOf("*EnemyPhase*", "*Cp*", "*Ai*", "*Phase*", "*BmxFade*", "*MapAnim*", "*Battle*", "*LevelUp*", "*D23*"),
    "player-phase" to listOf("*PlayerPhase*", "*Move*", "*PathArrow*", "*Range*", "*Menu*", "*Forecast*", "*Target*", "*BmMap*", "*Unit*"),
    "worldmap" to listOf("*WorldMap*", "*Wm*", "*Gmap*"),
    "boot" to listOf("*Boot*", "*Wire*", "*AppRomPath*", "*OpAnim*", "*OpSubtitle*", "*Intro*", "*HealthSafety*"),
    "alloc" to emptyList(),
)

val suiteProp = providers.gradleProperty("fe8.suite").orNull?.trim()?.takeIf { it.isNotEmpty() }

// A targeted run (`--tests X` or `-Pfe8.suite=X`) keeps one-shot behaviour: every class available, no serialTest.
val targeted = suiteProp != null || gradle.startParameter.taskRequests.any { "--tests" in it.args }

// ROM-extracted test output (build dir only) that tools/tests/test_schemas.py validates.
tasks.named<Test>("test") {
    if (suiteProp != null) {
        val names = suiteProp.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        for (name in names) {
            if (name !in testSuites) {
                throw GradleException(
                    "Unknown fe8.suite '$name'. Valid suites: ${testSuites.keys.sorted().joinToString(", ")}",
                )
            }
        }
        val onlyAlloc = names == listOf("alloc")
        maxParallelForks = if ("alloc" in names) 1 else parallelForks
        if (onlyAlloc) {
            useJUnitPlatform { includeTags("serial") }
        } else {
            for (name in names) {
                for (pattern in testSuites.getValue(name)) {
                    filter.includeTestsMatching(pattern)
                }
            }
        }
    } else if (!targeted) {
        // Forks are separate JVMs with capped heap (`maxHeapSize = "768m"` in root build.gradle.kts).
        maxParallelForks = parallelForks
        // Allocation-metering methods (`@Tag("serial")`) run in `serialTest` (below), after this task.
        useJUnitPlatform { excludeTags("serial") }
        // Runs after every `test`, even a failing one.
        finalizedBy("serialTest")
    }
    // These runtime C references affect results, including whether tests can run at all.
    val decomp = System.getenv("FE8U_DECOMP")?.let(::File)
        ?: generateSequence(rootProject.projectDir.absoluteFile) { it.parentFile }
            .flatMap { sequenceOf(File(it, ".assets/decomp"), File(it, "fireemblem8u")) }
            .firstOrNull { File(it, "src/worldmap_node_data.c").isFile }
        ?: File(System.getenv("FE8_ASSETS") ?: rootProject.file(".assets").path, "decomp")
    systemProperty("fe8.decomp", decomp.absolutePath)
    inputs.files(listOf(
        File(decomp, "src/worldmap_node_data.c"),
        File(decomp, "include/constants/chapters.h"),
        File(decomp, "include/worldmap.h"),
    )).withPathSensitivity(PathSensitivity.RELATIVE)
    val extracted = layout.buildDirectory.dir("extracted")
    systemProperty("fe8.extractedOut", extracted.get().asFile.absolutePath)
    outputs.dir(extracted)
}

/** Load-sensitive `@Tag("serial")` tests: one fork, nothing else running in this task. */
tasks.register<Test>("serialTest") {
    group = "verification"
    description = "Runs the @Tag(\"serial\") allocation-metering tests alone; `test` excludes them and finalizes with this"
    val main = tasks.named<Test>("test")
    val isTargeted = targeted
    testClassesDirs = main.get().testClassesDirs
    classpath = main.get().classpath
    maxParallelForks = 1
    useJUnitPlatform { includeTags("serial") }
    // Same runtime references as `test`.
    systemProperty("fe8.decomp", main.get().systemProperties.getValue("fe8.decomp"))
    systemProperty("fe8.extractedOut", main.get().systemProperties.getValue("fe8.extractedOut"))
    onlyIf { !isTargeted }
}
