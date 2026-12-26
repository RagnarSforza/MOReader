# MOReader

**M**odular **O**pen-source **Reader** — an extensible e-book reader for Android, built for people who still read in a world where everyone watches movies.

MOReader is designed around a strict plugin architecture: book formats, catalogs, themes, storage backends, reviews, bookmarks, text selection actions, and translation engines are all independent Gradle modules talking exclusively through a pure-JVM `:core` contract layer.

> **Transparency note:** The codebase of MOReader is predominantly LLM-generated under human architectural direction, review, and manual testing. Contributions from both humans and AI-assisted workflows are welcome, as long as contracts, tests, and code quality hold up.

Licensed under **GNU GPLv3** (see [LICENSE](LICENSE)).

---

## Core Architectural Principles

1. **`:core` is pure Kotlin/JVM — zero Android dependencies.**  
   No `android.*`, no Compose, no `org.json`. Every contract, model, event, and utility in `:core` runs and tests directly on the JVM in milliseconds.
2. **Plugins depend only on `:core` (never on `:app`, never on each other).**  
   Whenever a plugin needs another capability (for example, Reviews or Bookmarks needing a database, or the Translate action needing a translator engine), it requests the active implementation through `PluginContext` — keeping implementations completely swappable (SQLite today, cloud sync or flat files tomorrow).
3. **`:app` is a thin composition shell.**  
   `:app` wires plugins into `PluginHost`, renders Compose UI driven by `ThemeTokens`, persists settings/library metadata, and binds plugin screens & settings schemas automatically.
4. **No hardcoded UI colors, no untranslated errors.**  
   All UI styling flows from the active `ThemeProvider`'s `ThemeTokens` (split into UI tokens and reader CSS), and domain errors use typed `ReaderException(ReaderErrorCode, args)` localized in `app/src/main/res/values*/strings.xml`.

---

## Module Map

```mermaid
flowchart TB
    APP[":app<br/>Compose UI Shell, MainActivity, Settings, Stores"]
    CORE[":core<br/>Pure-JVM Contracts, PluginHost, Models, Events"]

    subgraph Parsers
        FB2[":plugin:parser:fb2<br/>FB2 &amp; FB2.ZIP (pure JVM)"]
        EPUB[":plugin:parser:epub-readium<br/>EPUB via Readium"]
    end

    subgraph Renderer
        WEBVIEW[":plugin:renderer:webview<br/>3-slot BookReaderView &amp; BookWebView"]
    end

    subgraph Catalogs
        OPDS[":plugin:catalog:opds<br/>OPDS 1.x / 2.0 JSON, OpenSearch, Tor/Orbot"]
    end

    subgraph Themes
        DARK[":plugin:theme:default-dark"]
        LIGHT[":plugin:theme:default-light"]
    end

    subgraph Storage &amp; Features
        SQLITE[":plugin:storage:sqlite<br/>SQLite StoragePlugin driver"]
        REVIEWS[":plugin:reviews:default<br/>Book / Author / Series Reviews"]
        BOOKMARKS[":plugin:bookmarks:default<br/>Highlights &amp; Bookmarks CRUD"]
    end

    subgraph Text Actions &amp; Translation
        COPY[":plugin:textaction:copy"]
        TRANS_ACT[":plugin:textaction:translate"]
        GTRANS[":plugin:translator:google"]
    end

    APP --> CORE
    APP --> Parsers
    APP --> Renderer
    APP --> Catalogs
    APP --> Themes
    APP --> SQLITE
    APP --> REVIEWS
    APP --> BOOKMARKS
    APP --> COPY
    APP --> TRANS_ACT
    APP --> GTRANS

    Parsers --> CORE
    Renderer --> CORE
    Catalogs --> CORE
    Themes --> CORE
    SQLITE --> CORE
    REVIEWS --> CORE
    BOOKMARKS --> CORE
    COPY --> CORE
    TRANS_ACT --> CORE
    GTRANS --> CORE
```

