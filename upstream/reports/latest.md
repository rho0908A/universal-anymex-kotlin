# Upstream sync report

- Generated: `2026-11-29T07:08:11Z`
- Repository: https://github.com/RyanYuuki/AnymeXExtensionRuntimeBridge
- Pinned version before this run: `v2.7.7`
- Upstream release: `v2.7.7` (2026-11-28T12:31:53Z)
- Decision: **adopted v2.7.7**

## Artifact

| Field | Value |
|---|---|
| Asset | `anymex_runtime_host.apk` |
| Size | 15620653 bytes |
| SHA-256 | `f999d75351b7dadc1a651aed074864185152a44efae88d31f33a4f44c8b5b0f9` |
| Upstream digest (GitHub) | `sha256:f999d75351b7dadc1a651aed074864185152a44efae88d31f33a4f44c8b5b0f9` |
| DEX files / classes | 3 / 18860 |
| Host public methods | 46 |
| Logger methods | 2 |

## Compatibility

- Severity: **REVIEW**
- Summary: API change needs review (9 removed, 0 added)

### Removed upstream methods
- `extensionManager(Landroid/content/Context;)Lcom/anymex/runtimehost/aniyomi/AniyomiExtensionManager;`
- `isSubclassOfAppCompatActivity(Ljava/lang/Class;)Z`
- `media(Landroid/content/Context;Ljava/lang/String;Z)Lcom/anymex/runtimehost/aniyomi/AniyomiSourceMethods;`
- `parseEpisodeInfoFromName(Ljava/lang/String;)Lkotlin/Pair;`
- `serializeAnimeFilter(Leu/kanade/tachiyomi/animesource/model/AnimeFilter;)Ljava/util/Map;`
- `serializeMangaFilter(Leu/kanade/tachiyomi/source/model/Filter;)Ljava/util/Map;`
- `toMap(Leu/kanade/tachiyomi/animesource/model/SAnime;)Ljava/util/Map;`
- `toMap(Lokhttp3/Headers;)Ljava/util/Map;`
- `videoToMap(Leu/kanade/tachiyomi/animesource/model/Video;)Ljava/util/Map;`

### Notes
- 9 upstream method(s) disappeared; they are not required by the SDK but the change needs a look.

## What was changed

- `upstream/upstream.lock.json` updated to `v2.7.7`
- `upstream/contract.json` regenerated from the new APK
- `upstream-adapter/.../generated/UpstreamPin.kt` regenerated
- Previous lock/contract/pin copied to `upstream/rollback/v2.7.7/`

## Required follow-up

Review the removed/renamed methods above. The SDK does not depend on them, but an extension family may have lost functionality.

## Rollback

Restore the previous `upstream.lock.json`, `upstream/contract.json` and generated pin from `upstream/rollback/`, then run `./gradlew :upstream-sync:fetchArtifact`.
On device, `UniversalExtensionRuntime.rollback()` reloads the previous verified artifact still cached in app storage.

