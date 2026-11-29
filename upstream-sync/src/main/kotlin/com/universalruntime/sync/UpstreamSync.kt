package com.universalruntime.sync

import com.universalruntime.core.contract.UpstreamApi
import java.io.File
import kotlin.system.exitProcess

/**
 * Upstream synchronisation CLI.
 *
 *  * `--check`          analyse the latest upstream release and write a report (never modifies files)
 *  * `--apply`          adopt a compatible change: lock, contract, generated pin + rollback copies
 *  * `--verify`         offline consistency check used by CI/release builds
 *  * `--fetch-artifact` download the pinned APK into the adapter assets (checksum verified)
 *
 * Exit codes: 0 compatible / nothing to do, 2 breaking API change, 3 review required, 1 error.
 */
fun main(args: Array<String>) {
    if (args.contains("--benchmark-reflection")) {
        ReflectionBenchmark.print()
        return
    }
    val options = Options.parse(args)
    val code = try {
        run(options)
    } catch (t: Throwable) {
        System.err.println("[upstream-sync] error: ${t.message}")
        t.printStackTrace()
        1
    }
    exitProcess(code)
}

private enum class Mode { CHECK, APPLY, VERIFY, FETCH_ARTIFACT }

private class Options(
    val mode: Mode,
    val offlineApk: File?,
    val tag: String?,
    val lockPath: File,
    val contractPath: File,
    val pinPath: File,
    val rollbackDir: File,
    val reportPath: File,
    val assetOut: File,
    val force: Boolean,
    val deep: Boolean,
) {
    companion object {
        fun parse(args: Array<String>): Options {
            var mode = Mode.CHECK
            var offline: File? = null
            var tag: String? = null
            var lock = File("upstream/upstream.lock.json")
            var contract = File("upstream/contract.json")
            var pin = File("upstream-adapter/src/main/kotlin/com/universalruntime/adapter/generated/UpstreamPin.kt")
            var rollback = File("upstream/rollback")
            var report = File("upstream/reports/latest.md")
            var assetOut = File("upstream-adapter/src/main/assets/anymex_runtime_host.apk")
            var force = false
            var deep = false

            var i = 0
            while (i < args.size) {
                when (val arg = args[i]) {
                    "--check" -> mode = Mode.CHECK
                    "--apply" -> mode = Mode.APPLY
                    "--verify" -> mode = Mode.VERIFY
                    "--fetch-artifact" -> mode = Mode.FETCH_ARTIFACT
                    "--force" -> force = true
                    "--deep" -> deep = true
                    "--offline" -> offline = File(requireValue(args, ++i, "--offline"))
                    "--tag" -> tag = requireValue(args, ++i, "--tag")
                    "--lock" -> lock = File(requireValue(args, ++i, "--lock"))
                    "--contract" -> contract = File(requireValue(args, ++i, "--contract"))
                    "--pin" -> pin = File(requireValue(args, ++i, "--pin"))
                    "--rollback-dir" -> rollback = File(requireValue(args, ++i, "--rollback-dir"))
                    "--report" -> report = File(requireValue(args, ++i, "--report"))
                    "--asset-out" -> assetOut = File(requireValue(args, ++i, "--asset-out"))
                    else -> throw IllegalArgumentException("Unknown argument: $arg")
                }
                i++
            }
            return Options(mode, offline, tag, lock, contract, pin, rollback, report, assetOut, force, deep)
        }

        private fun requireValue(args: Array<String>, index: Int, flag: String): String {
            if (index >= args.size) throw IllegalArgumentException("$flag requires a value")
            return args[index]
        }
    }
}

private fun run(options: Options): Int = when (options.mode) {
    Mode.FETCH_ARTIFACT -> fetchArtifact(options)
    Mode.VERIFY -> verify(options)
    Mode.CHECK, Mode.APPLY -> analyse(options)
}

private fun readLock(path: File): LockFile? =
    if (path.isFile) json.decodeFromString(LockFile.serializer(), path.readText()) else null

private fun readContract(path: File): ContractFile? =
    if (path.isFile) json.decodeFromString(ContractFile.serializer(), path.readText()) else null

