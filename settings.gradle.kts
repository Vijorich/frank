pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    // Every repository is declared here and nowhere else: a project that adds its own
    // would bypass this listing (and the checksums in verification-metadata.xml are
    // only as trustworthy as the set of repos they were resolved from).
    repositoriesMode.set(org.gradle.api.initialization.resolve.RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "Frank"
include(":app")
include(":benchmark")