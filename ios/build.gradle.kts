// The iOS app's Kotlin half: the framework ios/app links.
//
// It compiles the Android app's own sources — the engine, the document
// stores, the ViewModels and every Compose screen — through kotlin.srcDir,
// the arrangement :desktop already uses for the glyphs and the .bangni codec.
// What Android or the JDK provides at runtime is supplied by src/iosMain:
//
//   compat/   the slice of java.*, android.* and androidx.* the shared
//             sources name, implemented over Foundation, UIKit and Skia
//   ch/lkmc/  iOS versions of the files excluded below
//
// So a new Android or JDK call in a shared file fails this build. Either the
// call belongs in compat/, or the file's platform half belongs behind a twin.
import javax.xml.parsers.DocumentBuilderFactory
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType

plugins {
    // Ships inside AGP 9's distribution: applied without a version, as in
    // :engine-core.
    id("org.jetbrains.kotlin.multiplatform")
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.aboutlibraries)
}

/** Shared tests that read the repository's files or use JUnit or JVM threads. */
val JVM_ONLY_TESTS = listOf(
    "**/*ContractTest.kt",
    "**/AtomicFilesTest.kt",
    "**/BangniProjectIoTest.kt",
    "**/CanvasTouchHandlerRecordTest.kt",
    "**/CanvasTouchHandlerTest.kt",
    "**/CompositeTest.kt",
    "**/DabBatchAllocationTest.kt",
    "**/DabGeneratorGoldenTest.kt",
    "**/EraserTogglePolicyTest.kt",
    "**/EyedropperSampleGateTest.kt",
    // Times a full-canvas fill, against the JVM's speed.
    "**/FloodFillTest.kt",
    "**/LayerNameResolverTest.kt",
    "**/PendingBatchDrainWindowTest.kt",
    "**/SandwichPolicyTest.kt",
    "**/ShareStagingTest.kt",
    "**/TileContentIndexTest.kt",
    // Android front-buffer bookkeeping that iOS leaves out.
    "**/EngineRenderPolicyTest.kt",
    "**/RedrawCompletionTrackerTest.kt",
    "**/RenderAttachmentGateTest.kt",
)

val mixboxEnabled = providers.gradleProperty("bangnidraw.mixbox")
    .map(String::toBooleanStrict)
    .getOrElse(true)

// Every twin is named *.ios.kt, so these patterns can only match shared files.
val ANDROID_ONLY_SOURCES = listOf(
    // App entry points and the Hilt graph.
    "**/BangniApp.kt",
    "**/MainActivity.kt",
    "**/LicensesActivity.kt",
    "**/data/DataModule.kt",
    // Android media, content providers and image codecs.
    "**/data/AndroidBrushPresetAssets.kt",
    "**/data/GalleryExporter.kt",
    "**/data/PreferencesFile.kt",
    "**/data/ReferenceImageCodec.kt",
    "**/data/ShareCache.kt",
    // The surface, its GL thread and the pointer adapter.
    "**/input/AndroidCanvasInput.kt",
    "**/input/Predictor.kt",
    "**/ui/canvas/CanvasSurface.kt",
    "**/ui/canvas/EngineSession.kt",
    "**/ui/platform/PlatformUi.kt",
    // graphics-core's front-buffer bookkeeping; iOS has no front buffer.
    "**/engine/core/EngineRenderPolicy.kt",
    "**/engine/core/RedrawCompletionTracker.kt",
    "**/engine/core/RenderAttachmentGate.kt",
    // Platform seams with an iOS twin.
    "**/engine/core/Monitor.kt",
    "**/engine/gl/platform/GLES30.kt",
    "**/engine/gl/platform/GlLog.kt",
    // Mixbox's Java library; the twin evaluates the same table.
    "**/engine/mixbox/MixboxMixer.kt",
)

/**
 * What aapt and AGP generate on Android: `R`, the string tables behind it, and
 * `BuildConfig` — all from the Android app's own files, so a string is still
 * added in one place.
 *
 * `ios/src/iosMain/strings` holds the few strings whose Android wording is
 * wrong on an iPhone (the gallery, the S Pen). Both locales must override the
 * same names, and only names the Android catalogue has.
 */
