# Testing Conventions & Instrumentation Budget

This document defines the engineering standards for JVM unit tests (`app/src/test/`) and Android instrumentation tests (`app/src/androidTest/`). Every rule is a checkable requirement for both implementation and code review.

The rules apply to every new or modified test. Existing tests that predate a rule are brought into line when their area is migrated; a change that touches such a test fixes the violations in the code it changes. §1.1 has its own trigger, stated there under "Existing tests".

---

## 1. Test Admission & Tier Placement

### 1.1 Decide Whether to Write an Instrumentation Test

Verify every requirement when it is implemented; a requirement that has not been verified is not met. Verifying a requirement and keeping a test for it are separate decisions. Keep an instrumentation test only for behavior whose later breakage would hold the release, or for this app's own SQL.

These rules are about the tests that are kept. A temporary instrumentation test may verify a requirement or reproduce a defect, and is removed before the commit.

Before adding a test to `app/src/androidTest/`, first check the list of what is never an instrumentation test below. The list takes precedence over the questions and has no exceptions: when a failure on it would hold the release, such as an icon drawn in black on the dark theme, check for it by eye. Then answer in order:

1. **If a later change broke this behavior, would you hold the release?** Judge the broken behavior, not the failing test. If you would fix it as an ordinary bug, do not write an instrumentation test.
2. **Can a JVM test catch this failure?** If so, write it in `app/src/test/`.
3. Otherwise, cover it with an instrumentation test as described below.

JVM tests skip question 1, because they are cheap and may cover smaller failures. In-Memory Room tests (§1.2) skip it too, because no JVM test here can run SQL. They cover only this app's own SQL, transactions, and migrations; test the logic around them on the JVM.

| Hold the release | Fix as an ordinary bug |
| :--- | :--- |
| An update loses bookmarks | A card has the wrong shadow or tint |
| A bookmark on a private domain is saved as public | Spacing is off by a few dp, or a label wraps to two lines at a large font scale |
| A component that the screen's purpose depends on is missing, has no text or accessible name, or cannot be read in the light or dark theme | An item count or a bookmark's description is missing |
| A control that the screen's purpose depends on does not respond to a tap or TalkBack, or does something else | A secondary control does not respond, or a button is announced without its role |
| The keyboard or a large font scale puts Save out of reach | A message or an announcement is worded slightly differently |
| Back during a transition leaves the screen stuck | The back animation is cut short |

**Never write an instrumentation test for:**

- **Pixels or screenshots.** The project has no screenshot tests that run on the JVM either, such as Compose Preview Screenshot Testing. Adopting them is a separate decision.
- **Colors, blur, shadows, or light.** Test contrast math and resolved theme values on the JVM, and check the result by eye.
- **Positions and sizes as appearance**, such as equal margins or aligned baselines. Checking that a control can be reached and operated is not appearance.
- **Animation frames.** Acting during an animation and checking the final state is not a frame check.
- **Every combination of theme, language, or font scale.** Where a large font scale can make a control unusable, test one representative case.
- **The behavior of a library or the OS.** This app's SQL, migrations, and configuration are its own behavior.
- **Wording details.**
- **Test helpers.**

**When you do write one:**

- **One Test per Main Flow**: For each main flow of a screen, write one test that completes it. Let that test operate every control the flow needs and check the result, which also proves that those controls are present. Do not add a test per control.
- **Further Tests Only for What the Flow Cannot Show**: Add one for a release-holding failure outside the flow, such as Save behind the keyboard, a draft lost on recreation, or an error state without its message.
- **Reachability Needs Bounds**: Compare the control's bounds with the area where it can be seen and tapped: inside its container, clear of system and floating bars, and above the keyboard when it is open. Scroll to the control first if the screen scrolls. A semantics click can succeed on a covered control, so it does not prove that the control can be reached.
- **Input Variants Belong on the JVM**: Prove the connection to the UI or database with one representative input, and test failure paths and other inputs on the JVM. When only a device can tell the inputs apart, as with SQL, run them in one test.
- **Bug Fixes Follow the Same Rules**: A fixed bug does not by itself justify an instrumentation test.
- **Do Not Bend Production Code to Reach the JVM**: Extracting pure logic is welcome; adding hooks used only by tests is not (§9).

