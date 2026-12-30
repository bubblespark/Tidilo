# Tech Stack & Dependency Specification

This document provides the canonical catalog of all programming languages, SDKs, tools, and third-party libraries used in **Tidilo**, along with exact version numbers and technical rationales.

---

## 1. Toolchain & Platform Versions

| Component | Version | Configuration Location | Purpose |
| :--- | :--- | :--- | :--- |
| **Android Gradle Plugin (AGP)** | `9.5.3` | `gradle/libs.versions.toml` | Build orchestration and packaging with built-in Kotlin support. |
| **Gradle Wrapper** | `9.9.3` | `gradle/wrapper/gradle-wrapper.properties` | Modern build automation tool. |
| **Kotlin** | `2.5.0` | `gradle/libs.versions.toml` | Core application language (AGP built-in). |
| **Kotlin Compose Compiler Plugin** | `2.5.0` | `gradle/libs.versions.toml` | Integrated Compose compiler plugin. |
| **KSP** | `2.3.16` | `gradle/libs.versions.toml` | Kotlin Symbol Processing for Room and ML Kit GenAI `@Generable` schema code generation. |
| **Java / JVM Target** | `21` | `app/build.gradle.kts` | Modern Java runtime bytecode target. |
| **compileSdk** | `37.1` | `app/build.gradle.kts` | API 37.1 platform headers. |
| **minSdk** | `34` | `app/build.gradle.kts` | Android 14 baseline for AICore support. |
| **targetSdk** | `37` | `app/build.gradle.kts` | Target Android 17 platform behaviors. |

---

## 2. Jetpack Compose & AndroidX Libraries

| Library | Version / BOM | Package / Alias | Purpose |
| :--- | :--- | :--- | :--- |
| **Compose BOM** | `2026.12.00` | `androidx-compose-bom` | Dependency management across Compose UI modules. |
| **Compose UI & Foundation** | BOM managed | `androidx-ui`, `androidx-ui-graphics` | Declarative UI rendering, touch handling, layout primitives. |
| **Haze backdrop blur** | `2.3.0` | `haze-blur` | Source-backed overlay and screen chrome frost. |
| **Compose Material 3** | BOM managed (`1.5.0`) | `androidx-material3` | Material 3 components and design tokens. |
| **Navigation Compose** | `2.10.2` | `androidx-navigation-compose` | In-app screen routing with string routes (`Screen.route`), animated transitions. |
| **Lifecycle ViewModel** | `2.11.1` | `androidx-lifecycle-viewmodel` | `viewModelScope` lifecycle-bound coroutine launch. |
| **Lifecycle Runtime Compose** | `2.11.1` | `androidx-lifecycle-runtime-compose` | `collectAsStateWithLifecycle()` for zero battery drain in background. |
| **Lifecycle ViewModel Compose** | `2.11.1` | `androidx-lifecycle-viewmodel-compose` | Compose integration for ViewModel instantiation (`viewModel()`). |
| **Activity Compose** | `1.13.1` | `androidx-activity-compose` | `ComponentActivity.setContent`, `enableEdgeToEdge()`, `BackHandler`. |
| **Room** | `2.8.5` | `androidx-room-runtime`, `androidx-room-compiler`, `androidx-room` (Gradle plugin) | SQLite persistence, reactive DAOs, and flow queries. The plugin writes the schema of each version to `app/schemas`. |
| **Room Paging** | `2.8.5` | `androidx-room-paging` | Room `PagingSource` adapter matching Room runtime/compiler. |
| **Paging Compose** | `3.5.3` | `androidx-paging-compose` | Incremental database-backed Library and Search pagination. |
| **WorkManager** | `2.12.0` | `androidx-work-runtime` | Interval/manual RSS acquisition, daily library maintenance, browser-bookmark enrichment, transport-aware network constraints, and persisted retries. |
| **Core** | `1.19.1` | `androidx-core` | Kotlin extensions for core Android platform APIs. |

