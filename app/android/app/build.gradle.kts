plugins {
    id("com.android.application")
}

val coreDir = rootDir.resolve("../../core")
val generatedKotlin = layout.buildDirectory.dir("generated/uniffi/kotlin")
val generatedJni = layout.buildDirectory.dir("generated/jniLibs")
// The CAS library for the optional module "Maths tools" (../cas takes it from here).
val generatedCasJni = layout.buildDirectory.dir("generated/casJniLibs")
// The Typst library for the optional module "Typeset PDF" (../typeset takes it from here).
val generatedTypesetJni = layout.buildDirectory.dir("generated/typesetJniLibs")
val vendorAssets = layout.buildDirectory.dir("generated/vendorAssets")

val buildRustCore by tasks.registering(Exec::class) {
    description = "Builds the Rust core (nb-ffi) for Android and generates Kotlin bindings."
    inputs.dir(coreDir.resolve("crates"))
    inputs.file(coreDir.resolve("Cargo.toml"))
    inputs.file(coreDir.resolve("Cargo.lock"))
    inputs.dir(rootDir.resolve("../../typeset/src"))
    inputs.file(rootDir.resolve("../../typeset/Cargo.lock"))
    outputs.dir(generatedKotlin)
    outputs.dir(generatedJni)
    outputs.dir(generatedCasJni)
    outputs.dir(generatedTypesetJni)
    commandLine(
        "bash", rootDir.resolve("build-core.sh").path,
        generatedJni.get().asFile.path, generatedKotlin.get().asFile.path, "release",
        generatedCasJni.get().asFile.path,
        generatedTypesetJni.get().asFile.path,
    )
}

// Web files shared with Kahie Web that the app uses: MathJax, the typeset font, icons.
// pdf.js is left out (Android renders PDFs with the core), which saves 1.8 MB.
val syncVendorAssets by tasks.registering(Sync::class) {
    from(rootDir.resolve("../web/vendor")) { exclude("pdfjs/**") }
    into(vendorAssets)
}

android {
    namespace = "app.kahie"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.kahie"
        minSdk = 31
        targetSdk = 35
        // CI passes its run number so each build installs as an update over the previous one.
        versionCode = System.getenv("KAHIE_VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = "0.1.0-alpha.29"
        // Native code for the ABIs in -Pkahie.abis (comma-separated, e.g. arm64-v8a); all by
        // default. Releases are arm64-v8a only (the tablets Kahie is for); CI also builds x86_64
        // for the emulator test.
        ndk { abiFilters += kahieAbis() }
    }

    // Release key from the environment (CI secrets; see app/android/README.md). Without it,
    // release builds fall back to the debug key and cannot update a properly signed install.
    val releaseKeystore = System.getenv("KAHIE_KEYSTORE")?.takeIf { it.isNotBlank() }
    signingConfigs {
        if (releaseKeystore != null) {
            create("kahieRelease") {
                storeFile = file(releaseKeystore)
                storePassword = System.getenv("KAHIE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KAHIE_KEY_ALIAS")
                keyPassword = System.getenv("KAHIE_KEYSTORE_PASSWORD")
            }
        }
    }

    // Optional modules (docs/adr/0008-optional-modules.md). Kahie installs them itself as split
    // APKs, so the base APK must work alone: no ABI, density or language splits.
    dynamicFeatures += setOf(":cas", ":recognition", ":graphs", ":localsync", ":typeset")
    bundle {
        abi { enableSplit = false }
        density { enableSplit = false }
        language { enableSplit = false }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName(if (releaseKeystore != null) "kahieRelease" else "debug")
        }
    }

    sourceSets {
        getByName("main") {
            // AGP 9 compiles Kotlin itself: generated .kt files must be Kotlin source dirs.
            kotlin.srcDir(generatedKotlin.get().asFile)
            jniLibs.srcDir(generatedJni.get().asFile)
            // MathJax (Apache-2.0) shared with Kahie Web: assets/mathjax/tex-svg-full.js
            assets.srcDir(vendorAssets.get().asFile)
            // Handwriting model shared with the Rust core: assets/glyph-v1.f16.json
            assets.srcDir(rootDir.resolve("../../core/crates/nb-recog/models"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("net.java.dev.jna:jna:5.17.0@aar")
    // Low-latency wet ink (prototype; see JetpackWetInk.kt).
    implementation("androidx.ink:ink-authoring:1.0.0")
    implementation("androidx.ink:ink-brush:1.0.0")
    implementation("androidx.ink:ink-strokes:1.0.0")
    // Low-latency (front-buffered) layer for the stroke in progress (FastInk.kt). 1.1.0-beta01,
    // not the stable 1.0.4: it fixes the layer's inverted rotation on some devices.
    implementation("androidx.graphics:graphics-core:1.1.0-beta01")
    // SVG → Picture for maths rendered by MathJax (Apache-2.0).
    implementation("com.caverock:androidsvg-aar:1.4")
    // Handwriting recognition (ML Kit) is in the optional module ../recognition.
    // JVM unit tests for plain-Kotlin logic (FingerInputTest).
    testImplementation("junit:junit:4.13.2")
}

tasks.named("preBuild") { dependsOn(buildRustCore, syncVendorAssets) }

/** The ABIs given with -Pkahie.abis, or none (= all) without it. The modules use the same rule. */
fun kahieAbis(): List<String> =
    (findProperty("kahie.abis") as String?)?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