**Existing tests**: Apply these rules to an existing instrumentation test when a change breaks it, and before a test that fails on CI or is flaky is repaired or recorded. First determine whether the app is wrong. If the app is correct, remove the assertions that do not belong here, and delete the test if nothing that belongs here remains. When this would leave release-holding behavior unchecked and a JVM test can catch it, write that JVM test first.

### 1.2 Tier Placement

Place every assertion in the lowest tier that proves the behavior.

| Tier | Location | Owns | Must Not Own |
| :--- | :--- | :--- | :--- |
| **JVM Unit** *(default)* | `app/src/test/` | Pure logic, layout/geometry math (`calculateRemainingFeedbackHeight`), formatting, parsing, classification, ViewModel/Store/Flow state machines with fakes, AICore fallbacks, cache/producer lifecycle re-entry | Android Window/Canvas rendering or real SQLite migrations |
| **In-Memory Room** | `app/src/androidTest/.../db/` | DAO SQL, `@Transaction` atomicity, `instr()` bilingual search, Paging sources, Room schema migrations (`Room.inMemoryDatabaseBuilder`) | UI rendering, Activities, or shared on-disk app DB |
| **UI Instrumentation** *(narrowest)* | `app/src/androidTest/` | Real Compose layout with `WindowInsets`, IME, Accessibility/Semantics, `NavHost` transitions, configuration-change recreation | Appearance (§1.1), pure math, exhaustive theme/locale matrices, or live AICore/network calls |

---

## 2. JVM Unit Test Standards

- **Fast, Deterministic, Offline**: Inject `CoroutineDispatcher`, clocks, and fake stores. Never use real wall-clock sleeps, live network calls, or live AICore/Gemini Nano inference (AICore is unavailable on emulators and CI).
- **Test Contracts & Failure Paths**: Verify observable state and persisted outcomes across happy, boundary, error, cancellation, and retry paths rather than private internals.
- **Fail When Production Breaks**: A test must fail when the production code it covers breaks. Do not write a test that exercises only a fake, a local copy of the logic, or a constant.
- **Symmetric Producer Lifecycle Re-Entry**: For reactive cache/state producers, test both initial hydration (`pending -> resolved`) and re-entry after eviction, invalidation, or generation reset (`resolved -> pending -> reloaded or fallback`) symmetrically across sibling flows.
- **JVM-Safe Singleton Guards**: When touching singletons backed by lazy Android dependencies (e.g., `AppConfig` -> `TidiloApplication.instance`), verify they stay safe on the host JVM without requiring Android framework initialization.
- **Assumptions Only for Host Limits**: Use `Assume` only to skip a case the current host cannot run (for example, symbolic links on a host that does not permit them) when CI runs that case on a host that can. Never use it to skip a test no environment runs.

---

## 3. Room & Persistence Testing

- **Prefer In-Memory Databases**: Use `Room.inMemoryDatabaseBuilder` for DAO, repository, and Paging data tests. Reserve `AppDatabase.getInstance` strictly for end-to-end UI integration tests that exercise the running app's database.
- **Migration Synchronization**: Whenever incrementing `AppDatabase` version or adding/modifying a `Migration`, update every migration test builder across `app/src/androidTest/` (audit `addMigrations(`, `sql.version =`, legacy version assertions, and `fingerprint(`). Rewind each pre-migration fixture cleanly to the exact legacy schema and columns before setting `sql.version`, map renamed columns before calling `fingerprint()`, and extract shared SQL rewind helpers into a single `internal` test helper instead of duplicating SQL across files. Commit the schema file that the build writes to `app/schemas` for the new version. Never change the schema file of a version that is already on `main`; raise the version instead. Android CI checks both.

---

## 4. UI Instrumentation: Render, Blur, Animation, & Screenshots

Instrumentation tests must pass reliably on **software-GPU CI emulators** (`-gpu guest`) as well as local hardware-accelerated AVDs.

