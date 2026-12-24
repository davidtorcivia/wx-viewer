import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "zone.disinfo.wx"
    compileSdk = 35

    defaultConfig {
        applicationId = "zone.disinfo.wx"
        minSdk = 26
        targetSdk = 35
        versionCode = 10
        versionName = "0.2.7-preview"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    testOptions { unitTests.isReturnDefaultValues = true }
    lint {
        abortOnError = true
        checkReleaseBuilds = true
        htmlReport = true
        xmlReport = true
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
    add("benchmarkImplementation", "androidx.profileinstaller:profileinstaller:1.4.1")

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