| Module | Type | Responsibility |
| --- | --- | --- |
| `:core` | Pure JVM | Plugin lifecycle (`ReaderPlugin`, `PluginContext`, `PluginHost`), all plugin contracts, `AppSettings`, `ThemeTokens`, `CoreEvent`, `ReaderException`, `AuthorCanonicalizer` |
| `:app` | Android App | Jetpack Compose shell (`MainActivity`), bookshelf, library sync, settings screen, OPDS UI, reviews/bookmarks/translation overlays, `JsonSettingsStore`, `LibraryStore`, `ReadingProgressStore` |
| `:plugin:parser:fb2` | Pure JVM | `.fb2` and `.fb2.zip` parser |
| `:plugin:parser:epub-readium` | Android Lib | `.epub` parser backed by Readium |
| `:plugin:renderer:webview` | Android Lib | Smooth 3-slot paged reader (`BookReaderView` + `BookWebView`), word-snap selection with drag handles, bookmark highlights, live CSS theming |
| `:plugin:catalog:opds` | Pure JVM | OPDS 1.x Atom XML, OPDS 2.0 JSON, OpenSearch XML & RFC 6570 search templates, SOCKS5 (remote DNS for `.onion`) & HTTP proxy transport |
| `:plugin:theme:default-dark` / `default-light` | Pure JVM | Default dark & light `ThemeProvider` implementations (UI palette + reader CSS) |
| `:plugin:storage:sqlite` | Android Lib | Generic document/record `StoragePlugin` backed by SQLite (`driverId = "sqlite"`) |
| `:plugin:reviews:default` | Pure JVM | Book / author / series reviews with 1–5 rating scale; delegates persistence to active `StoragePlugin` |
| `:plugin:bookmarks:default` | Pure JVM | Bookmarks CRUD & `TextActionPlugin` registration; delegates persistence to active `StoragePlugin` |
| `:plugin:translator:google` | Pure JVM | `TranslatorPlugin` engine (100+ languages, auto-detect, pure-JVM JSON parsing) |
| `:plugin:textaction:copy` | Pure JVM | Clipboard copy `TextActionPlugin` |
| `:plugin:textaction:translate` | Pure JVM | Translation `TextActionPlugin` with configurable source/target languages & engine selector |

---

## Plugin Lifecycle & Existing Contracts

Every plugin implements `ReaderPlugin` (`core/src/main/java/com/moreader/core/ReaderPlugin.kt`):

```kotlin
interface ReaderPlugin {
    val id: String
    val name: String
    val version: String

    fun onLoad(context: PluginContext)
    fun onUnload() {}
}
```

When `:app` starts (`MainActivity.onCreate`), it creates a `PluginHost` and calls `host.loadPlugin(plugin)`. Inside `onLoad(context)`, each plugin registers one or more capabilities on `PluginContext` and may subscribe to / emit `CoreEvent`s.

### Available Contracts in `com.moreader.core`

| Contract | File | Registration method | Purpose |
| --- | --- | --- | --- |
| `FormatParser` | `FormatParser.kt` | `registerParser(this)` | Parse raw book `ByteArray` into `BookDocument` (chapters as clean HTML bodies + binary `resources` + metadata) |
| `CatalogPlugin` | `CatalogPlugin.kt` | `registerCatalog(this)` | Fetch OPDS/remote feeds, resolve search templates, download books & cover resources (with optional `TorProxySettings`) |
| `ThemeProvider` | `ThemeProvider.kt` | `registerTheme(this)` | Provide `ThemeTokens` (UI colors/typography + reader `ReaderStyleTokens` / CSS) |
| `StoragePlugin` | `StoragePlugin.kt` | `registerStorage(this)` | Generic `write` / `read` / `search` / `delete` record store (`:plugin:storage:{driver}`) |
| `ReviewPlugin` | `ReviewPlugin.kt` | `registerReviewPlugin(this)` | Save, search, and match reviews by book, canonical author, or series |
| `BookmarkPlugin` | `BookmarkPlugin.kt` | `registerBookmarkPlugin(this)` | Save, list, update note, and delete reading bookmarks |
| `TranslatorPlugin` | `TranslatorPlugin.kt` | `registerTranslator(this)` | Translate selected text between `TranslatorLanguage` codes (`:plugin:translator:{engine}`) |
| `TextActionPlugin` | `TextActionPlugin.kt` | `registerTextAction(this)` | Add an action button to the reader text-selection toolbar (ordered by `order`) |
| `ConfigurablePlugin` | `AppSettings.kt` | *(implemented by plugin)* | Declare `List<PluginSettingSpec>` (`Toggle`, `Choice`, `Text`) — rendered automatically in **Settings → Plugin settings** |
| `NavigablePlugin` | `NavigablePlugin.kt` | *(implemented by plugin)* | Expose a top-level screen (`routeId`, `menuTitleKey`) in the app navigation menu |

---

## Guide 1: Adding a Plugin for an Existing Contract