private fun fetchArtifact(options: Options): Int {
    val lock = readLock(options.lockPath)
        ?: throw IllegalStateException("No lock file at ${options.lockPath}; run --apply first")

    val dest = options.assetOut
    dest.parentFile?.mkdirs()
    println("[upstream-sync] downloading ${lock.release.tag} (${lock.release.assetName}) -> ${dest.absolutePath}")
    val sha = Downloader.download(lock.release.downloadUrl, dest)
    check(sha.equals(lock.release.sha256, ignoreCase = true)) {
        dest.delete()
        "Downloaded artifact checksum mismatch: expected ${lock.release.sha256}, got $sha. File discarded."
    }
    println("[upstream-sync] verified sha256=$sha size=${dest.length()} bytes")
    return 0
}

private fun verify(options: Options): Int {
    val lock = readLock(options.lockPath)
        ?: throw IllegalStateException("No lock file at ${options.lockPath}")
    val contract = readContract(options.contractPath)
        ?: throw IllegalStateException("No contract at ${options.contractPath}")
    val pinText = options.pinPath.takeIf { it.isFile }?.readText()
        ?: throw IllegalStateException("No generated pin at ${options.pinPath}")
    val pin = Writers.parsePin(pinText)

    val problems = mutableListOf<String>()

    if (pin["tag"] != lock.release.tag) {
        problems += "pin tag ${pin["tag"]} != lock tag ${lock.release.tag}"
    }
    if (pin["sha256"]?.lowercase() != lock.release.sha256.lowercase()) {
        problems += "pin sha256 ${pin["sha256"]} != lock sha256 ${lock.release.sha256}"
    }
    if (pin["sizeBytes"] != lock.release.sizeBytes.toString()) {
        problems += "pin size ${pin["sizeBytes"]} != lock size ${lock.release.sizeBytes}"
    }
    if (contract.upstream.tag != lock.release.tag) {
        problems += "contract tag ${contract.upstream.tag} != lock tag ${lock.release.tag}"
    }
    if (contract.upstream.assetSha256.lowercase() != lock.release.sha256.lowercase()) {
        problems += "contract artifact sha ${contract.upstream.assetSha256} != lock sha ${lock.release.sha256}"
    }
    if (lock.contractSha256 != null && contract.sha256 != lock.contractSha256) {
        problems += "contract sha ${contract.sha256} != lock contractSha256 ${lock.contractSha256}"
    }
    if (pin["contractSha256"]?.isNotBlank() == true && pin["contractSha256"] != contract.sha256) {
        problems += "pin CONTRACT_SHA256 ${pin["contractSha256"]} != contract sha ${contract.sha256}"
    }
    val recomputed = Writers.let {
        val without = contract.copy(sha256 = null)
        Hashing.sha256(json.encodeToString(ContractFile.serializer(), without))
    }
    if (contract.sha256 != recomputed) {
        problems += "contract.json was edited after generation (sha mismatch)"
    }
    val requiredMissing = UpstreamApi.requiredCalls.filter { it.required }.filter { requirement ->
        contract.methods.none { signature ->
            val parsed = MethodSignature.parse(signature) ?: return@none false
            parsed.name == requirement.method && parsed.parameterCount == requirement.parameterCount
        }
    }
    if (requiredMissing.isNotEmpty()) {
        problems += "contract lacks required calls: ${requiredMissing.joinToString { "${it.method}/${it.parameterCount}" }}"
    }

    return if (problems.isEmpty()) {
        println("[upstream-sync] VERIFIED ${lock.release.tag} sha=${lock.release.sha256} (${contract.methods.size} methods)")
        0
    } else {
        problems.forEach { System.err.println("[upstream-sync] MISMATCH: $it") }
        1
    }
}