- **Disable Blur & Dynamic Color by Default**: Every UI test must render with `TidiloTheme(blurEnabled = false, dynamicColor = false)`. Tests launching `MainActivity` must set `AppConfig.setOverlayBlurEnabled(false)` before launch and restore the prior value in `finally`. Exempt are existing tests of blur, lighting, or dynamic color, and tests that change one of these settings to check that input or state survives.
- **Keep Fixtures Free of Infinite Animations**: Use short fixture titles and labels so `Modifier.basicMarquee` and other infinite animations do not trigger during assertions. Never leave continuous transitions running across waits or synchronization checks.
- **No New Pixel Assertions**: Do not add tests that read pixels or screenshots (§1.1). The pixel rules below and the capture limits in §6 apply to existing pixel tests until they are removed under "Existing tests" in §1.1.
- **No Debug Screenshots**: Never commit `host.capture(...)` or debug PNG dumps. Existing pixel tests recycle every `Bitmap` in `finally`. Visual-review catalogues and benchmarks are not part of the test suite (see §8).
- **Pixel Tolerances for Software Rendering**: Pixel assertions use tolerances that hold on software-GPU rendering. A check that cannot pass there moves to a JVM test of the underlying math or is removed; never skip it per device.
- **Exclude System Bars & Cutouts from Pixel Samples**: Under edge-to-edge (`targetSdk 35+`), `uiAutomation.takeScreenshot()` captures OS status/navigation bar icons and display cutouts over the app window. Keep sampled coordinates strictly inside runtime `WindowInsets` (`systemBars.union(displayCutout)` / `safeDrawing`)—either by padding the sampled container with those insets or clamping coordinates against them—never by screen-edge fractions or OS-version branches.
- **Pixel Capture Budget**: Assert pixels in memory (crop and inspect the `Bitmap`); never PNG-encode or write a capture to disk to assert it. Keep each `@Test` to about **20 captures** at most.

---

## 5. UI Instrumentation: Host, Orientation, Matrices, & Class Budget

- **Standard Compose Test Host for Isolated UI Tests**: Standardize isolated composable and screen tests on the v2 test APIs (`androidx.compose.ui:ui-test-junit4` + `ui-test-manifest` via Compose BOM): `androidx.compose.ui.test.junit4.v2.createComposeRule()`, `createAndroidComposeRule<A>()` when the test needs a specific Activity, and `createEmptyComposeRule()` with `ActivityScenario`. The v1 rules in `androidx.compose.ui.test.junit4` are deprecated; do not add new uses. Pass `ComposeUiTestConfig` to `createComposeRule(config)`, `createAndroidComposeRule<A>(config)`, `createEmptyComposeRule(config)`, or `runComposeUiTest(config) { }` instead of the deprecated direct `effectContext` parameter. Never launch full `MainActivity` (which mounts `TidiloApp`, `NavHost`, `TidiloBackground`, and ViewModels) only to immediately overwrite it with `setContent`. Reserve `MainActivity` strictly for real app startup, `NavHost` routes, intent/share handling, or full-app lifecycle tests.
  - *Coroutines in UI tests*: A test body that suspends uses `androidx.compose.ui.test.v2.runComposeUiTest { }`, which shares the Compose test clock with its `runTest` scope. Never combine a compose rule with a separate `runTest`; they keep separate schedulers.
  - *Input mode*: v2 starts each test in touch input mode. A test that moves focus with hardware keys (Tab, D-pad) sets `ComposeUiTestConfig(inputMode = InputMode.Keyboard)` explicitly.
  - *Timeout & effect context*: Pass `ComposeUiTestConfig(testTimeout = ...)` for non-default `runComposeUiTest` timeouts and `ComposeUiTestConfig(effectContext = ...)` when injecting a `MotionDurationScale` (never the deprecated direct `effectContext =` overload).
  - *Single `setContent` per `@Test`*: `createComposeRule().setContent` may be called only once per `@Test` method (calling it twice throws `IllegalStateException`). Vary inputs within a test by updating a `mutableStateOf` holder rather than re-calling `setContent` or multiplying Activity launches across trivial `@Test` methods. Assert after each state change before making the next (consecutive writes collapse into one frame, so intermediate states go unverified), and keep each `@Test` to **2–5** representative states.
