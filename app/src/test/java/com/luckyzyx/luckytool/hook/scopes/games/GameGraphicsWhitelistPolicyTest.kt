package com.luckyzyx.luckytool.hook.scopes.games

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.luckyzyx.luckytool.utils.ModulePrefs
import com.luckyzyx.luckytool.utils.PrefsBackupCodec
import com.luckyzyx.luckytool.utils.base64Encode
import com.luckyzyx.luckytool.utils.prefsData
import com.luckyzyx.luckytool.utils.toPrefsSafeSet
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class GameGraphicsWhitelistPolicyTest {

    @Test
    fun `built-in Global package baseline has 10 verified packages and passes validation`() {
        assertEquals(10, BuiltInGameGraphicsPackages.GLOBAL_DEFAULT.size)
        assertEquals(10, BuiltInGameGraphicsPackages.FI_GLOBAL_DEFAULT.size)
        assertEquals(10, BuiltInGameGraphicsPackages.SR_GLOBAL_DEFAULT.size)
        assertEquals(10, BuiltInGameGraphicsPackages.ALL_GLOBAL_DEFAULT.size)

        val expected = setOf(
            "com.tencent.ig",
            "com.pubg.krmobile",
            "com.vng.pubgmobile",
            "com.rekoo.pubgm",
            "com.pubg.imobile",
            "com.mobile.legends",
            "com.levelinfinite.sgameGlobal",
            "com.levelinfinite.sgameGlobal.midaspay",
            "com.ngame.allstar.eu",
            "com.garena.game.kgtw",
        )
        assertEquals(expected, BuiltInGameGraphicsPackages.GLOBAL_DEFAULT)
        assertFalse("com.mobile.legends:UnityKillsMe" in BuiltInGameGraphicsPackages.GLOBAL_DEFAULT)

        for (pkg in BuiltInGameGraphicsPackages.ALL_GLOBAL_DEFAULT) {
            assertTrue("Built-in package must be valid: $pkg", GamePackageNameValidator.isValid(pkg))
        }
    }

    @Test
    fun `package name validator handles valid and edge-case invalid inputs`() {
        val validPackages = listOf(
            "com.miHoYo.GenshinImpact",
            "com.HoYoverse.hkrpgoversea",
            "com.kurogame.wutheringwaves.global",
            "a.b",
            "a1._b2.c_3",
            "  com.example.trimmed_game  ",
            "a." + "b".repeat(253), // exact max length 255
        )
        for (pkg in validPackages) {
            assertNull("Expected valid: $pkg", GamePackageNameValidator.validate(pkg))
            assertTrue("Expected isValid true: $pkg", GamePackageNameValidator.isValid(pkg))
        }

        assertEquals(GamePackageNameValidationError.EMPTY, GamePackageNameValidator.validate(""))
        assertEquals(GamePackageNameValidationError.EMPTY, GamePackageNameValidator.validate("   \t\n "))
        assertEquals(
            GamePackageNameValidationError.TOO_LONG,
            GamePackageNameValidator.validate("a." + "b".repeat(254)),
        )

        for (delim in listOf("com.a,com.b", "com.a=1", "com.a[0]", "com.a]")) {
            assertEquals(
                "Expected FORBIDDEN_DELIMITER for $delim",
                GamePackageNameValidationError.FORBIDDEN_DELIMITER,
                GamePackageNameValidator.validate(delim),
            )
        }

        val malformed = listOf(
            "android",
            "system_server",
            "1com.example",
            "com.1example",
            ".com.example",
            "com.example.",
            "com..example",
            "com.my-app",
            "com.my app",
            "_com.example",
            "com.mobile.legends:UnityKillsMe",
            "com.游戏.app",
        )
        for (pkg in malformed) {
            assertEquals(
                "Expected INVALID_FORMAT for $pkg",
                GamePackageNameValidationError.INVALID_FORMAT,
                GamePackageNameValidator.validate(pkg),
            )
            assertFalse(GamePackageNameValidator.isValid(pkg))
        }

        assertEquals(
            setOf("com.valid.one", "com.valid.two"),
            GamePackageNameValidator.sanitizePackages(
                listOf(" com.valid.one ", "", "invalid", "com.bad,pkg", "com.valid.two", "com.valid.one"),
            ),
        )
    }

    @Test
    fun `normalizePackageName strips process suffixes and normalizeMode falls back safely`() {
        assertEquals(
            "com.mobile.legends",
            GameGraphicsWhitelistPolicy.normalizePackageName("com.mobile.legends:UnityKillsMe"),
        )
        assertEquals(
            "com.tencent.ig",
            GameGraphicsWhitelistPolicy.normalizePackageName("  com.tencent.ig:push  "),
        )
        assertEquals("", GameGraphicsWhitelistPolicy.normalizePackageName(null))
        assertEquals("", GameGraphicsWhitelistPolicy.normalizePackageName("   "))

        assertEquals(GameGraphicsWhitelistPolicy.MODE_DEFAULT, GameGraphicsWhitelistPolicy.normalizeMode("0"))
        assertEquals(GameGraphicsWhitelistPolicy.MODE_CUSTOM, GameGraphicsWhitelistPolicy.normalizeMode("1"))
        assertEquals(GameGraphicsWhitelistPolicy.MODE_ALL_GAMES, GameGraphicsWhitelistPolicy.normalizeMode("2"))
        assertEquals(GameGraphicsWhitelistPolicy.MODE_CUSTOM, GameGraphicsWhitelistPolicy.normalizeMode(" 1 "))
        assertEquals(GameGraphicsWhitelistPolicy.MODE_ALL_GAMES, GameGraphicsWhitelistPolicy.normalizeMode(" 2 "))
        assertEquals(GameGraphicsWhitelistPolicy.MODE_DEFAULT, GameGraphicsWhitelistPolicy.normalizeMode(null))
        assertEquals(GameGraphicsWhitelistPolicy.MODE_DEFAULT, GameGraphicsWhitelistPolicy.normalizeMode(""))
        assertEquals(GameGraphicsWhitelistPolicy.MODE_DEFAULT, GameGraphicsWhitelistPolicy.normalizeMode("99"))
    }

    @Test
    fun `isEligibleForAllGames blocks system and OEM packages while allowing third-party games`() {
        val blocked = listOf(
            null,
            "",
            "android",
            "system",
            "system_server",
            "com.android.systemui",
            "com.android.settings",
            "com.oplus.games",
            "com.oplus.cosa",
            "com.oplus.colorx",
            "com.coloros.launcher",
            "com.oppo.launcher",
            "com.oneplus.camera",
            "com.realme.link",
            "com.heytap.market",
            "com.nearme.gamecenter",
            "com.google.android.gms",
            "com.qualcomm.qti.services",
            "com.qti.qualcomm.datastatusnotification",
            "vendor.qti.hardware.display",
            "com.mediatek.ims",
            "com.luckyzyx.luckytool",
            "io.github.zechariah0825.luckytoolreborn",
            "org.lsposed.manager",
        )
        for (pkg in blocked) {
            assertFalse("Must block in All-Games mode: $pkg", GameGraphicsWhitelistPolicy.isEligibleForAllGames(pkg))
        }

        val allowed = listOf(
            "com.miHoYo.GenshinImpact",
            "com.HoYoverse.hkrpgoversea",
            "com.kurogame.wutheringwaves.global",
            "com.mobile.legends:UnityKillsMe",
            "com.netease.hyxd.nearme.gamecenter",
        )
        for (pkg in allowed) {
            assertTrue("Must allow in All-Games mode: $pkg", GameGraphicsWhitelistPolicy.isEligibleForAllGames(pkg))
        }
    }

    @Test
    fun `independent FI and SR resolution handles modes 0, 1, 2, subprocesses, and explicit overrides`() {
        val romBaseline = setOf("com.tencent.ig", "com.mobile.legends:UnityKillsMe", "com.rus.dynamic.game")
        val genshin = "com.miHoYo.GenshinImpact"
        val wuwa = "com.kurogame.wutheringwaves.global"

        // Mode 0: stock baseline untouched, user edits ignored
        val mode0 = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_DEFAULT,
            fiAddList = setOf(genshin),
            fiExcludeList = setOf("com.tencent.ig"),
            srAddList = setOf(wuwa),
            srExcludeList = setOf("com.mobile.legends"),
        )
        assertEquals(
            setOf("com.tencent.ig", "com.mobile.legends", "com.rus.dynamic.game"),
            GameGraphicsWhitelistPolicy.resolveAllowedPackages(GameGraphicsFeature.FRAME_INTERPOLATION, romBaseline, mode0),
        )
        assertTrue(
            GameGraphicsWhitelistPolicy.isFeatureAllowed(
                GameGraphicsFeature.FRAME_INTERPOLATION, "com.mobile.legends:UnityKillsMe", romBaseline, mode0,
            ),
        )
        assertTrue(GameGraphicsWhitelistPolicy.isFrameInterpolationEnabled("com.tencent.ig", true, mode0))
        assertFalse(GameGraphicsWhitelistPolicy.isFrameInterpolationEnabled(genshin, false, mode0))
        assertFalse(GameGraphicsWhitelistPolicy.isSuperResolutionEnabled(wuwa, false, mode0))

        // Mode 1: independent FI & SR overrides + subprocess match + exclude beats add
        val mode1 = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
            fiAddList = setOf(genshin, "com.android.customtest"),
            fiExcludeList = setOf("com.mobile.legends"),
            srAddList = setOf(wuwa),
            srExcludeList = setOf("com.tencent.ig"),
        )
        assertTrue(GameGraphicsWhitelistPolicy.isFrameInterpolationEnabled(genshin, false, mode1))
        assertFalse(GameGraphicsWhitelistPolicy.isSuperResolutionEnabled(genshin, false, mode1))
        assertFalse(GameGraphicsWhitelistPolicy.isFrameInterpolationEnabled(wuwa, false, mode1))
        assertTrue(GameGraphicsWhitelistPolicy.isSuperResolutionEnabled(wuwa, false, mode1))
        // Subprocess matches excluded com.mobile.legends for FI, while SR stays stock-enabled
        assertFalse(
            GameGraphicsWhitelistPolicy.isFeatureAllowed(
                GameGraphicsFeature.FRAME_INTERPOLATION, "com.mobile.legends:UnityKillsMe", romBaseline, mode1,
            ),
        )
        assertTrue(
            GameGraphicsWhitelistPolicy.isFeatureAllowed(
                GameGraphicsFeature.SUPER_RESOLUTION, "com.mobile.legends:UnityKillsMe", romBaseline, mode1,
            ),
        )
        assertTrue(
            GameGraphicsWhitelistPolicy.isAnyFeatureAllowed(
                "com.mobile.legends:UnityKillsMe", romBaseline, romBaseline, mode1,
            ),
        )
        // Explicit add still honors a system-prefixed package if explicitly requested
        assertTrue(GameGraphicsWhitelistPolicy.isFrameInterpolationEnabled("com.android.customtest", false, mode1))

        // Overlap: exclude takes precedence over add
        val overlap = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
            fiAddList = setOf(genshin),
            fiExcludeList = setOf(genshin),
        )
        assertFalse(GameGraphicsWhitelistPolicy.isFrameInterpolationEnabled(genshin, false, overlap))
        assertFalse(overlap.isExplicitlyAdded(GameGraphicsFeature.FRAME_INTERPOLATION, genshin))
        assertTrue(overlap.isExplicitlyExcluded(GameGraphicsFeature.FRAME_INTERPOLATION, genshin))

        // Mode 2: All games allows eligible packages, blocks system pkgs unless explicit, honors per-feature exclude & custom eligibility
        val mode2 = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_ALL_GAMES,
            fiAddList = setOf("com.oplus.explicit"),
            srExcludeList = setOf(genshin),
        )
        assertTrue(GameGraphicsWhitelistPolicy.isFrameInterpolationEnabled(genshin, false, mode2))
        assertFalse(GameGraphicsWhitelistPolicy.isSuperResolutionEnabled(genshin, false, mode2))
        assertTrue(GameGraphicsWhitelistPolicy.isFrameInterpolationEnabled(wuwa, false, mode2))
        assertTrue(GameGraphicsWhitelistPolicy.isSuperResolutionEnabled(wuwa, false, mode2))
        // System packages blocked automatically in Mode 2
        assertFalse(GameGraphicsWhitelistPolicy.isFrameInterpolationEnabled("com.android.systemui", false, mode2))
        assertFalse(GameGraphicsWhitelistPolicy.isSuperResolutionEnabled("com.oplus.launcher", false, mode2))
        // Explicit add still wins in Mode 2
        assertTrue(GameGraphicsWhitelistPolicy.isFrameInterpolationEnabled("com.oplus.explicit", false, mode2))
        // Custom system_server isGamePkg=false override blocks non-game user app unless explicitly added
        assertFalse(
            GameGraphicsWhitelistPolicy.isFrameInterpolationEnabled(
                "com.example.chatapp",
                stockEnabled = false,
                config = mode2,
                eligibleInAllGames = false,
            ),
        )
        // Blank/null always false
        assertFalse(GameGraphicsWhitelistPolicy.isFrameInterpolationEnabled("", false, mode2))
        assertFalse(GameGraphicsWhitelistPolicy.isSuperResolutionEnabled(null, false, mode2))
    }

    @Test
    fun `immutable config mutators maintain zero-residue round-trips for single and dual feature edits`() {
        val builtIn = "com.tencent.ig"
        val userGame = "com.miHoYo.GenshinImpact"
        val systemPkg = "com.android.settings"

        var cfg = GameGraphicsWhitelistConfig(mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM)
        assertEquals(
            GameGraphicsPackageOrigin.BUILT_IN_ACTIVE,
            cfg.originFor(GameGraphicsFeature.FRAME_INTERPOLATION, builtIn),
        )
        assertNull(cfg.originFor(GameGraphicsFeature.FRAME_INTERPOLATION, userGame))
        assertFalse(cfg.hasCustomRules())

        // User game: toggleBoth OFF -> ON -> OFF with zero residue
        cfg = cfg.toggleBoth(userGame)
        assertTrue(cfg.isFeatureEffective(GameGraphicsFeature.FRAME_INTERPOLATION, userGame))
        assertTrue(cfg.isFeatureEffective(GameGraphicsFeature.SUPER_RESOLUTION, userGame))
        assertEquals(setOf(userGame), cfg.fiAddList)
        assertEquals(setOf(userGame), cfg.srAddList)

        cfg = cfg.toggleBoth(userGame)
        assertFalse(cfg.isFeatureEffective(GameGraphicsFeature.FRAME_INTERPOLATION, userGame))
        assertFalse(cfg.isFeatureEffective(GameGraphicsFeature.SUPER_RESOLUTION, userGame))
        assertFalse(cfg.hasCustomRules())

        // Single feature ON -> toggleBoth turns both OFF with zero residue
        cfg = cfg.toggleFeature(GameGraphicsFeature.FRAME_INTERPOLATION, userGame)
        assertTrue(cfg.isFeatureEffective(GameGraphicsFeature.FRAME_INTERPOLATION, userGame))
        assertFalse(cfg.isFeatureEffective(GameGraphicsFeature.SUPER_RESOLUTION, userGame))
        cfg = cfg.toggleBoth(userGame)
        assertFalse(cfg.hasCustomRules())

        // Built-in game: exclude only SR, keep FI active; restoring SR yields zero residue
        cfg = cfg.disableFeature(GameGraphicsFeature.SUPER_RESOLUTION, builtIn)
        assertTrue(cfg.isFeatureEffective(GameGraphicsFeature.FRAME_INTERPOLATION, builtIn))
        assertFalse(cfg.isFeatureEffective(GameGraphicsFeature.SUPER_RESOLUTION, builtIn))
        assertEquals(
            GameGraphicsPackageOrigin.BUILT_IN_EXCLUDED,
            cfg.originFor(GameGraphicsFeature.SUPER_RESOLUTION, builtIn),
        )
        cfg = cfg.enableFeature(GameGraphicsFeature.SUPER_RESOLUTION, builtIn)
        assertTrue(cfg.isFeatureEffective(GameGraphicsFeature.SUPER_RESOLUTION, builtIn))
        assertFalse(cfg.hasCustomRules())

        // Mode 2 regular game: exclude then restore -> zero residue
        var allGames = GameGraphicsWhitelistConfig(mode = GameGraphicsWhitelistPolicy.MODE_ALL_GAMES)
        assertTrue(allGames.isFeatureEffective(GameGraphicsFeature.FRAME_INTERPOLATION, userGame))
        allGames = allGames.toggleFeature(GameGraphicsFeature.FRAME_INTERPOLATION, userGame)
        assertFalse(allGames.isFeatureEffective(GameGraphicsFeature.FRAME_INTERPOLATION, userGame))
        assertEquals(setOf(userGame), allGames.fiExcludeList)
        allGames = allGames.toggleFeature(GameGraphicsFeature.FRAME_INTERPOLATION, userGame)
        assertTrue(allGames.isFeatureEffective(GameGraphicsFeature.FRAME_INTERPOLATION, userGame))
        assertFalse(allGames.hasCustomRules())

        // Mode 2 ineligible system package: OFF -> enable adds to addList -> disable leaves zero residue
        assertFalse(allGames.isFeatureEffective(GameGraphicsFeature.SUPER_RESOLUTION, systemPkg))
        allGames = allGames.toggleFeature(GameGraphicsFeature.SUPER_RESOLUTION, systemPkg)
        assertTrue(allGames.isFeatureEffective(GameGraphicsFeature.SUPER_RESOLUTION, systemPkg))
        assertEquals(setOf(systemPkg), allGames.srAddList)
        allGames = allGames.toggleFeature(GameGraphicsFeature.SUPER_RESOLUTION, systemPkg)
        assertFalse(allGames.isFeatureEffective(GameGraphicsFeature.SUPER_RESOLUTION, systemPkg))
        assertFalse(allGames.hasCustomRules())

        // Dynamic RUS exclude helper
        val rusExcluded = cfg.excludeFeature(GameGraphicsFeature.FRAME_INTERPOLATION, " com.rus.game ")
        assertEquals(setOf("com.rus.game"), rusExcluded.fiExcludeList)
        assertEquals(
            GameGraphicsPackageOrigin.USER_EXCLUDED,
            rusExcluded.originFor(GameGraphicsFeature.FRAME_INTERPOLATION, "com.rus.game"),
        )

        // Reset customizations
        val dirty = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
            fiAddList = setOf(userGame),
            fiExcludeList = setOf(builtIn),
            srAddList = setOf(userGame),
            srExcludeList = setOf(builtIn),
        )
        val keepMode = dirty.resetCustomizations(resetMode = false)
        assertEquals(GameGraphicsWhitelistPolicy.MODE_CUSTOM, keepMode.mode)
        assertFalse(keepMode.hasCustomRules())
        val resetMode = dirty.resetCustomizations(resetMode = true)
        assertEquals(GameGraphicsWhitelistPolicy.MODE_DEFAULT, resetMode.mode)
        assertFalse(resetMode.hasCustomRules())

        // Invalid package validation
        assertThrows(IllegalArgumentException::class.java) {
            cfg.enableFeature(GameGraphicsFeature.FRAME_INTERPOLATION, "bad-pkg")
        }
        assertThrows(IllegalArgumentException::class.java) {
            cfg.excludeFeature(GameGraphicsFeature.SUPER_RESOLUTION, "bad,pkg")
        }
        assertEquals(cfg, cfg.toggleFeature(GameGraphicsFeature.FRAME_INTERPOLATION, "not valid!"))
        assertEquals(cfg, cfg.toggleBoth("not valid!"))
    }

    @Test
    fun `patchIrisCapabilityJson writes string flags only and handles DSR, OSR, exclusions, and process suffixes`() {
        val genshin = "com.miHoYo.GenshinImpact"
        val mode0 = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_DEFAULT,
            fiAddList = setOf(genshin),
            srAddList = setOf(genshin),
        )
        assertEquals("{}", GameGraphicsWhitelistPolicy.patchIrisCapabilityJson("{}", genshin, mode0))

        // FI only on empty JSON -> string "1" / "0" only
        val fiOnly = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
            fiAddList = setOf(genshin),
        )
        val fiJson = JSONObject(
            GameGraphicsWhitelistPolicy.patchIrisCapabilityJson("", genshin, fiOnly, preferDsr = true),
        )
        assertEquals("1", fiJson.getJSONObject("FUNCTION_MEMC").get("iMEMC"))
        assertEquals("0", fiJson.getJSONObject("FUNCTION_MEMC").get("eMEMC"))
        assertEquals("1", fiJson.get("GAME_OFRC_10"))
        assertFalse(fiJson.has("GAME_DSR"))
        assertFalse(fiJson.has("FUNCTION_SR"))
        assertFalse(fiJson.has("FUNCTION_MEMC_SR"))

        // SR only with preferDsr = true
        val srOnly = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
            srAddList = setOf(genshin),
        )
        val dsrJson = JSONObject(
            GameGraphicsWhitelistPolicy.patchIrisCapabilityJson("{}", genshin, srOnly, preferDsr = true),
        )
        assertEquals("1", dsrJson.getJSONObject("FUNCTION_SR").get("SR"))
        assertEquals("1", dsrJson.get("GAME_DSR"))
        assertFalse(dsrJson.has("GAME_OSR_10"))
        assertFalse(dsrJson.has("FUNCTION_MEMC"))

        // SR only with preferDsr = false -> falls back to GAME_OSR_10
        val osrJson = JSONObject(
            GameGraphicsWhitelistPolicy.patchIrisCapabilityJson("{}", genshin, srOnly, preferDsr = false),
        )
        assertEquals("1", osrJson.getJSONObject("FUNCTION_SR").get("SR"))
        assertEquals("1", osrJson.get("GAME_OSR_10"))
        assertFalse(osrJson.has("GAME_DSR"))

        // Both FI + SR with :process suffix -> verifies strict String types (never Int/Double)
        val both = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
            fiAddList = setOf("com.mobile.legends"),
            srAddList = setOf("com.mobile.legends"),
        )
        val bothJson = JSONObject(
            GameGraphicsWhitelistPolicy.patchIrisCapabilityJson(
                "{}",
                "com.mobile.legends:UnityKillsMe",
                both,
                preferDsr = true,
            ),
        )
        assertTrue(bothJson.get("GAME_OFRC_10") is String)
        assertTrue(bothJson.get("GAME_DSR") is String)
        assertTrue(bothJson.get("FUNCTION_MEMC_SR") is String)
        assertTrue(bothJson.getJSONObject("FUNCTION_MEMC").get("iMEMC") is String)
        assertTrue(bothJson.getJSONObject("FUNCTION_SR").get("SR") is String)
        assertEquals("1", bothJson.get("FUNCTION_MEMC_SR"))

        // Stock game with GAME_OFRC_20 + GAME_DSR missing FUNCTION_SR.SR promotion: preserves OFRC_20 and promotes SR + MEMC_SR
        val stockRaw = JSONObject()
            .put("GAME_OFRC_20", "1")
            .put("GAME_DSR", "1")
            .put("FUNCTION_MEMC", JSONObject().put("iMEMC", "1").put("eMEMC", "0"))
            .toString()
        val stockMode1 = GameGraphicsWhitelistConfig(mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM)
        val promoted = JSONObject(
            GameGraphicsWhitelistPolicy.patchIrisCapabilityJson(stockRaw, "com.tencent.ig", stockMode1, preferDsr = true),
        )
        assertEquals("1", promoted.get("GAME_OFRC_20"))
        assertFalse("Should not inject GAME_OFRC_10 when GAME_OFRC_20 is already active", promoted.has("GAME_OFRC_10"))
        assertEquals("1", promoted.getJSONObject("FUNCTION_SR").get("SR"))
        assertEquals("1", promoted.get("FUNCTION_MEMC_SR"))

        // Excluding SR on stock FI+SR game zeroes SR & MEMC_SR while preserving FI
        val excludeSr = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
            srExcludeList = setOf("com.tencent.ig"),
        )
        val stockWithMemcSr = JSONObject(stockRaw)
            .put("FUNCTION_SR", JSONObject().put("SR", "1"))
            .put("FUNCTION_MEMC_SR", "1")
            .toString()
        val afterExcludeSr = JSONObject(
            GameGraphicsWhitelistPolicy.patchIrisCapabilityJson(stockWithMemcSr, "com.tencent.ig", excludeSr),
        )
        assertEquals("1", afterExcludeSr.get("GAME_OFRC_20"))
        assertEquals("1", afterExcludeSr.getJSONObject("FUNCTION_MEMC").get("iMEMC"))
        assertEquals("0", afterExcludeSr.get("GAME_DSR"))
        assertEquals("0", afterExcludeSr.getJSONObject("FUNCTION_SR").get("SR"))
        assertEquals("0", afterExcludeSr.get("FUNCTION_MEMC_SR"))

        // Excluding FI on stock FI+SR game zeroes FI & MEMC_SR while preserving SR
        val excludeFi = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
            fiExcludeList = setOf("com.tencent.ig"),
        )
        val afterExcludeFi = JSONObject(
            GameGraphicsWhitelistPolicy.patchIrisCapabilityJson(stockWithMemcSr, "com.tencent.ig", excludeFi),
        )
        assertEquals("0", afterExcludeFi.get("GAME_OFRC_20"))
        assertEquals("0", afterExcludeFi.getJSONObject("FUNCTION_MEMC").get("iMEMC"))
        assertEquals("1", afterExcludeFi.get("GAME_DSR"))
        assertEquals("1", afterExcludeFi.getJSONObject("FUNCTION_SR").get("SR"))
        assertEquals("0", afterExcludeFi.get("FUNCTION_MEMC_SR"))

        // Mode 2 leaves ineligible system package untouched
        val mode2 = GameGraphicsWhitelistConfig(mode = GameGraphicsWhitelistPolicy.MODE_ALL_GAMES)
        assertEquals(
            "{}",
            GameGraphicsWhitelistPolicy.patchIrisCapabilityJson("{}", "com.android.systemui", mode2),
        )
    }

    @Test
    fun `all 5 preference keys survive PrefsBackupCodec JSON round trip with HashSet`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("game-graphics-backup-roundtrip", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val original = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
            fiAddList = setOf("com.miHoYo.GenshinImpact", "com.kurogame.wutheringwaves.global"),
            fiExcludeList = setOf("com.tencent.ig"),
            srAddList = setOf("com.HoYoverse.hkrpgoversea"),
            srExcludeList = emptySet(),
        )

        val moduleData = JSONObject()
            .put(GameGraphicsWhitelistPolicy.KEY_MODE, original.mode)
            .put(GameGraphicsWhitelistPolicy.KEY_FI_ADD, JSONArray(original.fiAddList.toList()))
            .put(GameGraphicsWhitelistPolicy.KEY_FI_EXCLUDE, JSONArray(original.fiExcludeList.toList()))
            .put(GameGraphicsWhitelistPolicy.KEY_SR_ADD, JSONArray(original.srAddList.toList()))
            .put(GameGraphicsWhitelistPolicy.KEY_SR_EXCLUDE, JSONArray(original.srExcludeList.toList()))
        val backup = JSONObject().put(
            ModulePrefs,
            JSONObject().put("target", "remote").put("data", moduleData),
        )

        val decoded = PrefsBackupCodec.decode(base64Encode(backup.toString()))
        val restoredData = requireNotNull(decoded.prefsData(ModulePrefs))
        val editor = prefs.edit()
        for (key in GameGraphicsWhitelistPolicy.ALL_PREF_KEYS) {
            assertTrue("Backup must contain key $key", restoredData.has(key))
            PrefsBackupCodec.put(
                editor,
                key,
                restoredData.get(key),
                PrefsBackupCodec.recordedType(decoded, ModulePrefs, key),
            )
        }
        assertTrue(editor.commit())

        val restored = GameGraphicsWhitelistConfig(
            mode = prefs.getString(GameGraphicsWhitelistPolicy.KEY_MODE, GameGraphicsWhitelistPolicy.MODE_DEFAULT)!!,
            fiAddList = prefs.getStringSet(GameGraphicsWhitelistPolicy.KEY_FI_ADD, emptySet())!!.toPrefsSafeSet(),
            fiExcludeList = prefs.getStringSet(GameGraphicsWhitelistPolicy.KEY_FI_EXCLUDE, emptySet())!!.toPrefsSafeSet(),
            srAddList = prefs.getStringSet(GameGraphicsWhitelistPolicy.KEY_SR_ADD, emptySet())!!.toPrefsSafeSet(),
            srExcludeList = prefs.getStringSet(GameGraphicsWhitelistPolicy.KEY_SR_EXCLUDE, emptySet())!!.toPrefsSafeSet(),
        )

        assertEquals(original, restored)
        assertTrue(restored.fiAddList is HashSet<String>)
        assertTrue(restored.srExcludeList is HashSet<String>)
    }
}
