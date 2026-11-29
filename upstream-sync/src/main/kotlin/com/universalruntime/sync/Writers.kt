package com.universalruntime.sync

import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

object Writers {

    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC)

    fun now(): String = stamp.format(Instant.now())

    fun contract(contract: ContractFile, contractPath: File): ContractFile {
        val withoutHash = contract.copy(sha256 = null)
        val hash = Hashing.sha256(json.encodeToString(ContractFile.serializer(), withoutHash))
        val withHash = withoutHash.copy(sha256 = hash)
        contractPath.parentFile?.mkdirs()
        contractPath.writeText(json.encodeToString(ContractFile.serializer(), withHash))
        return withHash
    }

    fun lock(lock: LockFile, lockPath: File) {
        lockPath.parentFile?.mkdirs()
        lockPath.writeText(json.encodeToString(LockFile.serializer(), lock))
    }

    fun pin(lock: LockFile, contract: ContractFile, pinPath: File) {
        val release = lock.release
        val text = """
            // GENERATED FILE - written by `./gradlew :upstream-sync:syncUpstream`.
            // Do not edit by hand: upstream-sync owns this file and never touches any other adapter source.
            package com.universalruntime.adapter.generated

            import com.universalruntime.adapter.UpstreamArtifact

            /**
             * Pinned upstream artifact. Regenerated from upstream/upstream.lock.json.
             */
            object UpstreamPin {
                val ARTIFACT: UpstreamArtifact = UpstreamArtifact(
                    tag = "${release.tag}",
                    assetName = "${release.assetName}",
                    downloadUrl = "${release.downloadUrl}",
                    sha256 = "${release.sha256}",
                    sizeBytes = ${release.sizeBytes}L,
                )

                const val SYNCED_AT: String = "${lock.syncedAt}"

                const val CONTRACT_SHA256: String = "${contract.sha256.orEmpty()}"
            }
        """.trimIndent()
        pinPath.parentFile?.mkdirs()
        pinPath.writeText(text + "\n")
    }

    fun report(
        path: File,
        lock: LockFile?,
        release: GitHubRelease,
        asset: GitHubAsset?,
        sha256: String,
        sizeBytes: Long,
        surface: ApiSurface,
        diff: ContractDiff,
        baselineTag: String?,
        applied: Boolean,
        action: String,
        commits: List<GitHubCommit> = emptyList(),
    ) {
        val sb = StringBuilder()
        sb.appendLine("# Upstream sync report")
        sb.appendLine()
        sb.appendLine("- Generated: `${now()}`")
        sb.appendLine("- Repository: ${UpstreamRepository.URL}")
        sb.appendLine("- Pinned version before this run: `${baselineTag ?: "none"}`")
        sb.appendLine("- Upstream release: `${release.tagName}` (${release.publishedAt ?: "unknown date"})")
        sb.appendLine("- Decision: **$action**")
        sb.appendLine()
        sb.appendLine("## Artifact")
        sb.appendLine()
        sb.appendLine("| Field | Value |")
        sb.appendLine("|---|---|")
        sb.appendLine("| Asset | `${asset?.name ?: lock?.release?.assetName ?: "anymex_runtime_host.apk"}` |")
        sb.appendLine("| Size | $sizeBytes bytes |")
        sb.appendLine("| SHA-256 | `$sha256` |")
        sb.appendLine("| Upstream digest (GitHub) | `${asset?.digest ?: "not provided"}` |")
        sb.appendLine("| DEX files / classes | ${surface.dexFiles} / ${surface.classCount} |")
        sb.appendLine("| Host public methods | ${surface.hostMethods.size} |")
        sb.appendLine("| Logger methods | ${surface.loggerMethods.size} |")
        sb.appendLine()
        sb.appendLine("## Compatibility")
        sb.appendLine()
        sb.appendLine("- Severity: **${diff.severity}**")
        sb.appendLine("- Summary: ${diff.summary}")
        sb.appendLine()
        if (diff.missingRequired.isNotEmpty()) {
            sb.appendLine("### Required calls missing (breaking)")
            diff.missingRequired.forEach { sb.appendLine("- `$it`") }
            sb.appendLine()
        }
        if (diff.changedRequired.isNotEmpty()) {
            sb.appendLine("### Required calls whose signature changed (breaking)")
            diff.changedRequired.forEach { sb.appendLine("- `$it`") }
            sb.appendLine()
        }
        if (diff.removed.isNotEmpty()) {
            sb.appendLine("### Removed upstream methods")
            diff.removed.forEach { sb.appendLine("- `$it`") }
            sb.appendLine()
        }
        if (diff.added.isNotEmpty()) {
            sb.appendLine("### Added upstream methods")
            diff.added.forEach { sb.appendLine("- `$it`") }
            sb.appendLine()
        }
        if (diff.newlyAvailableOptionalCalls.isNotEmpty()) {
            sb.appendLine("### Newly available SDK capabilities")
            diff.newlyAvailableOptionalCalls.forEach { sb.appendLine("- `$it`") }
            sb.appendLine()
        }
        if (diff.removedOptionalCalls.isNotEmpty()) {
            sb.appendLine("### SDK capabilities no longer available")
            diff.removedOptionalCalls.forEach { sb.appendLine("- `$it`") }
            sb.appendLine()
        }
        if (diff.notes.isNotEmpty()) {
            sb.appendLine("### Notes")
            diff.notes.forEach { sb.appendLine("- $it") }
            sb.appendLine()
        }
        if (commits.isNotEmpty()) {
            sb.appendLine("## Recent upstream commits")
            sb.appendLine()
            commits.take(10).forEach { commit ->
                val message = commit.commit.message?.lineSequence()?.firstOrNull().orEmpty()
                sb.appendLine("- `${commit.sha.take(8)}` ${message} (${commit.commit.author?.date ?: ""})")
            }
            sb.appendLine()
            sb.appendLine()
        }
        if (!applied) {
            sb.appendLine("## What was changed")
            sb.appendLine()
            sb.appendLine("No files were modified by this run.")
            sb.appendLine()
        } else {
            sb.appendLine("## What was changed")
            sb.appendLine()
            sb.appendLine("- `upstream/upstream.lock.json` updated to `${release.tagName}`")
            sb.appendLine("- `upstream/contract.json` regenerated from the new APK")
            sb.appendLine("- `upstream-adapter/.../generated/UpstreamPin.kt` regenerated")
            sb.appendLine("- Previous lock/contract/pin copied to `upstream/rollback/${baselineTag ?: "initial"}/`")
            sb.appendLine()
        }
        sb.appendLine("## Required follow-up")
        sb.appendLine()
        when (diff.severity) {
            ChangeSeverity.COMPATIBLE -> {
                sb.appendLine("None. Run `./gradlew :upstream-sync:fetchArtifact` if the bundled APK should be refreshed, and rebuild.")
            }
            ChangeSeverity.REVIEW -> {
                sb.appendLine("Review the removed/renamed methods above. The SDK does not depend on them, but an extension family may have lost functionality.")
            }
            ChangeSeverity.BREAKING -> {
                sb.appendLine("Do not adopt this release automatically. Update the adapter call sites in `universal-runtime-sdk` / `upstream-adapter` for the changed calls, then rerun with `--apply`.")
            }
        }
        sb.appendLine()
        sb.appendLine("## Rollback")
        sb.appendLine()
        sb.appendLine("Restore the previous `upstream.lock.json`, `upstream/contract.json` and generated pin from `upstream/rollback/`, then run `./gradlew :upstream-sync:fetchArtifact`.")
        sb.appendLine("On device, `UniversalExtensionRuntime.rollback()` reloads the previous verified artifact still cached in app storage.")
        sb.appendLine()

        path.parentFile?.mkdirs()
        path.writeText(sb.toString())
    }

    fun parsePin(pinText: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        Regex("""tag = "([^"]*)"""").find(pinText)?.let { map["tag"] = it.groupValues[1] }
        Regex("""sha256 = "([^"]*)"""").find(pinText)?.let { map["sha256"] = it.groupValues[1] }
        Regex("""sizeBytes = (\d+)L""").find(pinText)?.let { map["sizeBytes"] = it.groupValues[1] }
        Regex("""downloadUrl = "([^"]*)"""").find(pinText)?.let { map["downloadUrl"] = it.groupValues[1] }
        Regex("""CONTRACT_SHA256: String = "([^"]*)"""").find(pinText)?.let { map["contractSha256"] = it.groupValues[1] }
        return map
    }
}