- **Isolate `requestedOrientation` and `Activity.recreate()`**: Real orientation changes and `recreate()` belong exclusively in dedicated configuration-change / state-restoration tests—at most **1 round-trip per `@Test`**, isolated in its own test class. Verify landscape, narrow-width, and large-font layouts via explicit container bounds (`Box(Modifier.size(...))`) and `LocalDensity` rather than rotating SurfaceFlinger.
- **No Combinatorial Nesting**: Never nest loops over `Destination × AppTheme.entries × Light/Dark × Locale/Blur` inside one `@Test`.
  - Functional, layout, and scroll tests run in **one** theme and appearance (`AppTheme.DEFAULT`, light).
  - Theme and dark-mode values are checked in JVM tests, not in instrumentation tests (§1.1).
- **Per-Class Runtime Budget**: Keep each instrumentation test class single-purpose and fast enough to complete well under **60 seconds** on software-GPU CI and local emulators. Split heavy concerns (rotation, Paging append, multi-screen flows) into separate classes so runners isolate processes cleanly.

---

## 6. UI Instrumentation: Synchronization, Semantics, & Scrolling

- **Wait by Cost Tier**: Choose the wait by what each check costs. Bound every wait with `withTimeout` (or the `waitUntil` timeout).

  | Tier | Checks | Rule |
  | :--- | :--- | :--- |
  | **Cheap** | In-memory values (`StateFlow`, atomics, ViewModel state), `ComposeTestRule` semantics | Prefer `StateFlow.first { }` or `waitUntil`; short polling intervals are allowed. |
  | **Medium** | Room/DB and file reads, legacy main-thread semantics traversals | Prefer suspending on `Flow.first { }` over polling. When polling is unavoidable, use **≥100ms** intervals and read DB off the main thread. |
  | **Heavy** | `takeScreenshot()`, `PixelCopy`, `captureToImage()`, bitmap encoding | Never inside a `waitUntil` condition. Capture only after `waitForIdle()`, at **≥100ms** intervals, at most **10** samples per assertion. |

  Never call `ActivityScenario.onActivity` (which invokes `waitForIdleSync()`) inside a polling loop.
- **Synchronize Before Reading State (v2)**: The v2 test APIs queue coroutines launched from composition (`LaunchedEffect`, `rememberCoroutineScope().launch`) on `StandardTestDispatcher` instead of running them immediately. After triggering work, synchronize before reading state: `waitForIdle()`, `runOnIdle { }`, or a semantics assertion or action (which waits for idle first). With `mainClock.autoAdvance = false`, run queued work with `mainClock.scheduler.runCurrent()` or step time with `advanceTimeByFrame()` / `advanceTimeBy()`.
- **Idle Is Not Settled for Platform Animations**: `waitForIdle()` covers Compose, not IME, window-inset, or system-bar animations. After showing or hiding the IME or changing system bars, wait for the concrete layout condition (for example, `waitUntil { viewport.bottom >= decorViewHeight - 1f }`).
- **Window Focus Before the IME**: Wait until `activity.hasWindowFocus()` before requesting the software keyboard; the IME ignores show requests from a window without focus.
- **No Fixed Settle Delays**: Never add fixed `delay`/`Thread.sleep`/`SystemClock.sleep` "to let the UI settle"; wait on idle sync plus a concrete condition instead. Fixed spacing is allowed only between injected input events that must produce a gesture velocity (e.g., `MotionEvent` moves).
- **Operate via Compose Semantics**: Drive interactions through Compose semantics actions (`performClick`, `performTextReplacement`, `performScrollToIndex`, or `SemanticsActions.*`) rather than raw screen coordinates.
- **Linear Semantics Traversal ($O(N)$)**: In legacy custom semantics traversals before migration, append into a single `MutableList` (never recursive `listOf(node) + flatMap`), index expected text in a `Map`/`Set` instead of nested `items × nodes` scans, and keep `includeOtherWindows = false` unless inspecting a Dialog, BottomSheet, or Popup.
- **Synchronized Scrolling & Animation Sampling**: Prefer `performScrollToIndex` / `SemanticsActions.ScrollToIndex` over repeated `ScrollBy`. When incremental scrolling is required (e.g., Paging append or header hide-on-scroll), wait for frame/state settlement or item-count advancement between steps instead of firing fixed short-interval scroll loops. Existing tests that sample intermediate animation frames do so on the UI thread via `Choreographer.FrameCallback` (removing callbacks in `finally`), not cross-thread polling.
- **Virtual Time During Animations**: Check what an animation must not break, such as lost input or reset state, not how a frame looks (§1.1). When a test acts at a set moment of an animation, step virtual time: `mainClock.autoAdvance = false` with `advanceTimeBy`/`advanceTimeByFrame` under `ComposeTestRule`, or an injected `BroadcastFrameClock` in legacy hosts. While the clock is paused, `waitForIdle()` neither advances time nor applies pending recomposition, so call `advanceTimeByFrame()` after each state change. Tests that assert only end states keep the default `autoAdvance = true`. Set `MotionDurationScale` only to `0f` (settle instantly) or `1f`; never slow motion with `scaleFactor > 1` and wait in real time to catch a frame.

