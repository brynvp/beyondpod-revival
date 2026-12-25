import groovy.json.JsonOutput
import groovy.namespace.QName
import groovy.util.Node
import groovy.xml.XmlParser
import java.text.SimpleDateFormat
import java.util.Date
import java.util.TimeZone

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
}

/** What a git command prints, or null without git or outside a checkout. */
fun git(vararg arguments: String): String? = runCatching {
    providers.exec {
        workingDir = rootDir
        commandLine("git", *arguments)
        isIgnoreExitValue = true
    }.let { run -> run.standardOutput.asText.get().trim().takeIf { run.result.get().exitValue == 0 } }
}.getOrNull()

/**
 * When the code that is being built was last changed, in seconds: the time of the commit, or now while there are changes
 * that are not committed. The version code and the time in About both come from it, so:
 * - every build of newer code has a higher version code, also a local debug build, and Android refuses an older build
 *   over a newer one (an older build cannot open a newer database);
 * - "play" and "foss" from the same commit have the same version code;
 * - a build from a commit holds nothing of the moment it was made, so it can be reproduced bit for bit.
 * `-PbuildSeconds=...` sets it by hand, for a build from sources without git.
 */
val buildSeconds: Long = (findProperty("buildSeconds") as String?)?.toLong()
    ?: git("log", "-1", "--format=%ct")?.toLongOrNull()?.takeIf { git("status", "--porcelain")?.isEmpty() == true }
    ?: (System.currentTimeMillis() / 1000)

/** 2026-01-01 00:00 UTC. Counted from there, the version code stays below the limit of Google Play until 2092. */
val versionCodeStart = 1_767_225_600L

val buildTime: String = SimpleDateFormat("yyyy-MM-dd HH:mm").let {
    it.timeZone = TimeZone.getTimeZone("UTC")
    it.format(Date(buildSeconds * 1000))
} + " UTC"

