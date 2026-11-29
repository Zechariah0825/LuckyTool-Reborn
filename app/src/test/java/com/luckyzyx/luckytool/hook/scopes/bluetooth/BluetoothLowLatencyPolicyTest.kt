package com.luckyzyx.luckytool.hook.scopes.bluetooth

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
class BluetoothLowLatencyPolicyTest {

    @Test
    fun `built-in package lists match verified ColorOS 17 counts and pass validation`() {
        assertEquals(22, BuiltInBluetoothLowLatencyPackages.DUAL_MODE_DOMESTIC.size)
        assertEquals(21, BuiltInBluetoothLowLatencyPackages.DUAL_MODE_OVERSEAS.size)
        assertEquals(40, BuiltInBluetoothLowLatencyPackages.DUAL_MODE_ALL.size)
        assertEquals(17, BuiltInBluetoothLowLatencyPackages.A2DP_ACCEPT_DEFAULT.size)
        assertTrue(BuiltInBluetoothLowLatencyPackages.A2DP_REJECT_DEFAULT.isEmpty())
        assertEquals(
            setOf("com.gamestar.perfectpiano"),
            BuiltInBluetoothLowLatencyPackages.A2DP_REJECT_LEA_DEFAULT,
        )

        val allBuiltIns = BuiltInBluetoothLowLatencyPackages.DUAL_MODE_ALL +
            BuiltInBluetoothLowLatencyPackages.A2DP_ACCEPT_DEFAULT +
            BuiltInBluetoothLowLatencyPackages.A2DP_REJECT_LEA_DEFAULT
        for (pkg in allBuiltIns) {
            assertTrue("Built-in package should be valid: $pkg", PackageNameValidator.isValid(pkg))
        }
    }

    @Test
    fun `package name validator handles valid and edge-case invalid inputs`() {
        val validPackages = listOf(
            "jp.co.craftegg.band",
            "com.PigeonGames.Phigros",
            "com.miHoYo.Yuanshen",
            "a.b",
            "a1._b2.c_3",
            "  com.example.trimmed_game  ",
            "a." + "b".repeat(253), // exact max length 255
        )
        for (pkg in validPackages) {
            assertNull("Expected valid: $pkg", PackageNameValidator.validate(pkg))
            assertTrue("Expected isValid true: $pkg", PackageNameValidator.isValid(pkg))
        }

        assertEquals(PackageNameValidationError.EMPTY, PackageNameValidator.validate(""))
        assertEquals(PackageNameValidationError.EMPTY, PackageNameValidator.validate("   \t\n "))
        assertEquals(
            PackageNameValidationError.TOO_LONG,
            PackageNameValidator.validate("a." + "b".repeat(254)),
        )

        for (delim in listOf("com.a,com.b", "com.a=1", "com.a[0]", "com.a]")) {
            assertEquals(
                "Expected FORBIDDEN_DELIMITER for $delim",
                PackageNameValidationError.FORBIDDEN_DELIMITER,
                PackageNameValidator.validate(delim),
            )
        }

        val malformed = listOf(
            "android",
            "1com.example",
            "com.1example",
            ".com.example",
            "com.example.",
            "com..example",
            "com.my-app",
            "com.my app",
            "_com.example",
            "com.游戏.app",
        )
        for (pkg in malformed) {
            assertEquals(
                "Expected INVALID_FORMAT for $pkg",
                PackageNameValidationError.INVALID_FORMAT,
                PackageNameValidator.validate(pkg),
            )
            assertFalse(PackageNameValidator.isValid(pkg))
        }

        assertEquals(
            setOf("com.valid.one", "com.valid.two"),
            PackageNameValidator.sanitizePackages(
                listOf(" com.valid.one ", "", "invalid", "com.bad,pkg", "com.valid.two", "com.valid.one"),
            ),
        )
    }

