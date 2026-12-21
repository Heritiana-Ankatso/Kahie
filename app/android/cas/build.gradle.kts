// Optional module "Maths tools": the CAS (Giac) as its own library, libkahie_cas.so, which the
// core loads when the module is installed (docs/adr/0008-optional-modules.md). No code of its own.
plugins {
    id("com.android.dynamic-feature")
}

android {
    namespace = "app.kahie.cas"
    compileSdk = 35

    defaultConfig {
        minSdk = 31
        ndk { abiFilters += kahieAbis() }
    }

    sourceSets {
        // Built with the core by :app's buildRustCore (build-core.sh).
        getByName("main") { jniLibs.srcDir(rootDir.resolve("app/build/generated/casJniLibs")) }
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
