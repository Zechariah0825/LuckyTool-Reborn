package com.luckyzyx.luckytool.hook.scopes.android

import android.app.Application
import com.luckyzyx.luckytool.hook.scopes.games.GameGraphicsWhitelistConfig
import com.luckyzyx.luckytool.hook.scopes.games.GameGraphicsWhitelistPolicy
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class UnlockGameGraphicsEnhancementTest {

    private companion object {
        const val BIT_EDR = 1
        const val BIT_COOLEX = 512
        const val BIT_OFRS = 4096
        const val OTHER_STOCK_BITS = BIT_EDR or BIT_COOLEX or BIT_OFRS

        const val RUS_COMMON_MEMC = "sys_coolex_gamedata_common_memc"
        const val RUS_COMMON_VULKAN_MEMC = "sys_coolex_gamedata_common_vulkan_memc"
        const val RUS_COMMON_OSR2D = "sys_coolex_gamedata_common_osr2d"
        const val RUS_COMMON_COLORX = "sys_coolex_gamedata_colorx_common_config"

        const val PKG_CUSTOM = "com.miHoYo.GenshinImpact"
        const val PKG_MLBB = "com.mobile.legends"
        const val PKG_MLBB_SUBPROC = "com.mobile.legends:UnityKillsMe"
        const val PKG_NON_INI = "jp.co.craftegg.band"
        const val PKG_NON_INI_SUBPROC = "jp.co.craftegg.band:render"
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

    @Test
    fun `isStockColorxIniPackage matches all 99 normalized packages from the 100 stock INI sections`() {
        assertEquals(99, UnlockGameGraphicsEnhancement.STOCK_COLORX_INI_PACKAGES.size)

        for (iniPkg in listOf(
            PKG_CUSTOM,
            PKG_MLBB,
            PKG_MLBB_SUBPROC,
            "com.kurogame.wutheringwaves.global",
            "com.HoYoverse.hkrpgoversea",
            "com.tencent.tmgp.dnf",
            "com.tencent.tmgp.pubgmhd",
            "com.dts.freefiremax",
            "com.oplus.jedi.replay",
            "nn4.nearme.gamecenter",
        )) {
            assertTrue("Expected INI package: $iniPkg", UnlockGameGraphicsEnhancement.isStockColorxIniPackage(iniPkg))
        }

        for (nonIni in listOf<String?>(
            null,
            "",
            "   ",
            ":subproc",
            PKG_NON_INI,
            PKG_NON_INI_SUBPROC,
            "com.example.indiegame",
        )) {
            assertFalse(
                "Expected non-INI package: $nonIni",
                UnlockGameGraphicsEnhancement.isStockColorxIniPackage(nonIni),
            )
        }
    }

    @Test
    fun `selectColorxLoaderTarget preserves stock ColorX for INI games and routes non-INI whitelisted games to shim`() {
        val defaultConfig = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_DEFAULT,
            fiAddList = setOf(PKG_CUSTOM, PKG_NON_INI),
        )
        assertEquals(
            UnlockGameGraphicsEnhancement.ColorxLoaderTarget.NONE,
            UnlockGameGraphicsEnhancement.selectColorxLoaderTarget(
                packageName = PKG_NON_INI,
                existingPath = null,
                stockFiEnabled = false,
                stockSrEnabled = false,
                config = defaultConfig,
                eligibleInAllGames = true,
            ),
        )

        val customConfig = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
            fiAddList = setOf(PKG_CUSTOM, PKG_NON_INI),
            srAddList = setOf(PKG_MLBB, "com.example.sronly"),
            fiExcludeList = setOf("com.example.excluded"),
            srExcludeList = setOf("com.example.excluded"),
        )
        // Existing non-empty stock path is never replaced.
        assertEquals(
            UnlockGameGraphicsEnhancement.ColorxLoaderTarget.NONE,
            UnlockGameGraphicsEnhancement.selectColorxLoaderTarget(
                packageName = PKG_NON_INI,
                existingPath = "/product/app/Colorx/Colorx.apk!/lib/arm64-v8a",
                stockFiEnabled = false,
                stockSrEnabled = false,
                config = customConfig,
                eligibleInAllGames = false,
            ),
        )
        // Blank/invalid package names always return NONE.
        for (badPkg in listOf<String?>(null, "", "   ", ":sub")) {
            assertEquals(
                UnlockGameGraphicsEnhancement.ColorxLoaderTarget.NONE,
                UnlockGameGraphicsEnhancement.selectColorxLoaderTarget(
                    packageName = badPkg,
                    existingPath = null,
                    stockFiEnabled = false,
                    stockSrEnabled = false,
                    config = customConfig,
                    eligibleInAllGames = true,
                ),
            )
        }
        // INI-native games (FI-added or SR-added, including :process) keep STOCK Colorx.apk.
        assertEquals(
            UnlockGameGraphicsEnhancement.ColorxLoaderTarget.STOCK,
            UnlockGameGraphicsEnhancement.selectColorxLoaderTarget(
                packageName = PKG_CUSTOM,
                existingPath = null,
                stockFiEnabled = false,
                stockSrEnabled = false,
                config = customConfig,
                eligibleInAllGames = false,
            ),
        )
        assertEquals(
            UnlockGameGraphicsEnhancement.ColorxLoaderTarget.STOCK,
            UnlockGameGraphicsEnhancement.selectColorxLoaderTarget(
                packageName = PKG_MLBB_SUBPROC,
                existingPath = "",
                stockFiEnabled = false,
                stockSrEnabled = false,
                config = customConfig,
                eligibleInAllGames = false,
            ),
        )
        // Non-INI games (FI-only or SR-only, including :process) route to SHIM.
        assertEquals(
            UnlockGameGraphicsEnhancement.ColorxLoaderTarget.SHIM,
            UnlockGameGraphicsEnhancement.selectColorxLoaderTarget(
                packageName = PKG_NON_INI,
                existingPath = null,
                stockFiEnabled = false,
                stockSrEnabled = false,
                config = customConfig,
                eligibleInAllGames = false,
            ),
        )
        assertEquals(
            UnlockGameGraphicsEnhancement.ColorxLoaderTarget.SHIM,
            UnlockGameGraphicsEnhancement.selectColorxLoaderTarget(
                packageName = PKG_NON_INI_SUBPROC,
                existingPath = "",
                stockFiEnabled = false,
                stockSrEnabled = false,
                config = customConfig,
                eligibleInAllGames = false,
            ),
        )
        assertEquals(
            UnlockGameGraphicsEnhancement.ColorxLoaderTarget.SHIM,
            UnlockGameGraphicsEnhancement.selectColorxLoaderTarget(
                packageName = "com.example.sronly",
                existingPath = null,
                stockFiEnabled = false,
                stockSrEnabled = false,
                config = customConfig,
                eligibleInAllGames = false,
            ),
        )
        // Unlisted / excluded packages return NONE.
        assertEquals(
            UnlockGameGraphicsEnhancement.ColorxLoaderTarget.NONE,
            UnlockGameGraphicsEnhancement.selectColorxLoaderTarget(
                packageName = "com.example.unlisted",
                existingPath = null,
                stockFiEnabled = false,
                stockSrEnabled = false,
                config = customConfig,
                eligibleInAllGames = true,
            ),
        )
        assertEquals(
            UnlockGameGraphicsEnhancement.ColorxLoaderTarget.NONE,
            UnlockGameGraphicsEnhancement.selectColorxLoaderTarget(
                packageName = "com.example.excluded",
                existingPath = null,
                stockFiEnabled = true,
                stockSrEnabled = true,
                config = customConfig,
                eligibleInAllGames = true,
            ),
        )

        // MODE_ALL_GAMES routes eligible INI games to STOCK and eligible non-INI games to SHIM.
        val allGamesConfig = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_ALL_GAMES,
            fiExcludeList = setOf("com.example.excluded"),
            srExcludeList = setOf("com.example.excluded"),
        )
        assertEquals(
            UnlockGameGraphicsEnhancement.ColorxLoaderTarget.STOCK,
            UnlockGameGraphicsEnhancement.selectColorxLoaderTarget(
                packageName = "com.kurogame.wutheringwaves.global",
                existingPath = null,
                stockFiEnabled = false,
                stockSrEnabled = false,
                config = allGamesConfig,
                eligibleInAllGames = true,
            ),
        )
        assertEquals(
            UnlockGameGraphicsEnhancement.ColorxLoaderTarget.SHIM,
            UnlockGameGraphicsEnhancement.selectColorxLoaderTarget(
                packageName = PKG_NON_INI,
                existingPath = null,
                stockFiEnabled = false,
                stockSrEnabled = false,
                config = allGamesConfig,
                eligibleInAllGames = true,
            ),
        )
        assertEquals(
            UnlockGameGraphicsEnhancement.ColorxLoaderTarget.NONE,
            UnlockGameGraphicsEnhancement.selectColorxLoaderTarget(
                packageName = PKG_NON_INI,
                existingPath = null,
                stockFiEnabled = false,
                stockSrEnabled = false,
                config = allGamesConfig,
                eligibleInAllGames = false,
            ),
        )
        assertEquals(
            UnlockGameGraphicsEnhancement.ColorxLoaderTarget.NONE,
            UnlockGameGraphicsEnhancement.selectColorxLoaderTarget(
                packageName = "com.example.excluded",
                existingPath = null,
                stockFiEnabled = false,
                stockSrEnabled = false,
                config = allGamesConfig,
                eligibleInAllGames = true,
            ),
        )
    }

    @Test
    fun `isWildcardMemcRusFile and shouldUnlockCommonRusFile match GLES and Vulkan MEMC RUS keys accurately`() {
        for (validKey in listOf(
            RUS_COMMON_MEMC,
            RUS_COMMON_VULKAN_MEMC,
            "sys_coolex_gamedata_${PKG_NON_INI}_memc",
            "sys_coolex_gamedata_${PKG_NON_INI}_vulkan_memc",
            "sys_coolex_gamedata_com.tencent.tmgp.dnf_memc",
            "sys_coolex_gamedata_com.tencent.tmgp.pubgmhd_vulkan_memc",
        )) {
            assertTrue("Expected wildcard MEMC key: $validKey", UnlockGameGraphicsEnhancement.isWildcardMemcRusFile(validKey))
        }

        for (invalidKey in listOf<String?>(
            null,
            "",
            "sys_coolex_gamedata_custom_game",
            "sys_coolex_gamedata__memc",
            "sys_coolex_gamedata__vulkan_memc",
            "sys_coolex_gamedata_memc",
            "sys_coolex_gamedata_vulkan_memc",
            RUS_COMMON_OSR2D,
            RUS_COMMON_COLORX,
        )) {
            assertFalse("Expected non-wildcard key: $invalidKey", UnlockGameGraphicsEnhancement.isWildcardMemcRusFile(invalidKey))
        }

        val customConfig = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
            fiAddList = setOf(PKG_CUSTOM, PKG_NON_INI),
        )
        // Common Vulkan MEMC and OSR2D RUS files unlock for enabled packages.
        for (rusFile in listOf(RUS_COMMON_VULKAN_MEMC, RUS_COMMON_OSR2D)) {
            assertTrue(
                UnlockGameGraphicsEnhancement.shouldUnlockCommonRusFile(
                    rusName = rusFile,
                    packageName = PKG_NON_INI,
                    stockEnabled = false,
                    config = customConfig,
                    eligibleInAllGames = false,
                ),
            )
            assertTrue(
                UnlockGameGraphicsEnhancement.shouldUnlockCommonRusFile(
                    rusName = rusFile,
                    packageName = PKG_CUSTOM,
                    stockEnabled = false,
                    config = customConfig,
                    eligibleInAllGames = false,
                ),
            )
        }
        // Per-game MEMC RUS files unlock for non-INI whitelisted packages, not INI-native packages.
        assertTrue(
            UnlockGameGraphicsEnhancement.shouldUnlockCommonRusFile(
                rusName = "sys_coolex_gamedata_${PKG_NON_INI}_memc",
                packageName = PKG_NON_INI,
                stockEnabled = false,
                config = customConfig,
                eligibleInAllGames = false,
            ),
        )
        assertFalse(
            UnlockGameGraphicsEnhancement.shouldUnlockCommonRusFile(
                rusName = "sys_coolex_gamedata_${PKG_CUSTOM}_memc",
                packageName = PKG_CUSTOM,
                stockEnabled = false,
                config = customConfig,
                eligibleInAllGames = false,
            ),
        )
    }

    @Test
    fun `buildWildcardMemcRusJson and resolveWildcardRusFileContent produce valid reversed-Base64 ColorX RUS payloads`() {
        fun decodePayload(encoded: String): JSONObject {
            val decodedBytes = Base64.getDecoder().decode(encoded.reversed())
            return JSONObject(String(decodedBytes, Charsets.UTF_8))
        }

        val customConfig = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
            fiAddList = setOf(PKG_CUSTOM, PKG_NON_INI),
            srAddList = setOf("com.example.sronly"),
        )

        // GLES common_memc preserves stock Memc2D/ofme base fields + wildcard overrides.
        val glesEncoded = UnlockGameGraphicsEnhancement.resolveWildcardRusFileContent(
            pkgName = PKG_NON_INI,
            rusName = RUS_COMMON_MEMC,
            innerVer = 26_004_021L,
            config = customConfig,
            eligibleInAllGames = false,
        )
        assertNotNull(glesEncoded)
        val glesRoot = decodePayload(glesEncoded!!)
        assertEquals(UnlockGameGraphicsEnhancement.WILDCARD_RUS_VERSION, glesRoot.getString("version"))
        val glesDefault = glesRoot.getJSONObject("default")
        assertEquals("Memc2D", glesDefault.getString("render"))
        assertEquals("ofme", glesDefault.getString("algo"))
        assertEquals("0x8051", glesDefault.getString("fbo_format"))
        assertTrue(glesDefault.getBoolean("enable"))
        assertTrue(glesDefault.getBoolean("run"))
        assertTrue(glesDefault.getBoolean("is_inter"))
        assertEquals(".*", glesDefault.getString("thread_name"))
        assertTrue(glesDefault.getBoolean("use_regex_match"))
        assertTrue(glesDefault.getBoolean("enable_memc_all_scene"))
        val glesScenes = glesDefault.getJSONObject("scenes")
        assertEquals("label_exact", glesScenes.getString("type"))
        assertEquals(0, glesScenes.getJSONArray("white_list").length())
        assertEquals(0, glesScenes.getJSONArray("black_list").length())

        // Vulkan common_vulkan_memc preserves stock Ofrc2D base fields + wildcard overrides.
        val vkEncoded = UnlockGameGraphicsEnhancement.resolveWildcardRusFileContent(
            pkgName = PKG_NON_INI_SUBPROC,
            rusName = RUS_COMMON_VULKAN_MEMC,
            innerVer = 26_004_021L,
            config = customConfig,
            eligibleInAllGames = false,
        )
        assertNotNull(vkEncoded)
        val vkRoot = decodePayload(vkEncoded!!)
        assertEquals(UnlockGameGraphicsEnhancement.WILDCARD_RUS_VERSION, vkRoot.getString("version"))
        val vkDefault = vkRoot.getJSONObject("default")
        assertEquals("Ofrc2D", vkDefault.getString("algo"))
        assertTrue(vkDefault.getBoolean("enable"))
        assertTrue(vkDefault.getBoolean("run"))
        assertTrue(vkDefault.getBoolean("is_inter"))
        assertEquals(".*", vkDefault.getString("thread_name"))
        assertTrue(vkDefault.getBoolean("use_regex_match"))
        assertTrue(vkDefault.getBoolean("enable_memc_all_scene"))
        assertFalse(vkDefault.getBoolean("enable_vertex_count_judge"))
        val vkScenes = vkDefault.getJSONObject("scenes")
        assertEquals("label_exact", vkScenes.getString("type"))
        assertEquals(0, vkScenes.getJSONArray("white_list").length())
        assertEquals(0, vkScenes.getJSONArray("black_list").length())

        // Per-game Vulkan MEMC overlay JSON also decodes cleanly.
        val perGameVkEncoded = UnlockGameGraphicsEnhancement.resolveWildcardRusFileContent(
            pkgName = "com.example.sronly",
            rusName = "sys_coolex_gamedata_com.example.sronly_vulkan_memc",
            innerVer = 0L,
            config = customConfig,
            eligibleInAllGames = false,
        )
        assertNotNull(perGameVkEncoded)
        val perGameVkDefault = decodePayload(perGameVkEncoded!!).getJSONObject("default")
        assertEquals(".*", perGameVkDefault.getString("thread_name"))
        assertTrue(perGameVkDefault.getBoolean("enable_memc_all_scene"))
        assertFalse(perGameVkDefault.getBoolean("enable_vertex_count_judge"))

        // Guard rails: never override INI-native games, MODE_DEFAULT, newer versions, non-MEMC keys, or unlisted apps.
        assertNull(
            UnlockGameGraphicsEnhancement.resolveWildcardRusFileContent(
                pkgName = PKG_CUSTOM,
                rusName = RUS_COMMON_MEMC,
                innerVer = 0L,
                config = customConfig,
                eligibleInAllGames = true,
            ),
        )
        assertNull(
            UnlockGameGraphicsEnhancement.resolveWildcardRusFileContent(
                pkgName = PKG_NON_INI,
                rusName = RUS_COMMON_MEMC,
                innerVer = 0L,
                config = GameGraphicsWhitelistConfig(mode = GameGraphicsWhitelistPolicy.MODE_DEFAULT),
                eligibleInAllGames = true,
            ),
        )
        assertNull(
            UnlockGameGraphicsEnhancement.resolveWildcardRusFileContent(
                pkgName = PKG_NON_INI,
                rusName = RUS_COMMON_MEMC,
                innerVer = UnlockGameGraphicsEnhancement.WILDCARD_RUS_INNER_VERSION,
                config = customConfig,
                eligibleInAllGames = false,
            ),
        )
        assertNull(
            UnlockGameGraphicsEnhancement.resolveWildcardRusFileContent(
                pkgName = PKG_NON_INI,
                rusName = RUS_COMMON_OSR2D,
                innerVer = 0L,
                config = customConfig,
                eligibleInAllGames = false,
            ),
        )
        assertNull(
            UnlockGameGraphicsEnhancement.resolveWildcardRusFileContent(
                pkgName = "com.example.unlisted",
                rusName = RUS_COMMON_MEMC,
                innerVer = 0L,
                config = customConfig,
                eligibleInAllGames = true,
            ),
        )

        // MODE_ALL_GAMES enables wildcard RUS for eligible non-INI games only.
        val allGamesConfig = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_ALL_GAMES,
            fiExcludeList = setOf("com.example.excluded"),
            srExcludeList = setOf("com.example.excluded"),
        )
        assertNotNull(
            UnlockGameGraphicsEnhancement.resolveWildcardRusFileContent(
                pkgName = PKG_NON_INI,
                rusName = RUS_COMMON_MEMC,
                innerVer = 26_004_021L,
                config = allGamesConfig,
                eligibleInAllGames = true,
            ),
        )
        assertNull(
            UnlockGameGraphicsEnhancement.resolveWildcardRusFileContent(
                pkgName = PKG_NON_INI,
                rusName = RUS_COMMON_MEMC,
                innerVer = 26_004_021L,
                config = allGamesConfig,
                eligibleInAllGames = false,
            ),
        )
        assertNull(
            UnlockGameGraphicsEnhancement.resolveWildcardRusFileContent(
                pkgName = "com.example.excluded",
                rusName = RUS_COMMON_MEMC,
                innerVer = 26_004_021L,
                config = allGamesConfig,
                eligibleInAllGames = true,
            ),
        )
    }

    @Test
    fun `resolveColorxPackageCandidates prefers com oplus colorx on API 36+ and RUS package on older APIs`() {
        assertEquals(
            listOf("com.oplus.colorx", "com.oppo.colorx"),
            UnlockGameGraphicsEnhancement.resolveColorxPackageCandidates(
                rusPackageName = "com.oppo.colorx",
                sdkInt = 36,
            ),
        )
        assertEquals(
            listOf("com.oplus.colorx", "com.oppo.colorx"),
            UnlockGameGraphicsEnhancement.resolveColorxPackageCandidates(
                rusPackageName = "com.oppo.colorx",
                sdkInt = 37,
            ),
        )
        assertEquals(
            listOf("com.oplus.colorx"),
            UnlockGameGraphicsEnhancement.resolveColorxPackageCandidates(
                rusPackageName = "com.oplus.colorx",
                sdkInt = 36,
            ),
        )
        assertEquals(
            listOf("com.oplus.colorx"),
            UnlockGameGraphicsEnhancement.resolveColorxPackageCandidates(
                rusPackageName = "   ",
                sdkInt = 36,
            ),
        )
        assertEquals(
            listOf("com.oppo.colorx", "com.oplus.colorx"),
            UnlockGameGraphicsEnhancement.resolveColorxPackageCandidates(
                rusPackageName = "com.oppo.colorx",
                sdkInt = 35,
            ),
        )
        assertEquals(
            listOf("com.oplus.colorx"),
            UnlockGameGraphicsEnhancement.resolveColorxPackageCandidates(
                rusPackageName = null,
                sdkInt = 34,
            ),
        )
    }

    @Test
    fun `buildWildcardColorxCommonConfigJson and resolveWildcardRusFileContent relax yjwujian Vulkan thread filter`() {
        fun decodePayload(encoded: String): JSONObject {
            val decodedBytes = Base64.getDecoder().decode(encoded.reversed())
            return JSONObject(String(decodedBytes, Charsets.UTF_8))
        }

        val customConfig = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
            fiAddList = setOf(PKG_CUSTOM, PKG_NON_INI),
        )

        val encoded = UnlockGameGraphicsEnhancement.resolveWildcardRusFileContent(
            pkgName = PKG_NON_INI,
            rusName = RUS_COMMON_COLORX,
            innerVer = 26_009_010L,
            config = customConfig,
            eligibleInAllGames = false,
        )
        assertNotNull(encoded)
        val root = decodePayload(encoded!!)
        assertEquals(UnlockGameGraphicsEnhancement.WILDCARD_RUS_VERSION, root.getString("version"))
        assertTrue(root.getJSONObject("gles").getJSONObject("edr").getBoolean("cmdTransByWs"))
        val vulkan = root.getJSONObject("vulkan")
        val oemize = vulkan.getJSONObject("oemize")
        assertTrue(oemize.getBoolean("QCOM"))
        assertTrue(oemize.getBoolean("MTK"))
        assertEquals(".*", vulkan.getJSONObject("yjwujian").getString("filterThread"))

        // Subprocess of a non-INI whitelisted package also receives the wildcard common config.
        assertNotNull(
            UnlockGameGraphicsEnhancement.resolveWildcardRusFileContent(
                pkgName = PKG_NON_INI_SUBPROC,
                rusName = RUS_COMMON_COLORX,
                innerVer = 0L,
                config = customConfig,
                eligibleInAllGames = false,
            ),
        )

        // Guard rails: never override INI-native games, MODE_DEFAULT, newer versions, or unlisted apps.
        assertNull(
            UnlockGameGraphicsEnhancement.resolveWildcardRusFileContent(
                pkgName = PKG_CUSTOM,
                rusName = RUS_COMMON_COLORX,
                innerVer = 0L,
                config = customConfig,
                eligibleInAllGames = true,
            ),
        )
        assertNull(
            UnlockGameGraphicsEnhancement.resolveWildcardRusFileContent(
                pkgName = PKG_NON_INI,
                rusName = RUS_COMMON_COLORX,
                innerVer = 0L,
                config = GameGraphicsWhitelistConfig(mode = GameGraphicsWhitelistPolicy.MODE_DEFAULT),
                eligibleInAllGames = true,
            ),
        )
        assertNull(
            UnlockGameGraphicsEnhancement.resolveWildcardRusFileContent(
                pkgName = PKG_NON_INI,
                rusName = RUS_COMMON_COLORX,
                innerVer = UnlockGameGraphicsEnhancement.WILDCARD_RUS_INNER_VERSION,
                config = customConfig,
                eligibleInAllGames = false,
            ),
        )
        assertNull(
            UnlockGameGraphicsEnhancement.resolveWildcardRusFileContent(
                pkgName = "com.example.unlisted",
                rusName = RUS_COMMON_COLORX,
                innerVer = 0L,
                config = customConfig,
                eligibleInAllGames = true,
            ),
        )
    }
}
