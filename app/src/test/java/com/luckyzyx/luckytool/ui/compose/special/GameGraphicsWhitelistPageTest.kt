package com.luckyzyx.luckytool.ui.compose.special

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Bundle
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.luckyzyx.luckytool.R
import com.luckyzyx.luckytool.hook.scopes.games.GameGraphicsFeature
import com.luckyzyx.luckytool.hook.scopes.games.GameGraphicsPackageOrigin
import com.luckyzyx.luckytool.hook.scopes.games.GameGraphicsWhitelistConfig
import com.luckyzyx.luckytool.hook.scopes.games.GameGraphicsWhitelistPolicy
import com.luckyzyx.luckytool.ui.compose.FunctionPageData
import com.luckyzyx.luckytool.ui.compose.components.PrefScopeBuilder
import com.luckyzyx.luckytool.ui.compose.scopes.ScopePageRegistry
import com.luckyzyx.luckytool.ui.compose.scopes.apps.OplusGamesPage
import com.luckyzyx.luckytool.utils.ModulePrefs
import com.luckyzyx.luckytool.utils.PrefState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GameGraphicsWhitelistPageTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var rawPrefs: SharedPreferences
    private lateinit var state: PrefState

    @Before
    fun setUp() {
        rawPrefs = context.getSharedPreferences(ModulePrefs, Context.MODE_PRIVATE)
        rawPrefs.edit().clear().commit()
        PrefState.invalidate(ModulePrefs)
        state = PrefState.ofProvider { rawPrefs }
    }

    private fun installGamesPackage(
        versionName: String = "10.41.21",
        versionCode: Long = 100410021L,
        versionCommit: String? = "6995e66",
    ) {
        Shadows.shadowOf(context.packageManager).installPackage(
            PackageInfo().apply {
                packageName = GameGraphicsWhitelistPolicy.PACKAGE_GAMES
                this.versionName = versionName
                longVersionCode = versionCode
                applicationInfo = ApplicationInfo().apply {
                    packageName = GameGraphicsWhitelistPolicy.PACKAGE_GAMES
                    nonLocalizedLabel = "Games"
                    if (versionCommit != null) {
                        metaData = Bundle().apply { putString("versionCommit", versionCommit) }
                    }
                }
            }
        )
    }

    private fun buildGamesPage(
        targetContext: Context = context,
        targetState: PrefState = state,
    ): PrefScopeBuilder {
        val builder = PrefScopeBuilder(targetState)
        builder.context = targetContext
        builder.beginBuild()
        OplusGamesPage.spec.content(builder)
        builder.computeSegments()
        return builder
    }

    @Test
    fun `OplusGamesPage shows graphics whitelist mode on v10+ and v9 with deduplicated summary counts`() {
        for (version in listOf("10.41.21", "9.8.0")) {
            rawPrefs.edit().clear().commit()
            PrefState.invalidate(ModulePrefs)
            state = PrefState.ofProvider { rawPrefs }
            installGamesPackage(versionName = version)

            // Default mode ("0"): mode list emitted, whitelist subpage hidden
            val defaultBuilder = buildGamesPage()
            val defaultKeys = defaultBuilder.entries.mapNotNull { it.indexKey }.toSet()
            assertTrue("Version $version must emit KEY_MODE", GameGraphicsWhitelistPolicy.KEY_MODE in defaultKeys)
            assertFalse("Version $version must hide whitelist subpage in Default mode", "page:game_graphics_whitelist" in defaultKeys)

            // Custom mode ("1") with ROM defaults
            assertTrue(state.set(GameGraphicsWhitelistPolicy.KEY_MODE, GameGraphicsWhitelistPolicy.MODE_CUSTOM))
            val customEmptyEntry = buildGamesPage().entries.firstOrNull { it.indexKey == "page:game_graphics_whitelist" }
            assertNotNull("Version $version must emit whitelist subpage in Custom mode", customEmptyEntry)
            assertEquals(
                context.getString(R.string.game_graphics_summary_default_rules),
                customEmptyEntry!!.indexSummary,
            )

            // Custom mode ("1") deduplicates union across FI and SR sets:
            // added union = {genshin, wuwa, hsr} -> 3
            // excluded union = {com.tencent.ig, com.mobile.legends} -> 2
            assertTrue(
                state.set(
                    GameGraphicsWhitelistPolicy.KEY_FI_ADD,
                    HashSet(setOf("com.miHoYo.GenshinImpact", "com.kurogame.wutheringwaves.global")),
                )
            )
            assertTrue(
                state.set(
                    GameGraphicsWhitelistPolicy.KEY_SR_ADD,
                    HashSet(setOf("com.miHoYo.GenshinImpact", "com.HoYoverse.hkrpgoversea")),
                )
            )
            assertTrue(
                state.set(
                    GameGraphicsWhitelistPolicy.KEY_FI_EXCLUDE,
                    HashSet(setOf("com.tencent.ig")),
                )
            )
            assertTrue(
                state.set(
                    GameGraphicsWhitelistPolicy.KEY_SR_EXCLUDE,
                    HashSet(setOf("com.tencent.ig", "com.mobile.legends")),
                )
            )
            val customCountEntry = buildGamesPage().entries.first { it.indexKey == "page:game_graphics_whitelist" }
            assertEquals(
                context.getString(R.string.game_graphics_summary_counts, 3, 2),
                customCountEntry.indexSummary,
            )

            // All-games mode ("2") shows deduplicated excluded count
            assertTrue(state.set(GameGraphicsWhitelistPolicy.KEY_MODE, GameGraphicsWhitelistPolicy.MODE_ALL_GAMES))
            val allGamesEntry = buildGamesPage().entries.first { it.indexKey == "page:game_graphics_whitelist" }
            assertEquals(
                context.getString(R.string.game_graphics_summary_all_games, 2),
                allGamesEntry.indexSummary,
            )
        }
    }

    @Test
    fun `GameGraphicsWhitelistPage declares selfRendered, safe non-system scopes, and registry entries`() {
        val spec = ScopePageRegistry["game_graphics_whitelist"]
        assertNotNull(spec)
        assertTrue(spec!!.selfRendered)
        assertNotNull(spec.fullContent)
        assertTrue(spec.restartEnabled)
        assertEquals(
            listOf(GameGraphicsWhitelistPolicy.PACKAGE_GAMES, GameGraphicsWhitelistPolicy.PACKAGE_COSA),
            spec.scopes.toList(),
        )
        assertFalse("android" in spec.scopes)
        assertFalse("system" in spec.scopes)
        assertFalse("android" in OplusGamesPage.spec.scopes)
        assertFalse("system" in OplusGamesPage.spec.scopes)
        assertTrue(ScopePageRegistry.buildIndex(context, spec).isEmpty())
        assertTrue(ScopePageRegistry.hasVisibleContent(context, spec))
        assertEquals(R.string.game_graphics_whitelist, ScopePageRegistry.treeTitleRes["game_graphics_whitelist"])
        assertEquals("game_graphics_whitelist", ScopePageRegistry.pageTargetMap["game_graphics_whitelist"])
        assertEquals(
            listOf(GameGraphicsWhitelistPage.ACTION_RESET),
            spec.topActions.map { it.key },
        )

        assertFalse(ScopePageRegistry.isPageReachable(context, "game_graphics_whitelist"))
        installGamesPackage()
        assertTrue(ScopePageRegistry.isPageReachable(context, "game_graphics_whitelist"))
    }

    @Test
    fun `FunctionPageData indexes game graphics settings under oplus_games`() {
        installGamesPackage()
        rawPrefs.edit()
            .putString(GameGraphicsWhitelistPolicy.KEY_MODE, GameGraphicsWhitelistPolicy.MODE_CUSTOM)
            .commit()

        val snapshot = FunctionPageData.buildSnapshot(context)
        val gamesRow = snapshot.rows.firstOrNull { it.pageKey == "oplus_games" }
        assertNotNull("oplus_games should appear in FunctionPageData rows", gamesRow)

        val gamesSearchKeys = snapshot.searchEntries
            .filter { it.pageKey == "oplus_games" }
            .map { it.item.key }
            .toSet()
        assertTrue(GameGraphicsWhitelistPolicy.KEY_MODE in gamesSearchKeys)
        assertTrue("page:game_graphics_whitelist" in gamesSearchKeys)
    }

    @Test
    fun `OplusGamesPage repeated build does not write prefs or bump revision`() {
        installGamesPackage()
        val nonDedup = TrackingNonDedupPrefs(rawPrefs)
        val overrideContext = SinglePrefsOverrideContext(context, ModulePrefs, nonDedup)
        val testState = PrefState.ofProvider { nonDedup }

        assertTrue(testState.set(GameGraphicsWhitelistPolicy.KEY_MODE, GameGraphicsWhitelistPolicy.MODE_CUSTOM))
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        // First build may save com.oplus.games version metadata once; repeated build must write nothing.
        buildGamesPage(overrideContext, testState)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        val writesAfterFirst = nonDedup.writeCount
        val revisionAfterFirst = testState.revision.value

        buildGamesPage(overrideContext, testState)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertEquals(writesAfterFirst, nonDedup.writeCount)
        assertEquals(revisionAfterFirst, testState.revision.value)
    }

    @Test
    fun `UI toggle helpers keep FI and SR independent and zero-residue`() {
        val base = GameGraphicsWhitelistConfig(mode = GameGraphicsWhitelistPolicy.MODE_CUSTOM)
        val userPkg = "com.miHoYo.GenshinImpact"
        val builtInPkg = "com.tencent.ig"

        val bothOn = toggleGameGraphicsBoth(base, userPkg)
        assertTrue(bothOn.isFeatureEffective(GameGraphicsFeature.FRAME_INTERPOLATION, userPkg))
        assertTrue(bothOn.isFeatureEffective(GameGraphicsFeature.SUPER_RESOLUTION, userPkg))

        val fiOffSrOn = toggleGameGraphicsFeature(bothOn, GameGraphicsFeature.FRAME_INTERPOLATION, userPkg)
        assertFalse(fiOffSrOn.isFeatureEffective(GameGraphicsFeature.FRAME_INTERPOLATION, userPkg))
        assertTrue(fiOffSrOn.isFeatureEffective(GameGraphicsFeature.SUPER_RESOLUTION, userPkg))

        val bothOff = toggleGameGraphicsBoth(fiOffSrOn, userPkg)
        assertFalse(bothOff.hasCustomRules())

        val builtInNoSr = toggleGameGraphicsFeature(base, GameGraphicsFeature.SUPER_RESOLUTION, builtInPkg)
        assertTrue(builtInNoSr.isFeatureEffective(GameGraphicsFeature.FRAME_INTERPOLATION, builtInPkg))
        assertFalse(builtInNoSr.isFeatureEffective(GameGraphicsFeature.SUPER_RESOLUTION, builtInPkg))
        val builtInRestored = toggleGameGraphicsFeature(builtInNoSr, GameGraphicsFeature.SUPER_RESOLUTION, builtInPkg)
        assertFalse(builtInRestored.hasCustomRules())

        assertEquals(base, toggleGameGraphicsBoth(base, "invalid pkg!"))
    }

    @Test
    fun `gameGraphicsRowPriorityTier prioritizes installed and user-customized rows ahead of uninstalled built-ins`() {
        val installedBuiltIn = sampleRow(
            pkg = "com.tencent.ig",
            isInstalled = true,
            isGame = true,
            fiEffective = true,
            srEffective = true,
            fiOrigin = GameGraphicsPackageOrigin.BUILT_IN_ACTIVE,
            srOrigin = GameGraphicsPackageOrigin.BUILT_IN_ACTIVE,
        )
        val uninstalledUserAdded = sampleRow(
            pkg = "com.example.custom",
            isInstalled = false,
            isGame = false,
            fiEffective = true,
            srEffective = false,
            fiOrigin = GameGraphicsPackageOrigin.USER_ADDED,
            srOrigin = null,
        )
        val uninstalledExcludedBuiltIn = sampleRow(
            pkg = "com.pubg.krmobile",
            isInstalled = false,
            isGame = false,
            fiEffective = false,
            srEffective = false,
            fiOrigin = GameGraphicsPackageOrigin.BUILT_IN_EXCLUDED,
            srOrigin = GameGraphicsPackageOrigin.BUILT_IN_EXCLUDED,
        )
        val installedOther = sampleRow(
            pkg = "com.example.installedgame",
            isInstalled = true,
            isGame = true,
            fiEffective = false,
            srEffective = false,
            fiOrigin = null,
            srOrigin = null,
        )
        val uninstalledBuiltIn = sampleRow(
            pkg = "com.vng.pubgmobile",
            isInstalled = false,
            isGame = false,
            fiEffective = true,
            srEffective = true,
            fiOrigin = GameGraphicsPackageOrigin.BUILT_IN_ACTIVE,
            srOrigin = GameGraphicsPackageOrigin.BUILT_IN_ACTIVE,
        )
        val uninstalledOther = sampleRow(
            pkg = "com.example.unpinned",
            isInstalled = false,
            isGame = false,
            fiEffective = false,
            srEffective = false,
            fiOrigin = null,
            srOrigin = null,
        )

        val pinned = setOf(
            installedBuiltIn.packageName,
            uninstalledUserAdded.packageName,
            uninstalledExcludedBuiltIn.packageName,
            uninstalledBuiltIn.packageName,
        )

        assertEquals(0, gameGraphicsRowPriorityTier(installedBuiltIn, pinned))
        assertEquals(0, gameGraphicsRowPriorityTier(uninstalledUserAdded, pinned))
        assertEquals(0, gameGraphicsRowPriorityTier(uninstalledExcludedBuiltIn, pinned))
        assertEquals(1, gameGraphicsRowPriorityTier(installedOther, pinned))
        assertEquals(2, gameGraphicsRowPriorityTier(uninstalledBuiltIn, pinned))
        assertEquals(3, gameGraphicsRowPriorityTier(uninstalledOther, pinned))
    }

    @Test
    fun `matchesGameGraphicsFilters keeps games, built-ins, and user-customized apps visible under gamesOnly default`() {
        val installedGame = sampleRow("com.miHoYo.GenshinImpact", displayName = "Genshin Impact", isInstalled = true, isGame = true)
        val uninstalledBuiltIn = sampleRow(
            pkg = "com.tencent.ig",
            isInstalled = false,
            isGame = false,
            fiEffective = true,
            srEffective = true,
            fiOrigin = GameGraphicsPackageOrigin.BUILT_IN_ACTIVE,
            srOrigin = GameGraphicsPackageOrigin.BUILT_IN_ACTIVE,
        )
        val userAddedEmulator = sampleRow(
            pkg = "org.emulator.retro",
            displayName = "Retro Emulator",
            isInstalled = true,
            isGame = false,
            fiEffective = true,
            srEffective = true,
            fiOrigin = GameGraphicsPackageOrigin.USER_ADDED,
            srOrigin = GameGraphicsPackageOrigin.USER_ADDED,
        )
        val regularNonGame = sampleRow("com.example.notes", displayName = "Notes", isInstalled = true, isGame = false)
        val systemApp = sampleRow("com.android.settings", displayName = "Settings", isInstalled = true, isGame = false, isSystem = true)

        // Default filters: gamesOnly = true, showSystemApps = false, statusFilter = ALL
        assertTrue(matchesGameGraphicsFilters(installedGame, true, false, GameGraphicsStatusFilter.ALL, ""))
        assertTrue(matchesGameGraphicsFilters(uninstalledBuiltIn, true, false, GameGraphicsStatusFilter.ALL, ""))
        assertTrue(matchesGameGraphicsFilters(userAddedEmulator, true, false, GameGraphicsStatusFilter.ALL, ""))
        assertFalse(matchesGameGraphicsFilters(regularNonGame, true, false, GameGraphicsStatusFilter.ALL, ""))
        assertFalse(matchesGameGraphicsFilters(systemApp, true, false, GameGraphicsStatusFilter.ALL, ""))

        // Disabling gamesOnly reveals regular non-game apps while still respecting showSystemApps
        assertTrue(matchesGameGraphicsFilters(regularNonGame, false, false, GameGraphicsStatusFilter.ALL, ""))
        assertFalse(matchesGameGraphicsFilters(systemApp, false, false, GameGraphicsStatusFilter.ALL, ""))
        assertTrue(matchesGameGraphicsFilters(systemApp, false, true, GameGraphicsStatusFilter.ALL, ""))

        // Status filters and case-insensitive search
        assertTrue(matchesGameGraphicsFilters(userAddedEmulator, true, false, GameGraphicsStatusFilter.USER_ADDED, "retro"))
        assertFalse(matchesGameGraphicsFilters(uninstalledBuiltIn, true, false, GameGraphicsStatusFilter.USER_ADDED, ""))
        assertTrue(matchesGameGraphicsFilters(uninstalledBuiltIn, true, false, GameGraphicsStatusFilter.BUILT_IN, "tencent"))
        assertFalse(matchesGameGraphicsFilters(uninstalledBuiltIn, true, false, GameGraphicsStatusFilter.INSTALLED, ""))
        assertTrue(matchesGameGraphicsFilters(installedGame, true, false, GameGraphicsStatusFilter.INSTALLED, "GENSHIN"))
    }

    @Test
    fun `resolveRowStatusBadges avoids redundant Game and contradictory User+Excluded tags`() {
        val untouchedGame = sampleRow(
            pkg = "com.miHoYo.GenshinImpact",
            isInstalled = true,
            isGame = true,
        )
        assertEquals(emptyList<GameGraphicsBadgeKind>(), resolveRowStatusBadges(untouchedGame, isAllGamesMode = false, gamesOnly = true))
        assertEquals(listOf(GameGraphicsBadgeKind.GAME), resolveRowStatusBadges(untouchedGame, isAllGamesMode = false, gamesOnly = false))

        val mixedNonBuiltIn = sampleRow(
            pkg = "com.miHoYo.GenshinImpact",
            isInstalled = true,
            isGame = true,
            fiEffective = true,
            srEffective = false,
            fiOrigin = GameGraphicsPackageOrigin.USER_ADDED,
            srOrigin = GameGraphicsPackageOrigin.USER_EXCLUDED,
        )
        val customMixed = resolveRowStatusBadges(mixedNonBuiltIn, isAllGamesMode = false, gamesOnly = true)
        assertFalse(
            "Custom mode must not show User and Excluded simultaneously",
            GameGraphicsBadgeKind.USER_ADDED in customMixed && GameGraphicsBadgeKind.EXCLUDED in customMixed,
        )
        assertEquals(listOf(GameGraphicsBadgeKind.USER_ADDED), customMixed)

        val allGamesMixed = resolveRowStatusBadges(mixedNonBuiltIn, isAllGamesMode = true, gamesOnly = true)
        assertFalse(
            "All-games mode must not show User and Excluded simultaneously",
            GameGraphicsBadgeKind.USER_ADDED in allGamesMixed && GameGraphicsBadgeKind.EXCLUDED in allGamesMixed,
        )
        assertEquals(listOf(GameGraphicsBadgeKind.EXCLUDED), allGamesMixed)

        val excludedBuiltIn = sampleRow(
            pkg = "com.tencent.ig",
            isInstalled = false,
            isGame = false,
            fiEffective = false,
            srEffective = true,
            fiOrigin = GameGraphicsPackageOrigin.BUILT_IN_EXCLUDED,
            srOrigin = GameGraphicsPackageOrigin.BUILT_IN_ACTIVE,
        )
        assertEquals(
            listOf(
                GameGraphicsBadgeKind.BUILT_IN,
                GameGraphicsBadgeKind.EXCLUDED,
                GameGraphicsBadgeKind.UNINSTALLED,
            ),
            resolveRowStatusBadges(excludedBuiltIn, isAllGamesMode = false, gamesOnly = true),
        )

        val manualSystemOverride = sampleRow(
            pkg = "com.android.settings",
            isInstalled = true,
            isGame = false,
            isSystem = true,
            fiEffective = true,
            srEffective = true,
            fiOrigin = GameGraphicsPackageOrigin.USER_ADDED,
            srOrigin = GameGraphicsPackageOrigin.USER_ADDED,
        )
        assertEquals(
            listOf(GameGraphicsBadgeKind.USER_ADDED),
            resolveRowStatusBadges(manualSystemOverride, isAllGamesMode = true, gamesOnly = false),
        )
    }

    @Test
    fun `mode array entries and core localized strings are non-empty`() {
        val entries = context.resources.getStringArray(R.array.game_graphics_mode_entries)
        assertEquals(3, entries.size)
        entries.forEach { assertTrue(it.isNotBlank()) }

        assertTrue(context.getString(R.string.game_graphics_search_hint).isNotBlank())
        assertTrue(context.getString(R.string.game_graphics_chip_fi).isNotBlank())
        assertTrue(context.getString(R.string.game_graphics_chip_sr).isNotBlank())
        assertTrue(context.getString(R.string.game_graphics_show_all_apps).isNotBlank())
        val infoSummary = context.getString(R.string.game_graphics_info_summary)
        assertTrue(infoSummary.isNotBlank())
        assertFalse(
            "info_summary must reflect native ColorX shim support without stale caveat",
            infoSummary.contains("requires ColorX engine support", ignoreCase = true),
        )
    }

    private fun sampleRow(
        pkg: String,
        displayName: String = pkg,
        isInstalled: Boolean = true,
        isGame: Boolean = false,
        isSystem: Boolean = false,
        fiEffective: Boolean = false,
        srEffective: Boolean = false,
        fiOrigin: GameGraphicsPackageOrigin? = null,
        srOrigin: GameGraphicsPackageOrigin? = null,
    ) = GameGraphicsRowItem(
        packageName = pkg,
        displayName = displayName,
        appInfo = null,
        isInstalled = isInstalled,
        isGame = isGame,
        isSystem = isSystem,
        fiEffective = fiEffective,
        srEffective = srEffective,
        fiOrigin = fiOrigin,
        srOrigin = srOrigin,
    )
}

