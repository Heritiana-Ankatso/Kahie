// Optional module "Graphs": graph mode (graph theory), behind the interface app.kahie.GraphMode
// (docs/adr/0008-optional-modules.md). The graph engine itself is in the core (nb_recog's
// figure::graph), which the basic app needs anyway to show and move graphs already drawn.
plugins {
    id("com.android.dynamic-feature")
}

android {
    namespace = "app.kahie.graphs"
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
    testImplementation("junit:junit:4.13.2")
}

fun kahieAbis(): List<String> =
    (findProperty("kahie.abis") as String?)?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