@CacheableTask
abstract class GenerateAndroidResources : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val androidResources: DirectoryProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val overrides: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val androidBuildFile: RegularFileProperty

    @get:Input
    abstract val mixbox: Property<Boolean>

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    private class Catalogue(
        val strings: Map<String, String>,
        val plurals: Map<String, Map<String, String>>,
    ) {
        val names get() = strings.keys + plurals.keys
        operator fun plus(other: Catalogue) =
            Catalogue(strings + other.strings, plurals + other.plurals)
    }

    @TaskAction
    fun generate() {
        val english = catalogue("values")
        val chinese = catalogue("values-b+zh+Hans")
        val unknown = chinese.names - english.names
        check(unknown.isEmpty()) { "translated but absent from values/: $unknown" }

        val out = output.get().asFile.apply { deleteRecursively(); mkdirs() }
        val strings = english.strings.keys.sorted()
        val plurals = english.plurals.keys.sorted()
        out.resolve("R.kt").writeText(rFile(strings, plurals))
        out.resolve("StringTables.kt").writeText(
            buildString {
                appendLine("package ch.lkmc.bangnidraw")
                appendLine()
                appendTable("ENGLISH", strings, plurals, english)
                appendTable("SIMPLIFIED_CHINESE", strings, plurals, chinese)
            },
        )
        val build = androidBuildFile.get().asFile.readText()
        val version = Regex("""(?m)^\s*versionName\s*=\s*"([^"]+)"""").find(build)
            ?.groupValues?.get(1) ?: error("versionName is missing from ${androidBuildFile.get()}")
        out.resolve("BuildConfig.kt").writeText(
            """
            |package ch.lkmc.bangnidraw
            |
            |object BuildConfig {
            |    val DEBUG: Boolean = Platform.isDebugBinary
            |    const val MIXBOX: Boolean = ${mixbox.get()}
            |    const val VERSION_NAME: String = "$version"
            |}
            |
            """.trimMargin().replace("Platform.", "kotlin.native.Platform."),
        )
    }

    private fun catalogue(folder: String): Catalogue {
        val base = parse(androidResources.get().file("$folder/strings.xml").asFile)
        val file = overrides.get().file("$folder/strings.xml").asFile
        val changes = parse(file)
        val unknown = changes.names - base.names
        check(unknown.isEmpty()) { "$file overrides strings Android does not have: $unknown" }
        val other = overrides.get().asFile.listFiles().orEmpty()
            .map { it.resolve("strings.xml") }.filter { it.isFile && it != file }
        other.forEach {
            check(parse(it).names == changes.names) { "$file and $it must override the same strings" }
        }
        return base + changes
    }

    private fun parse(file: File): Catalogue {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
        val strings = LinkedHashMap<String, String>()
        val plurals = LinkedHashMap<String, Map<String, String>>()
        for (index in 0 until root.childNodes.length) {
            val node = root.childNodes.item(index) as? org.w3c.dom.Element ?: continue
            val name = node.getAttribute("name")
            when (node.tagName) {
                "string" -> strings[name] = decode(node.textContent)
                "plurals" -> {
                    val items = node.getElementsByTagName("item")
                    plurals[name] = (0 until items.length).associate {
                        val item = items.item(it) as org.w3c.dom.Element
                        item.getAttribute("quantity") to decode(item.textContent)
                    }
                    check("other" in plurals.getValue(name)) { "$name has no `other` form" }
                }
                else -> error("$file: <${node.tagName}> is not supported on iOS yet")
            }
        }
        return Catalogue(strings, plurals)
    }

    /** aapt's text rules: surrounding quotes keep spaces, and backslash escapes. */
    private fun decode(raw: String): String {
        val trimmed = raw.trim()
        val quoted = trimmed.length >= 2 && trimmed.startsWith('"') && trimmed.endsWith('"')
        val text = if (quoted) trimmed.substring(1, trimmed.length - 1) else trimmed.replace(Regex("""\s+"""), " ")
        val out = StringBuilder()
        var at = 0
        while (at < text.length) {
            val char = text[at++]
            if (char != '\\' || at == text.length) {
                out.append(char)
                continue
            }
            when (val escaped = text[at++]) {
                'n' -> out.append('\n')
                't' -> out.append('\t')
                'u' -> {
                    out.append(text.substring(at, at + 4).toInt(16).toChar())
                    at += 4
                }
                else -> out.append(escaped)
            }
        }
        return out.toString()
    }

    private fun rFile(strings: List<String>, plurals: List<String>) = buildString {
        appendLine("package ch.lkmc.bangnidraw")
        appendLine()
        appendLine("/** Ids into [ENGLISH] and [SIMPLIFIED_CHINESE]. */")
        appendLine("object R {")
        appendLine("    object string {")
        strings.forEachIndexed { index, name -> appendLine("        const val $name: Int = $index") }
        appendLine("    }")
        appendLine("    object plurals {")
        plurals.forEachIndexed { index, name -> appendLine("        const val $name: Int = $index") }
        appendLine("    }")
        appendLine("    object mipmap {")
        appendLine("        const val ic_launcher_bg: Int = 0")
        appendLine("    }")
        appendLine("}")
    }

    private fun StringBuilder.appendTable(
        name: String,
        strings: List<String>,
        plurals: List<String>,
        catalogue: Catalogue,
    ) {
        appendLine("internal val $name = StringTable(")
        appendLine("    strings = arrayOf(")
        strings.forEach { appendLine("        ${catalogue.strings[it]?.let(::literal)},") }
        appendLine("    ),")
        appendLine("    plurals = arrayOf(")
        plurals.forEach { key ->
            val forms = catalogue.plurals[key]?.entries
                ?.joinToString { "${literal(it.key)} to ${literal(it.value)}" }
            appendLine("        ${forms?.let { "mapOf($it)" }},")
        }
        appendLine("    ),")
        appendLine(")")
        appendLine()
    }

    private fun literal(text: String) = buildString {
        append('"')
        for (char in text) {
            when (char) {
                '\\', '"', '$' -> append('\\').append(char)
                '\n' -> append("\\n")
                '\t' -> append("\\t")
                else -> append(char)
            }
        }
        append('"')
    }
}