private fun analyse(options: Options): Int {
    val baselineLock = readLock(options.lockPath)
    val baselineContract = readContract(options.contractPath)
    baselineContract?.let { ContractDiffCalculator.validateBaseline(it) }

    val offlineApk = options.offlineApk
    val client: GitHubClient? = if (offlineApk == null) GitHubClient() else null
    val release: GitHubRelease
    val asset: GitHubAsset?
    val apkFile: File
    val tag: String

    if (offlineApk != null) {
        check(offlineApk.isFile) { "Offline APK not found: ${offlineApk.absolutePath}" }
        tag = options.tag ?: baselineContract?.upstream?.tag ?: "offline"
        release = GitHubRelease(tagName = tag, publishedAt = baselineContract?.upstream?.publishedAt)
        asset = null
        apkFile = offlineApk
    } else {
        val clientNonNull = client!!
        release = clientNonNull.latestRelease()
        check(release.tagName.isNotBlank()) { "GitHub returned a release without a tag" }
        tag = release.tagName
        asset = release.assets.firstOrNull { it.name == (baselineLock?.release?.assetName ?: "anymex_runtime_host.apk") }
            ?: release.assets.firstOrNull { it.name.endsWith(".apk") }
            ?: error("Upstream release ${release.tagName} has no APK asset")

        val remoteDigest = asset.digest?.removePrefix("sha256:")?.lowercase()
        if (baselineLock != null && tag == baselineLock.release.tag && remoteDigest != null &&
            remoteDigest != baselineLock.release.sha256.lowercase()
        ) {
            System.err.println(
                "[upstream-sync] The asset for ${release.tagName} changed on GitHub " +
                    "(pin ${baselineLock.release.sha256}, remote $remoteDigest). Releasing a different binary " +
                    "under the same tag is not something this tool will adopt automatically.",
            )
        }

        // Nothing to do when the pin already is the latest release, in either mode: --apply must not
        // rewrite contract.json just to bump generatedAt (a scheduled job would commit daily noise).
        if (!options.deep && baselineLock != null && baselineContract != null &&
            tag == baselineLock.release.tag &&
            (remoteDigest == null || remoteDigest == baselineLock.release.sha256.lowercase())
        ) {
            println("[upstream-sync] up to date: pinned and upstream are both $tag (pin ${baselineLock.release.sha256})")
            writeUpToDateReport(options, baselineLock)
            return 0
        }

        val cacheDir = File(options.lockPath.parentFile ?: File("."), ".cache/$tag")
        val cached = File(cacheDir, asset.name)
        val expected = if (tag == baselineLock?.release?.tag) baselineLock.release.sha256.lowercase() else remoteDigest
        apkFile = if (cached.isFile && expected != null && Hashing.sha256(cached) == expected) {
            println("[upstream-sync] using cached artifact ${cached.absolutePath}")
            cached
        } else {
            println("[upstream-sync] downloading ${asset.name} (${asset.size} bytes) from ${asset.downloadUrl}")
            cacheDir.mkdirs()
            val sha = Downloader.download(asset.downloadUrl, cached)
            if (remoteDigest != null && sha != remoteDigest) {
                throw IllegalStateException("Downloaded asset sha256=$sha does not match GitHub digest $remoteDigest")
            }
            cached
        }
    }

    val sha256 = Hashing.sha256(apkFile)
    val sizeBytes = apkFile.length()
    if (offlineApk == null && asset?.digest != null) {
        val remoteDigest = asset.digest.removePrefix("sha256:").lowercase()
        if (remoteDigest.isNotEmpty() && remoteDigest != sha256) {
            throw IllegalStateException("Artifact sha256 $sha256 does not match GitHub digest $remoteDigest")
        }
    }

    val surface = DexParser.parseApk(apkFile, listOf(UpstreamApi.HOST_CLASS, UpstreamApi.LOGGER_CLASS))
    val diff = ContractDiffCalculator.diff(baselineContract, surface)

    if ("setLogCallback(Ljava/lang/Object;Ljava/lang/reflect/Method;)V" !in surface.loggerMethods &&
        surface.loggerMethods.none { it.startsWith("setLogCallback(") }
    ) {
        println("[upstream-sync] note: Logger.setLogCallback is absent; log forwarding will be disabled.")
    }

    val commits = if (client != null && tag != baselineLock?.release?.tag) {
        runCatching { client.recentCommits(10) }.getOrDefault(emptyList())
    } else {
        emptyList()
    }

    val adopted = options.mode == Mode.APPLY && when (diff.severity) {
        ChangeSeverity.COMPATIBLE -> true
        ChangeSeverity.REVIEW -> options.force
        ChangeSeverity.BREAKING -> false
    }

    val action = when {
        diff.severity == ChangeSeverity.BREAKING -> "breaking change detected - not adopted"
        adopted -> "adopted ${release.tagName}"
        options.mode == Mode.APPLY && diff.severity == ChangeSeverity.REVIEW -> "review required - use --force only after checking the removals"
        else -> "checked (no files modified)"
    }

    Writers.report(
        path = options.reportPath,
        lock = baselineLock,
        release = release,
        asset = asset,
        sha256 = sha256,
        sizeBytes = sizeBytes,
        surface = surface,
        diff = diff,
        baselineTag = baselineLock?.release?.tag ?: baselineContract?.upstream?.tag,
        applied = adopted,
        action = action,
        commits = commits,
    )

    println(
        "[upstream-sync] upstream=$tag pinned=${baselineLock?.release?.tag ?: "none"} " +
            "severity=${diff.severity} methods=${surface.hostMethods.size} report=${options.reportPath.absolutePath}",
    )

    if (adopted) {
        val contract = ContractFile(
            generatedAt = Writers.now(),
            upstream = ContractUpstream(
                tag = tag,
                assetSha256 = sha256,
                publishedAt = release.publishedAt,
            ),
            hostClass = UpstreamApi.HOST_CLASS,
            loggerClass = UpstreamApi.LOGGER_CLASS,
            methods = surface.hostMethods.sorted(),
            loggerMethods = surface.loggerMethods.sorted(),
            sdkRequiredCalls = UpstreamApi.requiredCalls.map {
                SdkRequirement(it.method, it.parameterCount, it.required, it.purpose)
            },
        )

        copyRollback(options, baselineLock, baselineContract)
        val writtenContract = Writers.contract(contract, options.contractPath)
        val newLock = LockFile(
            release = PinnedRelease(
                tag = tag,
                name = release.name,
                publishedAt = release.publishedAt,
                assetName = asset?.name ?: baselineLock?.release?.assetName ?: "anymex_runtime_host.apk",
                downloadUrl = asset?.downloadUrl
                    ?: baselineLock?.release?.downloadUrl
                    ?: UpstreamRepository.LATEST_RELEASE_ASSET,
                sizeBytes = sizeBytes,
                sha256 = sha256,
            ),
            previous = baselineLock?.release?.takeIf { it.tag != tag || it.sha256 != sha256 },
            syncedAt = Writers.now(),
            contractSha256 = writtenContract.sha256,
            lastCommit = commits.firstOrNull()?.let { CommitRef(it.sha, it.commit.message, it.commit.author?.date) }
                ?: baselineLock?.lastCommit,
        )
        Writers.lock(newLock, options.lockPath)
        Writers.pin(newLock, writtenContract, options.pinPath)
        println("[upstream-sync] wrote ${options.contractPath.name}, ${options.lockPath.name} and ${options.pinPath.name}")
    }

    return when (diff.severity) {
        ChangeSeverity.BREAKING -> 2
        ChangeSeverity.REVIEW -> if (adopted) 0 else 3
        ChangeSeverity.COMPATIBLE -> 0
    }
}

