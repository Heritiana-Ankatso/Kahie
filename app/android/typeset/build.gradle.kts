// Optional module "Typeset PDF": the Typst library (typeset/ at the root of the repository) as its own
// libkahie_typeset.so, which the app loads when the module is installed
// (docs/adr/0008-optional-modules.md). No code of its own.
plugins {
    id("com.android.dynamic-feature")
}

android {
    namespace = "app.kahie.typeset"
    compileSdk = 35

    defaultConfig {
        minSdk = 31
        ndk { abiFilters += kahieAbis() }
    }

    sourceSets {
        // Built with the core by :app's buildRustCore (build-core.sh).
        getByName("main") { jniLibs.srcDir(rootDir.resolve("app/build/generated/typesetJniLibs")) }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":app"))
}

tasks.named("preBuild") { dependsOn(":app:buildRustCore") }

fun kahieAbis(): List<String> =
    (findProperty("kahie.abis") as String?)?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
