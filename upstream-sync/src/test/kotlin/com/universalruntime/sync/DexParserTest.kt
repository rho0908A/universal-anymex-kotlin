package com.universalruntime.sync

import com.universalruntime.core.contract.UpstreamApi
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Verifies the DEX surface reader against a real upstream APK when one is available locally:
 * `upstream/.cache/<tag>/anymex_runtime_host.apk` (written by `checkUpstream`/`syncUpstream`)
 * or the adapter asset written by `fetchArtifact` (what CI uses).
 *
 * Without an artifact the test is skipped rather than faked.
 */
class DexParserTest {

    private fun findCachedApk(): File? {
        val candidates = listOf(
            File("../upstream/.cache"),
            File("upstream/.cache"),
        )
        for (cache in candidates) {
            val dir = cache.listFiles()?.firstOrNull { it.isDirectory } ?: continue
            val apk = dir.listFiles()?.firstOrNull { it.name.endsWith(".apk") } ?: continue
            return apk
        }
        return listOf(
            File("../upstream-adapter/src/main/assets/anymex_runtime_host.apk"),
            File("upstream-adapter/src/main/assets/anymex_runtime_host.apk"),
        ).firstOrNull { it.isFile }
    }

    @Test
    fun `reads the public API surface of the real upstream APK`() {
        val apk = findCachedApk()
        assumeTrue(apk != null, "No cached upstream APK; run ./gradlew :upstream-sync:syncUpstream first")
        val surface = DexParser.parseApk(apk!!, listOf(UpstreamApi.HOST_CLASS, UpstreamApi.LOGGER_CLASS))

        assertTrue(surface.dexFiles >= 1)
        assertTrue(surface.classCount > 100)
        assertTrue(surface.hostMethods.any { it.startsWith("initialize(") })
        assertTrue(surface.hostMethods.any { it.startsWith("aniyomiSearch(") })
        assertTrue(surface.loggerMethods.any { it.startsWith("setLogCallback(") })

        // private helpers must not leak into the API surface
        assertTrue(surface.hostMethods.none { it.startsWith("media(") })
        assertTrue(surface.hostMethods.none { it.startsWith("videoToMap(") })
        assertTrue(surface.hostMethods.none { it.contains('$') })
    }

    @Test
    fun `every SDK required call exists in the pinned artifact`() {
        val apk = findCachedApk()
        assumeTrue(apk != null, "No cached upstream APK; run ./gradlew :upstream-sync:syncUpstream first")
        val surface = DexParser.parseApk(apk!!, listOf(UpstreamApi.HOST_CLASS, UpstreamApi.LOGGER_CLASS))

        val missing = UpstreamApi.requiredCalls.filter { it.required }.filter { requirement ->
            surface.hostMethods.none { signature ->
                val parsed = MethodSignature.parse(signature) ?: return@none false
                parsed.name == requirement.method && parsed.parameterCount == requirement.parameterCount
            }
        }
        assertTrue(missing.isEmpty(), "Missing required calls: ${missing.map { "${it.method}/${it.parameterCount}" }}")
    }
}