Suppose you want to add a new format parser (e.g., `.txt` or `.mobi`), a new translator engine (e.g., DeepL / offline dictionary), a new storage backend (e.g., WebDAV / cloud), or a new text-selection action (e.g., Wikipedia lookup).

### Step 1 — Create a Gradle module under `:plugin:<category>:<name>`

Prefer a **pure Kotlin/JVM library** (`java-library` + `kotlin.jvm`) unless you genuinely need Android APIs:

```kotlin
// plugin/parser/txt/build.gradle.kts
plugins {
    id("java-library")
    alias(libs.plugins.jetbrains.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
```

Register the module in `settings.gradle.kts`:

```kotlin
include(":plugin:parser:txt")
```

### Step 2 — Implement `ReaderPlugin` + the target contract

```kotlin
package com.moreader.plugin.parser.txt

import com.moreader.core.BookChapter
import com.moreader.core.BookDocument
import com.moreader.core.FormatParser
import com.moreader.core.PluginContext
import com.moreader.core.ReaderPlugin

class TxtPlugin : ReaderPlugin, FormatParser {
    override val id: String = "parser-txt"
    override val name: String = "Plain Text Parser"
    override val version: String = "1.0.0"

    override val supportedExtensions: Set<String> = setOf("txt")

    override fun onLoad(context: PluginContext) {
        context.registerParser(this)
    }

    override suspend fun parse(bytes: ByteArray): BookDocument {
        val text = bytes.toString(Charsets.UTF_8)
        val html = text
            .split(Regex("\\r?\\n\\r?\\n"))
            .joinToString("\n") { paragraph ->
                "<p>${paragraph.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")}</p>"
            }
        return BookDocument(
            title = "Untitled",
            rawAuthors = emptyList(),
            language = null,
            chapters = listOf(BookChapter(id = "ch-1", title = null, htmlBody = html))
        )
    }
}
```

*(If your plugin needs user-configurable options, also implement `ConfigurablePlugin` and return a `List<PluginSettingSpec>` — the Settings screen picks it up automatically, and `:app` passes the stored `Map<String, String>` to your plugin.)*

### Step 3 — Wire the plugin into `:app`

1. Add `implementation(project(":plugin:parser:txt"))` to `app/build.gradle.kts`.
2. Load it in `MainActivity.onCreate`:
   ```kotlin
   host.loadPlugin(TxtPlugin())
   ```
3. *(Only if your plugin is a `NavigablePlugin` with its own Compose screen)*: register its route in `app/src/main/java/com/moreader/PluginScreenBindings.kt` (`createPluginScreenRegistry()`).
4. *(Only if your plugin adds a new `TextActionPlugin` icon or localized label)*: add string resources in `values/strings.xml`, `values-uk/strings.xml`, and `values-ru/strings.xml`, and map its `iconKey` in `TextSelectionOverlays.kt`.

### Step 4 — Write JVM unit tests

Put tests in `plugin/<category>/<name>/src/test/...` and run:

```bash
./gradlew :plugin:parser:txt:test
```

Because `:core` and pure-JVM plugins don't touch Android, unit tests run directly on your host JVM without an emulator.

---

## Guide 2: Adding a Brand-New Plugin Contract

When introducing a whole new extension point (for example, TTS / audio narration, cloud reading-progress sync, or dictionary lookup):

### Step 1 — Define the contract in `:core`

Create `core/src/main/java/com/moreader/core/TtsPlugin.kt` using **only pure Kotlin/JVM types**:

```kotlin
package com.moreader.core

interface TtsPlugin {
    val engineId: String
    val engineName: String
    suspend fun speak(text: String, language: String?)
    fun stop()
}
```

If the feature can fail in user-visible ways, add typed error codes to `ReaderErrorCode` in `core/src/main/java/com/moreader/core/ReaderException.kt` (and localize them in `app/src/main/java/com/moreader/ErrorLocalizer.kt` + all three `strings.xml` files).

If other plugins should react to state changes, add a new subtype to `CoreEvent` in `core/src/main/java/com/moreader/core/CoreEvent.kt`.

### Step 2 — Expose registration & lookup in `PluginContext` and `PluginHost`

1. Add `fun registerTts(engine: TtsPlugin)` (and optionally `fun getActiveTts(engineId: String? = null): TtsPlugin?` if other plugins can consume it) to `PluginContext.kt`.
2. Implement the backing registry, `unloadPlugin` cleanup, and query methods (`getTtsPlugins()`, `getActiveTts()`, etc.) in `PluginHost.kt`.
3. Add a unit test for registration, selection, and unloading in `core/src/test/java/com/moreader/core/PluginHostTest.kt`.