android {
    namespace = "com.wittrplayer.app"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "com.wittrplayer.app"
        minSdk = 26
        targetSdk = 36
        versionCode = (buildSeconds - versionCodeStart).coerceIn(1, 2_100_000_000).toInt()
        versionName = "0.9.0-beta"

        // When the code was last changed, see buildSeconds. About shows it with the version.
        buildConfigField("String", "BUILD_TIME", "\"$buildTime\"")
        buildConfigField("long", "VERSION_CODE_START", "${versionCodeStart}L")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = true   // see proguard-rules.pro
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    // "play" has Google Cast, for Google Play and the APKs on GitHub. "foss" has nothing proprietary, for F-Droid.
    flavorDimensions += "store"
    productFlavors {
        create("play") {
            dimension = "store"
            isDefault = true
        }
        create("foss") { dimension = "store" }
    }

    // An encrypted list of the libraries that only Google can read. F-Droid refuses APKs with it.
    dependenciesInfo { includeInApk = false }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

// Exported schemas are the starting point for the migration tests
android.sourceSets.getByName("androidTest").assets.directories.add("$projectDir/schemas")
// The podcast lists of other apps, for the unit tests and the device tests
android.sourceSets.getByName("androidTest").resources.directories.add("$projectDir/src/test/resources")

// Room schema export directory
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

// ── Open-source licences ─────────────────────────────────────────────────────

/**
 * Writes the libraries in the app, with their licences, for the licences screen. A library whose licence is not in the list
 * below stops the build: check first whether that licence allows use in this app.
 */
abstract class LicencesTask : DefaultTask() {
    /** Each library ("group:name:version") with the licence that its POM names. */
    @get:Input abstract val libraries: MapProperty<String, String>
    @get:InputFiles abstract val texts: ConfigurableFileCollection
    /** Only true for the build with Google Cast. */
    @get:Input abstract val allowsPlayServices: Property<Boolean>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun write() {
        val unknown = mutableListOf<String>()
        val google = listOf("com.google.android.gms", "com.google.firebase", "com.google.android.datatransport", "com.google.android.play")
        if (!allowsPlayServices.get()) {
            val refused = libraries.get().keys.filter { library -> google.any { library.startsWith("$it:") || library.startsWith("$it.") } }
            if (refused.isNotEmpty()) throw GradleException("Google's services are not allowed in this build:\n" + refused.joinToString("\n"))
        }
        val licences = libraries.get().mapValues { (library, name) ->
            when {
                name.contains("apache", ignoreCase = true) && name.contains("2.0") -> "Apache-2.0"
                name.startsWith("BSD-3-Clause") -> "BSD-3-Clause"
                // Proprietary: Google Play services, for Cast. LICENSE has an additional permission for it.
                allowsPlayServices.get() && library.startsWith("com.google.android.gms:") &&
                    name.startsWith("Android Software Development Kit License") -> "Android-SDK"
                else -> "".also { unknown += "$library: ${name.ifEmpty { "no licence" }}" }
            }
        }
        if (unknown.isNotEmpty()) throw GradleException("Licences that were not checked yet:\n" + unknown.joinToString("\n"))
        val groups = licences.entries.groupBy { it.key.substringBefore(':') to it.value }.toSortedMap(compareBy({ it.first }, { it.second }))
            .map { (key, entries) ->
                mapOf("group" to key.first, "licence" to key.second, "libraries" to entries.map { it.key.substringAfter(':').replace(':', ' ') }.sorted())
            }
        // Data inside OkHttp with a licence of its own, which the POM does not mention
        val suffixes = mapOf("group" to "publicsuffix.org", "licence" to "MPL-2.0", "libraries" to listOf("Public Suffix List, part of okhttp"))
        val dir = outputDir.get().asFile.resolve("licences").apply { deleteRecursively(); mkdirs() }
        dir.resolve("libraries.json").writeText(JsonOutput.toJson(groups + suffixes))
        texts.forEach { it.copyTo(dir.resolve(it.name)) }
    }
}

/** The licence in the POM of each library, or in the POM of its parent. */
fun licencesOf(ids: Collection<String>): Map<String, String> {
    fun Node.child(name: String): Node? = children().filterIsInstance<Node>().firstOrNull {
        val tag = it.name()
        (if (tag is QName) tag.localPart else tag.toString()) == name
    }
    fun Node.value(name: String) = child(name)?.text()?.trim().orEmpty()
    val poms = configurations.detachedConfiguration(*ids.map { dependencies.create("$it@pom") }.toTypedArray())
        .apply { isTransitive = false }.incoming.artifacts.artifacts
        .associate { (it.id.componentIdentifier as ModuleComponentIdentifier).run { "$group:$module:$version" } to XmlParser(false, false).parse(it.file) }
    return ids.associateWith { id ->
        val pom = poms[id] ?: return@associateWith ""
        val licence = pom.child("licenses")?.child("license")
        val parent = pom.child("parent")
        when {
            licence != null -> "${licence.value("name")} ${licence.value("url")}"
            parent != null -> "${parent.value("groupId")}:${parent.value("artifactId")}:${parent.value("version")}".let { licencesOf(listOf(it)).getValue(it) }
            else -> ""
        }
    }
}

androidComponents.onVariants { variant ->
    val task = tasks.register<LicencesTask>("write${variant.name.replaceFirstChar { it.uppercase() }}Licences") {
        libraries.set(variant.runtimeConfiguration.incoming.artifacts.resolvedArtifacts.map { artifacts ->
            licencesOf(artifacts.mapNotNull { it.id.componentIdentifier as? ModuleComponentIdentifier }
                .map { "${it.group}:${it.module}:${it.version}" }.distinct())
        })
        texts.from(fileTree("licences"), rootProject.file("LICENSE"))
        allowsPlayServices.set(variant.flavorName == "play")
    }
    variant.sources.assets?.addGeneratedSourceDirectory(task, LicencesTask::outputDir)
}

// Hilt 2.61 ships a Kotlin metadata reader that stops at Kotlin 2.4. Remove once Hilt supports 2.5.
configurations.configureEach {
    resolutionStrategy.force(libs.kotlin.metadata.jvm)
}

dependencies {
    // Compose BOM
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.activity.compose)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    // Navigation
    implementation(libs.navigation.compose)

    // Lifecycle + ViewModel
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.androidx.paging.compose)

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.hilt.work)
    ksp(libs.hilt.ext.compiler)

    // Room
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // DataStore
    implementation(libs.datastore.preferences)

    // Media3
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.ui)
    implementation(libs.media3.datasource.okhttp)

    // Google Cast. Never use anything from Google Play services outside the "play" build.
    "playImplementation"(libs.media3.cast)
    "playImplementation"(libs.cast.framework)
    "playImplementation"(libs.mediarouter)

    // Networking
    implementation(libs.okhttp)

    // Coil
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    // DocumentFile (SAF helper for virtual folder feeds)
    implementation(libs.documentfile)

    // WorkManager
    implementation(libs.work.runtime.ktx)

    // Coroutines
    implementation(libs.kotlinx.coroutines.android)

    // Gson
    implementation(libs.gson)

    // Reorderable (drag-to-reorder for queue and playlists — sh.calvin.reorderable)
    implementation(libs.reorderable)

    // AndroidX Core
    implementation(libs.core.ktx)
    implementation(libs.appcompat)

    // Testing
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.room.testing)
    testImplementation(libs.mockk)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
}
