# universal-anymex-kotlin

A Kotlin/Android compatibility layer around [AnymeXExtensionRuntimeBridge](https://github.com/RyanYuuki/AnymeXExtensionRuntimeBridge) — the upstream runtime that executes Aniyomi/Tachiyomi, CloudStream and Kotatsu extensions.

Your app talks to a normal Kotlin API. The actual extension execution — DEX loading, Injekt wiring, extension loading, extractors, source resolution — is done by the **unmodified upstream APK** (`anymex_runtime_host.apk`), loaded in-process with a `DexClassLoader`. Nothing from upstream is reimplemented here, and nothing is proxied.

| | |
|---|---|
| Upstream artifact | `v2.7.7` · `sha256 f999d75351b7dadc1a651aed074864185152a44efae88d31f33a4f44c8b5b0f9` · 15,620,653 bytes |
| Published contract | 46 upstream bridge methods (`upstream/contract.json`) |
| Min Android | API 26 (Android 8.0) |
| Toolchain | AGP 8.12.3, Kotlin 2.1.0, JDK 17, compileSdk 36 |
| CI | [![Build](https://github.com/saizenasato/universal-anymex-kotlin/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/saizenasato/universal-anymex-kotlin/actions/workflows/ci.yml) |

## What this is and is not

**Is:** a Kotlin API for the upstream runtime's real capabilities, with typed models, coroutines/Flow, lifecycle state, capability probing and an automated upstream-sync tool.

**Is not:** a video proxy, a downloader, an extension store, or a reimplementation of Aniyomi/CloudStream. Extracted URLs and their headers/cookies are handed to you exactly as upstream produced them — the player fetches from the origin directly.

## Requirements

- Android `minSdk 26`, apps built with JDK 17 and `compileSdk 36`
- The consuming app needs `android.permission.INTERNET` (extensions and the artifact download use it)
- An upstream APK: either bundled, downloaded from the pinned release, or a local file

## Use it in your app

The modules are not published to a Maven repository yet, so consume them from source.

### 1. Point your build at this project

In your app's `settings.gradle.kts`:

```kotlin
includeBuild("../universal-anymex-kotlin") {
    dependencySubstitution {
        substitute(module("com.universalruntime:universal-runtime-sdk"))
            .using(project(":universal-runtime-sdk"))
    }
}
```

Then depend on it:

```kotlin
dependencies {
    implementation("com.universalruntime:universal-runtime-sdk:1.0.0")
}
```

Alternatively build the AAR once and drop it in `libs/`:

```bash
./gradlew :upstream-sync:fetchArtifact :universal-runtime-sdk:assembleRelease
# universal-runtime-sdk/build/outputs/aar/universal-runtime-sdk-release.aar
```

`fetchArtifact` downloads the pinned upstream APK (checksum verified) into `upstream-adapter/src/main/assets/`, so the AAR can ship it and run offline. Skip it if you prefer the runtime to download the pinned release on first use.

### 2. Create one runtime per process

```kotlin
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // One instance per process: the upstream host is loaded once and is expensive.
        UniversalExtensionRuntime.shared(this, RuntimeConfig())
    }
}
```

### 3. Connect, then call

```kotlin
val runtime = UniversalExtensionRuntime.shared(context)

lifecycleScope.launch {
    runtime.state.collect { state ->
        when (state) {
            is RuntimeState.Preparing -> showProgress(state.stage, state.progress)
            is RuntimeState.Ready -> showRuntime(state.info.artifact.tag, state.info.hostMethodCount)
            is RuntimeState.Failed -> showError(state.failure)
            else -> Unit
        }
    }
}

lifecycleScope.launch {
    val info = runtime.connect()                    // load + verify + initialize upstream
    val sources = runtime.extensions.installedAll() // extensions the upstream host found
    val anime = sources.first { it.kind == ExtensionKind.ANIME }

    val page = runtime.anime.search(anime, "one piece", page = 1)
    val details = runtime.anime.details(anime, page.items.first())
    val videos = runtime.anime.videoList(anime, details.episodes.first())

    play(videos.first())  // your player, videos[i].url + videos[i].headers
}
```

### 4. Play without a proxy

`VideoSource` carries the URL, headers, subtitles and subtitle/audio tracks. Hand them to ExoPlayer/Media3 as-is:

```kotlin
val video = videos.first()
val dataSource = DefaultHttpDataSource.Factory().apply {
    if (video.headers.isNotEmpty()) setDefaultRequestProperties(video.headers)
    setUserAgent(video.headers["User-Agent"] ?: "ExoPlayer")
}
val player = ExoPlayer.Builder(context)
    .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource))
    .build()
    .apply {
        setMediaItem(MediaItem.fromUri(video.url))
        prepare()
        playWhenReady = true
    }
```

No media bytes pass through this library, so playback latency is the player's own. See [Benchmarks](#benchmarks) for the measured overhead of the wrapper itself.

## API overview

| Member | What it does |
|---|---|
| `runtime.connect()` / `rollback()` / `disconnect()` / `close()` | Load the upstream host, reload the last working artifact, release it |
| `runtime.state` | `StateFlow<RuntimeState>`: `Disconnected`, `Preparing`, `LoadingHost`, `Ready`, `Failed` |
| `runtime.info`, `runtime.capabilities` | Loaded artifact details and which upstream calls exist |
| `runtime.extensions.installed(kind)`, `installedAll()`, `search(q)`, `find(id)` | Installed sources (upstream discovery, no local scanning) |
| `runtime.extensions.install(apk)`, `uninstall(pkg)` | Place/remove an extension APK in the folder upstream scans, then re-scan |
| `runtime.anime.*` / `runtime.manga.*` | `popular`, `latest`, `search`, `details`, `episodes`, `filters`, `preferences`, `savePreference`, `imageBytes`; manga adds `pageList`, anime adds `videoList` / `videoStream` |
| `runtime.cloudStream.*` | `providers`, `loadPlugin`, `unloadPlugin`, `search`, `details`, `videoList`, `videoStream` |
| `runtime.kotatsu.*` | `loadExtensions`, `popular`, `latest`, `search`, `details`, `pageList` |
| `runtime.cancelAll()` | Cancels in-flight upstream requests |

Every model type lives in `com.universalruntime.core.model` (`ExtensionInfo`, `MediaItem`, `MediaDetails`, `Episode`, `VideoSource`, `PageSource`, `PagedResult`, `FilterDescriptor`, `ExtensionPreference`).

Capabilities are **probed at connect time**, never assumed: calling something the loaded artifact does not expose throws `RuntimeFailure.UnsupportedCapability`, not a `NoSuchMethodError` deep in a playback flow. For example `aniyomiGetVideoListStream` exists in the released v2.7.7 APK (so `anime.videoStream` works) even though upstream's current sources dropped it; `videoList` is the portable path.

Errors are typed in `com.universalruntime.core.error.RuntimeFailure`: `ArtifactUnavailable`, `ArtifactVerificationFailed`, `HostLoadFailed`, `IncompatibleUpstream`, `UnsupportedCapability`, `UpstreamCallFailed`, `InvalidArgument`.

## Configuration

```kotlin
RuntimeConfig(
    artifactPolicy = ArtifactPolicy.AUTO,      // BUNDLED_ONLY | PINNED_DOWNLOAD | LOCAL_FILE
    externalExtensionsRoot = null,             // extra root the upstream loader scans (<root>/exts, <root>/exts_manga)
    extensionInstallRoot = null,               // where install() writes (default: filesDir)
    kotatsuExtensionsRoot = null,              // folder the Kotatsu loader scans (default: filesDir)
    hostSettings = emptyMap(),                 // extra upstream initialize(context, settings) entries
    logger = { line -> Log.d("upstream", "[${line.level}] ${line.tag}: ${line.message}") },
    serializeCalls = false,                    // true if an extension misbehaves under concurrency
)
```

Shortcuts: `RuntimeConfig.bundled()`, `RuntimeConfig.pinned()`, `RuntimeConfig.localFile(apk, sha256)`.

The APK is verified against its pinned SHA-256 before loading; a mismatch aborts with `ArtifactVerificationFailed` and the previous verified artifact stays in place for `runtime.rollback()`.

## Installing extensions

`runtime.extensions.install(apk)` copies the APK into the folder the upstream loader scans (`<root>/exts` for anime, `<root>/exts_manga` for manga/novel) and re-runs upstream discovery — the same file-placement step the upstream Flutter plugin performs. Extension execution still happens only inside the upstream runtime. If you already manage extension files yourself, just put them in those folders and call `runtime.extensions.refresh()`.

## Demo app

`demo-app` is a working Media3 player that exercises the real runtime — no mock data:

```bash
./gradlew :upstream-sync:fetchArtifact :demo-app:assembleDebug
adb install -r demo-app/build/outputs/apk/debug/demo-app-debug.apk
```

Buttons: connect, list extensions, search, load details, extract video sources (blocking and upstream-streaming), play the first source with Media3, and list manga pages. Each action logs its wall-clock time on the device.

The demo starts with no extensions installed; install at least one Aniyomi/Tachiyomi anime extension APK (they are third-party files, not included here) to get results.

## Kiroku: the reference native client

[Kiroku](https://github.com/saizenasato/Kiroku) (native Kotlin, no Flutter) uses this SDK for its
Aniyomi sources. Kiroku does not consume the SDK as a Maven dependency: `tools/sync_kiroku.py`
generates a single Gradle module (`runtime/`) in the Kiroku checkout from the sources of this
repository, and `--check` fails when the two drift apart. That keeps the SDK's code in exactly one
place while leaving Kiroku's build self-contained.

```bash
python3 tools/sync_kiroku.py --kiroku ../kiroku           # write runtime/
python3 tools/sync_kiroku.py --kiroku ../kiroku --check   # CI: fail on drift
```

Kiroku's `ani.dantotsu.runtime.ExtensionRuntime` owns one `UniversalExtensionRuntime`, downloads the
pinned upstream APK on first connect (`ArtifactPolicy.PINNED_DOWNLOAD`, SHA-256 verified, cached) and
exposes the installed sources as its own `AnimeParser`s. Kiroku never bundles the upstream APK, so
its releases are not redistributions of upstream's work.

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for the full integration report: how upstream
loads its runtime, why there is no Binder/service layer to reuse, what the SDK adds, the data
contract, the performance argument and the upstream-sync cycle.

## Upstream pinning and sync

Upstream is the source of truth, and it is pinned by release tag **and** SHA-256 in `upstream/upstream.lock.json`. The generated pin lives in `upstream-adapter/.../generated/UpstreamPin.kt`; the published method contract is `upstream/contract.json`; every adoption keeps a rollback copy in `upstream/rollback/<tag>/`.

```bash
./gradlew :upstream-sync:verifyUpstream   # offline: lock, contract and generated pin agree
./gradlew :upstream-sync:checkUpstream    # network: compare with the latest upstream release, write a report
./gradlew :upstream-sync:syncUpstream     # adopt a compatible release (lock + contract + pin + rollback copy)
./gradlew :upstream-sync:fetchArtifact    # download + verify the pinned APK into the adapter assets
./gradlew :upstream-sync:benchmarkAdapter # measure wrapper overhead
./gradlew :upstream-sync:analyseUpstreamApk -Papk=/path/to/app.apk  # inspect a locally built APK offline
```

`checkUpstream` / `syncUpstream` classify the interface change by reading the APK's own DEX (`method_ids` + class data, public methods only):

| Change | Result | Exit code |
|---|---|---|
| No methods used by this SDK changed | COMPATIBLE — adoptable | `0` |
| New/renamed methods, nothing removed | REVIEW — needs a human, `--force` to adopt | `3` |
| A method this SDK calls disappeared | BREAKING — never written automatically | `2` |
| Network/verification failure | Error | `1` |

`--apply` is a true no-op when the pin is already the latest release, so scheduled runs do not produce noise commits.

### Automation on GitHub Actions

- **Build** (`ci.yml`) on every push/PR: verifies the pin offline, downloads the real upstream APK and checks its SHA-256, runs unit tests for core/adapter/sync, assembles the SDK and demo app, benchmarks the adapter, uploads `universal-runtime-debug`.
- **Upstream sync** (`upstream-sync.yml`), daily at 04:00 UTC and on demand: adopts a compatible release onto branch `upstream/sync-<tag>`, opens a PR, and dispatches the Build run for that branch (pushes made with `GITHUB_TOKEN` do not enqueue workflows). REVIEW changes open an issue labelled `upstream-review`; BREAKING changes open an issue labelled `upstream-breaking` and fail the run. Nothing is merged automatically.

## Repository layout

```
universal-runtime-core/   models, conversions, typed errors, upstream contract constants
upstream-adapter/         DexClassLoader host, artifact store/pins, log forwarding, verification
universal-runtime-sdk/    UniversalExtensionRuntime + Extensions/Anime/Manga/CloudStream/Kotatsu APIs
upstream-sync/            CLI + Gradle tasks: verify, check, adopt, fetch, benchmark, analyse
demo-app/                 Media3 demo player
tools/sync_kiroku.py      generates Kiroku's runtime/ module from these sources
docs/ARCHITECTURE.md      architecture and integration report
upstream/                 lock, contract, generated reports, rollback snapshots
```

## Verification status

What CI actually proves, on every push: the checked-in pin matches the lock/contract/pin triple, the real upstream `v2.7.7` APK downloads and hashes to `f999d75…`, unit tests pass, and both the SDK and demo app assemble against compileSdk 36.

### Benchmarks

Measured by `benchmarkAdapter` on the CI runner (JVM proxy for ART — the adapter is not a proxy), 500,000 iterations per round:

| Path | ns/op | Relative |
|---|---|---|
| Direct Kotlin call (baseline) | 37.2 | 1.00× |
| Cached `Method.invoke` (adapter path) | 38.7 | 1.04× |
| `getMethod` + invoke (naive path) | 67.8 | 1.82× |
| Convert 100 upstream video maps → models | 61,669 | — (61.7 µs per 100) |

The wrapper cost per upstream call is one cached reflective invoke plus model conversion. Media bytes never traverse this code.

### Known gaps

- Not published to Maven; consumption is source-include or a locally built AAR.
- On-device latency and UI flows are unmeasured in CI — there is no emulator there. The demo app reports its own timings when you run it.
- The sync workflow's PR path has been exercised only against an up-to-date pin, not against a real new upstream release.
- `videoStream` / CloudStream `videoStream` depend on upstream calls that may be absent; they throw `UnsupportedCapability` rather than degrade silently.

## License and attribution

This project wraps and redistributes the upstream runtime; the upstream artifact is **not** MIT/Apache. It is published under the **Unabandon Public License (UPL, GPLv3-based)** by [RyanYuuki/AnymeXExtensionRuntimeBridge](https://github.com/RyanYuuki/AnymeXExtensionRuntimeBridge). The demo APK in the releases bundles that unmodified APK, so the release is a redistribution and carries upstream's obligations. See [NOTICE.md](NOTICE.md) before publishing anything built with this project. No upstream source file is copied into this repository and the upstream repository is never modified.
