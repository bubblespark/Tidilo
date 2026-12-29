plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidx.room)
}

/** Copies files of the repository root into the assets, so the app shows the same files as the repository. */
abstract class CopyRootFiles : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val files: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val fileSystem: FileSystemOperations

    @TaskAction
    fun copy() {
        fileSystem.sync {
            from(files)
            into(outputDir)
        }
    }
}

val bundledRootFiles = rootProject.files("CHANGELOG.md", "CHANGELOG.ja.md", "LICENSE")

androidComponents {
    onVariants { variant ->
        val name = variant.name.replaceFirstChar(Char::uppercase)
        val copy = tasks.register<CopyRootFiles>("copy${name}RootFiles") { files.from(bundledRootFiles) }
        variant.sources.assets?.addGeneratedSourceDirectory(copy, CopyRootFiles::outputDir)

        // Only ONNX Runtime is left out. The other libraries stay for every processor, or Android refuses the update there.
        val unusedAbis = listOf("armeabi-v7a", "x86") + if (variant.buildType == "debug") emptyList() else listOf("x86_64")
        variant.packaging.jniLibs.excludes.addAll(unusedAbis.map { "lib/$it/libonnxruntime*.so" })
    }
}

// ChangelogFilesTest and LicensesTest read the files, so editing only a text must run the tests again.
tasks.withType<Test>().configureEach {
    inputs.files(bundledRootFiles).withPathSensitivity(PathSensitivity.NAME_ONLY)
    inputs.dir("src/main/assets/licenses").withPathSensitivity(PathSensitivity.NAME_ONLY)
}

android {
    namespace = "me.bubblespark.tidilo"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "me.bubblespark.tidilo"
        minSdk = 34
        targetSdk = 37
        versionCode = 71
        versionName = "0.6.6"

        testInstrumentationRunner = "me.bubblespark.tidilo.TidiloTestRunner"
    }

    signingConfigs {
        create("release") {
            val keystorePath = System.getenv("KEYSTORE_PATH")
            val keystoreFile = if (keystorePath != null) rootProject.file(keystorePath) else null
            if (keystoreFile != null && keystoreFile.exists()) {
                storeFile = keystoreFile
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            } else if (System.getenv("CI") == "true") {
                throw GradleException("Keystore not found. Looked at: ${keystoreFile?.absolutePath}")
            } else {
                initWith(getByName("debug"))
            }
        }
    }

    buildTypes {
        release {
            optimization {
                enable = true
            }
            proguardFiles("proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    androidResources {
        // The languages in AppLanguage. Without the filter, library texts appear in any device language.
        localeFilters += listOf("en", "ja")
        generateLocaleConfig = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.core)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.haze.blur)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.mlkit.genai.prompt)
    implementation(libs.jsoup)
    implementation(libs.readability4j)
    implementation(libs.onnxruntime.android)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.paging)
    implementation(libs.androidx.paging.compose)
    ksp(libs.androidx.room.compiler)
    ksp(libs.mlkit.genai.schema.compiler)

    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.work.testing)
    // AsyncPagingDataDiffer reads paged results without Compose.
    androidTestImplementation(libs.androidx.paging.runtime)
    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    testImplementation(libs.kotlinx.coroutines.test)
}
