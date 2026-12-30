pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "DennysMapper"

include(":core:geo", ":core:planner", ":core:gis-io", ":core:drone-api", ":drone:dji", ":app")
