# Upstream sync report

- Generated: `2026-12-01T22:06:52Z`
- Repository: https://github.com/RyanYuuki/AnymeXExtensionRuntimeBridge
- Pinned version before this run: `v2.7.7`
- Upstream release: `v2.7.8` (2026-11-29T19:11:56Z)
- Decision: **adopted v2.7.8**

## Artifact

| Field | Value |
|---|---|
| Asset | `anymex_runtime_host.apk` |
| Size | 15620653 bytes |
| SHA-256 | `4ae08e03f2b01d1a547e78681b29d64f244cd3bda5ad5c3a78be42f38713dace` |
| Upstream digest (GitHub) | `sha256:4ae08e03f2b01d1a547e78681b29d64f244cd3bda5ad5c3a78be42f38713dace` |
| DEX files / classes | 3 / 18862 |
| Host public methods | 49 |
| Logger methods | 2 |

## Compatibility

- Severity: **COMPATIBLE**
- Summary: Compatible API change (3 added)

### Added upstream methods
- `setDns(Ljava/lang/String;)Z`
- `setDns(Ljava/lang/String;Ljava/lang/String;)Z`
- `setDns(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)Z`

## Recent upstream commits

- `42d58225` . (2026-11-30T19:33:48Z)
- `4194ada2` version update (2026-11-29T19:11:25Z)
- `fd09c306` feat: Add channel-aware runtime releases (2026-11-29T19:01:05Z)
- `11dc5809` fix: fixed windows update issue (2026-11-29T18:28:14Z)
- `41f055c5` fix: fixed crash on 32 bit devices (2026-11-29T18:27:48Z)
- `e4e8e48b` Merge branch 'main' of https://github.com/RyanYuuki/AnymeXExtensionRuntimeBridge (2026-11-29T06:32:35Z)
- `befb72d3` feat: dns support on bridge (2026-11-29T06:32:33Z)
- `c77dcd35` Merge pull request #30 from Shebyyy/main (2026-11-27T18:59:11Z)
- `40ce7c9c` git: notify workflow (2026-11-27T02:39:37Z)
- `56985893` feat: salman bappi method for stream flow (2026-11-23T11:01:58Z)


## What was changed

- `upstream/upstream.lock.json` updated to `v2.7.8`
- `upstream/contract.json` regenerated from the new APK
- `upstream-adapter/.../generated/UpstreamPin.kt` regenerated
- Previous lock/contract/pin copied to `upstream/rollback/v2.7.7/`

## Required follow-up

None. Run `./gradlew :upstream-sync:fetchArtifact` if the bundled APK should be refreshed, and rebuild.

## Rollback

Restore the previous `upstream.lock.json`, `upstream/contract.json` and generated pin from `upstream/rollback/`, then run `./gradlew :upstream-sync:fetchArtifact`.
On device, `UniversalExtensionRuntime.rollback()` reloads the previous verified artifact still cached in app storage.

