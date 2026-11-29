package com.luckyzyx.luckytool.hook.scopes.games

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HookGameGraphicsWhitelistTest {

    private val allCloudKeys = listOf(
        HookGameGraphicsWhitelist.CLOUD_KEY_FEATURE_FRAME_INSERT,
        HookGameGraphicsWhitelist.CLOUD_KEY_FEATURE_SUPER_RESOLUTION,
        HookGameGraphicsWhitelist.CLOUD_KEY_SR_AND_FRAME_INSERT_OPEN,
        HookGameGraphicsWhitelist.CLOUD_KEY_SUPER_RESOLUTION_CONFIG_FULL,
        HookGameGraphicsWhitelist.CLOUD_KEY_SUPER_RESOLUTION_CONFIG,
    )

    @Test
    fun `mode default passes through all cloud keys untouched`() {
        val cfg = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_DEFAULT,
            fiAddList = setOf("com.miHoYo.GenshinImpact"),
            srAddList = setOf("com.miHoYo.GenshinImpact"),
            fiExcludeList = setOf("com.tencent.ig"),
            srExcludeList = setOf("com.tencent.ig"),
        )

        for (key in allCloudKeys) {
            assertNull(HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(key, null, false, cfg))
            assertNull(HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(key, emptyMap<String, Any>(), true, cfg))
            assertNull(
                HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                    key,
                    mapOf("supportedGames" to "com.miHoYo.GenshinImpact"),
                    false,
                    cfg,
                ),
            )
            assertNull(
                HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                    key,
                    mapOf("supportedGames" to "com.tencent.ig"),
                    true,
                    cfg,
                ),
            )
        }
    }

    @Test
    fun `unknown null and blank cloud keys pass through untouched`() {
        val configs = listOf(
            GameGraphicsWhitelistConfig(
                mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
                fiAddList = setOf("com.miHoYo.GenshinImpact"),
                srAddList = setOf("com.miHoYo.GenshinImpact"),
            ),
            GameGraphicsWhitelistConfig(mode = GameGraphicsWhitelistPolicy.MODE_ALL_GAMES),
        )
        val ignoredKeys = listOf(
            null,
            "",
            "   ",
            "gpu_control_panel",
            "magic_voice_config",
            "one_plus_characteristic",
            "game_filter_config",
        )

        for (cfg in configs) {
            for (key in ignoredKeys) {
                assertNull(HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(key, null, false, cfg))
                assertNull(
                    HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                        key,
                        mapOf("supportedGames" to "com.miHoYo.GenshinImpact"),
                        true,
                        cfg,
                    ),
                )
            }
        }
    }

    @Test
    fun `global switches return true when params have no valid package name`() {
        val configs = listOf(
            GameGraphicsWhitelistConfig(mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM),
            GameGraphicsWhitelistConfig(mode = GameGraphicsWhitelistPolicy.MODE_ALL_GAMES),
        )
        val emptyOrNonPkgParams: List<Map<*, *>?> = listOf(
            null,
            emptyMap<String, Any>(),
            mapOf("supportedGames" to ""),
            mapOf("supportedGames" to "   "),
            mapOf("supportedGames" to 42),
            mapOf("packageName" to "  "),
            mapOf("otherKey" to "com.miHoYo.GenshinImpact"),
        )

        for (cfg in configs) {
            for (key in allCloudKeys) {
                for (params in emptyOrNonPkgParams) {
                    assertEquals(
                        "Expected true for key=$key params=$params mode=${cfg.mode}",
                        true,
                        HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(key, params, false, cfg),
                    )
                }
            }
        }
    }

    @Test
    fun `super resolution cloud keys evaluate supportedGames packageName and process suffixes in custom mode`() {
        val cfg = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
            fiAddList = setOf("com.fi.only.game"),
            srAddList = setOf("com.miHoYo.GenshinImpact", "com.mobile.legends"),
            srExcludeList = setOf("com.tencent.ig"),
        )
        val srKeys = listOf(
            HookGameGraphicsWhitelist.CLOUD_KEY_SUPER_RESOLUTION_CONFIG_FULL,
            HookGameGraphicsWhitelist.CLOUD_KEY_SUPER_RESOLUTION_CONFIG,
            HookGameGraphicsWhitelist.CLOUD_KEY_FEATURE_SUPER_RESOLUTION,
        )

        for (key in srKeys) {
            // Explicitly added via supportedGames and packageName fallback
            assertEquals(
                true,
                HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                    key,
                    mapOf("supportedGames" to "com.miHoYo.GenshinImpact"),
                    false,
                    cfg,
                ),
            )
            assertEquals(
                true,
                HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                    key,
                    mapOf("packageName" to "  com.miHoYo.GenshinImpact  "),
                    false,
                    cfg,
                ),
            )
            // Subprocess suffix normalized
            assertEquals(
                true,
                HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                    key,
                    mapOf("supportedGames" to "com.mobile.legends:UnityKillsMe"),
                    false,
                    cfg,
                ),
            )
            // supportedGames takes precedence over packageName
            assertEquals(
                false,
                HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                    key,
                    mapOf(
                        "supportedGames" to "com.tencent.ig",
                        "packageName" to "com.miHoYo.GenshinImpact",
                    ),
                    true,
                    cfg,
                ),
            )
            // Stock enabled game preserved when not excluded
            assertEquals(
                true,
                HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                    key,
                    mapOf("supportedGames" to "com.pubg.krmobile"),
                    true,
                    cfg,
                ),
            )
            // FI-only game does NOT enable SR
            assertEquals(
                false,
                HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                    key,
                    mapOf("supportedGames" to "com.fi.only.game"),
                    false,
                    cfg,
                ),
            )
            // Excluded stock game returns false (including :process suffix)
            assertEquals(
                false,
                HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                    key,
                    mapOf("supportedGames" to "com.tencent.ig:push"),
                    true,
                    cfg,
                ),
            )
        }
    }

    @Test
    fun `feature frame insert respects fi lists independently when package param present`() {
        val cfg = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
            fiAddList = setOf("com.fi.only.game"),
            fiExcludeList = setOf("com.tencent.ig"),
            srAddList = setOf("com.sr.only.game"),
        )
        val key = HookGameGraphicsWhitelist.CLOUD_KEY_FEATURE_FRAME_INSERT

        assertEquals(
            true,
            HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                key,
                mapOf("supportedGames" to "com.fi.only.game:render"),
                false,
                cfg,
            ),
        )
        assertEquals(
            false,
            HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                key,
                mapOf("supportedGames" to "com.sr.only.game"),
                false,
                cfg,
            ),
        )
        assertEquals(
            false,
            HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                key,
                mapOf("supportedGames" to "com.tencent.ig"),
                true,
                cfg,
            ),
        )
        assertEquals(
            true,
            HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                key,
                mapOf("supportedGames" to "com.pubg.krmobile"),
                true,
                cfg,
            ),
        )
    }

    @Test
    fun `mode all games unlocks eligible packages blocks system packages and honors exclusions`() {
        val cfg = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_ALL_GAMES,
            srAddList = setOf("com.oplus.custom.benchmark"),
            srExcludeList = setOf("com.tencent.ig", "com.excluded.game"),
        )
        val srKeys = listOf(
            HookGameGraphicsWhitelist.CLOUD_KEY_SUPER_RESOLUTION_CONFIG_FULL,
            HookGameGraphicsWhitelist.CLOUD_KEY_SUPER_RESOLUTION_CONFIG,
        )

        for (key in srKeys) {
            assertEquals(
                true,
                HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                    key,
                    mapOf("supportedGames" to "com.kurogame.wutheringwaves.global:game"),
                    false,
                    cfg,
                ),
            )
            assertEquals(
                false,
                HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                    key,
                    mapOf("supportedGames" to "com.android.systemui"),
                    false,
                    cfg,
                ),
            )
            assertEquals(
                false,
                HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                    key,
                    mapOf("supportedGames" to "com.oplus.games"),
                    false,
                    cfg,
                ),
            )
            assertEquals(
                false,
                HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                    key,
                    mapOf("supportedGames" to "com.google.android.gms"),
                    false,
                    cfg,
                ),
            )
            // Explicit add overrides system prefix deny guard
            assertEquals(
                true,
                HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                    key,
                    mapOf("supportedGames" to "com.oplus.custom.benchmark"),
                    false,
                    cfg,
                ),
            )
            // Explicit exclusions win over all-games and stock baseline
            assertEquals(
                false,
                HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                    key,
                    mapOf("supportedGames" to "com.tencent.ig"),
                    true,
                    cfg,
                ),
            )
            assertEquals(
                false,
                HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                    key,
                    mapOf("supportedGames" to "com.excluded.game:child"),
                    false,
                    cfg,
                ),
            )
        }
    }

    @Test
    fun `sr and frame insert open requires both fi and sr when package param present`() {
        val key = HookGameGraphicsWhitelist.CLOUD_KEY_SR_AND_FRAME_INSERT_OPEN
        val customCfg = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM,
            fiAddList = setOf("com.fi.only.game", "com.both.added.game"),
            srAddList = setOf("com.sr.only.game", "com.both.added.game"),
            fiExcludeList = setOf("com.stock.fi.excluded"),
            srExcludeList = setOf("com.stock.sr.excluded"),
        )

        // Global check without package param unlocks the kill-switch
        assertEquals(true, HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(key, null, false, customCfg))
        assertEquals(
            true,
            HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(key, emptyMap<String, Any>(), false, customCfg),
        )

        // Per-package check requires BOTH FI and SR
        assertEquals(
            false,
            HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                key,
                mapOf("supportedGames" to "com.fi.only.game"),
                false,
                customCfg,
            ),
        )
        assertEquals(
            false,
            HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                key,
                mapOf("supportedGames" to "com.sr.only.game"),
                false,
                customCfg,
            ),
        )
        assertEquals(
            true,
            HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                key,
                mapOf("supportedGames" to "com.both.added.game:UnityKillsMe"),
                false,
                customCfg,
            ),
        )
        assertEquals(
            false,
            HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                key,
                mapOf("supportedGames" to "com.stock.fi.excluded"),
                true,
                customCfg,
            ),
        )
        assertEquals(
            false,
            HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                key,
                mapOf("supportedGames" to "com.stock.sr.excluded"),
                true,
                customCfg,
            ),
        )
        assertEquals(
            true,
            HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                key,
                mapOf("supportedGames" to "com.pubg.krmobile"),
                true,
                customCfg,
            ),
        )

        // Mode all-games: eligible passes unless either feature is excluded; system packages denied
        val allGamesCfg = GameGraphicsWhitelistConfig(
            mode = GameGraphicsWhitelistPolicy.MODE_ALL_GAMES,
            fiExcludeList = setOf("com.fi.excluded.game"),
            srExcludeList = setOf("com.sr.excluded.game"),
        )
        assertEquals(
            true,
            HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                key,
                mapOf("supportedGames" to "com.miHoYo.GenshinImpact"),
                false,
                allGamesCfg,
            ),
        )
        assertEquals(
            false,
            HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                key,
                mapOf("supportedGames" to "com.fi.excluded.game"),
                false,
                allGamesCfg,
            ),
        )
        assertEquals(
            false,
            HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                key,
                mapOf("supportedGames" to "com.sr.excluded.game"),
                false,
                allGamesCfg,
            ),
        )
        assertEquals(
            false,
            HookGameGraphicsWhitelist.resolveCloudFunctionEnabled(
                key,
                mapOf("supportedGames" to "com.android.systemui"),
                false,
                allGamesCfg,
            ),
        )
    }
}