val generateAndroidResources by tasks.registering(GenerateAndroidResources::class) {
    androidResources = layout.projectDirectory.dir("../app/src/main/res")
    overrides = layout.projectDirectory.dir("src/iosMain/strings")
    androidBuildFile = layout.projectDirectory.file("../app/build.gradle.kts")
    mixbox = mixboxEnabled
    output = layout.buildDirectory.dir("generated/androidResources")
}

/**
 * The JVM suites, adapted to a simulator process: no commas in test names,
 * which Kotlin/Native refuses, src/iosTest's temporary directories, and an
 * absolute path to the brushes, since there is no working directory.
 */
val stageSharedTests by tasks.registering(Sync::class) {
    from("../engine-core/src/jvmSharedTest/kotlin")
    from("../app/src/test/java/ch/lkmc/bangnidraw/data") { into("ch/lkmc/bangnidraw/data") }
    exclude(JVM_ONLY_TESTS)
    includeEmptyDirs = false
    val testName = Regex("fun `[^`]*`")
    val brushes = Regex("\"[./a-z]*src/main/assets/brushes\"")
    val brushesPath = file("../app/src/main/assets/brushes").canonicalPath
    inputs.property("brushes", brushesPath)
    filter { line: String ->
        line.replace(testName) { it.value.replace(",", "") }
            .replace("kotlin.io.path.createTempDirectory", "ch.lkmc.bangnidraw.createTempDirectory")
            .replace(brushes, Regex.escapeReplacement("\"$brushesPath\""))
    }
    into(layout.buildDirectory.dir("generated/sharedTests"))
}

kotlin {
    val targets: List<KotlinNativeTarget> = listOf(iosArm64(), iosSimulatorArm64())
    targets.forEach { target ->
        target.binaries.framework {
            baseName = "BangniKit"
            isStatic = true
        }
        target.binaries.getTest(NativeBuildType.DEBUG).linkerOpts("-framework", "OpenGLES", "-lz", "-lsqlite3")
    }

    compilerOptions {
        optIn.addAll(
            "androidx.compose.foundation.ExperimentalFoundationApi",
            "androidx.compose.material3.ExperimentalMaterial3Api",
            "kotlin.concurrent.atomics.ExperimentalAtomicApi",
            "kotlin.experimental.ExperimentalNativeApi",
            "kotlin.experimental.ExperimentalObjCRefinement",
            "kotlinx.cinterop.BetaInteropApi",
            "kotlinx.cinterop.ExperimentalForeignApi",
        )
    }

    sourceSets {
        iosMain {
            kotlin.srcDirs(
                "../engine-core/src/jvmShared/kotlin",
                "../engine-gl/src/jvmShared/kotlin",
                "../engine-gl/src/${if (mixboxEnabled) "mixbox" else "nomixbox"}/kotlin",
                "../app/src/main/java",
            )
            if (mixboxEnabled) kotlin.srcDir("src/mixbox/kotlin")
            kotlin.srcDir(generateAndroidResources)
            kotlin.exclude(ANDROID_ONLY_SOURCES)

            dependencies {
                implementation(compose.runtime)
                implementation(compose.foundation)
                implementation(compose.material3)
                implementation(compose.materialIconsExtended)
                implementation(compose.ui)
                implementation(libs.jetbrains.lifecycle.runtime.compose)
                implementation(libs.jetbrains.lifecycle.viewmodel.compose)
                implementation(libs.jetbrains.navigation.compose)
                implementation(libs.androidx.datastore.preferences.core)
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.serialization.json)
            }
        }
        iosTest {
            // The shared suites, on the java.* twins the app runs on.
            kotlin.srcDir(stageSharedTests)

            dependencies {
                implementation(kotlin("test"))
            }
        }
    }
}

