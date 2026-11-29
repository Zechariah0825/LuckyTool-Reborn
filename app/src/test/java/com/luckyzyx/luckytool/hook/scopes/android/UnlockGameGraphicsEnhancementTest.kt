package com.luckyzyx.luckytool.hook.scopes.android

import android.app.Application
import com.luckyzyx.luckytool.hook.scopes.games.GameGraphicsWhitelistConfig
import com.luckyzyx.luckytool.hook.scopes.games.GameGraphicsWhitelistPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class UnlockGameGraphicsEnhancementTest {

    private companion object {
        const val BIT_EDR = 1
        const val BIT_COOLEX = 512
        const val BIT_OFRS = 4096
        const val OTHER_STOCK_BITS = BIT_EDR or BIT_COOLEX or BIT_OFRS

        const val RUS_COMMON_MEMC = "sys_coolex_gamedata_common_memc"
        const val RUS_COMMON_COLORX = "sys_coolex_gamedata_colorx_common_config"

        const val PKG_CUSTOM = "com.miHoYo.GenshinImpact"
        const val PKG_MLBB = "com.mobile.legends"
        const val PKG_MLBB_SUBPROC = "com.mobile.legends:UnityKillsMe"
    }

    @Test
    fun `adjustBaseCapability is a strict no-op in MODE_DEFAULT and on blank or null package names`() {
        val defaultConfig = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_DEFAULT,
            fiAddList = setOf(PKG_CUSTOM),
            fiExcludeList = setOf(PKG_MLBB),
            srAddList = setOf(PKG_CUSTOM),
            srExcludeList = setOf(PKG_MLBB),
        )
        assertEquals(
            0,
            UnlockGameGraphicsEnhancement.adjustBaseCapability(
                origCap = 0,
                packageName = PKG_CUSTOM,
                config = defaultConfig,
                eligibleInAllGames = true,
            ),
        )
        val stockCap = UnlockGameGraphicsEnhancement.CAP_SUPPORT_OFRC_2_0 or
            UnlockGameGraphicsEnhancement.CAP_SUPPORT_OSR_2_0 or
            BIT_COOLEX
        assertEquals(
            stockCap,
            UnlockGameGraphicsEnhancement.adjustBaseCapability(
                origCap = stockCap,
                packageName = PKG_MLBB,
                config = defaultConfig,
                eligibleInAllGames = true,
            ),
        )

        val allGamesConfig = GameGraphicsWhitelistConfig(mode = GameGraphicsWhitelistPolicy.MODE_ALL_GAMES)
        for (invalidPkg in listOf<String?>(null, "", "   ", ":subproc")) {
            assertEquals(
                BIT_COOLEX,
                UnlockGameGraphicsEnhancement.adjustBaseCapability(
                    origCap = BIT_COOLEX,
                    packageName = invalidPkg,
                    config = allGamesConfig,
                    eligibleInAllGames = true,
                ),
            )
        }
    }

    @Test
    fun `adjustBaseCapability injects independent OFRC_1_0 and OSR_1_0 bits in MODE_CUSTOM without altering stock higher tiers`() {
        val fiOnlyConfig = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
            fiAddList = setOf(PKG_CUSTOM),
        )
        assertEquals(
            UnlockGameGraphicsEnhancement.CAP_SUPPORT_OFRC_1_0,
            UnlockGameGraphicsEnhancement.adjustBaseCapability(
                origCap = 0,
                packageName = PKG_CUSTOM,
                config = fiOnlyConfig,
                eligibleInAllGames = false,
            ),
        )
        // Mode 1 must ignore eligibleInAllGames for unlisted packages.
        assertEquals(
            0,
            UnlockGameGraphicsEnhancement.adjustBaseCapability(
                origCap = 0,
                packageName = "com.example.unlisted",
                config = fiOnlyConfig,
                eligibleInAllGames = true,
            ),
        )

        val srOnlyConfig = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
            srAddList = setOf(PKG_CUSTOM),
        )
        assertEquals(
            OTHER_STOCK_BITS or UnlockGameGraphicsEnhancement.CAP_SUPPORT_OSR_1_0,
            UnlockGameGraphicsEnhancement.adjustBaseCapability(
                origCap = OTHER_STOCK_BITS,
                packageName = PKG_CUSTOM,
                config = srOnlyConfig,
                eligibleInAllGames = false,
            ),
        )

        val bothConfig = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
            fiAddList = setOf(PKG_CUSTOM, PKG_MLBB),
            srAddList = setOf(PKG_CUSTOM, PKG_MLBB),
        )
        assertEquals(
            UnlockGameGraphicsEnhancement.CAP_SUPPORT_OFRC_1_0 or UnlockGameGraphicsEnhancement.CAP_SUPPORT_OSR_1_0,
            UnlockGameGraphicsEnhancement.adjustBaseCapability(
                origCap = 0,
                packageName = PKG_CUSTOM,
                config = bothConfig,
                eligibleInAllGames = false,
            ),
        )
        // Subprocess names normalize to base package name.
        assertEquals(
            UnlockGameGraphicsEnhancement.CAP_SUPPORT_OFRC_1_0 or UnlockGameGraphicsEnhancement.CAP_SUPPORT_OSR_1_0,
            UnlockGameGraphicsEnhancement.adjustBaseCapability(
                origCap = 0,
                packageName = PKG_MLBB_SUBPROC,
                config = bothConfig,
                eligibleInAllGames = false,
            ),
        )

        // Stock OFRC_2_0 / OFRC_AI / OFRC_LIB and OSR_2_0 must be preserved verbatim (never OR in 1_0 bits).
        val stockV2 = UnlockGameGraphicsEnhancement.CAP_SUPPORT_OFRC_2_0 or
            UnlockGameGraphicsEnhancement.CAP_SUPPORT_OSR_2_0 or
            BIT_COOLEX
        assertEquals(
            stockV2,
            UnlockGameGraphicsEnhancement.adjustBaseCapability(
                origCap = stockV2,
                packageName = PKG_CUSTOM,
                config = bothConfig,
                eligibleInAllGames = true,
            ),
        )
        assertEquals(
            UnlockGameGraphicsEnhancement.CAP_SUPPORT_OFRC_AI or UnlockGameGraphicsEnhancement.CAP_SUPPORT_OSR_1_0,
            UnlockGameGraphicsEnhancement.adjustBaseCapability(
                origCap = UnlockGameGraphicsEnhancement.CAP_SUPPORT_OFRC_AI,
                packageName = PKG_CUSTOM,
                config = bothConfig,
                eligibleInAllGames = false,
            ),
        )
        assertEquals(
            UnlockGameGraphicsEnhancement.CAP_SUPPORT_OFRC_LIB or UnlockGameGraphicsEnhancement.CAP_SUPPORT_OSR_1_0,
            UnlockGameGraphicsEnhancement.adjustBaseCapability(
                origCap = UnlockGameGraphicsEnhancement.CAP_SUPPORT_OFRC_LIB,
                packageName = PKG_CUSTOM,
                config = bothConfig,
                eligibleInAllGames = false,
            ),
        )
    }

    @Test
    fun `adjustBaseCapability strips all excluded OFRC or OSR bits while preserving non-OFRC-OSR bits`() {
        val allBits = OTHER_STOCK_BITS or
            UnlockGameGraphicsEnhancement.CAP_MASK_OFRC or
            UnlockGameGraphicsEnhancement.CAP_MASK_OSR

        val excludeFi = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
            fiExcludeList = setOf(PKG_MLBB),
        )
        assertEquals(
            OTHER_STOCK_BITS or UnlockGameGraphicsEnhancement.CAP_MASK_OSR,
            UnlockGameGraphicsEnhancement.adjustBaseCapability(
                origCap = allBits,
                packageName = PKG_MLBB_SUBPROC,
                config = excludeFi,
                eligibleInAllGames = true,
            ),
        )

        val excludeSr = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
            srExcludeList = setOf(PKG_MLBB),
        )
        assertEquals(
            OTHER_STOCK_BITS or UnlockGameGraphicsEnhancement.CAP_MASK_OFRC,
            UnlockGameGraphicsEnhancement.adjustBaseCapability(
                origCap = allBits,
                packageName = PKG_MLBB,
                config = excludeSr,
                eligibleInAllGames = true,
            ),
        )

        val excludeBoth = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
            fiAddList = setOf(PKG_MLBB),
            fiExcludeList = setOf(PKG_MLBB),
            srAddList = setOf(PKG_MLBB),
            srExcludeList = setOf(PKG_MLBB),
        )
        assertEquals(
            OTHER_STOCK_BITS,
            UnlockGameGraphicsEnhancement.adjustBaseCapability(
                origCap = allBits,
                packageName = PKG_MLBB,
                config = excludeBoth,
                eligibleInAllGames = true,
            ),
        )
    }

    @Test
    fun `adjustBaseCapability handles MODE_ALL_GAMES eligibility, explicit overrides, and exclusions`() {
        val allGamesConfig = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_ALL_GAMES,
            fiAddList = setOf("com.example.forced"),
            fiExcludeList = setOf(PKG_MLBB),
            srExcludeList = setOf(PKG_CUSTOM),
        )

        // Eligible game with no stock bits gets OFRC_1_0 | OSR_1_0.
        assertEquals(
            UnlockGameGraphicsEnhancement.CAP_SUPPORT_OFRC_1_0 or UnlockGameGraphicsEnhancement.CAP_SUPPORT_OSR_1_0,
            UnlockGameGraphicsEnhancement.adjustBaseCapability(
                origCap = 0,
                packageName = "com.example.anygame",
                config = allGamesConfig,
                eligibleInAllGames = true,
            ),
        )

        // Ineligible non-game stays untouched unless explicitly added.
        assertEquals(
            0,
            UnlockGameGraphicsEnhancement.adjustBaseCapability(
                origCap = 0,
                packageName = "com.example.notgame",
                config = allGamesConfig,
                eligibleInAllGames = false,
            ),
        )
        assertEquals(
            UnlockGameGraphicsEnhancement.CAP_SUPPORT_OFRC_1_0,
            UnlockGameGraphicsEnhancement.adjustBaseCapability(
                origCap = 0,
                packageName = "com.example.forced",
                config = allGamesConfig,
                eligibleInAllGames = false,
            ),
        )

        // Explicit FI exclusion strips stock OFRC while Mode 2 still enables SR.
        assertEquals(
            UnlockGameGraphicsEnhancement.CAP_SUPPORT_OSR_1_0 or BIT_COOLEX,
            UnlockGameGraphicsEnhancement.adjustBaseCapability(
                origCap = UnlockGameGraphicsEnhancement.CAP_SUPPORT_OFRC_2_0 or BIT_COOLEX,
                packageName = PKG_MLBB,
                config = allGamesConfig,
                eligibleInAllGames = true,
            ),
        )

        // Explicit SR exclusion strips stock OSR while Mode 2 keeps stock OFRC_2_0.
        assertEquals(
            UnlockGameGraphicsEnhancement.CAP_SUPPORT_OFRC_2_0,
            UnlockGameGraphicsEnhancement.adjustBaseCapability(
                origCap = UnlockGameGraphicsEnhancement.CAP_SUPPORT_OFRC_2_0 or
                    UnlockGameGraphicsEnhancement.CAP_SUPPORT_OSR_2_0,
                packageName = PKG_CUSTOM,
                config = allGamesConfig,
                eligibleInAllGames = true,
            ),
        )
    }

    @Test
    fun `shouldUnlockCommonRusFile gates strictly on common ColorX RUS files and feature policy`() {
        val defaultConfig = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_DEFAULT,
            fiAddList = setOf(PKG_CUSTOM),
        )
        assertFalse(
            UnlockGameGraphicsEnhancement.shouldUnlockCommonRusFile(
                rusName = RUS_COMMON_MEMC,
                packageName = PKG_CUSTOM,
                stockEnabled = false,
                config = defaultConfig,
                eligibleInAllGames = true,
            ),
        )
        assertTrue(
            UnlockGameGraphicsEnhancement.shouldUnlockCommonRusFile(
                rusName = "sys_custom_rus",
                packageName = PKG_CUSTOM,
                stockEnabled = true,
                config = defaultConfig,
                eligibleInAllGames = false,
            ),
        )

        val customConfig = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
            fiAddList = setOf(PKG_CUSTOM),
            srAddList = setOf(PKG_MLBB),
        )
        // Stock true always passes through.
        assertTrue(
            UnlockGameGraphicsEnhancement.shouldUnlockCommonRusFile(
                rusName = "sys_other_rus",
                packageName = "com.example.unlisted",
                stockEnabled = true,
                config = customConfig,
                eligibleInAllGames = false,
            ),
        )
        // Non-common or null RUS files are never unlocked.
        for (nonCommon in listOf<String?>(null, "", "sys_coolex_gamedata_custom_game")) {
            assertFalse(
                UnlockGameGraphicsEnhancement.shouldUnlockCommonRusFile(
                    rusName = nonCommon,
                    packageName = PKG_CUSTOM,
                    stockEnabled = false,
                    config = customConfig,
                    eligibleInAllGames = true,
                ),
            )
        }
        // Both common RUS files unlock for FI-only or SR-only added packages (including :process).
        for (rusFile in listOf(RUS_COMMON_MEMC, RUS_COMMON_COLORX)) {
            assertTrue(
                UnlockGameGraphicsEnhancement.shouldUnlockCommonRusFile(
                    rusName = rusFile,
                    packageName = PKG_CUSTOM,
                    stockEnabled = false,
                    config = customConfig,
                    eligibleInAllGames = false,
                ),
            )
            assertTrue(
                UnlockGameGraphicsEnhancement.shouldUnlockCommonRusFile(
                    rusName = rusFile,
                    packageName = PKG_MLBB_SUBPROC,
                    stockEnabled = false,
                    config = customConfig,
                    eligibleInAllGames = false,
                ),
            )
            assertFalse(
                UnlockGameGraphicsEnhancement.shouldUnlockCommonRusFile(
                    rusName = rusFile,
                    packageName = "com.example.unlisted",
                    stockEnabled = false,
                    config = customConfig,
                    eligibleInAllGames = true,
                ),
            )
        }

        // Mode 2: unlocks for eligible game unless both FI and SR are excluded; respects ineligibility.
        val allGamesConfig = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_ALL_GAMES,
            fiExcludeList = setOf(PKG_MLBB, PKG_CUSTOM),
            srExcludeList = setOf(PKG_MLBB),
        )
        assertTrue(
            UnlockGameGraphicsEnhancement.shouldUnlockCommonRusFile(
                rusName = RUS_COMMON_MEMC,
                packageName = "com.example.anygame",
                stockEnabled = false,
                config = allGamesConfig,
                eligibleInAllGames = true,
            ),
        )
        // Only FI excluded -> SR still enabled in Mode 2, so common RUS stays unlocked.
        assertTrue(
            UnlockGameGraphicsEnhancement.shouldUnlockCommonRusFile(
                rusName = RUS_COMMON_COLORX,
                packageName = PKG_CUSTOM,
                stockEnabled = false,
                config = allGamesConfig,
                eligibleInAllGames = true,
            ),
        )
        // Both FI and SR excluded -> common RUS stays false.
        assertFalse(
            UnlockGameGraphicsEnhancement.shouldUnlockCommonRusFile(
                rusName = RUS_COMMON_MEMC,
                packageName = PKG_MLBB,
                stockEnabled = false,
                config = allGamesConfig,
                eligibleInAllGames = true,
            ),
        )
        // Ineligible in Mode 2 -> stays false.
        assertFalse(
            UnlockGameGraphicsEnhancement.shouldUnlockCommonRusFile(
                rusName = RUS_COMMON_MEMC,
                packageName = "com.example.notgame",
                stockEnabled = false,
                config = allGamesConfig,
                eligibleInAllGames = false,
            ),
        )
    }

    @Test
    fun `shouldSuppressLayerPathForExclusion requires enabled mode, no other stock features, and dual exclusion`() {
        val defaultBothExcluded = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_DEFAULT,
            fiExcludeList = setOf(PKG_MLBB),
            srExcludeList = setOf(PKG_MLBB),
        )
        assertFalse(
            UnlockGameGraphicsEnhancement.shouldSuppressLayerPathForExclusion(
                packageName = PKG_MLBB,
                hasOtherStockCapability = false,
                config = defaultBothExcluded,
            ),
        )

        val customBothExcluded = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
            fiExcludeList = setOf(PKG_MLBB),
            srExcludeList = setOf(PKG_MLBB),
        )
        // Other stock ColorX capability present -> do NOT suppress ColorX layer loading.
        assertFalse(
            UnlockGameGraphicsEnhancement.shouldSuppressLayerPathForExclusion(
                packageName = PKG_MLBB,
                hasOtherStockCapability = true,
                config = customBothExcluded,
            ),
        )
        // No other stock capability + both FI and SR excluded -> suppress (including :process).
        assertTrue(
            UnlockGameGraphicsEnhancement.shouldSuppressLayerPathForExclusion(
                packageName = PKG_MLBB,
                hasOtherStockCapability = false,
                config = customBothExcluded,
            ),
        )
        assertTrue(
            UnlockGameGraphicsEnhancement.shouldSuppressLayerPathForExclusion(
                packageName = PKG_MLBB_SUBPROC,
                hasOtherStockCapability = false,
                config = customBothExcluded,
            ),
        )
        // Blank/null package name never suppresses.
        assertFalse(
            UnlockGameGraphicsEnhancement.shouldSuppressLayerPathForExclusion(
                packageName = null,
                hasOtherStockCapability = false,
                config = customBothExcluded,
            ),
        )
        assertFalse(
            UnlockGameGraphicsEnhancement.shouldSuppressLayerPathForExclusion(
                packageName = "   ",
                hasOtherStockCapability = false,
                config = customBothExcluded,
            ),
        )

        // Partial exclusions (FI-only or SR-only) must NOT suppress ColorX layer loading.
        val fiOnlyExcluded = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_ALL_GAMES,
            fiExcludeList = setOf(PKG_MLBB),
        )
        val srOnlyExcluded = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_ALL_GAMES,
            srExcludeList = setOf(PKG_MLBB),
        )
        assertFalse(
            UnlockGameGraphicsEnhancement.shouldSuppressLayerPathForExclusion(
                packageName = PKG_MLBB,
                hasOtherStockCapability = false,
                config = fiOnlyExcluded,
            ),
        )
        assertFalse(
            UnlockGameGraphicsEnhancement.shouldSuppressLayerPathForExclusion(
                packageName = PKG_MLBB,
                hasOtherStockCapability = false,
                config = srOnlyExcluded,
            ),
        )

        val allGamesBothExcluded = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_ALL_GAMES,
            fiExcludeList = setOf(PKG_MLBB),
            srExcludeList = setOf(PKG_MLBB),
        )
        assertTrue(
            UnlockGameGraphicsEnhancement.shouldSuppressLayerPathForExclusion(
                packageName = PKG_MLBB_SUBPROC,
                hasOtherStockCapability = false,
                config = allGamesBothExcluded,
            ),
        )
    }

    @Test
    fun `resolveDsrPkgConfig preserves valid stock integers, safely handles malformed values, and falls back to command 4`() {
        val defaultConfig = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_DEFAULT,
            srAddList = setOf(PKG_CUSTOM),
        )
        // Stock valid integers are preserved across all modes (including whitespace trim).
        assertEquals(
            4,
            UnlockGameGraphicsEnhancement.resolveDsrPkgConfig(
                stockValue = "4",
                packageName = PKG_MLBB,
                config = defaultConfig,
                eligibleInAllGames = false,
            ),
        )
        assertEquals(
            3,
            UnlockGameGraphicsEnhancement.resolveDsrPkgConfig(
                stockValue = " 3 ",
                packageName = PKG_MLBB,
                config = defaultConfig,
                eligibleInAllGames = false,
            ),
        )
        // Missing or malformed stock value in Mode 0 returns null without throwing.
        for (missingOrBad in listOf<String?>(null, "", "   ", "abc", "4.5")) {
            assertNull(
                UnlockGameGraphicsEnhancement.resolveDsrPkgConfig(
                    stockValue = missingOrBad,
                    packageName = PKG_CUSTOM,
                    config = defaultConfig,
                    eligibleInAllGames = true,
                ),
            )
        }

        val customConfig = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
            fiAddList = setOf("com.example.fionly"),
            srAddList = setOf(PKG_CUSTOM, PKG_MLBB),
            srExcludeList = setOf("com.example.srexcluded"),
        )
        assertEquals(
            UnlockGameGraphicsEnhancement.DEFAULT_DSR_COMMAND,
            UnlockGameGraphicsEnhancement.resolveDsrPkgConfig(
                stockValue = null,
                packageName = PKG_CUSTOM,
                config = customConfig,
                eligibleInAllGames = false,
            ),
        )
        // :process normalization and malformed stock value fallback to DEFAULT_DSR_COMMAND.
        assertEquals(
            UnlockGameGraphicsEnhancement.DEFAULT_DSR_COMMAND,
            UnlockGameGraphicsEnhancement.resolveDsrPkgConfig(
                stockValue = "not_an_int",
                packageName = PKG_MLBB_SUBPROC,
                config = customConfig,
                eligibleInAllGames = false,
            ),
        )
        // FI-only add does NOT enable DSR command fallback.
        assertNull(
            UnlockGameGraphicsEnhancement.resolveDsrPkgConfig(
                stockValue = null,
                packageName = "com.example.fionly",
                config = customConfig,
                eligibleInAllGames = true,
            ),
        )
        // SR-excluded returns null when stock value is absent.
        assertNull(
            UnlockGameGraphicsEnhancement.resolveDsrPkgConfig(
                stockValue = null,
                packageName = "com.example.srexcluded",
                config = customConfig,
                eligibleInAllGames = true,
            ),
        )
        // Existing stock integer is still returned as-is (gating happens in getDsrCapability).
        assertEquals(
            2,
            UnlockGameGraphicsEnhancement.resolveDsrPkgConfig(
                stockValue = "2",
                packageName = "com.example.srexcluded",
                config = customConfig,
                eligibleInAllGames = false,
            ),
        )

        val allGamesConfig = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_ALL_GAMES,
            fiExcludeList = setOf(PKG_CUSTOM),
            srAddList = setOf("com.example.forcedsr"),
            srExcludeList = setOf(PKG_MLBB),
        )
        assertEquals(
            UnlockGameGraphicsEnhancement.DEFAULT_DSR_COMMAND,
            UnlockGameGraphicsEnhancement.resolveDsrPkgConfig(
                stockValue = null,
                packageName = PKG_CUSTOM,
                config = allGamesConfig,
                eligibleInAllGames = true,
            ),
        )
        assertNull(
            UnlockGameGraphicsEnhancement.resolveDsrPkgConfig(
                stockValue = null,
                packageName = PKG_MLBB,
                config = allGamesConfig,
                eligibleInAllGames = true,
            ),
        )
        assertNull(
            UnlockGameGraphicsEnhancement.resolveDsrPkgConfig(
                stockValue = null,
                packageName = "com.example.notgame",
                config = allGamesConfig,
                eligibleInAllGames = false,
            ),
        )
        assertEquals(
            UnlockGameGraphicsEnhancement.DEFAULT_DSR_COMMAND,
            UnlockGameGraphicsEnhancement.resolveDsrPkgConfig(
                stockValue = "",
                packageName = "com.example.forcedsr",
                config = allGamesConfig,
                eligibleInAllGames = false,
            ),
        )
    }
}