    @Test
    fun `mode normalization falls back to default for unknown values`() {
        assertEquals(BluetoothLowLatencyPolicy.MODE_DEFAULT, BluetoothLowLatencyPolicy.normalizeMode("0"))
        assertEquals(BluetoothLowLatencyPolicy.MODE_CUSTOM, BluetoothLowLatencyPolicy.normalizeMode("1"))
        assertEquals(BluetoothLowLatencyPolicy.MODE_ALL_APPS, BluetoothLowLatencyPolicy.normalizeMode("2"))
        assertEquals(BluetoothLowLatencyPolicy.MODE_CUSTOM, BluetoothLowLatencyPolicy.normalizeMode(" 1 "))
        assertEquals(BluetoothLowLatencyPolicy.MODE_DEFAULT, BluetoothLowLatencyPolicy.normalizeMode(null))
        assertEquals(BluetoothLowLatencyPolicy.MODE_DEFAULT, BluetoothLowLatencyPolicy.normalizeMode(""))
        assertEquals(BluetoothLowLatencyPolicy.MODE_DEFAULT, BluetoothLowLatencyPolicy.normalizeMode("99"))
    }

    @Test
    fun `dual mode resolution and allowance across modes 0, 1, and 2`() {
        val romBaseline = setOf("com.tencent.tmgp.sgame", "com.rus.added.game")
        val customAdd = "jp.co.craftegg.band"
        val excludedBuiltIn = "com.tencent.tmgp.sgame"
        val unlisted = "com.unlisted.rhythm"

        val mode0 = BluetoothLowLatencyConfig(
            mode = BluetoothLowLatencyPolicy.MODE_DEFAULT,
            dualModeAddList = setOf(customAdd),
            dualModeDeleteList = setOf(excludedBuiltIn),
        )
        assertEquals(romBaseline, BluetoothLowLatencyPolicy.resolveDualModeList(romBaseline, mode0))
        assertTrue(BluetoothLowLatencyPolicy.isDualModeAllowed(excludedBuiltIn, romBaseline, mode0))
        assertTrue(BluetoothLowLatencyPolicy.isDualModeAllowed("com.rus.added.game", romBaseline, mode0))
        assertFalse(BluetoothLowLatencyPolicy.isDualModeAllowed(customAdd, romBaseline, mode0))
        assertFalse(BluetoothLowLatencyPolicy.isDualModeAllowed(null, romBaseline, mode0))
        assertFalse(BluetoothLowLatencyPolicy.isDualModeAllowed("   ", romBaseline, mode0))

        val mode1 = mode0.copy(mode = BluetoothLowLatencyPolicy.MODE_CUSTOM)
        assertEquals(
            setOf("com.rus.added.game", customAdd),
            BluetoothLowLatencyPolicy.resolveDualModeList(romBaseline, mode1),
        )
        assertTrue(BluetoothLowLatencyPolicy.isDualModeAllowed(customAdd, romBaseline, mode1))
        assertTrue(BluetoothLowLatencyPolicy.isDualModeAllowed("com.rus.added.game", romBaseline, mode1))
        assertFalse(BluetoothLowLatencyPolicy.isDualModeAllowed(excludedBuiltIn, romBaseline, mode1))
        assertFalse(BluetoothLowLatencyPolicy.isDualModeAllowed(unlisted, romBaseline, mode1))

        // Delete takes precedence if a corrupted config places the same package in both add and delete.
        val overlap = BluetoothLowLatencyConfig(
            mode = BluetoothLowLatencyPolicy.MODE_CUSTOM,
            dualModeAddList = setOf(customAdd),
            dualModeDeleteList = setOf(customAdd),
        )
        assertFalse(BluetoothLowLatencyPolicy.isDualModeAllowed(customAdd, romBaseline, overlap))
        assertFalse(customAdd in BluetoothLowLatencyPolicy.resolveDualModeList(romBaseline, overlap))

        val mode2 = BluetoothLowLatencyConfig(
            mode = BluetoothLowLatencyPolicy.MODE_ALL_APPS,
            dualModeDeleteList = setOf(excludedBuiltIn, unlisted),
        )
        assertTrue(BluetoothLowLatencyPolicy.isDualModeAllowed(customAdd, romBaseline, mode2))
        assertTrue(BluetoothLowLatencyPolicy.isDualModeAllowed("com.any.other.app", romBaseline, mode2))
        assertFalse(BluetoothLowLatencyPolicy.isDualModeAllowed(excludedBuiltIn, romBaseline, mode2))
        assertFalse(BluetoothLowLatencyPolicy.isDualModeAllowed(unlisted, romBaseline, mode2))
        assertFalse(BluetoothLowLatencyPolicy.isDualModeAllowed("", romBaseline, mode2))
        assertFalse(BluetoothLowLatencyPolicy.isDualModeAllowed(null, romBaseline, mode2))
    }