// Third-party notices: what the iosArm64 framework links, plus desktop/config
// for Skia and the libraries inside Skiko, which both apps get from the same
// Skiko release. The LWJGL natives in there are desktop-only.
val noticesDefinitions = layout.buildDirectory.file("generated/notices/aboutlibraries.json")

// AboutLibraries only reads configurations named *RuntimeClasspath or
// *CompileClasspath, and a native target has neither. This one resolves to
// exactly what the device framework is compiled against.
val linkedLibraries = configurations.named("iosArm64CompileKlibraries")
configurations.register("noticesRuntimeClasspath") {
    isCanBeConsumed = false
    isCanBeResolved = true
    extendsFrom(linkedLibraries.get())
    val source = linkedLibraries.get().attributes
    source.keySet().forEach { key ->
        @Suppress("UNCHECKED_CAST")
        attributes.attribute(key as Attribute<Any>, source.getAttribute(key)!!)
    }
}

val stageNoticesConfig by tasks.registering(Sync::class) {
    from("../desktop/config") {
        exclude("**/*glfw*", "**/*libffi*", "**/*liburing*", "**/*lwjgl*", "**/*mixbox*")
    }
    from("config") {
        if (!mixboxEnabled) exclude("**/*mixbox*")
    }
    into(layout.buildDirectory.dir("generated/notices/config"))
}

aboutLibraries {
    offlineMode = true
    collect {
        configPath = layout.buildDirectory.dir("generated/notices/config").get().asFile
        fetchRemoteLicense = false
        fetchRemoteFunding = false
        filterVariants.add("notices")
    }
    export {
        outputFile = noticesDefinitions
        prettyPrint = true
    }
    library {
        requireLicense = true
    }
    license {
        strictMode = com.mikepenz.aboutlibraries.plugin.StrictMode.FAIL
        allowedLicenses.addAll(
            "Apache-2.0", "BSD-2-Clause", "BSD-3-Clause", "FTL", "IJG", "LicenseRef-Adobe-DNG-SDK",
            "MIT", "MIT-Modern-Variant", "Unicode-3.0", "Zlib", "libpng-2.0",
        )
        // Mixbox is non-commercial (ADR 0003) and allowed for it alone.
        allowedLicensesMap = mapOf("CC-BY-NC-4.0" to listOf("com.scrtwpns:mixbox"))
    }
}

tasks.matching { it.name == "exportLibraryDefinitions" }.configureEach { dependsOn(stageNoticesConfig) }

val noticesScript = rootProject.layout.projectDirectory.file("scripts/android_notices.py")

val checkThirdPartyNotices by tasks.registering(Exec::class) {
    dependsOn("exportLibraryDefinitions")
    inputs.file(noticesScript)
    inputs.file(noticesDefinitions)
    val definitions = noticesDefinitions.get().asFile.absolutePath
    commandLine("python3", "-I", noticesScript.asFile.absolutePath, "check", definitions, "-q")
}

/** The text behind About > Open-source licenses. */
val renderThirdPartyNotices by tasks.registering(Exec::class) {
    dependsOn(checkThirdPartyNotices)
    inputs.file(noticesScript)
    inputs.file(noticesDefinitions)
    val output = layout.buildDirectory.file("generated/notices/Third-Party-Notices.txt")
    outputs.file(output)
    val header = """
        BangniDraw for iOS: third-party notices

        BangniDraw's own code is released under the Unlicense. This app also
        bundles the third-party components below, which keep their own licenses.
        Each entry names the component, its version, its license, its source and
        the full license and notice texts.
    """.trimIndent()
    commandLine(
        "python3", "-I", noticesScript.asFile.absolutePath,
        "render", noticesDefinitions.get().asFile.absolutePath,
        "-o", output.get().asFile.absolutePath,
        "--header", header,
    )
}
