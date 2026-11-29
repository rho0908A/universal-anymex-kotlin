# NOTICE

## Upstream runtime (bundled, unmodified)

This project loads and, in its demo build, **redistributes** an unmodified binary published by:

- Project: **AnymeXExtensionRuntimeBridge**
- Repository: <https://github.com/RyanYuuki/AnymeXExtensionRuntimeBridge>
- Copyright: the AnymeX / AnymeXExtensionRuntimeBridge authors and contributors
- License: **Unabandon Public License (UPL)** — a GPLv3-based license; see the upstream repository's `LICENSE` file for the authoritative text
- Bundled artifact: `anymex_runtime_host.apk`, release `v2.7.7`
  - size: 15,620,653 bytes
  - SHA-256: `f999d75351b7dadc1a651aed074864185152a44efae88d31f33a4f44c8b5b0f9`
  - download URL: <https://github.com/RyanYuuki/AnymeXExtensionRuntimeBridge/releases/download/v2.7.7/anymex_runtime_host.apk>

No upstream source code is copied into this repository, and the upstream repository is never modified. The binary is pinned by tag and SHA-256 in `upstream/upstream.lock.json` and verified before it is loaded (`RuntimeFailure.ArtifactVerificationFailed` on mismatch).

### What redistribution means for you

If you ship an app (or publish an APK/AAR) that contains `anymex_runtime_host.apk` — for example `demo-app-debug.apk` attached to a GitHub Release, or an AAR built after `:upstream-sync:fetchArtifact` — you are redistributing upstream's work under the UPL. Keep at minimum:

1. this notice, including the upstream repository URL, the license name and the exact artifact version and SHA-256;
2. a copy of, or an unmodified link to, the upstream license text;
3. the corresponding-source offer/paths the UPL requires — for the GPLv3-based terms that means making the corresponding source of the redistributed work available, which in practice is the upstream repository at the release tag above;
4. no additional restrictions on recipients beyond those the license allows.

If you do not want to take on those obligations, do not bundle the APK: use `ArtifactPolicy.PINNED_DOWNLOAD` (the app downloads the pinned release from upstream at runtime) or `ArtifactPolicy.LOCAL_FILE` (the user supplies an APK). Bundling is never required for this library to work.

### Extensions

Aniyomi/Tachiyomi, CloudStream and Kotatsu extensions are third-party works with their own licenses and are **not** included in this repository or in any release. Downloading or installing them is the responsibility of the user and their app.

## This project

The Kotlin code in this repository (all modules except the bundled upstream binary) is original work written for this compatibility layer. A license for it has not been declared yet; add one before accepting outside contributions.
