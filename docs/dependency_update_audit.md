# 依存ライブラリ更新後のコード見直し調査

- 調査日: 2026-12-23
- 対象: `277b070`(アプリ 0.6.5)。`app/src/main` の Kotlin 約 52,000 行、ビルド設定、CI、リソース、`docs/`
- 調査のみ。コードは変更していない。試した変更はすべてリポジトリ外の作業コピーで行った

`app/src/main/java/me/bubblespark/tidilo/` は長いので、以下のパスでは省略する。

## 1. 結論

更新そのものは健全で、急いで直さないと壊れる箇所は見つからなかった。`assembleDebug` は Gradle の非推奨警告 0 件で通る。ただし Kotlin の警告が 3 件出ている(D-4)。

一方で、直す価値がある点は次のとおり。

1. **依存だけを更新する PR では CI が動かない**(A-1)。今回のような更新が無検証でマージされうる。
2. **アプリ内言語の切り替えが古い方式で、通知の言語がずれる不具合を含む**(B-1)。minSdk 34 なら OS 標準の仕組みに置き換えられ、画面側の回避コードも消せる。
3. **ML Kit GenAI の正式版 1.0.0 が出ている**(A-2)。現在は beta5 と alpha2。ただし `@OptIn` の追加が必要。
4. **Compose 1.13 / Material3 1.5 の新 API で、手書きの仕組みのいくつかを標準の機能に置き換えられる**(C-1〜C-3、C-5)。不要になった `@OptIn` も 33 個ある(C-4)。
5. 既存の [#566](https://github.com/bubblespark/tidilo/issues/566) と [#567](https://github.com/bubblespark/tidilo/issues/567) は方向として正しい。補足と注意点を 8 章にまとめた。

## 2. 一覧

**確度**の意味:

- ◎ 作業コピーで実際に変更し、ビルドとユニットテスト(1,338 件)が通った
- ○ 使用中のバージョンのソース、SDK、公式資料で確認した。変更は試していない
- △ コードを読んだうえでの判断

◎ でも画面の見た目や動きは確かめていない。詳細は 9 章。

### 優先度 高

| ID | 内容 | 規模 | リスク | 確度 |
| :-- | :-- | :-- | :-- | :-- |
| A-1 | 依存更新だけの PR で CI が動かない | 小 | 低 | ○ |
| A-2 | ML Kit GenAI を正式版 1.0.0 へ | 小 | 中(実機確認が必要) | ◎ |
| B-1 | アプリ内言語を `LocaleManager` へ。通知の言語ずれも直る | 中 | 中 | ○ |

### 優先度 中

| ID | 内容 | 規模 | リスク | 確度 |
| :-- | :-- | :-- | :-- | :-- |
| A-3 | 中身が空の `*-ktx` と不要な `paging-runtime` を外す | 小 | 低 | ◎ |
| A-4 | `gradle.properties` とルートの `build.gradle.kts` の古い記述 | 小 | 低 | ◎ |
| A-5 | Configuration Cache を有効にする | 小 | 低 | ◎ |
| C-1 | コルーチン不要の `LaunchedEffect` をキー付き `SideEffect` へ | 中 | 低〜中 | ◎ |
| C-2 | 共有要素の条件付き modifier を `SharedContentConfig` へ | 小 | 中(遷移の確認が必要) | ◎ |
| C-3 | 自作スクロールバーを Material3 標準へ | 小 | 低 | ◎ |
| C-4 | 不要になった `@OptIn` 33 個を削除 | 小 | ほぼなし | ◎ |
| C-5 | 軽い `derivedStateOf` を `computedStateOf` へ | 小 | 低 | ◎ |
| C-6 | 手書きの Brush キャッシュを `drawWithCache` に任せる | 小 | 低 | ○ |
| D-4 | 通常のビルドで出る Kotlin の警告 3 件を直す | 小 | ほぼなし | ○ |
| D-1 | WorkManager の `.get()` を suspend API へ | 中 | 中 | ◎ |
| E-1 | Room のスキーマ書き出しを有効にする | 小 | 低 | ○ |
| A-6 | Baseline Profile がない | 中 | 低 | ○ |

### 優先度 低

| ID | 内容 | 規模 | 確度 |
| :-- | :-- | :-- | :-- |
| A-7 | `material-icons-extended` から Material Symbols へ | 中〜大 | ○ |
| A-8 | その他の新しいバージョン | 小 | ○ |
| B-2 | `themes.xml` の `statusBarColor` / `navigationBarColor` | 小 | ○ |
| B-3 | コピー時の Toast が Android 13 以降の OS 表示と重複する | 小 | ○ |
| B-4 | 非推奨の `allNetworks` を 2 か所で重複使用 | 小 | △ |
| B-5 | 通信処理が 3 方式に分かれている | 大 | △ |
| C-7 | `PaddingValues` の `+`、`LifecycleEventEffect` など小さな置き換え | 小 | ◎ / ○ |
| C-8 | `NavHost` の遷移定義の重複 | 小 | ○ |
| C-9 | `BoxWithConstraints` を使わずに済む箇所 | 小 | △ |
| C-10 | `collectionSheetModel` を公式の `rememberViewModelStoreOwner` へ | 中 | ○ |
| D-2 | `_state` + `asStateFlow()` 62 組を explicit backing fields へ | 大(機械的) | ◎(1 件のみ) |
| D-3 | 不要な変数と互換用エイリアスの削除 | 小 | ◎ / ○ |
| E-2 | Room 3 への準備 | 大 | ○ |
| F-1 | `docs/` の古い記述 | 小 | ○ |

---

## 3. A: 依存関係とビルド

### A-1. 依存更新だけの PR で CI が動かない

`.github/workflows/android-ci.yml:7-10`

```yaml
paths:
  - 'app/**'
  - '!app/**/*.md'
  - 'CHANGELOG*.md'
```

`gradle/libs.versions.toml`、`gradle/wrapper/**`、`gradle.properties`、ルートの `build.gradle.kts`、`settings.gradle.kts` が含まれない。これらだけを変えた PR では、ビルド、ユニットテスト、lint のどれも走らない。ワークフロー自体の変更も対象外。

```yaml
paths:
  - 'app/**'
  - '!app/**/*.md'
  - 'CHANGELOG*.md'
  - 'gradle/**'
  - 'gradle.properties'
  - '*.gradle.kts'
  - '.github/workflows/android-ci.yml'
```

あわせて検討できること:

- `.github` に Dependabot / Renovate の設定がない。導入するなら、先に上の `paths` を直す。
- `gradlew` が実行権限なし(`100644`)でコミットされ、各ワークフローが `chmod +x` している。`git update-index --chmod=+x gradlew` で不要になる。
- 3 つの Gradle 実行(build / test / lint)は A-5 の Configuration Cache と相性がよい。

### A-2. ML Kit GenAI を正式版へ

| | 現在 | 最新 |
| :-- | :-- | :-- |
| `genai-prompt` | 1.0.0-beta5 | **1.0.0** |
| `genai-schema-compiler` | 1.0.0-alpha2 | **1.0.0** |

作業コピーで両方を 1.0.0 にして確認した。

- **バージョンを上げるだけではコンパイルが通らない。** 構造化出力の API に新しい opt-in `com.google.mlkit.genai.common.ExperimentalGenAiApi` が付き、未指定だとエラーになる。つまり、ライブラリは正式版でも構造化出力はまだ実験扱い。
- `@OptIn(ExperimentalGenAiApi::class)` が必要なファイル:
  - 本体 4 つ: `service/EntityMergeChoice.kt`、`service/GeminiTaggingService.kt`、`service/TaggingSessionModel.kt`、`ui/screens/debug/DebugPromptTester.kt`
  - テスト 3 つ: `DetailTaggingTest`、`EntityMergeChoiceTest`、`TaggingSessionModelTest`
- これを足すとビルドとユニットテストは通る。
- `app/proguard-rules.pro` の `-keep @...Generable class *` は**引き続き必要**。正式版の AAR が持つルールは proto のフィールドだけで、`@Generable` を守らない。

1.0.0 で増えた API のうち、使いどころがありそうなもの:

- `getUsageMetadata()`: トークン使用量を取れる。デバッグ画面の表示に使える。
- `GenerateContentResponse.create(...)`: レスポンスを公開 API で作れる。`TaggingSessionModel.kt:55` と `EntityMergeChoice.kt:78` の「公開コンストラクタがないので、テストではこの関数を差し替える」という説明の前提が一部変わる。
- `FeatureStatusResult` と `UnavailableReason`: 使えない理由を区別できる。AI 設定画面の案内を具体的にできる。

ユニットテストは実際の AICore を呼ばない。マージ前に AICore 対応の実機で、分類、タグ付けセッション、キーワード統合、リリースビルドの構造化出力を確認すること。

### A-3. 不要な依存を外す

次の `-ktx` は中身が本体側へ統合され、空の互換アーティファクトになっている。

| 現在 | 置き換え |
| :-- | :-- |
| `androidx.core:core-ktx` | `androidx.core:core` |
| `androidx.lifecycle:lifecycle-viewmodel-ktx` | `androidx.lifecycle:lifecycle-viewmodel` |
| `androidx.work:work-runtime-ktx` | `androidx.work:work-runtime` |
| `androidx.lifecycle:lifecycle-runtime-ktx` | 削除(`lifecycle-runtime-compose` が本体を持ち込む) |
| `androidx.room:room-ktx` | 削除(`room-runtime` に統合済み) |

`androidx.paging:paging-runtime` は RecyclerView 用のアダプターで、画面側は `paging-compose` だけで足りる。外すと実行時の依存から RecyclerView も消える。

> **注意:** androidTest の `data/db/BookmarkSearchAndPagingRoomTest.kt` が `AsyncPagingDataDiffer` と RecyclerView の `DiffUtil` を使っている。本体から外すなら `androidTestImplementation(libs.androidx.paging.runtime)` を足す。足した状態で androidTest のコンパイルまで確認した。

APK は R8 がすでに未使用コードを削っているため、サイズの効果は小さい。主な利点は依存関係の見通しと、解決するアーティファクトの数。

### A-4. ビルド設定の古い記述

| 場所 | 内容 |
| :-- | :-- |
| `gradle.properties:5` | `android.suppressUnsupportedCompileSdk=36` は compileSdk 37.1 では意味がない([#567](https://github.com/bubblespark/tidilo/issues/567))。外しても警告は出なかった |
| `gradle.properties:2-3` | `android.useAndroidX=true` と `android.nonTransitiveRClass=true` は AGP 9.5.3 の既定値と同じ。前者はプロパティ自体が非推奨扱い |
| ルート `build.gradle.kts:7-12` | `project(":app") { ... }` で外から haze を足している。`app/build.gradle.kts` に `implementation(libs.haze.blur)` と書けば済み、依存が 1 か所にまとまる |
| `app/build.gradle.kts` の `debug` | `isDebuggable = true` は既定値 |

すべて反映した作業コピーで `assembleDebug` が通ることを確認した。

### A-5. Configuration Cache

未設定で、ビルドのたびに Gradle が有効化を勧めている。`assembleDebug --configuration-cache` を 2 回続けて実行し、問題の報告なしで保存と再利用ができることを確認した。自作の `CopyChangelogs` タスクもそのまま動く。

効果は、ビルドのたびに行われる設定の評価を省けること。コンパイル自体は速くならない。

```properties
org.gradle.configuration-cache=true
org.gradle.caching=true
```

モジュールは 1 つなので `org.gradle.parallel` の効果はほとんどない。

### A-6. Baseline Profile がない

APK に入っているプロファイルはライブラリ由来のものだけで、アプリ自身のコード(起動、Discover、Library のスクロール、Detail への遷移)は含まれない。Compose は実行直後の JIT の影響を受けやすく、起動と最初のスクロールで効果が出やすい。

`androidx.baselineprofile` プラグインと macrobenchmark モジュールを足し、起動 → Discover → Library → Detail の操作を記録する。効果は macrobenchmark で導入前後を測って判断する。

### A-7. Material Icons

`material-icons-extended` は 1.7.8 で更新が止まっており、公式も[保守と推奨の終了](https://developer.android.com/develop/ui/compose/graphics/images/material)を明記している。代わりは Material Symbols の Vector Drawable。

アプリでは約 80 種を使い、すでに 15 個は自前の XML(`ic_sort` など)に移っている。未使用のアイコンは R8 が削るので APK サイズへの影響は小さく、主な利点はビルド時間と見た目の統一。新しいアイコンから XML で足し、既存は画面ごとに移すのが現実的。

### A-8. その他の新しいバージョン(2026-12-23 時点)

| ライブラリ | 現在 | 最新の安定版 |
| :-- | :-- | :-- |
| core | 1.19.1 | 1.20.0 |
| activity-compose | 1.13.0 | 1.13.1 |
| KSP | 2.3.15 | 2.3.16 |
| haze-blur | 2.2.0 | 2.3.0 |
| org.json(テスト用) | 20260814 | 20261213 |

Compose BOM、Navigation、Room 2、Paging、WorkManager、jsoup、Readability4J は最新。AGP 9.6、Kotlin 2.5.20、lifecycle 2.12、coroutines 1.12 はまだプレリリースなので待ってよい。

---

## 4. B: プラットフォーム

### B-1. アプリ内言語の切り替え

**現状。** `MainActivity.kt` が 3 段階で言語を差し込んでいる。

| 行 | 処理 |
| :-- | :-- |
| 104-114 | `attachBaseContext` で設定を読み、Context を作り直す |
| 122-130 | `onCreate` で非推奨の `updateConfiguration` を呼ぶ |
| 133-160 | Compose 側でも Context と Configuration を作り、`SideEffect` で Activity と Application の両方に `updateConfiguration` を呼ぶ。**キーがないので再コンポーズのたびに実行される** |

`setContent` の内側で `LocalContext` を置き換えているため、別ウィンドウになるダイアログやメニューでは元の言語に戻る。それを補うコードが各画面にある。

- `SettingsScreen.kt:97-99` と 220〜334 行の 8 か所
- `CollectionSortMenu.kt:38-39, 57-58`
- `TagSelectionScreen.kt:104-105, 399-401`
- `RssSettingsScreen.kt:123-124`(`LocalContext` が Activity ではないので `LocalView` から取り出している)

Compose の新しい `LocalLocale` は `LocalConfiguration` ではなくホストの View から値を取る。今の差し替え方式は届かないので、言語を切り替えた直後に古い言語を返すおそれがある。新しい API を使うほど、この方式との食い違いが増える。

**不具合。** 通知の文言は `NotificationCoordinator` が `applicationContext.getString(...)` で作る(103-113 行)。Application 側の言語を設定しているのは MainActivity だけなので、**WorkManager がアプリのプロセスを起こして RSS を取得したときは、通知が端末の言語になる**。アプリが日本語、端末が英語なら、通知だけ英語で届く。コードを追って確認したもので、実機での再現はしていない。

通知チャンネル名も `NotificationCategory`(`NotificationCoordinator.kt:24-28`)に英語で直書きされ、言語設定に関係なく英語になる。

**提案。** minSdk 34 なので、OS 標準の[アプリごとの言語設定](https://developer.android.com/guide/topics/resources/app-languages)がそのまま使える。

```kotlin
context.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(language.code)
```

- OS が保存し、アプリの構成として渡す。Application の Context も同じ言語になるので、通知の不具合も直る見込み。WorkManager だけで起動したときの表示は実機で確認する。
- `attachBaseContext`、`updateConfiguration` 3 か所、`@Suppress("DEPRECATION")` 3 つ、各画面の補正コードを削除できる。
- `androidResources { generateLocaleConfig = true }` と `res/resources.properties`(`unqualifiedResLocale=en-US`)を足すと、OS の設定画面からも言語を変えられる。作業コピーのリリースビルドで、英語と日本語の `localeConfig` が作られ、マニフェストに登録されることを確認した。

**注意点。**

- 現在は未設定なら端末の言語にかかわらず英語。この既定を維持するなら、初回に明示的に英語を設定する。
- 既存ユーザーの `app_language` を一度だけ移行する処理が必要。
- 言語を変えると Activity が再生成される。今は再生成なしで切り替わるので、設定ダイアログの状態保存を確認する。
- `AppConfig.currentLanguage` は AI のプロンプトや更新履歴の表示でも使う。OS 側の値を正とし、ここから読む形にする。

すぐに移行しない場合は、`NotificationCoordinator` が文言を作るたびに `createConfigurationContext` で現在の言語の Context を用意するだけでも、通知の不具合は直せる。

### B-2. システムバーの色

`values/themes.xml:3-4` と `values-night/themes.xml:3-4` の `statusBarColor` / `navigationBarColor` は、targetSdk 35 以上では Android 15 以降で無視される。Android 14 でも `enableEdgeToEdge()` が同じ指定をする。`onCreate` 前の一瞬だけ影響しうるので、消すなら Android 14 で起動時の見た目を確認する。

`MainActivity.kt:117` のコメント「recommended for Android 15+」も古い。targetSdk 37 では強制されている。

### B-3. コピー時の Toast

Android 13 以降はコピー時に OS が確認を表示する。公式は[アプリ側の Toast や Snackbar の削除を強く推奨](https://developer.android.com/develop/ui/views/touch-and-input/copy-paste)している。minSdk 34 なので全端末で重複する。

- `BookmarkDetailScreen.kt:1325-1333`
- `SettingsDebugScreen.kt:500-507`(ここだけ `ClipboardManager` を直接使う。他と同じ `LocalClipboard` に揃えられる)
- `WebParserTestSection.kt:111-113`

### B-4. `allNetworks`

非推奨の `ConnectivityManager.allNetworks` を `RssSettingsViewModel.kt:242-257` と `RssHttpClient.kt:132-134` で別々に使い、判定条件も重複している。「既定ではない Wi-Fi も探す」という目的があるので単純に `activeNetwork` へは置き換えられない。

まず ViewModel 側を `validatedNetworks()` に寄せて抑制を 1 か所にする。完全になくすなら、登録済みの `NetworkCallback` で受け取った `Network` を集合で持つ。

### B-5. 通信処理の方式

| 場所 | 方式 |
| :-- | :-- |
| `parser/DirectArticleNetwork.kt` | OS 標準の `HttpEngine`(HTTP/3、キャンセル対応) |
| `data/cache/OgImageStore.kt:547-620` | `HttpURLConnection`。リダイレクト、キャンセル、サイズ制限を約 70 行で手書き |
| `data/rss/RssHttpClient.kt:74` | `HttpURLConnection` を特定の `Network` に固定 |
| `data/cache/DomainIconStore.kt:618, 649` | `Jsoup.connect`。待機中はスレッドを占有し、途中で止められない |

`DirectArticleNetwork` を汎用化すれば揃えられる。ただし RSS の Wi-Fi 固定と、サイズや失敗の分類を保つ必要があり、影響は大きい。効果が見込めるのはスクロール中に多数走る画像とアイコンの取得なので、やるなら `OgImageStore` から。

`Chrome/131` の User-Agent が 3 か所(`WebPageParser.kt:13`、`OgImageStore.kt:632`、`DomainIconStore.kt:681`)に重複している。先に定数 1 つにまとめられる。

---

## 5. C: Compose

### C-1. コルーチン不要の `LaunchedEffect`

Compose にはキー付きの `SideEffect(key) { }` がある。公式コメントでは、コルーチンが要らない一度きりの処理ではこちらが推奨されている。コルーチンを起動せず、**変更の適用と同時に、レイアウト前に実行される**。すでに `MainActivity.kt:316` で使っている。

**置き換えたい箇所**(状態の同期だけをしているもの)

| ファイル | 行 |
| :-- | :-- |
| `LibraryScreen.kt` | 133, 179, 188, 201, 212, 219, 782 |
| `SearchScreen.kt` | 148 |
| `LibraryPeek.kt` | 48 |
| `BookmarkDetailScreen.kt` | 291, 420, 467, 471, 488 |
| `BookmarkTagEditDialog.kt` | 116 |
| `DiscoverScreen.kt` | 269, 274 |
| `DiscoverMotion.kt` / `DiscoverShelves.kt` | 167 / 339 |
| `CenteredCardLight.kt` | 68 |
| `NotificationScreen.kt` | 32 |
| `KeywordsScreen.kt` / `PrivateSettingsScreen.kt` / `RssSettingsScreen.kt` | 255 / 81 / 575 |
| `MainActivity.kt` | 521, 560 |

`LibraryScreen.kt` の 179〜219 行は「条件が変わったら一覧を先頭に戻す」処理が 5 つ並ぶ。レイアウト前に実行されれば、古い位置で一瞬描画される余地がなくなる。形もほぼ同じなので、小さな関数 1 つにまとめられる。

```kotlin
/** [key] が前回と変わったときだけ [reset] を呼ぶ。前回の値は画面の再生成後も残る。 */
@Composable
private fun OnSavedKeyChange(key: String?, initial: String? = key, reset: () -> Unit) {
    var last by rememberSaveable { mutableStateOf(initial) }
    SideEffect(key) {
        if (key != last) reset()
        last = key
    }
}
```

5 つは初期値と null の扱いが少しずつ違う(フィードとドメインは null への変化では戻さない)。まとめるときはその差を引数か `reset` 側で保つ。

**`LaunchedEffect` のままがよい箇所**

- 画面遷移: `MainActivity.kt:273, 297`。適用処理の途中で遷移させない方が安全。
- フォーカスと IME: `DiscoverScreen.kt:310`、`BookmarkDetailScreen.kt:554`
- 権限ダイアログの起動: `RssSettingsScreen.kt:180, 190`
- 中で suspend 関数を呼ぶもの: `NotificationScreen.kt:34`、`BookmarkDetailScreen.kt:735`、`BookmarkSelectionOverlay.kt:209` など

作業コピーでは後者の一部も置き換えてテストが通ったが、画面の動きは確かめていないので勧めない。

**関連する無駄**

- `BackgroundMotionClock.kt:88` は `onDispose {}` が空の `DisposableEffect`。`SideEffect(clock, wakeKey) { clock.wake() }` で済む。
- キーなしの `SideEffect` で最も重いのは B-1 の `MainActivity.kt:149`。B-1 をすぐやらない場合も、`SideEffect(updatedConfig)` にするだけで再コンポーズのたびの更新が止まる。

### C-2. 共有要素の有効 / 無効

`PlateTransition.kt:99-104`(使用箇所は `BookmarkDetailScreen.kt:1313`)

```kotlin
return onGloballyPositioned { visible = !it.boundsInWindow().isEmpty }
    .then(if (visible) Modifier.sharedPlate(transition, key) else Modifier)
```

[#566](https://github.com/bubblespark/tidilo/issues/566) は `onVisibilityChanged` への変更を提案している。それに加え、**見えるたびに modifier を付け外しする構造自体**を `SharedContentConfig` に置き換えられる。

```kotlin
val config = remember(scope, enabled) {
    object : SharedTransitionScope.SharedContentConfig {
        override val SharedTransitionScope.SharedContentState.isEnabled: Boolean get() = enabled()
    }
}
sharedBounds(rememberSharedContentState(key, config), animatedScope, ...)
```

- 可視状態が変わっても再コンポーズと modifier の作り直しが起きない。
- 既定では**進行中の遷移は途中で無効にならない**(`shouldKeepEnabledForOngoingAnimation = true`)。今は遷移中に画面外へ出ると modifier ごと外れる。
- 引数にラムダを取る簡易関数はないので、上のように `object` で書く。

### C-3. 自作スクロールバー

`BookmarkTagEditDialog.kt:723-773` に約 50 行の `verticalScrollbar` がある(197、286、640 行で使用)。Material3 1.5 の `Modifier.nonInteractiveScrollbar`(安定版 API)で同じ見た目を指定できる。

```kotlin
Modifier.nonInteractiveScrollbar(
    state = checkNotNull(scrollState.scrollIndicatorState),
    orientation = Orientation.Vertical,
    thumbColor = color,
    trackColor = color.copy(alpha = 0.15f),
    isFadeEnabled = false,
    mainAxisTrackInset = 12.dp,
    crossAxisTrackInset = 6.dp
)
```

太さ 4dp とつまみの最小 24dp は既定値と同じ。つまみの最大長は既定で表示域の 90% に制限されるので、はみ出しがごくわずかなときだけ見た目が変わる。右から左へ書く言語では左端に付く。

### C-4. 不要な `@OptIn`

全 `@OptIn` を外してコンパイルし、エラーと突き合わせた。**`ExperimentalLayoutApi` と `ExperimentalFoundationApi` は、本体のどこにも必要ない。** 33 個を削除できる。

丸ごと消せる `@OptIn`:

| ファイル | 行 |
| :-- | :-- |
| `MainActivity.kt` | 233 |
| `BookmarkDetailScreen.kt` | 375, 1335 |
| `BookmarkCard.kt` | 84, 280, 429 |
| `BookmarkTagEditDialog.kt` | 83, 576 |
| `CollectionCard.kt` | 111, 373 |
| `TagSelectionScreen.kt` | 96, 466 |
| `TaggingSessionScreen.kt` | 307, 390 |
| `TagProposal.kt` | 52, 76 |
| `WebParserTestSection.kt` | 98, 787 |
| `RssSettingsScreen.kt` | 400, 618 |
| `KeywordsScreen.kt` | 446 |
| `DiscoverScreen.kt` / `PlateCarousel.kt` / `TidiloSurface.kt` / `LibraryNavigationRail.kt` | 109 / 94 / 44 / 32 |

`ExperimentalMaterial3Api` だけ残すもの: `EntityTagPickerBottomSheet.kt:56`、`CollectionEditorBottomSheet.kt:149`、`CollectionMembershipBottomSheet.kt:143`

ボトムシートや `PullToRefresh` の `ExperimentalMaterial3Api`、`ExperimentalMaterial3ExpressiveApi`、コルーチンの opt-in は今も必要。

### C-5. `computedStateOf`

結果をキャッシュする必要がない軽い計算では、`derivedStateOf` より `computedStateOf`(Compose 1.13)が推奨されている。すでに 4 か所で採用済み。残りの候補:

| 場所 | 計算 |
| :-- | :-- |
| `TidiloScreenScaffold.kt:113` | スクロール量としきい値の比較 |
| `DiscoverScreen.kt:192` | 同上 |
| `BookmarkDetailScreen.kt:598` | プロパティの取り出し |
| `SaveScene.kt:68` | 進み具合から手順番号を出す |
| `AiAnalysisScreen.kt:292` | null 判定 |

`DiscoverScreen.kt:256` は毎回リストを作るので **`derivedStateOf` のまま残す**。`DomainIconState.kt:148` は関数ごと未使用(D-3)。`HowToScene.kt:72` のコメントと `docs/how_to_guide.md:41` の `derivedStateOf` も合わせて直す。

### C-6. 手書きの Brush キャッシュ

`BookmarkDetailScreen.kt` の 892、935、1001、1399 行から始まる 4 か所は、`drawWithCache` の中でさらに「前回の色と Brush」を変数に持ち、比較して使い回している。

`drawWithCache` のブロック内で読んだ State は監視され、変わったときだけブロックが作り直される(`DrawModifier.kt` の `observeReads` で確認)。State をブロックの先頭で読めば、手書きの比較は不要。

```kotlin
.drawWithCache {
    val edge = heroPaletteState.value.topEdgeColor
    val brush = Brush.verticalGradient(0f to Color.Transparent, 0.45f to edge.copy(alpha = 0.5f), 1f to edge)
    onDrawBehind { if (edge != Color.Transparent) drawRect(brush) }
}
```

速くなるわけではなく、5 組の変数と分岐が消える読みやすさの改善。#566 で `detailAmbientLight` を直すときに一緒に揃えるとよい。

### C-7. 小さな置き換え

| 場所 | 内容 | 確度 |
| :-- | :-- | :-- |
| `LibraryScreen.kt:750-755` | 自作の `offsetTop` → `this + PaddingValues(top = extra)`(標準の `PaddingValues.plus`) | ◎ |
| `DiscoverScreen.kt:525-533` | `DisposableEffect` + `LifecycleEventObserver` → `LifecycleEventEffect(ON_RESUME) { }`。同じ書き方が残るのはここだけ | ○ |
| `RssSettingsScreen.kt:124` | `LocalView.current.context as? Activity` → `LocalActivity.current`(B-1 の後) | ○ |
| `SearchScreen.kt:180`、`DiscoverScreen.kt:515-517`、`ChangelogScreen.kt:60`、`WebParserTestSection.kt:431` | `LocalConfiguration.current.locales` → `LocalLocale` / `LocalLocaleList`。**必ず B-1 の後に行う** | ○ |
| `BackgroundMotionClock.kt` | 描画を約 30fps に間引く処理。`Modifier.preferredFrameRate` も使えるが、画面全体のフレームレートの決定に関わるので実機で消費電力を測ってから | △ |
| `GenerateContentRequestScreen.kt:163, 221, 258, 324` | 数値欄は状態ベースの `TextField` と `InputTransformation` で入力制限を書ける | △ |

### C-8. `NavHost` の遷移定義

`TidiloNavGraph.kt` の 152 行と 176 行、164 行と 188 行から始まるブロックは中身が同じ。予測型「戻る」の遷移を別に渡す形になったための重複。ライブラリの既定値は別の動きなので省略はできない。ローカル関数 2 つにまとめれば約 24 行減る。

### C-9. `BoxWithConstraints`

子のコンポーズを計測まで遅らせるため、普通のレイアウトより重い。11 か所のうち、なくせそうなのは次の 3 か所。

- `BookmarkTagEditDialog.kt:157, 246`: メニューの幅を欄に合わせるだけ。Material3 の `ExposedDropdownMenuBox` が標準の形で、アクセシビリティの役割も付く。
- `BookmarkDetailScreen.kt:917`: `minOf(幅 / 縦横比, 300.dp)` の計算だけ。`Modifier.layout` で書ける。共有要素の内側なので、直すなら遷移を必ず確認する。

残りは列数やカード幅の決定に使っており妥当。

### C-10. ボトムシート用の ViewModel

`CollectionSheetModel.kt` は `ViewModelStore` を自前で作り、`rememberSaveable` で値を保存し、`DisposableEffect` で片付けている(5 か所で使用)。lifecycle 2.11 の `rememberViewModelStoreOwner()` が同じことを公式に提供し、さらに**画面回転をまたいで ViewModel が生き残る**。

下書きの復元に関わるので、`CollectionEditorBottomSheet` のように入力がある画面はテストを足してから。

---

## 6. D: Kotlin、コルーチン、WorkManager

### D-1. WorkManager のブロッキング呼び出し

suspend 関数の中で `ListenableFuture.get()` を呼び、IO スレッドを止めて待っている。

| ファイル | 行 |
| :-- | :-- |
| `data/rss/RssScheduler.kt` | 66, 73, 81, 82, 89, 94, 108, 112, 123, 138, 152, 161, 164 |
| `data/maintenance/LibraryMaintenanceScheduler.kt` | 30, 44 |
| `data/browserimport/BookmarkEnrichmentScheduler.kt` | 52, 59 |

```kotlin
manager.getWorkInfosForUniqueWorkFlow(name).first()                 // .get() の代わり
manager.enqueueUniquePeriodicWork(name, policy, request).await()    // .result.get() の代わり
```

- `RssSettingsViewModel.kt:143` はすでに Flow 版を使っている。
- `updateWork(...)` だけは `ListenableFuture` を返す。`androidx.concurrent.futures.await` を使うには `concurrent-futures-ktx` を直接の依存にする。2 か所なので `.get()` のまま残してもよい。
- `BookmarkEnrichmentScheduler.schedule` と `RssScheduler.retireManual` が suspend になる。androidTest の `BookmarkEnrichmentSchedulerTest` に修正が必要。
- **動作が変わる点:** `.get()` は途中でキャンセルされないが、`await()` はされる。Worker の終了処理からも呼ぶので、「取り消して登録し直す」途中で止まると困る区間は `withContext(NonCancellable)` で囲む。

### D-2. Explicit backing fields

Kotlin 2.5.0 では追加の設定なしで使える。`AppConfig.currentLanguage` で試し、コンパイルとテストが通った。

```kotlin
val currentLanguage: StateFlow<AppLanguage>
    field = MutableStateFlow(AppLanguage.ENGLISH)

fun setLanguage(language: AppLanguage) { currentLanguage.value = language }
```

対象は 21 ファイル、62 組。多いのは `RssSettingsViewModel`(13)、`LibraryViewModel`(11)、`AppConfig`(8)、`MediaCacheStore`(5)。

- `docs/coding_conventions.md` §1 が `_` 付きの書き方を**規約として定めている**。採用するなら先に規約を変える。
- `asStateFlow()` の読み取り専用ラッパーがなくなり、外から `as MutableStateFlow` で書き込めるようになる。このアプリでは実害はない。
- 動作は変わらず差分だけが大きい。まとめて変えるより、触ったファイルから移すのがよい。

### D-3. 使われていないコード

コンパイラの追加診断(`-Wextra`)と参照の検索で見つけた。

**変数と式**

| 場所 | 内容 |
| :-- | :-- |
| `LibraryScreen.kt:120` | 未使用の `currentLanguage`。値が変わるたびに画面全体を再コンポーズさせる購読だけが残っている |
| `LibraryScreen.kt:151` | 未使用の `localConfig` |
| `BookmarkCard.kt:297` | 未使用の変数 |

**互換用に残された名前**

| 場所 | 内容 |
| :-- | :-- |
| `DomainIconState.kt:141` | `rememberDomainIcon`。使用 0 件 |
| `FeedIconState.kt:151` | `rememberFeedIcon`。使用 0 件 |
| `AmbientLighting.kt:162, 172` | `RememberAmbientLighting`。使用は `LibraryScreen.kt:322` と androidTest 1 件。後者のオーバーロードは 0 件 |
| `OgImageState.kt:50` | `shouldShowDomainWatermarkFallback`。別名。使用は `BookmarkDetailScreen.kt:876` とテスト |
| `BookmarkDetailLighting.kt:43, 80-92` と `OgImageManager.kt:184-195` | `DetailHeroPalette` とその抽出関数を 2 段で中継している |

**どこからも使われていないもの**

- `BookmarkDetailLighting.kt:261` `rememberDetailAccent`
- `BookmarkDetailLighting.kt:333` `detailBannerLight`(androidTest だけが参照)
- `TidiloSurface.kt:160` `TidiloPrimaryActionSurface`(`docs/theme_development.md:120` に記載あり)
- `Color.kt:65` `WarningColor`(`docs/ui_design.md:26` に記載あり)
- `PlateGeometry.kt:26` `PosterInitialOnlyWidth`
- `OgImageManager.kt:119, 122, 125` の 3 関数
- `ImportViewModel.kt:175` `deleteErrorTask`
- `Screen.kt` の `titleRes` / `selectedIcon` / `unselectedIcon`。全画面分の定義があるが、実際に使うのは `TopLevelDestination` の同名プロパティだけ。`Screen` は `route` だけにでき、174 行のファイルが半分以下になる

### D-4. Kotlin の警告 3 件

通常のビルド(debug / release とも)で出る。

| 場所 | 警告 | 直し方 |
| :-- | :-- | :-- |
| `data/rss/OpmlRepository.kt:219` | `runCatching` の戻り値が未使用 | `val _ = runCatching { ... }` |
| `parser/OpmlParser.kt:66` | 同上 | 同上 |
| `ui/screens/settings/RssSettingsScreen.kt:175` | `activity ?: context` の `?:` が不要。直前の条件で `activity` は必ず非 null | `activity` だけにする |

アプリの他の場所はすでに `val _ =` の形で、上の 2 つだけが残っている。[#423](https://github.com/bubblespark/tidilo/issues/423)(12-06 に完了)の時点では警告なしが目標になっていた。OPML の 2 件はその後の [#529](https://github.com/bubblespark/tidilo/pull/529)(12-18)で入ったもの。CI で `allWarningsAsErrors` を使うかどうかは、#423 の対象外とされた件なので別途判断する。

---

## 7. E / F: Room とドキュメント

### E-1. スキーマの書き出し

`AppDatabase.kt:41` は `exportSchema = false`。手書きのマイグレーションが 28 個ある一方、過去のスキーマの記録は androidTest の `schema-v6.sql` だけ。各マイグレーションのテストは、旧版のテーブルを SQL で手書きして作っている。

Room の Gradle プラグイン(`androidx.room`)で書き出しを有効にすると、次のことができる。作業コピーで試し、現在の版 29 のスキーマが `app/schemas/` に出力されることを確認した。

- スキーマの変更が PR の差分に出る。
- `MigrationTestHelper` で「移行後のスキーマが定義と一致するか」を自動で確かめられる。
- 今後の単純な変更は `@AutoMigration` で済む。

過去の版は後から書き出せないので、早く始めるほど得。既存のマイグレーションには影響しない。

### E-2. Room 3

[Room 3](https://developer.android.com/jetpack/androidx/releases/room3) は 3.0.3 が安定版で、Room 2.8 は保守モードに入った。すぐの移行は不要だが、変更は大きい。

- パッケージが `androidx.room3` に変わる。
- `SupportSQLite*` がなくなり、`SQLiteDriver` / `SQLiteConnection` になる。

このアプリで影響を受けるのは、`SupportSQLiteQuery` を使う `@RawQuery` 6 つ(`BookmarkDao` 3、`BookmarkSelectionDao` 2、`RelatedBookmarkDao` 1)と `BookmarkQueries`、28 個のマイグレーション、約 70 か所の `withTransaction`。

[公式の移行ガイド](https://developer.android.com/training/data-storage/room/migration-2-to-3)は、Room 2.8 のうちに新 API へ寄せる手順を勧めている。まず `@RawQuery` を `RoomRawQuery` に替えるのが、独立していて試しやすい。

### F-1. ドキュメントの古い記述

| 場所 | 内容 |
| :-- | :-- |
| `docs/tech_stack.md` の Navigation 行 | 「type-safe arguments」とあるが、実際は文字列ルート(`Screen.route`) |
| `docs/coding_conventions.md` §2.2 | 例に未使用の `rememberDomainIcon` がある。`rememberDomainVisual` が正しい |
| `docs/coding_conventions.md` §2.3 | `computedStateOf`、キー付き `SideEffect`、`onVisibilityChanged` がない(#566 に含まれる) |
| `docs/coding_conventions.md` §4.3 | R8 の設定。#567 と同時に更新 |
| `docs/how_to_guide.md:41` | `derivedStateOf`(C-5 と同時に) |
| `docs/tech_stack.md`、`aicore.md:44`、`overview.md:74` | A-2 と A-3 を行うなら、バージョンとアーティファクト名を更新 |

---

## 8. 既存 issue への補足

### [#566](https://github.com/bubblespark/tidilo/issues/566) Compose の最適化

| 項目 | 確認結果 |
| :-- | :-- |
| 1. `detailAmbientLight` の Brush | **正しい。** `BookmarkDetailLighting.kt:300` は描画のたびに Brush を 2 つ作る。本体の描画処理を機械的に調べ、キャッシュなしの Brush 生成はここだけだった。中心がスクロール量で動くので、`drawWithCache` に移すだけでは毎フレーム作り直しになる。issue にあるとおり、原点基準で作り `translate` で動かす必要がある |
| 2. `onGloballyPositioned` | **正しい。** C-2 の `SharedContentConfig` も合わせると、modifier の付け外しもなくせる |
| 2. 一覧のカードを可視時だけ共有要素にする | **効果は限定的。** 遅延リストの画面外の項目は元々破棄される。残るのは先読み分だけなので、測ってから |
| 3. `@Immutable` の見直し | **効果は限定的。** 状態は `StateFlow` で流れ、同じ値の除外で `equals` はすでに実行される。中のリストも同じ参照なら比較は即座に終わる。Compose コンパイラのレポートでは、名前付きの Composable 364 個がすべてスキップ可能で、安定性が原因の問題は見えない |
| 4. `contentType` | **正しい。** ただし 1 つずつ異なる固定項目なので、再利用の効果はほぼない。規約との統一が主な目的 |

### [#567](https://github.com/bubblespark/tidilo/issues/567) R8 とビルド

| 項目 | 確認結果 |
| :-- | :-- |
| Room の keep ルール | **不要。** `room-runtime` 自身が `-keep class * extends androidx.room.RoomDatabase { void <init>(); }` を持つ |
| ViewModel の keep ルール | **不要。** `lifecycle-viewmodel` と `lifecycle-viewmodel-savedstate` がコンストラクタを保持する |
| `optimization { }` DSL | **使える。** 今の書き方と同じ結果になった。ルールファイルの指定方法に注意(下記) |
| `suppressUnsupportedCompileSdk` | **不要。** 外しても警告なし |

**新 DSL でのルールの置き場所。** `optimization { }` の中で `keepRules { files.add(...) }` と書くと動くが、AGP 9.5.3 ではすでに非推奨の警告が出る。警告が出ない方法は次の 2 つで、どちらもルールが読み込まれることを確認した。

- `optimization { enable = true }` の横に、今までどおり `proguardFiles("proguard-rules.pro")` を書く。変更が最小で済む。
- ルールを `app/src/main/keepRules/*.keep` に移す。[公式が新 DSL で案内している置き場所](https://developer.android.com/topic/performance/app-optimization/enable-app-optimization)。移す場合は `docs/aicore.md` などの `proguard-rules.pro` への言及も直す。

どちらでも `getDefaultProguardFile(...)` は不要になる(既定のルールは自動で含まれる)。

同じコードでリリース APK を作り、比べた結果:

| | 現状 | keep ルールを削除 | さらに新 DSL |
| :-- | --: | --: | --: |
| APK | 7,322,198 B | 7,141,974 B(−2.5%) | 7,142,819 B |
| `classes.dex` | 6,290,008 B | 6,107,720 B(−2.9%) | 6,107,720 B |
| R8 後のクラス数 | 8,101 | 7,919 | 7,919 |
| 名前が残ったアプリのクラス | 256 | 12 | 12 |

- 削除したのは Room の 3 行(`-dontwarn` を含む)と ViewModel の 2 ルール。
- 名前が残った 12 個は、Activity、Application、Worker、Receiver、`AppDatabase` と `AppDatabase_Impl`、`@Generable` の 3 クラス。リフレクションで名前を使うものはすべて残っている。
- `tools/verify_mlkit_release.py` は 3 つとも PASS。
- 新 DSL 版が 845 B 大きいのは、同時に試した B-1 の言語設定ファイルの分。DEX は同じ。
- データベース関連のクラスも難読化されるので、端末のクラッシュログ(`CrashLogManager`)を読むには、そのリリースの `mapping.txt` が要る。

どの版も端末での起動は確認していない。#567 にあるとおり、マージ前にリリース APK での動作確認が必要。

AGP は R8 の設定の分析結果を `app/build/outputs/mapping/release/configanalyzer.html` に出力する。どのルールがどれだけのクラスを残しているかを見られるので、判断に使える。

---

## 9. 検証の範囲

**実施したこと**

| 内容 | 結果 |
| :-- | :-- |
| 現状の `assembleDebug --warning-mode all` と `assembleRelease` | 成功。Kotlin の警告 3(D-4)、Gradle の非推奨 0 |
| 抑制を外し、全 lint チェックを有効にした `lintDebug` | 更新が原因の問題なし |
| 抑制を外し、`-Wextra` を付けたコンパイル | アプリ側の指摘は B-1、B-4、D-3、D-4 の分だけ。残りは Room の生成コード |
| 全 `@OptIn` を外したコンパイル | C-4 の一覧 |
| ◎ の提案をまとめて入れた作業コピー(49 ファイル、+154 / −214 行) | ビルド成功。ユニットテスト 1,338 件すべて成功 |
| 同じ作業コピーの androidTest のコンパイル | 成功(A-3 と D-1 に書いた androidTest の修正 2 点を含む) |
| リリースビルドの比較と `tools/verify_mlkit_release.py` | 8 章の表 |

**実施していないこと**

- エミュレータと実機での動作確認、androidTest の実行。見た目、画面遷移、AICore、通知の言語は未確認
- 性能の測定。「軽くなる」という記述は仕組みからの判断で、数値の裏付けはない

---

## 10. 見送りでよいもの

調べたうえで、今は変えない方がよいと判断したもの。

| 内容 | 理由 |
| :-- | :-- |
| `android:enableOnBackInvokedCallback="true"` の削除 | Android 14 / 15 では今も明示が必要 |
| `-keep @Generable` と `CommonComponentRegistrar` の keep ルールの削除 | ライブラリ側のルールでは守られない |
| `DetailRetainedViewModel` を `retain { }` に置き換える | 別画面へ進んで戻ったときも保持したいので、画面の履歴に結びつく ViewModel が合っている |
| Navigation 3 への移行、型付きルートへの一括変更 | 今の構成で困っていない。共有要素と戻る遷移を作り込んでおり、やり直しの負担が大きい |
| `kotlin.time.Clock` / `kotlin.uuid.Uuid` への変更(46 / 23 か所) | Android 専用アプリでは利点が小さい |
| `ActivityLifecycleCallbacks` を `ProcessLifecycleOwner` に置き換える(`TidiloApplication.kt:67-94`) | 短くはなるが、`ON_STOP` の通知が約 0.7 秒遅れる。取り込みの前面判定に影響しうる |
| `TidiloSurface.kt:62, 108, 110` の `.shadow()` を `dropShadow` に置き換える | 影の見た目が変わる。テーマの調整をやり直すほどの利点はない |
| `synchronized`、`System.currentTimeMillis()`、`@Insert(REPLACE)` | 更新とは関係がなく、問題もない |
| Room の生成コードに出る約 500 件の `-Wextra` 警告 | 通常のビルドでは出ない。アプリ側で直せない |

すでに新しい書き方になっていて、対応が要らないもの: `LocalClipboard`、`collectAsStateWithLifecycle`、`requestScrollToItem`、`onVisibilityChanged` による表示計測、`LoadingIndicator`、`hideFromAccessibility`、Compose テストの v2 ルール、compileSdk の新 DSL。

---

## 11. 進め方の案

PR はレビューと切り戻しがしやすい単位に分ける。

1. **CI の修正**(A-1)。以降の PR を守るため最初に行う。
2. **ビルドの掃除**(A-3、A-4、A-5、#567)。リリース APK の動作確認を 1 回にまとめられる。
3. **動作が変わらない整理**(C-4、C-5、C-7、D-3、D-4、F-1)。
4. **ML Kit GenAI 1.0.0**(A-2)。単独の PR にして実機で確認する。
5. **アプリ内言語**(B-1)。単独の PR。通知の言語も確認する。
6. **Compose の改善**(C-1、C-2、C-3、C-6、#566)。Detail と Library の遷移とスクロールをエミュレータで確認する。
7. **WorkManager**(D-1)と **Room のスキーマ書き出し**(E-1)。
8. **Baseline Profile**(A-6)。ここまでの変更が落ち着いてから記録する。
