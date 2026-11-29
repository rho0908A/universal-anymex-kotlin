# Rollback to initial

These are the lock, contract and generated pin that were in use before the last sync.

1. Copy `upstream.lock.json` and `contract.json` back into `upstream/`.
2. Copy `UpstreamPin.kt` back to
   `upstream-adapter/src/main/kotlin/com/universalruntime/adapter/generated/UpstreamPin.kt`.
3. Run `./gradlew :upstream-sync:verifyUpstream` and rebuild.

On device, `UniversalExtensionRuntime.rollback()` reloads the previous verified APK that the SDK
kept in app storage, without rebuilding the app.
