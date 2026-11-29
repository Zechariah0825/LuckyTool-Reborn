package com.luckyzyx.luckytool.hook.scopes.opluscosa

import android.app.Application
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CosaHyperGraphicPolicyBuilderTest {

    @Test
    fun `hasStockFiPolicy and hasStockSrPolicy detect direct, combined, and absent configs`() {
        assertFalse(CosaHyperGraphicPolicyBuilder.hasStockFiPolicy(null))
        assertFalse(CosaHyperGraphicPolicyBuilder.hasStockSrPolicy(null))
        assertFalse(CosaHyperGraphicPolicyBuilder.hasStockFiPolicy(JSONObject()))
        assertFalse(CosaHyperGraphicPolicyBuilder.hasStockSrPolicy(JSONObject()))

        val hdrOnly = JSONObject(
            """{"custom_hdr":{"high":{"49":{"common":{"HDREnhancer":{"spec":"ON"}}}}}}""",
        )
        assertFalse(CosaHyperGraphicPolicyBuilder.hasStockFiPolicy(hdrOnly))
        assertFalse(CosaHyperGraphicPolicyBuilder.hasStockSrPolicy(hdrOnly))

        val fiDirect = JSONObject(
            """{"custom_fi":{"high":{"49":{"60":{"OfrcEnhancer":{"spec":"11"}}}}}}""",
        )
        assertTrue(CosaHyperGraphicPolicyBuilder.hasStockFiPolicy(fiDirect))
        assertFalse(CosaHyperGraphicPolicyBuilder.hasStockSrPolicy(fiDirect))

        val srDirect = JSONObject(
            """{"custom_sr":{"high":{"49":{"common":{"DsrEnhancer":{"spec":"SR"}}}}}}""",
        )
        assertFalse(CosaHyperGraphicPolicyBuilder.hasStockFiPolicy(srDirect))
        assertTrue(CosaHyperGraphicPolicyBuilder.hasStockSrPolicy(srDirect))

        val combinedMfrcOsrt = JSONObject(
            """{
                "custom_fi_sr": {
                    "xMode": {
                        "49": {
                            "60": {
                                "MFRCEnhancer": {"spec": "9"},
                                "OsrtEnhancer": {"spec": "SR"}
                            }
                        }
                    }
                }
            }""",
        )
        assertTrue(CosaHyperGraphicPolicyBuilder.hasStockFiPolicy(combinedMfrcOsrt))
        assertTrue(CosaHyperGraphicPolicyBuilder.hasStockSrPolicy(combinedMfrcOsrt))

        val combinedFiOnly = JSONObject(
            """{"custom_fi_sr":{"high":{"49":{"60":{"OfrcEnhancer":{"spec":"9"}}}}}}""",
        )
        assertTrue(CosaHyperGraphicPolicyBuilder.hasStockFiPolicy(combinedFiOnly))
        assertFalse(CosaHyperGraphicPolicyBuilder.hasStockSrPolicy(combinedFiOnly))
    }

    @Test
    fun `buildSynthesizedGameConfig emits FI-only, SR-only, and combined FI+SR with 120Hz-safe buckets`() {
        val neither = CosaHyperGraphicPolicyBuilder.buildSynthesizedGameConfig(
            fiEnabled = false,
            srEnabled = false,
        )
        assertEquals(0, neither.length())

        val fiOnly = CosaHyperGraphicPolicyBuilder.buildSynthesizedGameConfig(
            fiEnabled = true,
            srEnabled = false,
            fiEnhancer = CosaHyperGraphicPolicyBuilder.ENHANCER_MFRC,
        )
        assertNotNull(fiOnly.optJSONObject(CosaHyperGraphicPolicyBuilder.POLICY_CUSTOM_FI))
        assertNull(fiOnly.optJSONObject(CosaHyperGraphicPolicyBuilder.POLICY_CUSTOM_SR))
        assertNull(fiOnly.optJSONObject(CosaHyperGraphicPolicyBuilder.POLICY_CUSTOM_FI_SR))

        val srOnly = CosaHyperGraphicPolicyBuilder.buildSynthesizedGameConfig(
            fiEnabled = false,
            srEnabled = true,
            srEnhancer = CosaHyperGraphicPolicyBuilder.ENHANCER_OSR,
        )
        assertNull(srOnly.optJSONObject(CosaHyperGraphicPolicyBuilder.POLICY_CUSTOM_FI))
        assertNotNull(srOnly.optJSONObject(CosaHyperGraphicPolicyBuilder.POLICY_CUSTOM_SR))
        assertNull(srOnly.optJSONObject(CosaHyperGraphicPolicyBuilder.POLICY_CUSTOM_FI_SR))
        assertEquals(
            "SR",
            srOnly.getJSONObject("custom_sr")
                .getJSONObject("balance_low")
                .getJSONObject("45")
                .getJSONObject("common")
                .getJSONObject(CosaHyperGraphicPolicyBuilder.ENHANCER_OSR)
                .getString("spec"),
        )

        val bothDsr = CosaHyperGraphicPolicyBuilder.buildSynthesizedGameConfig(
            fiEnabled = true,
            srEnabled = true,
            fiEnhancer = CosaHyperGraphicPolicyBuilder.ENHANCER_OFRC,
            srEnhancer = CosaHyperGraphicPolicyBuilder.ENHANCER_DSR,
        )
        val expectedTiers = listOf("balance_low" to "45", "high" to "49", "xMode" to "49")
        val expectedSpecs = mapOf(
            "30" to "6",
            "40" to "10",
            "45" to "7",
            "60" to "9",
            "90" to "9",
            "120" to "9",
            "common" to "9",
        )

        for ((perfMode, thermal) in expectedTiers) {
            val fiTier = bothDsr.getJSONObject("custom_fi")
                .getJSONObject(perfMode)
                .getJSONObject(thermal)
            val fiSrTier = bothDsr.getJSONObject("custom_fi_sr")
                .getJSONObject(perfMode)
                .getJSONObject(thermal)
            val srTier = bothDsr.getJSONObject("custom_sr")
                .getJSONObject(perfMode)
                .getJSONObject(thermal)

            assertEquals(
                "SR",
                srTier.getJSONObject("common")
                    .getJSONObject(CosaHyperGraphicPolicyBuilder.ENHANCER_DSR)
                    .getString("spec"),
            )

            for ((fpsKey, expectedSpec) in expectedSpecs) {
                assertEquals(
                    "Unexpected custom_fi spec for $perfMode/$fpsKey",
                    expectedSpec,
                    fiTier.getJSONObject(fpsKey)
                        .getJSONObject(CosaHyperGraphicPolicyBuilder.ENHANCER_OFRC)
                        .getString("spec"),
                )
                assertEquals(
                    "Unexpected custom_fi_sr FI spec for $perfMode/$fpsKey",
                    expectedSpec,
                    fiSrTier.getJSONObject(fpsKey)
                        .getJSONObject(CosaHyperGraphicPolicyBuilder.ENHANCER_OFRC)
                        .getString("spec"),
                )
                assertEquals(
                    "Unexpected custom_fi_sr SR spec for $perfMode/$fpsKey",
                    "SR",
                    fiSrTier.getJSONObject(fpsKey)
                        .getJSONObject(CosaHyperGraphicPolicyBuilder.ENHANCER_DSR)
                        .getString("spec"),
                )
            }
        }
    }

    @Test
    fun `applyPolicyToGameConfig preserves stock reference when unchanged and synthesizes for empty`() {
        val emptyResult = CosaHyperGraphicPolicyBuilder.applyPolicyToGameConfig(
            stockConfig = JSONObject(),
            fiEnabled = false,
            srEnabled = false,
        )
        assertEquals(0, emptyResult.length())

        val synthesized = CosaHyperGraphicPolicyBuilder.applyPolicyToGameConfig(
            stockConfig = JSONObject(),
            fiEnabled = true,
            srEnabled = true,
        )
        assertNotNull(synthesized.optJSONObject("custom_fi"))
        assertNotNull(synthesized.optJSONObject("custom_sr"))
        assertNotNull(synthesized.optJSONObject("custom_fi_sr"))

        val stockPubg = JSONObject(
            """{
                "custom_fi": {"high": {"49": {"60": {"OfrcEnhancer": {"spec": "11"}}}}},
                "custom_sr": {"high": {"49": {"common": {"DsrEnhancer": {"spec": "SR"}}}}}
            }""",
        )
        val unchanged = CosaHyperGraphicPolicyBuilder.applyPolicyToGameConfig(
            stockConfig = stockPubg,
            fiEnabled = true,
            srEnabled = true,
        )
        assertSame(stockPubg, unchanged)
        assertEquals(
            "11",
            unchanged.getJSONObject("custom_fi")
                .getJSONObject("high")
                .getJSONObject("49")
                .getJSONObject("60")
                .getJSONObject("OfrcEnhancer")
                .getString("spec"),
        )
    }

    @Test
    fun `applyPolicyToGameConfig merges partial stock non-destructively without clobbering stock specs`() {
        val stockFiOnly = JSONObject(
            """{"custom_fi": {"high": {"49": {"60": {"OfrcEnhancer": {"spec": "11"}}}}}}""",
        )
        val stockSnapshot = stockFiOnly.toString()

        val withSrAdded = CosaHyperGraphicPolicyBuilder.applyPolicyToGameConfig(
            stockConfig = stockFiOnly,
            fiEnabled = true,
            srEnabled = true,
            srEnhancer = CosaHyperGraphicPolicyBuilder.ENHANCER_DSR,
        )

        assertNotSame(stockFiOnly, withSrAdded)
        assertEquals(stockSnapshot, stockFiOnly.toString())
        assertEquals(
            "11",
            withSrAdded.getJSONObject("custom_fi")
                .getJSONObject("high")
                .getJSONObject("49")
                .getJSONObject("60")
                .getJSONObject("OfrcEnhancer")
                .getString("spec"),
        )
        assertEquals(
            "SR",
            withSrAdded.getJSONObject("custom_sr")
                .getJSONObject("high")
                .getJSONObject("49")
                .getJSONObject("common")
                .getJSONObject("DsrEnhancer")
                .getString("spec"),
        )
        // Leaving custom_fi_sr absent lets PolicyParserV1.h merge stock custom_fi + synthesized custom_sr
        assertNull(withSrAdded.optJSONObject("custom_fi_sr"))

        val stockSrOnly = JSONObject(
            """{"custom_sr": {"high": {"49": {"common": {"OsrEnhancer": {"spec": "SR"}}}}}}""",
        )
        val withFiAdded = CosaHyperGraphicPolicyBuilder.applyPolicyToGameConfig(
            stockConfig = stockSrOnly,
            fiEnabled = true,
            srEnabled = true,
            fiEnhancer = CosaHyperGraphicPolicyBuilder.ENHANCER_OFRC,
            srEnhancer = CosaHyperGraphicPolicyBuilder.ENHANCER_DSR,
        )
        assertNotNull(withFiAdded.optJSONObject("custom_fi"))
        assertEquals(
            "SR",
            withFiAdded.getJSONObject("custom_sr")
                .getJSONObject("high")
                .getJSONObject("49")
                .getJSONObject("common")
                .getJSONObject("OsrEnhancer")
                .getString("spec"),
        )
        assertNull(withFiAdded.optJSONObject("custom_fi_sr"))
    }

    @Test
    fun `applyPolicyToGameConfig trims excluded FI or SR policies and hdr variants without mutating stock`() {
        val stockFull = JSONObject(
            """{
                "custom_fi": {"high": {"49": {"60": {"OfrcEnhancer": {"spec": "11"}}}}},
                "custom_sr": {"high": {"49": {"common": {"DsrEnhancer": {"spec": "SR"}}}}},
                "custom_fi_sr": {"high": {"49": {"60": {"OfrcEnhancer": {"spec": "11"}, "DsrEnhancer": {"spec": "SR"}}}}},
                "custom_fi_hdr": {"high": {"49": {"60": {"OfrcEnhancer": {"spec": "11"}}}}},
                "custom_sr_hdr": {"high": {"49": {"common": {"DsrEnhancer": {"spec": "SR"}}}}},
                "custom_fi_sr_hdr": {"high": {"49": {"60": {"OfrcEnhancer": {"spec": "11"}}}}},
                "custom_hdr": {"high": {"49": {"common": {"HDREnhancer": {"spec": "ON"}}}}}
            }""",
        )
        val originalSnapshot = stockFull.toString()

        val excludeFi = CosaHyperGraphicPolicyBuilder.applyPolicyToGameConfig(
            stockConfig = stockFull,
            fiEnabled = false,
            srEnabled = true,
        )
        assertNotSame(stockFull, excludeFi)
        assertEquals(originalSnapshot, stockFull.toString())
        assertFalse(excludeFi.has("custom_fi"))
        assertFalse(excludeFi.has("custom_fi_sr"))
        assertFalse(excludeFi.has("custom_fi_hdr"))
        assertFalse(excludeFi.has("custom_fi_sr_hdr"))
        assertTrue(excludeFi.has("custom_sr"))
        assertTrue(excludeFi.has("custom_sr_hdr"))
        assertTrue(excludeFi.has("custom_hdr"))

        val excludeSr = CosaHyperGraphicPolicyBuilder.applyPolicyToGameConfig(
            stockConfig = stockFull,
            fiEnabled = true,
            srEnabled = false,
        )
        assertEquals(originalSnapshot, stockFull.toString())
        assertTrue(excludeSr.has("custom_fi"))
        assertTrue(excludeSr.has("custom_fi_hdr"))
        assertFalse(excludeSr.has("custom_sr"))
        assertFalse(excludeSr.has("custom_fi_sr"))
        assertFalse(excludeSr.has("custom_sr_hdr"))
        assertFalse(excludeSr.has("custom_fi_sr_hdr"))
        assertTrue(excludeSr.has("custom_hdr"))

        val excludeBoth = CosaHyperGraphicPolicyBuilder.applyPolicyToGameConfig(
            stockConfig = stockFull,
            fiEnabled = false,
            srEnabled = false,
        )
        assertEquals(originalSnapshot, stockFull.toString())
        assertFalse(excludeBoth.has("custom_fi"))
        assertFalse(excludeBoth.has("custom_sr"))
        assertFalse(excludeBoth.has("custom_fi_sr"))
        assertFalse(excludeBoth.has("custom_fi_hdr"))
        assertFalse(excludeBoth.has("custom_sr_hdr"))
        assertFalse(excludeBoth.has("custom_fi_sr_hdr"))
        assertTrue(excludeBoth.has("custom_hdr"))
    }
}