---

## 7. Fixtures, Database, & Device-State Isolation

- **Minimal Fixture Size**: Seed only the rows the test observes (e.g., 1–4 items for card, detail, or layout checks; larger datasets only in dedicated Paging-append tests).
- **Batched DB Setup & Cleanup**: Never insert or delete fixture rows inside single-row `forEach` DAO loops. Use bulk DAO methods, a single `@Transaction`, or a scoped batch `DELETE` (`WHERE id IN (...)` or unique prefix).
- **Media Caches & Tiny Bitmaps**: The test runner installs an offline process-wide media cache, so tests that render bookmark or feed URLs without needing images need no setup (§9). A test that needs image bytes uses its own `TestMediaCache` and provides its `source` through `LocalCacheVisualSource` inside `TidiloTheme`. Use tiny synthetic bitmaps (e.g., `4×4`–`38×20`) instead of allocating and PNG-compressing full-resolution `1200×630` images.
- **Deterministic Shared-Device Cleanup**:
  - Tag shared-DB fixture rows with a unique test ID/prefix and delete exactly those rows in `withContext(NonCancellable + Dispatchers.IO)` inside `finally`.
  - Release everything a test starts in `finally`: `finish()` launched Activities or `close()` scenarios, `cancel()` custom `Recomposer`s and their `CoroutineScope`s, remove `Choreographer` callbacks, and `recycle()` bitmaps. Leaks accumulate across tests in one instrumentation process.
  - Read and restore every modified `SharedPreferences` entry and `AppConfig` flag in `finally`.
  - Pass an explicit temporary directory to file-backed stores (verified against `applicationContext` path resolution when using `ContextWrapper`) and delete it in `finally`.

---

## 8. Order, Shard, & Environment Independence

- **Any Order, Any Shard**: Every `@Test` passes alone, in any order, and when `numShards` places its class's methods in different processes. No test depends on another test's side effects, `@FixMethodOrder`, or a multi-process protocol.
- **Set Up the State the Test Depends On**: A test that depends on device or process state establishes it itself and restores what it changed in `finally`:
  - Grant runtime permissions with `uiAutomation.grantRuntimePermission(packageName, permission)`. Granting does not restart the app process. `pm revoke` and `revokeRuntimePermission` kill the app process, which hosts the instrumentation; a test that needs a denied state revokes without killing the process, as `NotificationPermissionColdLaunchTest` does.
  - Reset WorkManager with `WorkManagerTestInitHelper` and start from known `AppConfig` / `SharedPreferences` values.