### Step 3 — Build the default plugin implementation

Create `:plugin:<domain>:default` (pure JVM whenever possible) implementing `ReaderPlugin` + your new contract (plus `ConfigurablePlugin` / `NavigablePlugin` if needed). Keep persistence behind `context.getActiveStorage()` if it stores records.

### Step 4 — Connect `:app` UI & settings

- Load the default plugin in `MainActivity.onCreate`.
- If the contract supports multiple swappable drivers/engines (like `StoragePlugin` or `TranslatorPlugin`), expose a `preferred<Feature>Driver` field on `PluginHost` and sync it from `settings.pluginValues` in `MainActivity.kt`.
- Bind any new screen in `PluginScreenBindings.kt` and style all Composables strictly with `ThemeTokens` (never hardcode colors).

---

## Development Workflow

### Prerequisites

- **JDK 11+** (Android Studio bundled JBR works out of the box)
- **Android SDK** (`compileSdk = 37`, `minSdk = 28`, `targetSdk = 37`)

### Build & Run Tests

```bash
# Run all pure-JVM & unit tests across all modules
./gradlew test

# Build debug APK
./gradlew :app:assembleDebug

# Run instrumented & Compose functional tests (requires emulator or connected device)
./gradlew :plugin:parser:epub-readium:connectedDebugAndroidTest \
          :plugin:renderer:webview:connectedDebugAndroidTest \
          :app:connectedDebugAndroidTest

# Run a single instrumented test class
./gradlew :app:connectedDebugAndroidTest \
          '-Pandroid.testInstrumentationRunnerArguments.class=com.moreader.OpdsFunctionalTest'
```

### Debug-Only Dev Fixtures (Zero Footprint in Release)

To avoid re-adding test books and OPDS URLs every time you wipe an emulator, debug builds run `app/src/debug/java/com/moreader/DevFixtures.kt` once on a fresh install (`src/release` contains a no-op stub, so **nothing** from `src/debug` ships in release APKs):

- **Books:** Drop any `.epub`, `.fb2`, or `.fb2.zip` files into `app/src/debug/assets/books/` (gitignored). On first launch they are copied into the library folder and imported automatically. If empty, two small built-in demo `.fb2` books (EN & RU) are generated instead.
- **OPDS catalogs:** Public defaults live in `app/src/debug/assets/dev_fixtures.json`. For personal catalogs (or `.onion` Tor URLs), create the gitignored file `app/src/debug/assets/dev_fixtures.local.json`:
  ```json
  {
    "opdsCatalogs": [
      {
        "name": "My Catalog",
        "url": "https://example.org/opds",
        "torUrl": "http://exampleaddress.onion/opds",
        "useTor": false
      }
    ]
  }
  ```
  Set `"replaceDefaultCatalogs": true` if you want to replace the default list instead of merging.

### Network Security Policy

`app/src/main/res/xml/network_security_config.xml` enforces **HTTPS globally** (`cleartextTrafficPermitted="false"`), allowing unencrypted HTTP only for `localhost`, `127.0.0.1`, `10.0.2.2`, `*.local`, and `*.onion` (which is end-to-end encrypted by Tor v3). Tor/Orbot catalogs default to **SOCKS5 `127.0.0.1:9050`** with remote DNS (`ATYP = 0x03`), with optional HTTP proxy support (`127.0.0.1:8118`).

### Building a Signed Release APK

Create a gitignored `keystore.properties` in the repository root (or export `KEYSTORE_PATH`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`):

```properties
storeFile=path/to/your-release.keystore
storePassword=...
keyAlias=...
keyPassword=...
```

Then run:

```bash
./gradlew :app:assembleRelease
```

---

## Contributors

- **RagnarSforza** — creator, architecture, product direction, QA & review
- **Antigravity (Google DeepMind / Gemini)** — AI coding assistant (primary code generation, test authoring, and documentation)

---

## Contributing

1. Keep `:core` and non-UI plugins pure Kotlin/JVM whenever possible.
2. Add or update unit tests (and Compose functional tests for UI changes) so regressions are caught before every release.
3. Localize all user-facing strings in English (`values`), Ukrainian (`values-uk`), and Russian (`values-ru`).
4. Never hardcode colors in UI components — use `ThemeTokens`.

---

## License

MOReader is free software licensed under the **GNU General Public License v3.0**. See [LICENSE](LICENSE) for full terms.
