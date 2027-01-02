import com.android.build.api.variant.FilterConfiguration
import com.android.build.api.variant.impl.VariantOutputImpl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// A bundle holds all types in one file, and the Android plugin 8.10 cannot make one while there are
// files for each type. So a bundle needs a call of Gradle of its own.
val askedFor = gradle.startParameter.taskNames.map { it.substringAfterLast(':') }
val bundling = askedFor.any { it.startsWith("bundle") }
require(!bundling || askedFor.none { it.startsWith("assemble") }) { "Ask for the bundle and the APKs one after the other." }

// Files that libraries bring along and nothing reads while the app runs.
val unusedFiles = listOf(
    "/kotlin/**", "/kotlin-tooling-metadata.json", "/DebugProbesKt.bin", // Kotlin's reflection and debugger
    "/META-INF/*.version", "/META-INF/versions/**", // for tools
    "/META-INF/androidx/**/LICENSE.txt", // the same text as assets/licenses/Apache-2.0.txt
    "/okhttp3/internal/publicsuffix/**", // for cookies, which MapLibre's client does not take
)

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "zone.disinfo.wx"
    compileSdk = 35

    val diagLogUrl = providers.gradleProperty("wx.diagLogUrl").getOrElse("")
    val diagLogToken = providers.gradleProperty("wx.diagLogToken").getOrElse("")

    defaultConfig {
        applicationId = "zone.disinfo.wx"
        minSdk = 26
        targetSdk = 35
        // Each file gets this times ten, plus a digit for its processor type; see below.
        versionCode = 10
        versionName = "0.2.7-preview"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "DIAG_LOG_URL", "\"${diagLogUrl.replace("\"", "")}\"")
        buildConfigField("String", "DIAG_LOG_TOKEN", "\"${diagLogToken.replace("\"", "")}\"")
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        create("benchmark") {
            initWith(getByName("release"))
            isDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
            proguardFiles("benchmark-rules.pro")
        }
        create("preview") {
            initWith(getByName("release"))
            isDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
            if (diagLogUrl.isNotEmpty()) proguardFiles("diag-rules.pro")
        }
    }
    splits {
        abi {
            isEnable = !bundling
            reset()
            include("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
            isUniversalApk = true
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // Android runs both from the app file when they are not packed, and need not write them out
        // a second time. What goes over the air is packed as a whole; docs/app-size.md has the numbers.
        dex.useLegacyPackaging = false
        jniLibs.useLegacyPackaging = false
    }
    // Hosted cities, regional sheets and dresses are served on demand from Cloudflare R2 (packs.disinfo.zone).
    // The files remain in src/main/assets/ for offline JVM tests and scripts/places/publish.py; pass
    // -Pwx.bundlePlaces=true to embed all 103.5 MB directly into an offline-only APK.
    val bundlePlaces = providers.gradleProperty("wx.bundlePlaces").map { it.toBoolean() }.getOrElse(false)
    androidResources {
        noCompress += listOf("pack", "quick", "looks", "sheets", "dress")
        if (!bundlePlaces) {
            ignoreAssetsPattern = "!*.pack:!*.quick:!*.looks:!*.sheets:!*.dress"
        }
    }
    testOptions { unitTests.isReturnDefaultValues = true }
    lint {
        abortOnError = true
        checkReleaseBuilds = true
        htmlReport = true
        xmlReport = true
    }
}

// Many tests open files of the repository by their path: packs, dresses, lists, shaders. Gradle knows nothing of that by itself and would give back the green
// result of last time when only such a file has changed. scripts/ci/test_contracts.py sees to it that no folder is forgotten here.
tasks.withType<Test>().configureEach {
    // Most of the time goes into printing cities, one after another. Three at once leave a core of the four that CI has to lint, which runs beside them.
    maxParallelForks = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 3)
    inputs.files(fileTree("src"), fileTree("../scripts/ci/fixtures"), fileTree("../scripts/river")).withPropertyName("filesThatTestsOpen").withPathSensitivity(PathSensitivity.RELATIVE)
}

// One file for each processor type, the universal one first, in the order in which a store must
// prefer them. docs/app-size.md says who needs which.
val processorTypes = listOf(null, "armeabi-v7a", "arm64-v8a", "x86", "x86_64")

androidComponents {
    onVariants { variant ->
        if (!variant.debuggable) variant.packaging.resources.excludes.addAll(unusedFiles)
        for (output in variant.outputs) {
            val type = output.filters.find { it.filterType == FilterConfiguration.FilterType.ABI }?.identifier
            val place = processorTypes.indexOf(type)
            check(place >= 0) { "Give $type a place" }
            output.versionCode.set(output.versionCode.get() * 10 + place)
            // Tests and benchmarks install the universal file; only what people get is split.
            if (type != null) output.enabled.set(variant.buildType in listOf("preview", "release"))
            val name = (output as VariantOutputImpl).outputFileName
            if (type == null) name.set(name.get().replace("-universal", "")) // As CI and the scripts know it.
            else if (variant.buildType == "preview") name.set("wx-viewer-$type.apk")
        }
    }
}

/**
 * MapLibre drops all names of a tile when one letter's file is missing. The app packs the letters that
 * Old Standard has; every other range gets a file without letters, so an odd one is left out alone.
 */
abstract class BlankGlyphs : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val packed: DirectoryProperty

    @get:OutputDirectory abstract val out: DirectoryProperty

    @TaskAction
    fun make() {
        val root = out.get().asFile.apply { deleteRecursively() }
        fun field(number: Int, bytes: ByteArray) =
            byteArrayOf((number shl 3 or 2).toByte(), bytes.size.toByte()) + bytes
        packed.get().asFile.listFiles().orEmpty().filter { it.isDirectory }.forEach { font ->
            val to = root.resolve("land/glyphs/${font.name}").apply { mkdirs() }
            for (from in 0..0xffff step 256) {
                val range = "$from-${from + 255}"
                if (font.resolve("$range.pbf").exists()) continue
                val stack = field(1, font.name.toByteArray()) + field(2, range.toByteArray())
                to.resolve("$range.pbf").writeBytes(field(1, stack))
            }
        }
    }
}

val blankGlyphs =
    tasks.register<BlankGlyphs>("blankGlyphs") {
        packed.set(layout.projectDirectory.dir("src/main/assets/land/glyphs"))
    }

androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(blankGlyphs, BlankGlyphs::out)
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    // Foundation 1.8.3 dispatches a slider's press before its tap, even when DOWN/UP
    // arrive together. Older dispatch could seek back to the previous touch position.
    val composeBom = platform("androidx.compose:compose-bom:2025.06.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("org.maplibre.gl:android-sdk:11.8.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // So that a phone makes the parts of the first picture ready before they are asked for (src/main/baseline-prof.txt), however the app got there.
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")

    // Local rules that need no device: sky contrast, insights, alert decisions, parsing.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")

    // Match MapLibre's runtime client for isolated, test-only tile transport fixtures.
    androidTestImplementation("com.squareup.okhttp3:okhttp:4.12.0")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