    @Test
    fun `dual mode immutable edit helpers cover add, exclude, restore, and mode 2 exclusions`() {
        val builtIn = "com.sega.pjsekai"
        val userGame = "jp.co.craftegg.band"

        var cfg = BluetoothLowLatencyConfig(mode = BluetoothLowLatencyPolicy.MODE_CUSTOM)
        assertEquals(DualModePackageOrigin.BUILT_IN_ACTIVE, cfg.dualModeOrigin(builtIn))
        assertNull(cfg.dualModeOrigin(userGame))
        assertTrue(cfg.isDualModeEffective(builtIn))
        assertFalse(cfg.isDualModeEffective(userGame))
        assertFalse(cfg.hasCustomRules())

        // Enable user game -> USER_ADDED
        cfg = cfg.enableDualMode(" $userGame ")
        assertEquals(setOf(userGame), cfg.dualModeAddList)
        assertEquals(DualModePackageOrigin.USER_ADDED, cfg.dualModeOrigin(userGame))
        assertTrue(cfg.isDualModeEffective(userGame))
        assertTrue(cfg.hasCustomRules())

        // Disable user game -> removed cleanly without polluting delete list
        cfg = cfg.disableDualMode(userGame)
        assertTrue(cfg.dualModeAddList.isEmpty())
        assertTrue(cfg.dualModeDeleteList.isEmpty())
        assertNull(cfg.dualModeOrigin(userGame))
        assertFalse(cfg.isDualModeEffective(userGame))

        // Exclude built-in -> BUILT_IN_EXCLUDED
        cfg = cfg.disableDualMode(builtIn)
        assertEquals(setOf(builtIn), cfg.dualModeDeleteList)
        assertEquals(DualModePackageOrigin.BUILT_IN_EXCLUDED, cfg.dualModeOrigin(builtIn))
        assertFalse(cfg.isDualModeEffective(builtIn))
        assertFalse(builtIn in cfg.effectiveDualModeDisplaySet())

        // Restore built-in -> BUILT_IN_ACTIVE without adding to dualModeAddList
        cfg = cfg.enableDualMode(builtIn)
        assertTrue(cfg.dualModeDeleteList.isEmpty())
        assertTrue(cfg.dualModeAddList.isEmpty())
        assertEquals(DualModePackageOrigin.BUILT_IN_ACTIVE, cfg.dualModeOrigin(builtIn))
        assertTrue(cfg.isDualModeEffective(builtIn))

        // Mode 2 (All Apps): disabling a non-built-in adds it to dualModeDeleteList
        var allApps = BluetoothLowLatencyConfig(mode = BluetoothLowLatencyPolicy.MODE_ALL_APPS)
        assertTrue(allApps.isDualModeEffective(userGame))
        allApps = allApps.toggleDualMode(userGame)
        assertEquals(setOf(userGame), allApps.dualModeDeleteList)
        assertEquals(DualModePackageOrigin.USER_EXCLUDED, allApps.dualModeOrigin(userGame))
        assertFalse(allApps.isDualModeEffective(userGame))
        allApps = allApps.toggleDualMode(userGame)
        assertTrue(allApps.dualModeDeleteList.isEmpty())
        assertTrue(allApps.isDualModeEffective(userGame))

        // Reset customizations preserves mode by default and optionally resets mode
        val customized = BluetoothLowLatencyConfig(
            mode = BluetoothLowLatencyPolicy.MODE_CUSTOM,
            dualModeAddList = setOf(userGame),
            dualModeDeleteList = setOf(builtIn),
            a2dpAcceptList = setOf("com.a2dp.one"),
            a2dpRejectList = setOf("com.a2dp.two"),
        )
        val clearedKeepMode = customized.resetCustomizations()
        assertEquals(BluetoothLowLatencyPolicy.MODE_CUSTOM, clearedKeepMode.mode)
        assertFalse(clearedKeepMode.hasCustomRules())
        val clearedResetMode = customized.resetCustomizations(resetMode = true)
        assertEquals(BluetoothLowLatencyPolicy.MODE_DEFAULT, clearedResetMode.mode)
        assertFalse(clearedResetMode.hasCustomRules())

        assertThrows(IllegalArgumentException::class.java) {
            cfg.enableDualMode("not-a-valid-package")
        }
    }

