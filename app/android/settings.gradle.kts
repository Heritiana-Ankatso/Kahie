pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "Kahie"
include(":app")
// Optional modules (docs/adr/0008-optional-modules.md): split APKs that Kahie installs itself.
include(":cas", ":recognition", ":graphs", ":localsync", ":typeset")
