import com.android.build.api.variant.SigningConfigInfo
import java.util.Properties
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Release signing: keystore.properties (not in git) names the keystore and the Keychain items
// that hold its passwords. See scripts/make-release-key.sh.
val signingProps = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { f ->
    Properties().apply { f.inputStream().use { load(it) } }
}

// A lazy Keychain read: `security` runs only when a release signing task needs the password. Debug builds
// never run it, and the configuration cache keeps the command, not the password.
fun keychain(service: String): Provider<String> =
    providers.exec { commandLine("security", "find-generic-password", "-s", service, "-w") }
        .standardOutput.asText.map { it.trim() }

android {
    namespace = "app.fonte"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.fonte"
        minSdk = 35
        targetSdk = 37
        versionCode = 24
        versionName = "0.1.23"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            vcsInfo { include = false }
            // No DSL signing config: androidComponents below adds the release key, so the debug key never signs.
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        // The UI is English only. Do not ship the library translations, so that all text is in English.
        localeFilters += "en"
    }

    packaging {
        resources {
            // Licence files also in the library folders (META-INF/androidx/...): the README names the licences.
            excludes += setOf(
                "META-INF/versions/**", "META-INF/*.md", "META-INF/LICENSE*", "META-INF/NOTICE*",
                "META-INF/**/LICENSE*", "META-INF/**/NOTICE*", "DebugProbesKt.bin", "kotlin/**",
            )
            // The *.version files only tell each library version to a reader of the APK. No code reads them.
            excludes += "META-INF/*.version"
        }
    }

    testOptions {
        // JVM unit tests run against android.jar stubs; Log and friends return defaults instead of throwing.
        unitTests.isReturnDefaultValues = true
    }

    lint {
        abortOnError = true
        checkDependencies = false
    }
}

/**
 * Puts the baseline profile of the libraries where Android reads it at each install (assets/art-profile, Android 15+).
 * The plugin writes it only to assets/dexopt, which profileinstaller reads after the first start, and to a .dm file,
 * which only adb and Play install. Without this copy, a new or updated Fonte runs with no compiled code until the next
 * idle maintenance of the phone. (GrapheneOS compiles all code at the install.)
 */
abstract class EmbedArtProfile : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val compiled: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val assets: DirectoryProperty

    @TaskAction
    fun embed() {
        // A path of the plugin, not a public one: when it changes, singleFile stops the build.
        val dm = compiled.asFileTree.matching { include("0/.dm") }.singleFile
        val profile = ZipFile(dm).use { zip -> zip.getInputStream(zip.getEntry("primary.prof")).readBytes() }
        assets.file("art-profile/baseline.prof").get().asFile.apply { parentFile.mkdirs() }.writeBytes(profile)
    }
}

// No native code in the release APK. The only library with some is androidx.graphics.path (its PathIterator). Its
// classes load the library on each Android version. The library's own rule keeps those with native methods in the
// APK, but nothing calls them while R8 removes PathIteratorApi34Impl, the only way to them on this minSdk: a rule in
// proguard-rules.pro stops the release build if that class stays.
androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        val embed = tasks.register<EmbedArtProfile>("embedReleaseArtProfile") { compiled.from(tasks.named("compileReleaseArtProfile")) }
        variant.sources.assets?.addGeneratedSourceDirectory(embed, EmbedArtProfile::assets)
        variant.packaging.jniLibs.excludes.add("lib/*/libandroidx.graphics.path.so")
        // Without a release key, the release APK stays unsigned. Local values only in the lambda, so that
        // the configuration cache can store it without the build script.
        signingProps?.let { props ->
            val storeFile = file(props.getProperty("storeFile"))
            val alias = props.getProperty("keyAlias")
            variant.signingConfig.from(
                keychain(props.getProperty("storePasswordKeychain"))
                    .zip(keychain(props.getProperty("keyPasswordKeychain"))) { store, key ->
                        SigningConfigInfo(storeFile, store, alias, key, "PKCS12")
                    },
            )
            // Signature scheme v3: for this minSdk the plugin then writes v3 and no v2. With v2 only, anyone can add
            // a second signer to the APK, with no key of the developer: such a copy installs, but can never take a
            // real update. v3 allows one signer. An installed v2 release updates to it: the certificate is the same.
            variant.signingConfig.enableV3Signing.set(true)
        }
    }
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        optIn.addAll(
            "androidx.compose.material3.ExperimentalMaterial3Api",
            "androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
            "androidx.compose.foundation.ExperimentalFoundationApi",
        )
    }
}

dependencies {
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.navigation3.runtime)
    implementation(libs.navigation3.ui)
    // Installs the Compose baseline profiles on sideloaded installs: faster first start and scrolling.
    implementation(libs.profileinstaller)

    testImplementation(kotlin("test-junit"))
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    // org.json is part of Android; JVM unit tests need a real copy.
    testImplementation(libs.json)
}