    @Test
    fun `a2dp accept, reject, and lea reject resolution across modes and engine modes`() {
        val romAccept = setOf("com.tencent.tmgp.sgame", "com.gamestar.perfectpiano")
        val romReject = setOf("com.rom.rejected")
        val romRejectLea = setOf("com.gamestar.perfectpiano", "com.rom.lea.blocked")

        val userAccept = "com.custom.accepted"
        val userReject = "com.custom.rejected"

        // Mode 0: ROM baselines preserved verbatim
        val mode0 = BluetoothLowLatencyConfig(
            mode = BluetoothLowLatencyPolicy.MODE_DEFAULT,
            a2dpAcceptList = setOf(userAccept, "com.rom.rejected"),
            a2dpRejectList = setOf(userReject, "com.tencent.tmgp.sgame"),
        )
        assertEquals(romAccept, BluetoothLowLatencyPolicy.resolveA2dpAcceptList(romAccept, mode0))
        assertEquals(romReject, BluetoothLowLatencyPolicy.resolveA2dpRejectList(romReject, mode0))
        assertEquals(romRejectLea, BluetoothLowLatencyPolicy.resolveA2dpRejectLeaList(romRejectLea, mode0))
        assertFalse(
            BluetoothLowLatencyPolicy.isA2dpLowLatencyAllowed(
                packageName = "com.gamestar.perfectpiano",
                a2dpEngineMode = BluetoothLowLatencyPolicy.A2DP_ENGINE_REJECT_MODE,
                isLeaMode = true,
                romAcceptBaseline = romAccept,
                romRejectBaseline = romReject,
                romRejectLeaBaseline = romRejectLea,
                config = mode0,
            ),
        )
        assertTrue(
            BluetoothLowLatencyPolicy.isA2dpLowLatencyAllowed(
                packageName = "com.gamestar.perfectpiano",
                a2dpEngineMode = BluetoothLowLatencyPolicy.A2DP_ENGINE_REJECT_MODE,
                isLeaMode = false,
                romAcceptBaseline = romAccept,
                romRejectBaseline = romReject,
                romRejectLeaBaseline = romRejectLea,
                config = mode0,
            ),
        )

        // Mode 1: custom accept/reject overrides
        val mode1 = BluetoothLowLatencyConfig(
            mode = BluetoothLowLatencyPolicy.MODE_CUSTOM,
            a2dpAcceptList = setOf(userAccept, "com.rom.rejected", "com.rom.lea.blocked"),
            a2dpRejectList = setOf(userReject, "com.tencent.tmgp.sgame"),
        )
        assertEquals(
            setOf("com.gamestar.perfectpiano", userAccept, "com.rom.rejected", "com.rom.lea.blocked"),
            BluetoothLowLatencyPolicy.resolveA2dpAcceptList(romAccept, mode1),
        )
        assertEquals(
            setOf(userReject, "com.tencent.tmgp.sgame"),
            BluetoothLowLatencyPolicy.resolveA2dpRejectList(romReject, mode1),
        )
        assertEquals(
            setOf("com.gamestar.perfectpiano"),
            BluetoothLowLatencyPolicy.resolveA2dpRejectLeaList(romRejectLea, mode1),
        )
        // Engine REJECT_MODE ("1"): ROM reject overridden by user accept, user reject blocked
        assertTrue(
            BluetoothLowLatencyPolicy.isA2dpLowLatencyAllowed(
                "com.rom.rejected", BluetoothLowLatencyPolicy.A2DP_ENGINE_REJECT_MODE, false,
                romAccept, romReject, romRejectLea, mode1,
            ),
        )
        assertTrue(
            BluetoothLowLatencyPolicy.isA2dpLowLatencyAllowed(
                "com.rom.lea.blocked", BluetoothLowLatencyPolicy.A2DP_ENGINE_REJECT_MODE, true,
                romAccept, romReject, romRejectLea, mode1,
            ),
        )
        assertFalse(
            BluetoothLowLatencyPolicy.isA2dpLowLatencyAllowed(
                userReject, BluetoothLowLatencyPolicy.A2DP_ENGINE_REJECT_MODE, false,
                romAccept, romReject, romRejectLea, mode1,
            ),
        )
        // Engine ACCEPT_MODE ("2"): checks resolved accept list (userAccept allowed, rejected built-in blocked)
        assertTrue(
            BluetoothLowLatencyPolicy.isA2dpLowLatencyAllowed(
                userAccept, BluetoothLowLatencyPolicy.A2DP_ENGINE_ACCEPT_MODE, false,
                romAccept, romReject, romRejectLea, mode1,
            ),
        )
        assertFalse(
            BluetoothLowLatencyPolicy.isA2dpLowLatencyAllowed(
                "com.tencent.tmgp.sgame", BluetoothLowLatencyPolicy.A2DP_ENGINE_ACCEPT_MODE, false,
                romAccept, romReject, romRejectLea, mode1,
            ),
        )

        // Mode 2 (All Apps): allows any non-blank package except explicit user a2dpRejectList
        val mode2 = BluetoothLowLatencyConfig(
            mode = BluetoothLowLatencyPolicy.MODE_ALL_APPS,
            a2dpRejectList = setOf(userReject),
        )
        assertEquals(setOf(userReject), BluetoothLowLatencyPolicy.resolveA2dpRejectList(romReject, mode2))
        assertTrue(BluetoothLowLatencyPolicy.resolveA2dpRejectLeaList(romRejectLea, mode2).isEmpty())
        assertTrue(
            BluetoothLowLatencyPolicy.isA2dpLowLatencyAllowed(
                "com.gamestar.perfectpiano", BluetoothLowLatencyPolicy.A2DP_ENGINE_REJECT_MODE, true,
                romAccept, romReject, romRejectLea, mode2,
            ),
        )
        assertTrue(
            BluetoothLowLatencyPolicy.isA2dpLowLatencyAllowed(
                "com.any.unlisted.game", BluetoothLowLatencyPolicy.A2DP_ENGINE_ACCEPT_MODE, true,
                romAccept, romReject, romRejectLea, mode2,
            ),
        )
        assertFalse(
            BluetoothLowLatencyPolicy.isA2dpLowLatencyAllowed(
                userReject, BluetoothLowLatencyPolicy.A2DP_ENGINE_ACCEPT_MODE, false,
                romAccept, romReject, romRejectLea, mode2,
            ),
        )
        assertFalse(
            BluetoothLowLatencyPolicy.isA2dpLowLatencyAllowed(
                "", BluetoothLowLatencyPolicy.A2DP_ENGINE_ACCEPT_MODE, false,
                romAccept, romReject, romRejectLea, mode2,
            ),
        )
    }

