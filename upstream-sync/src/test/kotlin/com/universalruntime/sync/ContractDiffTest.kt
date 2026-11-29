package com.universalruntime.sync

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ContractDiffTest {

    private fun contract(vararg methods: String): ContractFile = ContractFile(
        generatedAt = "2026-01-01T00:00:00Z",
        upstream = ContractUpstream(tag = "v1", assetSha256 = "a".repeat(64)),
        hostClass = "com.anymex.runtimehost.RuntimeBridge",
        loggerClass = "com.anymex.runtimehost.Logger",
        methods = methods.toList(),
        loggerMethods = emptyList(),
        sdkRequiredCalls = emptyList(),
    )

    private val required = listOf(
        "initialize(Landroid/content/Context;Ljava/util/Map;)V",
        "getInstalledAnimeExtensions(Landroid/content/Context;Ljava/lang/String;)Ljava/util/List;",
        "getInstalledMangaExtensions(Landroid/content/Context;Ljava/lang/String;)Ljava/util/List;",
        "aniyomiSearch(Landroid/content/Context;Ljava/lang/String;ZLjava/lang/String;ILjava/util/List;Ljava/util/Map;)Ljava/util/Map;",
        "aniyomiGetDetail(Landroid/content/Context;Ljava/lang/String;ZLjava/util/Map;Ljava/util/Map;)Ljava/util/Map;",
        "aniyomiGetVideoList(Landroid/content/Context;Ljava/lang/String;ZLjava/util/Map;Ljava/util/Map;)Ljava/util/List;",
        "aniyomiGetPageList(Landroid/content/Context;Ljava/lang/String;ZLjava/util/Map;Ljava/util/Map;)Ljava/util/List;",
    )

    @Test
    fun `identical surface is compatible`() {
        val baseline = contract(*required.toTypedArray())
        val diff = ContractDiffCalculator.diff(
            baseline,
            ApiSurface(baseline.methods.toSet(), emptySet(), 1, 10),
        )
        assertEquals(ChangeSeverity.COMPATIBLE, diff.severity)
        assertTrue(diff.added.isEmpty())
        assertTrue(diff.removed.isEmpty())
    }

    @Test
    fun `pure additions are compatible and listed`() {
        val baseline = contract(*required.toTypedArray())
        val newMethod = "kotatsuGetDetail(Landroid/content/Context;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)Ljava/util/Map;"
        val diff = ContractDiffCalculator.diff(
            baseline,
            ApiSurface(baseline.methods.toSet() + newMethod, emptySet(), 1, 10),
        )
        assertEquals(ChangeSeverity.COMPATIBLE, diff.severity)
        assertEquals(listOf(newMethod), diff.added)
    }

    @Test
    fun `removing a required call is breaking`() {
        val baseline = contract(*required.toTypedArray())
        val shrunk = baseline.methods.filterNot { it.startsWith("aniyomiSearch(") }.toSet()
        val diff = ContractDiffCalculator.diff(baseline, ApiSurface(shrunk, emptySet(), 1, 10))

        assertEquals(ChangeSeverity.BREAKING, diff.severity)
        assertContains(diff.missingRequired, "aniyomiSearch/7")
    }

    @Test
    fun `changing the parameter types of a required call is breaking`() {
        val baseline = contract(*required.toTypedArray())
        val changed = baseline.methods.toSet().map {
            if (it.startsWith("aniyomiGetDetail(")) {
                "aniyomiGetDetail(Landroid/content/Context;Ljava/lang/String;ZLjava/lang/String;Ljava/util/Map;)Ljava/util/Map;"
            } else {
                it
            }
        }.toSet()

        val diff = ContractDiffCalculator.diff(baseline, ApiSurface(changed, emptySet(), 1, 10))
        assertEquals(ChangeSeverity.BREAKING, diff.severity)
        assertTrue(diff.changedRequired.single().startsWith("aniyomiGetDetail/5"))
    }

    @Test
    fun `removing an unused optional call requires review`() {
        val optional = "aniyomiGetVideoListStream(Landroid/content/Context;Ljava/lang/String;Ljava/util/Map;Lkotlin/jvm/functions/Function1;Ljava/util/Map;)V"
        val baseline = contract(*(required + optional).toTypedArray())
        val shrunk = baseline.methods.toSet() - optional

        val diff = ContractDiffCalculator.diff(baseline, ApiSurface(shrunk, emptySet(), 1, 10))
        assertEquals(ChangeSeverity.REVIEW, diff.severity)
        assertContains(diff.removedOptionalCalls.first(), "aniyomiGetVideoListStream/5")
        assertTrue(diff.notes.any { it.contains("disappeared") })
    }

    @Test
    fun `newly added optional call is reported as a new capability`() {
        val baseline = contract(*required.toTypedArray())
        val optional = "aniyomiGetVideoListStream(Landroid/content/Context;Ljava/lang/String;Ljava/util/Map;Lkotlin/jvm/functions/Function1;Ljava/util/Map;)V"
        val diff = ContractDiffCalculator.diff(
            baseline,
            ApiSurface(baseline.methods.toSet() + optional, emptySet(), 1, 10),
        )
        assertEquals(ChangeSeverity.COMPATIBLE, diff.severity)
        assertContains(diff.newlyAvailableOptionalCalls.first(), "aniyomiGetVideoListStream/5")
    }

    @Test
    fun `removing an unrequired public helper is surfacing review, not breaking`() {
        val helper = "videoToMap(Leu/kanade/tachiyomi/animesource/model/Video;)Ljava/util/Map;"
        val baseline = contract(*(required + helper).toTypedArray())
        val diff = ContractDiffCalculator.diff(
            baseline,
            ApiSurface(baseline.methods.toSet() - helper, emptySet(), 1, 10),
        )
        assertEquals(ChangeSeverity.REVIEW, diff.severity)
        assertEquals(listOf(helper), diff.removed)
    }
}

class SignatureTest {

    @Test
    fun `counts parameters including arrays and objects`() {
        val sig = MethodSignature.parse(
            "csGetVideoListStream(Landroid/content/Context;Ljava/lang/String;Ljava/lang/String;Lkotlin/jvm/functions/Function1;Ljava/util/Map;)V",
        )!!
        assertEquals("csGetVideoListStream", sig.name)
        assertEquals(5, sig.parameterCount)
        assertEquals(listOf("Landroid/content/Context;", "Ljava/lang/String;"), sig.parameters.take(2))

        val arraySig = MethodSignature.parse("copy([B[Ljava/lang/String;)V")!!
        assertEquals(2, arraySig.parameterCount)
        assertEquals(listOf("[B", "[Ljava/lang/String;"), arraySig.parameters)
    }

    @Test
    fun `no-arg methods count zero parameters`() {
        val sig = MethodSignature.parse("shutdown()V")!!
        assertEquals(0, sig.parameterCount)
        assertEquals("V", sig.returns)
    }
}
