// The Mac app: the phone app's Kotlin code (app/src/main/java) run with Compose for Desktop.
//
// Most files are shared as they are. The few that use Android's own screens have Mac versions here
// (src/main/kotlin, named *Desktop.kt / LexiconPanel.kt), and src/main/kotlin/android/ holds small
// stand-ins for the Android classes the shared code uses (preferences, SQLite, Uri, Context).
//
//   ./gradlew :desktop:run                     run it
//   ./gradlew :desktop:createDistributable     build desktop/build/compose/binaries/main/app/Greek Reader.app
// .github/workflows/mac.yml builds the .dmg.
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

val manifestUrl: String = providers.gradleProperty("libraryManifestUrl").getOrElse("")
val librarySchema: String = providers.gradleProperty("librarySchema").getOrElse("1")
/** macOS wants MAJOR.MINOR.PATCH with MAJOR > 0; the Mac workflow passes 1.0.<run number>. */
val appVersion: String = providers.gradleProperty("desktopVersion").getOrElse("1.0.0")

/** JavaFX (its WebView shows the Lexicon's entries) comes in one jar per platform. */
val fxPlatform: String = run {
    val os = System.getProperty("os.name").lowercase()
    val arm = System.getProperty("os.arch").let { it == "aarch64" || it == "arm64" }
    when {
        "mac" in os -> if (arm) "mac-aarch64" else "mac"
        "win" in os -> "win"
        else -> if (arm) "linux-aarch64" else "linux"
    }
}

/** The shared files that are Android-only; their Mac versions are in src/main/kotlin. */
val androidOnly = listOf(
    "app/greekreader/MainActivity.kt",            // -> Main.kt
    "app/greekreader/platform/Platform.kt",       // -> platform/PlatformDesktop.kt
    "app/greekreader/ui/SelectionToolbar.kt",     // (the reader's right-click menu is in PlatformDesktop.kt)
    "app/greekreader/ui/LexiconSheet.kt",         // -> ui/LexiconPanel.kt
    "app/greekreader/data/KeysBackup.kt",         // -> data/KeysBackupDesktop.kt
)

val generatedConfig = layout.buildDirectory.dir("generated/buildconfig")
val buildConfig by tasks.registering {
    val out = generatedConfig
    val url = manifestUrl
    val schema = librarySchema
    val version = appVersion
    inputs.property("url", url)
    inputs.property("schema", schema)
    inputs.property("version", version)
    outputs.dir(out)
    doLast {
        val f = out.get().file("app/greekreader/BuildConfig.kt").asFile
        f.parentFile.mkdirs()
        f.writeText(
            """
            |package app.greekreader
            |
            |/** Written by desktop/build.gradle.kts (Android writes its own BuildConfig). */
            |object BuildConfig {
            |    const val LIBRARY_MANIFEST_URL = "$url"
            |    const val SUPPORTED_SCHEMA = $schema
            |    const val VERSION_NAME = "$version"
            |}
            |""".trimMargin(),
        )
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    sourceSets.main {
        kotlin.srcDir("../app/src/main/java")
        kotlin.srcDir(buildConfig)
        kotlin.exclude(androidOnly)
    }
}
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

sourceSets.main {
    resources.srcDir("../app/src/main/assets")
    resources.include("lexicon/**", "fonts/**")      // app assets: the Lexicon; desktop: Noto Serif
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(libs.jb.material.icons.core)
    implementation(libs.jb.navigation.compose)
    implementation(libs.jb.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.org.json)
    implementation(libs.sqlite.jdbc)
    for (m in listOf("base", "graphics", "controls", "media", "web", "swing")) {
        implementation("org.openjfx:javafx-$m:${libs.versions.javafx.get()}:$fxPlatform")
    }
}

compose.desktop {
    application {
        mainClass = "app.greekreader.MainKt"
        jvmArgs += listOf("-Xmx1g", "-Dfile.encoding=UTF-8")
        nativeDistributions {
            targetFormats(TargetFormat.Dmg)
            packageName = "Greek Reader"
            packageVersion = appVersion
            description = "Reader for ancient Greek texts"
            vendor = "David"
            // The parts of Java the app needs beyond the default: SQLite (java.sql), HTTPS (jdk.crypto.ec),
            // JavaFX's WebView (jdk.jsobject, jdk.xml.dom, java.scripting), and so on.
            modules(
                "java.sql", "java.naming", "java.net.http", "java.scripting", "jdk.crypto.ec",
                "jdk.jsobject", "jdk.xml.dom", "jdk.unsupported", "jdk.charsets", "jdk.localedata",
                "jdk.accessibility", "jdk.unsupported.desktop",   // JFXPanel (the Lexicon in Swing)
            )
            macOS {
                bundleID = "app.greekreader.mac"
                dockName = "Greek Reader"
                appCategory = "public.app-category.reference"
                project.file("build/icon/icon.icns").takeIf { it.exists() }?.let { iconFile.set(it) }
                // greekreader://cite?w=tlg0059.tlg034&r=880e opens a passage (the Greek Bible's Lexicon)
                infoPlist {
                    extraKeysRawXml = """
                        <key>CFBundleURLTypes</key>
                        <array>
                          <dict>
                            <key>CFBundleURLName</key><string>Greek Reader passage</string>
                            <key>CFBundleURLSchemes</key><array><string>greekreader</string></array>
                          </dict>
                        </array>
                    """.trimIndent()
                }
            }
        }
    }
}