    @Test
    fun `a2dp edit helpers prevent accept and reject contradictions`() {
        val builtInAccept = "com.miHoYo.Yuanshen"
        val customApp = "com.example.audio"

        var cfg = BluetoothLowLatencyConfig(mode = BluetoothLowLatencyPolicy.MODE_CUSTOM)
        cfg = cfg.addA2dpAccept(customApp)
        assertEquals(setOf(customApp), cfg.a2dpAcceptList)
        assertEquals(A2dpPackageOrigin.USER_ACCEPTED, cfg.a2dpOrigin(customApp))

        // Rejecting moves it cleanly out of accept
        cfg = cfg.addA2dpReject(customApp)
        assertTrue(cfg.a2dpAcceptList.isEmpty())
        assertEquals(setOf(customApp), cfg.a2dpRejectList)
        assertEquals(A2dpPackageOrigin.USER_REJECTED, cfg.a2dpOrigin(customApp))

        // Rejecting a built-in accept app, then accepting moves it to a2dpAcceptList so ROM/RUS rejects can be overridden
        cfg = cfg.addA2dpReject(builtInAccept)
        assertTrue(builtInAccept in cfg.a2dpRejectList)
        cfg = cfg.addA2dpAccept(builtInAccept)
        assertFalse(builtInAccept in cfg.a2dpRejectList)
        assertTrue(builtInAccept in cfg.a2dpAcceptList)
        assertEquals(A2dpPackageOrigin.USER_ACCEPTED, cfg.a2dpOrigin(builtInAccept))

        // Removing the explicit user accept reverts back to built-in default origin
        cfg = cfg.removeA2dpAccept(builtInAccept)
        assertFalse(builtInAccept in cfg.a2dpAcceptList)
        assertEquals(A2dpPackageOrigin.BUILT_IN_ACCEPTED, cfg.a2dpOrigin(builtInAccept))

        // Adding com.gamestar.perfectpiano (present in both A2DP_ACCEPT_DEFAULT and A2DP_REJECT_LEA_DEFAULT)
        // stays in a2dpAcceptList and unblocks it from resolveA2dpRejectLeaList on LEA earbuds
        val perfectPiano = "com.gamestar.perfectpiano"
        val leaUnblocked = BluetoothLowLatencyConfig(mode = BluetoothLowLatencyPolicy.MODE_CUSTOM)
            .addA2dpAccept(perfectPiano)
        assertTrue(perfectPiano in leaUnblocked.a2dpAcceptList)
        assertFalse(
            perfectPiano in BluetoothLowLatencyPolicy.resolveA2dpRejectLeaList(
                BuiltInBluetoothLowLatencyPackages.A2DP_REJECT_LEA_DEFAULT,
                leaUnblocked,
            ),
        )
        assertTrue(
            BluetoothLowLatencyPolicy.isA2dpLowLatencyAllowed(
                packageName = perfectPiano,
                a2dpEngineMode = BluetoothLowLatencyPolicy.A2DP_ENGINE_REJECT_MODE,
                isLeaMode = true,
                romAcceptBaseline = BuiltInBluetoothLowLatencyPackages.A2DP_ACCEPT_DEFAULT,
                romRejectBaseline = emptySet(),
                romRejectLeaBaseline = BuiltInBluetoothLowLatencyPackages.A2DP_REJECT_LEA_DEFAULT,
                config = leaUnblocked,
            ),
        )

        assertThrows(IllegalArgumentException::class.java) { cfg.addA2dpAccept("bad,pkg") }
        assertThrows(IllegalArgumentException::class.java) { cfg.addA2dpReject("bad") }
    }

