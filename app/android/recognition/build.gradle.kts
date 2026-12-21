// Optional module "Handwriting to text": ML Kit digital ink recognition, behind the interface
// app.kahie.HandwritingReader (docs/adr/0008-optional-modules.md).
plugins {
    id("com.android.dynamic-feature")
}

android {
    namespace = "app.kahie.recognition"
    compileSdk = 35

    defaultConfig {
        minSdk = 31
        ndk { abiFilters += kahieAbis() }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":app"))
    // Closed source, see D2 in docs/decisions-open.md.
    implementation("com.google.mlkit:digital-ink-recognition:18.1.0")
}

fun kahieAbis(): List<String> =
    (findProperty("kahie.abis") as String?)?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
