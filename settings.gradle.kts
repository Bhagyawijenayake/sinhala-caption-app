pluginManagement { repositories { gradlePluginPortal(); mavenCentral(); google { content { includeGroupByRegex("androidx.*"); includeGroupByRegex("com[.]android.*"); includeGroupByRegex("com[.]google[.](testing|android).*") } } } }
dependencyResolutionManagement { repositories { mavenCentral(); google { content { includeGroupByRegex("androidx.*"); includeGroupByRegex("com[.]android.*"); includeGroupByRegex("com[.]google[.](testing|android|mlkit|firebase).*") } } } }
rootProject.name = "sinhala-captions"
include(":core")
if (providers.gradleProperty("coreOnly").orNull == null) include(":app")