    @Test
    fun `excludeDualMode explicitly excludes non-static RUS packages in Mode 1 and validates input`() {
        val rusPackage = "com.rus.dynamic.game"
        val romBaseline = BuiltInBluetoothLowLatencyPackages.DUAL_MODE_ALL + rusPackage

        var cfg = BluetoothLowLatencyConfig(
            mode = BluetoothLowLatencyPolicy.MODE_CUSTOM,
            dualModeAddList = setOf(rusPackage),
        )
        cfg = cfg.excludeDualMode(" $rusPackage ")
        assertFalse(rusPackage in cfg.dualModeAddList)
        assertTrue(rusPackage in cfg.dualModeDeleteList)
        assertEquals(DualModePackageOrigin.USER_EXCLUDED, cfg.dualModeOrigin(rusPackage))
        assertFalse(BluetoothLowLatencyPolicy.isDualModeAllowed(rusPackage, romBaseline, cfg))
        assertFalse(rusPackage in BluetoothLowLatencyPolicy.resolveDualModeList(romBaseline, cfg))

        // Also works in Mode 0 / Mode 2 and rejects invalid package names
        val mode0Excluded = BluetoothLowLatencyConfig(mode = BluetoothLowLatencyPolicy.MODE_DEFAULT)
            .excludeDualMode(rusPackage)
        assertTrue(rusPackage in mode0Excluded.dualModeDeleteList)
        val mode2Excluded = BluetoothLowLatencyConfig(mode = BluetoothLowLatencyPolicy.MODE_ALL_APPS)
            .excludeDualMode(rusPackage)
        assertTrue(rusPackage in mode2Excluded.dualModeDeleteList)
        assertFalse(BluetoothLowLatencyPolicy.isDualModeAllowed(rusPackage, romBaseline, mode2Excluded))

        assertThrows(IllegalArgumentException::class.java) { cfg.excludeDualMode("invalid") }
        assertThrows(IllegalArgumentException::class.java) { cfg.excludeDualMode("com.bad,pkg") }
    }