Overlay backdrop blur uses `dev.chrisbanes.haze:haze-blur:2.3.0` with explicit sources for cross-window rendering; experimental Glass, native backdrops, and input sharing remain disabled. See [Developing app themes](theme_development.md#add-a-blur-enabled-overlay).

---

## 3. On-Device AI & Web Scraping Libraries

| Library | Exact Artifact Coordinates | Purpose & Justification |
| :--- | :--- | :--- |
| **Google ML Kit GenAI Prompt SDK** | `com.google.mlkit:genai-prompt:1.0.0-beta5` | Binds to the Android AICore system service to run **Gemini Nano** on the device, without an API key. Reports technical data to Google (see below). |
| **ML Kit GenAI Schema Compiler** | `com.google.mlkit:genai-schema-compiler:1.0.0-alpha2` (KSP) | Generates the schemas for `@Generable` Structured Output classes used by Detail AI review, Tagging Sessions, and Merge closed choice. |
| **Jsoup** | `org.jsoup:jsoup:1.24.1` | High-performance HTML parsing, DOM traversal, meta tag extraction, OGP detection, and HTML sanitization. |
| **Readability4J** | `net.dankito.readability4j:readability4j:1.0.8` | Kotlin port of Mozilla Firefox's Readability algorithm. Strips navigation bars, footers, and ads to extract clean article text. |
| **ONNX Runtime** | `com.microsoft.onnxruntime:onnxruntime-android:1.32.0` | Runs the [keyword model](keyword_model.md). MIT licence. Its native library is in release builds for arm64-v8a only, and in debug builds also for x86_64 emulators; `app/build.gradle.kts` leaves out the others. |

**Data that these libraries report**

- **ML Kit** sends Google [diagnostic and usage data](https://developers.google.com/ml-kit/android-data-disclosure), such as the device model, app version, error codes, and identifiers. [According to Google](https://developers.google.com/ml-kit/terms), inputs and results are not included. There is no documented setting to turn this off. Tidilo removes `MlKitInitProvider` from the manifest (keeping `MlKitComponentDiscoveryService`), starts new installations and cleared app data with AI Analysis off without checking, disables a saved `AICORE` mode at launch when `com.google.android.aicore` is not installed (checked via `PackageManager` without starting ML Kit), initializes ML Kit on demand in `openGenerativeModel()`, and never starts ML Kit from any screen or button while AI Analysis is off (only choosing `AICore` in Settings > AI Analysis starts it).
- **ONNX Runtime** reports usage to Microsoft in its official builds. Tidilo turns this off twice: the manifest removes the provider `ai.onnxruntime.TelemetryInitializer`, which would start it at every app start, and `openKeywordModelRuntime()` sets `ORT_DISABLE_TELEMETRY=1` before the runtime starts. When updating the version, check the merged manifest and the release notes for another way to start it.

---

## 4. Test Libraries

| Library | Version | Purpose |
| :--- | :--- | :--- |
| **JUnit 4** | `4.13.2` | Core JVM unit testing framework for repositories, ViewModels, parsers. |
| **org.json** | `20261213` | Mock JSON implementations for pure JVM unit tests without Android runtime stubs. |
| **AndroidX Test Runner** | `1.7.0` | Instrumentation runner (`androidx.test:runner`) for connected Android SQLite and UI tests. |
| **AndroidX JUnit Extension** | `1.3.0` | JUnit 4 Android test rules and assertions (`androidx.test.ext:junit`). |
| **Kotlinx Coroutines Test** | `1.11.0` | Deterministic coroutine dispatchers and `runTest` for JVM unit tests (`kotlinx-coroutines-test`). |
| **WorkManager Testing** | `2.12.0` | `WorkManagerTestInitHelper` and worker test harnesses (`androidx-work-testing`). |
| **Compose UI Test & Manifest** | BOM managed | Compose UI test rules/assertions (`androidx-ui-test-junit4`) and debug test host (`androidx-ui-test-manifest`). |

---

## 5. Licences

The app shows the licences of everything it contains ([Settings §1.2](ui_settings.md#12-licenses-licensesscreenkt)). The list in `data/licenses/Licenses.kt` and the texts in `app/src/main/assets/licenses/` are kept by hand. `LicensesTest` checks that every entry has its text, but it does not notice a library without an entry.

- **A new dependency needs an entry**, also for the libraries it brings along. Compare `./gradlew :app:dependencies --configuration releaseRuntimeClasspath` before and after the change.
- **An update** needs a look at the licence of the new version, and at its copyright line for MIT texts.
- **One entry per project**, such as AndroidX or Kotlin. Apache 2.0 is stored once. MIT texts are stored per project, and so are the `NOTICE` files that a project brings along.
- **ONNX Runtime**: take `LICENSE` and `ThirdPartyNotices.txt` from the tag of the version. The library itself does not contain them.
- **ML Kit and Play services** are under Google's terms, so their entries link to these. The notices inside the libraries are collected into `google-notices.txt`. Build the app first, because the script reads the downloaded libraries:

  ```powershell
  ./gradlew -q :app:dependencies --configuration releaseRuntimeClasspath | python tools/collect_google_notices.py
  ```

- **Keyword model**: see [Keyword model §8](keyword_model.md#8-publishing-the-next-model).
- **Icons** are Material Symbols and have one entry.

**Left out**, because the release app contains no code of them: BOMs, `listenablefuture`, `reactive-streams`, and libraries that only hold annotations for compilers (`jsr305`, `error_prone_annotations`, `j2objc-annotations`, `checker-qual`, `jspecify`, `org.jetbrains:annotations`). `app/build/outputs/mapping/release/mapping.txt` shows the classes that remain after R8.
