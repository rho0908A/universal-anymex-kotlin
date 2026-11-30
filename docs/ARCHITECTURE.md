# Technical architecture report

**Subject:** one AnymeX extension runtime, two language interfaces — AnymeX (Dart) and Kiroku (Kotlin).
**Upstream (source of truth):** [RyanYuuki/AnymeXExtensionRuntimeBridge](https://github.com/RyanYuuki/AnymeXExtensionRuntimeBridge), pinned at `v2.7.7`.
**Status of this document:** written from the upstream sources and the released upstream APK, not from assumptions. Every mechanism below is traceable to a file in the upstream repository or to the artifact this repository loads.

---

## 1. What the upstream project actually is

The upstream repository is three things in one tree.

| Part | Path | What it does |
|---|---|---|
| Dart API | `lib/` | The public Flutter plugin surface (`AniyomiExtensionBridge`, CloudStream, Kotatsu, Tsundoku, iReader clients) and its models |
| Flutter plugin (Android) | `android/src/main/kotlin/com/ryan/runtimebridge/` | Registers MethodChannels, loads the runtime, forwards every call into it |
| Runtime APK | `RuntimeBridges/Android/app/` | `com.anymex.runtimehost.RuntimeBridge` — the actual engine: extension loaders, Injekt wiring, Aniyomi/CloudStream/Kotatsu backends, extractors, image proxy |

The published artifact `anymex_runtime_host.apk` is the *built* form of the third part. That APK is the runtime. Everything else in the upstream repository is a client of it.

### 1.1 There is no service, Binder or AIDL in the upstream design

This is the decisive fact for the whole task, and it is easy to get wrong: the runtime host is **not** a bound Android service and there is no IPC protocol between it and its clients.

`android/src/main/kotlin/com/ryan/runtimebridge/RuntimeLoader.kt` copies the host APK into app-private storage, extracts the ABI-matching native libraries next to it, and loads `com.anymex.runtimehost.RuntimeBridge` with a **child-first `DexClassLoader`** whose parent is the host app's class loader. `AnymexExtensionRuntimeBridgePlugin.kt` then registers seven MethodChannels — `anymeXBridge`, `aniyomiExtensionBridge`, `cloudstreamExtensionBridge`, `kotatsuExtensionBridge`, `tsundokuExtensionBridge`, `ireaderExtensionBridge`, `anymexLogger` — and forwards each Dart call to a method on that in-process object.

So the communication mechanism upstream uses is:

```
Dart  ──MethodChannel──▶  plugin (app process)
                              │  reflective static call
                              ▼
                    com.anymex.runtimehost.RuntimeBridge  (same process, own class loader)
```

The class loader boundary *is* the isolation boundary. The host APK brings its own copies of OkHttp, kotlinx, Aniyomi's API stubs, CloudStream's and Kotatsu's, and the child-first loader makes those win over anything the embedding app ships. That is why an app can embed the runtime without its own dependency versions interfering — and why no separate process is needed.

### 1.2 Consequence for this project

"One bridge, one runtime, two language interfaces" therefore does **not** mean "put a Binder in front of the bridge". There is nothing to bind to. It means:

- the **runtime** is the unmodified upstream APK, loaded the same way in both clients;
- the **interfaces** are the two client-side adapters — upstream's MethodChannel for Dart, this repository's Kotlin SDK for native apps;
- both adapters must call the same upstream methods with the same arguments and produce the same data, because the work (and the bugs) stay in one place: the upstream APK.

Anything else — a new bridge APK, a rewritten extractor, a "Kotlin port" of the runtime, an HTTP or Binder shim — would be a second runtime, which the task forbids and which would immediately drift from upstream.

### 1.3 AnymeX's existing integration

AnymeX depends on this plugin and calls it over the channels listed above. It is untouched by this repository: no method was renamed, no Dart model changed, no channel added. The plugin is consumed as a Flutter dependency, so AnymeX keeps receiving upstream improvements by bumping that dependency exactly as before.

---

## 2. The Kotlin interface

`universal-runtime-sdk` is the native counterpart of the plugin, and nothing more:

```
Kotlin app  ──suspend / Flow──▶  UniversalExtensionRuntime (com.universalruntime.sdk)
                                     │  cached Method.invoke on a worker thread
                                     ▼
                           com.anymex.runtimehost.RuntimeBridge  (same process, child-first loader)
```

`upstream-adapter`'s `UpstreamRuntimeLoader` is a deliberate re-implementation of upstream's `RuntimeLoader` semantics — same private-copy step, same native-library extraction, same child-first delegation rules (including delegating `com.ryan.runtimebridge.*`, `android.*`, `androidx.*`, `java.*`, `javax.*`, `io.flutter.*` to the parent), same `INSTANCE`-or-no-arg-constructor instantiation. That is what makes the loaded object *the* upstream runtime rather than a lookalike.

What the SDK adds, and only this:

1. **Model translation.** Upstream returns `Map`/`List` of Kotlin primitives; the SDK maps them to `ExtensionInfo`, `MediaItem`, `MediaDetails`, `Episode`, `VideoSource`, `PageSource`, `ExtensionPreference`, `FilterDescriptor`. `MediaItem` keeps the original upstream map in `raw` so detail calls hand back exactly what upstream produced.
2. **Concurrency.** Every upstream call runs on a daemon worker thread and is bridged to the calling coroutine. The main thread never blocks; `Dispatchers.IO` is used only for the artifact and extension-file work.
3. **Lifecycle and failure typing.** `RuntimeState` (`Disconnected` → `Preparing` → `LoadingHost` → `Ready`/`Failed`), artifact verification against a pinned SHA-256, rollback to the previous verified artifact, and `RuntimeFailure` subtypes instead of `NoSuchMethodException` in a playback flow.
4. **Capability probing.** At connect time the SDK reflects over the loaded class and records which upstream calls exist. Optional calls (`aniyomiGetVideoListStream`, `aniyomiGetDetail/5`) are used when present and reported as `UnsupportedCapability` when absent, never assumed.
5. **Cancellation.** Each call carries a token; cancelling the coroutine calls upstream's `cancelRequest(token)`, so an abandoned search or extraction stops instead of running to completion.
6. **Extension files.** `extensions.install(apk)` places the APK in `<filesDir>/exts` (the directory upstream's `AnimeExtensionLoader` scans, verified in its sources) and re-runs upstream's own discovery. No local APK parsing or source interpretation exists in the SDK.

No extension is executed, parsed or extracted by this code. There is no second execution engine to drift.

---

## 3. Data contracts

| Concept | Upstream | Kotlin SDK | Dart (unchanged) |
|---|---|---|---|
| Source/extension | map: `name`, `lang`, `itemType`, `version`, … | `ExtensionInfo` | plugin model |
| Search/popular/latest | `Map` with `list`, `hasNextPage` | `PagedResult<MediaItem>` | plugin model |
| Detail | `Map` with `title`, `description`, `episodes` | `MediaDetails` | plugin model |
| Episode/chapter | `Map`: `name`, `url`, `episode_number`, `scanlator` | `Episode` (+ `toUpstreamEpisodeMap()`) | plugin model |
| Videos | `List<Map>`: `url`, `quality`, `headers`, `subtitles`, `audios` | `VideoSource` | plugin model |
| Pages | `List<Map>`: `url`, `headers`, `index` | `PageSource` | plugin model |
| Preferences | `List<Map>` with type/entries | `ExtensionPreference` | plugin model |

The Kotlin models are additive: they describe upstream's fields, they do not rename or reinterpret them. `VideoSource.headers` is upstream's header map untouched.

---

## 4. Streaming performance

The performance requirement is structural, not a matter of tuning: **no media byte ever passes through this code.**

- `VideoSource.url` is the URL the upstream extractor produced. It is not rewritten, wrapped or signed.
- `VideoSource.headers` (cookies, referer, user-agent, origin) are upstream's map, passed to the player.
- The SDK performs one cached reflective invoke per upstream call plus one map-to-model conversion. `benchmarkAdapter` measures that path at ~1.04× a direct Kotlin call (37.2 ns vs 38.7 ns per op, 500k iterations, CI runner JVM).
- Extraction happens inside the upstream runtime exactly as it does for AnymeX; the time it takes is upstream's time plus the conversion above.
- The only network access in the SDK is the one-off, SHA-256-verified download of the pinned runtime APK.

There is no proxy, no local HTTP server, no downloader and no re-extraction. Playback latency is the player's, not the bridge's.

---

## 5. Kiroku integration

Kiroku is a native Kotlin app (`app.redantotsu.asr`, minSdk 26, AGP 8.13, Kotlin 2.2.20). It consumes the SDK as the single Gradle module `runtime/`, generated from this repository by `tools/sync_kiroku.py` and verified against a SHA-256 manifest, so the SDK's code exists in exactly one place — here.

Kiroku's `ani.dantotsu.runtime.ExtensionRuntime` is the only consumer. It owns one `UniversalExtensionRuntime` for the process, mirrors `RuntimeState` for the settings screen, and exposes upstream sources as Kiroku parsers:

```
Kiroku UI ──▶ ExtensionRuntime ──▶ UniversalExtensionRuntime ──▶ upstream RuntimeBridge
                     │
                     └──▶ BridgeAnimeParser (AnimeParser): search / episodes / video servers
```

`BridgeAnimeParser` implements the existing Kiroku `AnimeParser` contract, so runtime sources appear in Kiroku's normal source list, search, details and player flows without a parallel UI path. It converts `VideoSource` into Kiroku's `VideoServer` with the upstream URL, header map, resolution, subtitle and audio tracks — and is a passthrough for extraction (`VideoServerPassthrough`), because extraction already happened upstream.

Runtime artifact policy in Kiroku: `ArtifactPolicy.PINNED_DOWNLOAD` by default — the pinned upstream APK is downloaded once, verified against its SHA-256, cached in app storage and reused. Bundling the APK inside Kiroku's APK is possible (`ArtifactPolicy.BUNDLED_ONLY`) but would make every Kiroku build a redistribution of upstream's GPLv3-based work, so it is not the default.

Nothing about Kiroku's existing source handling changed: CloudStream providers, downloaded media and the rest of Kiroku's parsers are untouched.

---

## 6. Upstream synchronisation

The pin lives in `upstream/upstream.lock.json` (tag + asset URL + SHA-256) and is compiled into `upstream-adapter/.../generated/UpstreamPin.kt`. `upstream/contract.json` records every public method of the released bridge.

`:upstream-sync` provides the cycle:

| Step | Task | Behaviour |
|---|---|---|
| Detect | `checkUpstream` | Compares the pin with the latest upstream release, downloads its APK, reads the DEX method list, classifies the change |
| Classify | (same) | `COMPATIBLE` (no used method changed), `REVIEW` (added/renamed), `BREAKING` (a used method disappeared) |
| Adopt | `syncUpstream` | Writes lock + contract + generated pin, keeps a rollback copy; refuses `BREAKING`, needs `--force` for `REVIEW` |
| Verify | `verifyUpstream` | Offline: lock, contract, pin and generated pin agree |
| Fetch | `fetchArtifact` | Downloads and checksums the pinned APK for bundling |
| Roll back | `upstream/rollback/<tag>/` + `runtime.rollback()` | Restores the previous verified artifact |

Automation: `.github/workflows/upstream-sync.yml` runs daily. A `COMPATIBLE` release is adopted on branch `upstream/sync-<tag>` and opened as a PR (never merged automatically); `REVIEW` opens an issue labelled `upstream-review`; `BREAKING` opens `upstream-breaking` and fails. This repository's own Kotlin code is never overwritten — only the pin, the contract and the rollback snapshot are written.

Kiroku follows through `tools/sync_kiroku.py`: after a compatible SDK change, the generated module is regenerated and committed there (the manifest records the SDK commit). Because Kiroku's runtime is the *artifact*, a Kiroku build that keeps its pin also keeps working; a pin bump is a deliberate commit.

---

## 7. Compatibility

- **AnymeX:** untouched. Same plugin, same channels, same release of the runtime. Adding the Kotlin SDK changes no Dart API.
- **Kiroku:** no Flutter engine, no plugin, no Flutter dependency. The SDK is plain Kotlin + coroutines.
- **Upstream version skew:** the SDK validates required calls (`initialize/2`, `getInstalledAnimeExtensions/2`, `getInstalledMangaExtensions/2`, `aniyomiSearch/7`, `aniyomiGetDetail/5`, `aniyomiGetVideoList/5`) and refuses to connect to an artifact missing them, rather than failing mid-playback.
- **Android isolation:** the child-first loader keeps the runtime's OkHttp/kotlinx/Aniyomi classes separate from the host app's. Extension APKs are read from `<filesDir>/exts` exactly as upstream reads them.
- **Concurrency:** upstream dispatch is concurrent by default; `serializeCalls = true` serialises calls for a misbehaving extension.

---

## 8. Known limitations and maintenance

- The SDK is not published to a Maven repository; consumers use the generated module (Kiroku) or a local AAR.
- On-device behaviour (extension load, extraction, playback) is not exercised by CI — there is no emulator there. The demo app reports its own timings on a device; Kiroku's settings screen surfaces the loaded artifact and version.
- Upstream has no install/update endpoint: installation is the file-placement step described in §2.6, performed by upstream's own loader afterwards.
- Kiroku's older, pre-bridge extension UI (repositories, catalogue browsing) has no upstream equivalent and was replaced by what the runtime actually exposes: installed sources, install from APK, uninstall, search.
- The cross-repository sync step needs a checkout of both repositories; the daily workflow cannot push to Kiroku without a token, so the commit there stays manual (or token-driven, if one is configured).