- **No Assumptions or Opt-Ins in androidTest**: Never use `Assume` or instrumentation-argument opt-ins in `app/src/androidTest/`. The test report counts assumption failures as failures, and an opt-in test does not run in the regular suite. Fix the precondition (grant, reset, inject) or move the check to the JVM tier. Visual-review catalogues and benchmarks live outside the regular suite.
- **Device Independence**: Never assert counts or positions that depend on font metrics, screen size, or density (for example, "exactly one badge is visible"). Assert presence (`fetchSemanticsNodes().isNotEmpty()`), relative order, or bounds inside an explicit container (`Box(Modifier.size(...))`).
- **Animation Independence**: Tests pass with system animations disabled (as on CI) and at scale `1.0` (the device default). A test that acts during an animation controls time itself (`mainClock`, `MotionDurationScale`) instead of relying on the device animation scale; a test that asserts an end state waits for that end state.
- **System-Originated Intents**: When a test stands in for the system, such as a notification tap that System UI sends, it sends the `PendingIntent` with the privilege the system has. Adopt `START_ACTIVITIES_FROM_BACKGROUND` through `uiAutomation.adoptShellPermissionIdentity(...)` for the `send()` call only, drop it in `finally`, and pass `ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(...)` with `MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS` on API 36+ and `MODE_BACKGROUND_ACTIVITY_START_ALLOWED` on API 34–35. A process without a visible window cannot otherwise start an activity on API 34+.
- **Reference Environment**: Every test passes on API 34 (`minSdk`) and API 37.1 (`targetSdk` 37), on software-GPU (`-gpu guest`) and host-GPU emulators, with animations disabled and enabled, at font scale `1.0`. Orientation tests (`AdaptiveBookmarkGridRotationTest`, `SettingsDialogLandscapeTest`) assume a phone-class device (`sw < 600dp`), since Android 17 ignores `requestedOrientation` on `sw600dp+`.
- **Required Result**: The full suite passes on API 34 and API 37.1 with animations disabled.
- **CI Runs**: The instrumented workflow runs the full suite by manual dispatch, at irregular intervals rather than on every change, once per API level (34 and 37.1), in 10 method-level shards on `-gpu guest`. The `anim` input selects system animations (`off` by default). The failures of a round of runs are analyzed together. First apply "Existing tests" in §1.1 to each failing test. For the tests that remain, a failure whose cause is found is fixed; one whose cause is not found is recorded as a known flaky test in an Issue. The single-test workflow (`/androidtest`) reruns individual tests with the same API and `anim` options.
  - **Infrastructure failures**: A shard that fails without test results (system image download, emulator boot or crash) is rerun alone; it is not a test failure.
  - **Not adopted**: Android Test Orchestrator (remaining failures were timing, not state leaks between tests) and lint analysis of test sources (it needs a build configuration change, and test sources had no findings).

---

## 9. Test Seams

- **Inject Fakes**: New test seams are constructor parameters, factory arguments, or `CompositionLocal` providers that tests fill with fakes.
- **No New Process-Wide Hooks**: Do not add process-wide mutable test hooks (for example, an `internal var` lambda on an `object`) to production code. They are shared by every test in the instrumentation process, and production reads of `@VisibleForTesting` members are reported by lint.
- **Process Defaults**: Process-wide test configuration happens once, in the instrumentation runner (`TidiloTestRunner`), before the app starts. It installs an offline `MediaCacheStore` through `MediaCacheStore.initialize`, which throws if called again. It also installs an empty, read-only `AiCoreStatusStore` through `AiCoreStatusStore.initialize`, so every test sees the Detail AI action whatever the device reports and no launch check writes the device's preferences; a test that needs a stored status passes its own `StateFlow` to the screen. `WhatsNewNotice.initialize` installs a notice whose version is already seen, so the What's New sheet never covers an app under test; a test of the sheet passes its own `WhatsNewNotice` to `TidiloApp`.
- **Media Cache Content**: The process-wide media cache holds only offline results ("no image", "no icon"). Tests that seed, fetch, or clear media content use their own `MediaCacheStore` (`TestMediaCache`, or a store passed to the class under test). A test that drives a production pipeline writing through the process-wide store with an injected `ArticleNetwork` (RSS, import) uses a test-unique domain and deletes what it wrote in `finally`.

---

## 10. Warnings

- **No Deprecated APIs in New or Modified Test Code**: New and modified code in `app/src/test/` and `app/src/androidTest/` compiles without deprecation warnings. Replace a deprecated API in the code you change instead of suppressing the warning. When the replacement needs a higher API level than `minSdk`, branch on `Build.VERSION.SDK_INT` and suppress the deprecation only on the older branch, with a one-line reason.
