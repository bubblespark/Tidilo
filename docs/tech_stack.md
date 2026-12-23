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
| **KSP** | `2.3.15` | `gradle/libs.versions.toml` | Kotlin Symbol Processing for Room and ML Kit GenAI `@Generable` schema code generation. |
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
| **Haze backdrop blur** | `2.2.0` | `haze-blur` | Source-backed overlay and screen chrome frost. |
| **Compose Material 3** | BOM managed (`1.5.0`) | `androidx-material3` | Material 3 components and design tokens. |
| **Material Icons Extended** | BOM managed | `androidx-material-icons-extended` | Material icons (Search, History, OpenInNew, Tag, Folder, etc.). |
| **Navigation Compose** | `2.10.2` | `androidx-navigation-compose` | In-app screen routing, type-safe arguments, animated transitions. |
| **Lifecycle Runtime KTX** | `2.11.1` | `androidx-lifecycle-runtime-ktx` | Android lifecycle coroutines and scopes. |
| **Lifecycle ViewModel KTX** | `2.11.1` | `androidx-lifecycle-viewmodel-ktx` | `viewModelScope` lifecycle-bound coroutine launch. |
| **Lifecycle Runtime Compose** | `2.11.1` | `androidx-lifecycle-runtime-compose` | `collectAsStateWithLifecycle()` for zero battery drain in background. |
| **Lifecycle ViewModel Compose** | `2.11.1` | `androidx-lifecycle-viewmodel-compose` | Compose integration for ViewModel instantiation (`viewModel()`). |
| **Activity Compose** | `1.13.0` | `androidx-activity-compose` | `ComponentActivity.setContent`, `enableEdgeToEdge()`, `BackHandler`. |
| **Room** | `2.8.5` | `androidx-room-runtime`, `androidx-room-ktx`, `androidx-room-compiler` | SQLite persistence, reactive DAOs, and flow queries. |
| **Room Paging** | `2.8.5` | `androidx-room-paging` | Room `PagingSource` adapter matching Room runtime/compiler. |
| **Paging Runtime & Compose** | `3.5.3` | `androidx-paging-runtime`, `androidx-paging-compose` | Incremental database-backed Library and Search pagination. |
| **WorkManager** | `2.12.0` | `androidx-work-runtime-ktx` | Interval/manual RSS acquisition, daily library maintenance, browser-bookmark enrichment, transport-aware network constraints, and persisted retries. |
| **Core KTX** | `1.19.1` | `androidx-core-ktx` | Kotlin extensions for core Android platform APIs. |

Overlay backdrop blur uses `dev.chrisbanes.haze:haze-blur:2.2.0` with explicit sources for cross-window rendering; experimental Glass, native backdrops, and input sharing remain disabled. See [Developing app themes](theme_development.md#add-a-blur-enabled-overlay).

---

## 3. On-Device AI & Web Scraping Libraries

| Library | Exact Artifact Coordinates | Purpose & Justification |
| :--- | :--- | :--- |
| **Google ML Kit GenAI Prompt SDK** | `com.google.mlkit:genai-prompt:1.0.0-beta5` | Directly binds to Android AICore system service to run **Gemini Nano** on-device. Zero network traffic, zero API keys required, instant response. |
| **ML Kit GenAI Schema Compiler** | `com.google.mlkit:genai-schema-compiler:1.0.0-alpha2` (KSP) | Generates the schemas for `@Generable` Structured Output classes used by Detail AI review, Tagging Sessions, and Merge closed choice. |
| **Jsoup** | `org.jsoup:jsoup:1.24.1` | High-performance HTML parsing, DOM traversal, meta tag extraction, OGP detection, and HTML sanitization. |
| **Readability4J** | `net.dankito.readability4j:readability4j:1.0.8` | Kotlin port of Mozilla Firefox's Readability algorithm. Strips navigation bars, footers, and ads to extract clean article text. |

---

## 4. Test Libraries

| Library | Version | Purpose |
| :--- | :--- | :--- |
| **JUnit 4** | `4.13.2` | Core JVM unit testing framework for repositories, ViewModels, parsers. |
| **org.json** | `20260814` | Mock JSON implementations for pure JVM unit tests without Android runtime stubs. |
| **AndroidX Test Runner** | `1.7.0` | Instrumentation runner (`androidx.test:runner`) for connected Android SQLite and UI tests. |
| **AndroidX JUnit Extension** | `1.3.0` | JUnit 4 Android test rules and assertions (`androidx.test.ext:junit`). |
| **Kotlinx Coroutines Test** | `1.11.0` | Deterministic coroutine dispatchers and `runTest` for JVM unit tests (`kotlinx-coroutines-test`). |
| **WorkManager Testing** | `2.12.0` | `WorkManagerTestInitHelper` and worker test harnesses (`androidx-work-testing`). |
| **Compose UI Test & Manifest** | BOM managed | Compose UI test rules/assertions (`androidx-ui-test-junit4`) and debug test host (`androidx-ui-test-manifest`). |
