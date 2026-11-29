package com.universalruntime.sync

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class LockFile(
    val schemaVersion: Int = 1,
    val repository: String = UpstreamRepository.SLUG,
    val release: PinnedRelease,
    val previous: PinnedRelease? = null,
    val syncedAt: String,
    val contractSha256: String? = null,
    val lastCommit: CommitRef? = null,
)

@Serializable
data class PinnedRelease(
    val tag: String,
    val name: String? = null,
    val publishedAt: String? = null,
    val assetName: String = "anymex_runtime_host.apk",
    val downloadUrl: String,
    val sizeBytes: Long = 0L,
    val sha256: String,
)

@Serializable
data class CommitRef(
    val sha: String,
    val message: String? = null,
    val date: String? = null,
)

@Serializable
data class ContractFile(
    val schemaVersion: Int = 1,
    val generatedAt: String,
    val upstream: ContractUpstream,
    val hostClass: String,
    val loggerClass: String,
    val methods: List<String>,
    val loggerMethods: List<String>,
    val sdkRequiredCalls: List<SdkRequirement>,
    val sha256: String? = null,
)

@Serializable
data class ContractUpstream(
    val tag: String,
    val assetSha256: String,
    val publishedAt: String? = null,
)

@Serializable
data class SdkRequirement(
    val method: String,
    val parameterCount: Int,
    val required: Boolean,
    val purpose: String,
)

@Serializable
data class GitHubRelease(
    @SerialName("tag_name") val tagName: String = "",
    val name: String? = null,
    @SerialName("published_at") val publishedAt: String? = null,
    @SerialName("html_url") val htmlUrl: String? = null,
    val body: String? = null,
    val assets: List<GitHubAsset> = emptyList(),
)

@Serializable
data class GitHubAsset(
    val name: String = "",
    val size: Long = 0L,
    @SerialName("browser_download_url") val downloadUrl: String = "",
    val digest: String? = null,
)

@Serializable
data class GitHubCommit(
    val sha: String = "",
    val commit: GitHubCommitDetail = GitHubCommitDetail(),
)

@Serializable
data class GitHubCommitDetail(
    val message: String? = null,
    val author: GitHubCommitAuthor? = null,
)

@Serializable
data class GitHubCommitAuthor(val date: String? = null)

object UpstreamRepository {
    const val SLUG = "RyanYuuki/AnymeXExtensionRuntimeBridge"
    const val URL = "https://github.com/$SLUG"
    const val API = "https://api.github.com/repos/$SLUG"
    const val LATEST_RELEASE_ASSET =
        "https://github.com/$SLUG/releases/latest/download/anymex_runtime_host.apk"
}

/** Result of analysing an APK: its method surface. */
data class ApiSurface(
    val hostMethods: Set<String>,
    val loggerMethods: Set<String>,
    val dexFiles: Int,
    val classCount: Int,
)

enum class ChangeSeverity {
    COMPATIBLE,
    REVIEW,
    BREAKING,
}

data class ContractDiff(
    val severity: ChangeSeverity,
    val added: List<String>,
    val removed: List<String>,
    val missingRequired: List<String>,
    val changedRequired: List<String>,
    val newlyAvailableOptionalCalls: List<String>,
    val removedOptionalCalls: List<String>,
    val notes: List<String> = emptyList(),
) {
    val hasChanges: Boolean
        get() = added.isNotEmpty() || removed.isNotEmpty() || notes.isNotEmpty()

    val summary: String
        get() = when (severity) {
            ChangeSeverity.COMPATIBLE ->
                if (!hasChanges) "No API change" else "Compatible API change (${added.size} added)"
            ChangeSeverity.REVIEW -> "API change needs review (${removed.size} removed, ${added.size} added)"
            ChangeSeverity.BREAKING -> "Breaking API change (${missingRequired.size + changedRequired.size} affected required calls)"
        }
}
