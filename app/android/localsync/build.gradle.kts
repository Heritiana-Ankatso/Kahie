// Optional module "Sync on this Wi-Fi": finds paired devices on the local network (Android's
// network service discovery) and runs the core's local sync, behind the interface
// app.kahie.LanSyncFeature (docs/local-sync.md, docs/adr/0008-optional-modules.md). The sync
// itself (encryption, pairing, merging) is in the Rust core of the base app.
plugins {
    id("com.android.dynamic-feature")
}

android {
    namespace = "app.kahie.localsync"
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
}

fun kahieAbis(): List<String> =
    (findProperty("kahie.abis") as String?)?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