    @Test
    fun `all 5 preference keys survive PrefsBackupCodec JSON round trip`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("bt-ll-backup-roundtrip", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val original = BluetoothLowLatencyConfig(
            mode = BluetoothLowLatencyPolicy.MODE_CUSTOM,
            dualModeAddList = setOf("jp.co.craftegg.band", "com.custom.rhythm"),
            dualModeDeleteList = setOf("com.tencent.tmgp.sgame"),
            a2dpAcceptList = setOf("com.custom.a2dp"),
            a2dpRejectList = emptySet(),
        )

        val moduleData = JSONObject()
            .put(BluetoothLowLatencyPolicy.KEY_MODE, original.mode)
            .put(BluetoothLowLatencyPolicy.KEY_DUAL_MODE_ADD, JSONArray(original.dualModeAddList.toList()))
            .put(BluetoothLowLatencyPolicy.KEY_DUAL_MODE_DELETE, JSONArray(original.dualModeDeleteList.toList()))
            .put(BluetoothLowLatencyPolicy.KEY_A2DP_ACCEPT, JSONArray(original.a2dpAcceptList.toList()))
            .put(BluetoothLowLatencyPolicy.KEY_A2DP_REJECT, JSONArray(original.a2dpRejectList.toList()))
        val backup = JSONObject().put(
            ModulePrefs,
            JSONObject().put("target", "remote").put("data", moduleData),
        )

        val decoded = PrefsBackupCodec.decode(base64Encode(backup.toString()))
        val restoredData = requireNotNull(decoded.prefsData(ModulePrefs))
        val editor = prefs.edit()
        for (key in BluetoothLowLatencyPolicy.ALL_PREF_KEYS) {
            assertTrue("Backup should contain key $key", restoredData.has(key))
            PrefsBackupCodec.put(
                editor,
                key,
                restoredData.get(key),
                PrefsBackupCodec.recordedType(decoded, ModulePrefs, key),
            )
        }
        assertTrue(editor.commit())

        val restored = BluetoothLowLatencyConfig(
            mode = prefs.getString(BluetoothLowLatencyPolicy.KEY_MODE, BluetoothLowLatencyPolicy.MODE_DEFAULT)!!,
            dualModeAddList = prefs.getStringSet(BluetoothLowLatencyPolicy.KEY_DUAL_MODE_ADD, emptySet())!!.toPrefsSafeSet(),
            dualModeDeleteList = prefs.getStringSet(BluetoothLowLatencyPolicy.KEY_DUAL_MODE_DELETE, emptySet())!!.toPrefsSafeSet(),
            a2dpAcceptList = prefs.getStringSet(BluetoothLowLatencyPolicy.KEY_A2DP_ACCEPT, emptySet())!!.toPrefsSafeSet(),
            a2dpRejectList = prefs.getStringSet(BluetoothLowLatencyPolicy.KEY_A2DP_REJECT, emptySet())!!.toPrefsSafeSet(),
        )

        assertEquals(original, restored)
        assertTrue(restored.a2dpRejectList is HashSet<String>)
        assertTrue(restored.dualModeAddList is HashSet<String>)
    }
}
