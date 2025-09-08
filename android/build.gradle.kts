// Root Gradle (Kotlin DSL) for the Android directory.

val newBuildDir = rootProject.layout.buildDirectory.dir("../../build").get()
rootProject.layout.buildDirectory.set(newBuildDir)

subprojects {
    val newSubprojectBuildDir = newBuildDir.dir(project.name)
    project.layout.buildDirectory.set(newSubprojectBuildDir)
    evaluationDependsOn(":app")
}

// Some plugins (e.g., android_intent_plus) define their own repositories,
// so ensure ALL projects see the Flutter/JitPack repos too.
allprojects {
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
        maven("https://storage.googleapis.com/download.flutter.io")
        // Local engine artifacts (optional but helpful)
        val props = java.util.Properties().apply {
            rootDir.resolve("local.properties").inputStream().use { load(it) }
        }
        val flutterSdkPath = props.getProperty("flutter.sdk")
        if (flutterSdkPath != null) {
            maven(uri("$flutterSdkPath/bin/cache/artifacts/engine/android"))
        }
    }
}

tasks.register<Delete>("clean") {
    delete(rootProject.layout.buildDirectory)
}