private fun copyRollback(options: Options, lock: LockFile?, contract: ContractFile?) {
    val label = lock?.release?.tag ?: contract?.upstream?.tag ?: "initial"
    val dir = File(options.rollbackDir, label)
    dir.mkdirs()
    options.lockPath.takeIf { it.isFile }?.copyTo(File(dir, "upstream.lock.json"), overwrite = true)
    options.contractPath.takeIf { it.isFile }?.copyTo(File(dir, "contract.json"), overwrite = true)
    options.pinPath.takeIf { it.isFile }?.copyTo(File(dir, "UpstreamPin.kt"), overwrite = true)
    File(dir, "ROLLBACK.md").writeText(
        """
        # Rollback to $label

        These are the lock, contract and generated pin that were in use before the last sync.

        1. Copy `upstream.lock.json` and `contract.json` back into `upstream/`.
        2. Copy `UpstreamPin.kt` back to
           `upstream-adapter/src/main/kotlin/com/universalruntime/adapter/generated/UpstreamPin.kt`.
        3. Run `./gradlew :upstream-sync:verifyUpstream` and rebuild.

        On device, `UniversalExtensionRuntime.rollback()` reloads the previous verified APK that the SDK
        kept in app storage, without rebuilding the app.
        """.trimIndent() + "\n",
    )
    println("[upstream-sync] previous state copied to ${dir.absolutePath}")
}

private fun writeUpToDateReport(options: Options, lock: LockFile) {
    val text = """
        # Upstream sync report

        - Generated: `${Writers.now()}`
        - Repository: ${UpstreamRepository.URL}
        - Pinned release: `${lock.release.tag}`
        - SHA-256: `${lock.release.sha256}`
        - Decision: **up to date (no files modified)**

        The latest upstream release is the one already pinned. No files were modified. Run with
        `--deep` to re-download and re-check the API surface.
    """.trimIndent() + "\n"
    options.reportPath.parentFile?.mkdirs()
    options.reportPath.writeText(text)
}