private class TrackingNonDedupPrefs(private val delegate: SharedPreferences) : SharedPreferences {
    private val listeners = CopyOnWriteArrayList<SharedPreferences.OnSharedPreferenceChangeListener>()
    var writeCount: Int = 0
        private set

    override fun getAll(): MutableMap<String, *> = delegate.all
    override fun getString(key: String, defValue: String?): String? = delegate.getString(key, defValue)
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
        delegate.getStringSet(key, defValues)
    override fun getInt(key: String, defValue: Int): Int = delegate.getInt(key, defValue)
    override fun getLong(key: String, defValue: Long): Long = delegate.getLong(key, defValue)
    override fun getFloat(key: String, defValue: Float): Float = delegate.getFloat(key, defValue)
    override fun getBoolean(key: String, defValue: Boolean): Boolean = delegate.getBoolean(key, defValue)
    override fun contains(key: String): Boolean = delegate.contains(key)
    override fun edit(): SharedPreferences.Editor = Editor()

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener,
    ) {
        listeners.add(listener)
    }

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener,
    ) {
        listeners.remove(listener)
    }

    private inner class Editor : SharedPreferences.Editor {
        private val target = delegate.edit()
        private val touched = LinkedHashSet<String>()
        private var cleared = false

        override fun putString(key: String, value: String?) = apply {
            target.putString(key, value)
            touched.add(key)
        }
        override fun putStringSet(key: String, values: MutableSet<String>?) = apply {
            target.putStringSet(key, values)
            touched.add(key)
        }
        override fun putInt(key: String, value: Int) = apply {
            target.putInt(key, value)
            touched.add(key)
        }
        override fun putLong(key: String, value: Long) = apply {
            target.putLong(key, value)
            touched.add(key)
        }
        override fun putFloat(key: String, value: Float) = apply {
            target.putFloat(key, value)
            touched.add(key)
        }
        override fun putBoolean(key: String, value: Boolean) = apply {
            target.putBoolean(key, value)
            touched.add(key)
        }
        override fun remove(key: String) = apply {
            target.remove(key)
            touched.add(key)
        }
        override fun clear() = apply {
            target.clear()
            cleared = true
        }
        override fun commit(): Boolean {
            writeCount++
            val ok = target.commit()
            if (ok) notifyListeners()
            return ok
        }
        override fun apply() {
            writeCount++
            target.apply()
            notifyListeners()
        }

        private fun notifyListeners() {
            val owner = this@TrackingNonDedupPrefs
            if (cleared) listeners.forEach { it.onSharedPreferenceChanged(owner, null) }
            touched.forEach { key -> listeners.forEach { it.onSharedPreferenceChanged(owner, key) } }
        }
    }
}

private class SinglePrefsOverrideContext(
    base: Context,
    private val prefsName: String,
    private val prefs: SharedPreferences,
) : ContextWrapper(base) {
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        if (name == prefsName) prefs else super.getSharedPreferences(name, mode)
}
