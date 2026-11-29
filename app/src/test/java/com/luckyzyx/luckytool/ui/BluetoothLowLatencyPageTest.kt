package com.luckyzyx.luckytool.ui

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.luckyzyx.luckytool.R
import com.luckyzyx.luckytool.hook.scopes.bluetooth.BluetoothLowLatencyConfig
import com.luckyzyx.luckytool.hook.scopes.bluetooth.BluetoothLowLatencyPolicy
import com.luckyzyx.luckytool.hook.scopes.bluetooth.DualModePackageOrigin
import com.luckyzyx.luckytool.ui.compose.FunctionPageData
import com.luckyzyx.luckytool.ui.compose.components.PrefScopeBuilder
import com.luckyzyx.luckytool.ui.compose.scopes.ScopePageRegistry
import com.luckyzyx.luckytool.ui.compose.scopes.apps.OplusBluetoothPage
import com.luckyzyx.luckytool.ui.compose.scopes.apps.OplusGamesPage
import com.luckyzyx.luckytool.ui.compose.special.BluetoothLowLatencyPage
import com.luckyzyx.luckytool.ui.compose.special.DualModeRowItem
import com.luckyzyx.luckytool.ui.compose.special.dualModeRowPriorityTier
import com.luckyzyx.luckytool.ui.compose.special.isUnifiedEffective
import com.luckyzyx.luckytool.ui.compose.special.toggleUnifiedPackage
import com.luckyzyx.luckytool.utils.ModulePrefs
import com.luckyzyx.luckytool.utils.PrefState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
class BluetoothLowLatencyPageTest {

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

    private fun installPackage(pkg: String, label: String = pkg) {
        Shadows.shadowOf(context.packageManager).installPackage(
            PackageInfo().apply {
                packageName = pkg
                versionName = "15.0.0"
                longVersionCode = 150000000L
                applicationInfo = ApplicationInfo().apply {
                    packageName = pkg
                    nonLocalizedLabel = label
                }
            }
        )
    }

    private fun buildBluetoothPage(
        targetContext: Context = context,
        targetState: PrefState = state,
    ): PrefScopeBuilder {
        val builder = PrefScopeBuilder(targetState)
        builder.context = targetContext
        builder.beginBuild()
        OplusBluetoothPage.spec.content(builder)
        builder.computeSegments()
        return builder
    }

    @Test
    fun `OplusBluetoothPage hides when com_android_bluetooth is absent and shows when installed`() {
        assertFalse(OplusBluetoothPage.spec.isVisible(context))
        assertFalse(ScopePageRegistry.isPageReachable(context, "oplus_bluetooth"))

        installPackage(BluetoothLowLatencyPolicy.TARGET_PACKAGE, "Bluetooth")

        assertTrue(OplusBluetoothPage.spec.isVisible(context))
        assertTrue(ScopePageRegistry.isPageReachable(context, "oplus_bluetooth"))
    }

    @Test
    fun `OplusBluetoothPage conditionally reveals whitelist subpage and updates unified summary counts`() {
        installPackage(BluetoothLowLatencyPolicy.TARGET_PACKAGE, "Bluetooth")

        // Default mode ("0"): whitelist subpage hidden
        val defaultBuilder = buildBluetoothPage()
        val defaultKeys = defaultBuilder.entries.mapNotNull { it.indexKey }.toSet()
        assertTrue(BluetoothLowLatencyPolicy.KEY_MODE in defaultKeys)
        assertFalse("page:bluetooth_low_latency" in defaultKeys)

        // Custom mode ("1") with ROM defaults
        assertTrue(state.set(BluetoothLowLatencyPolicy.KEY_MODE, BluetoothLowLatencyPolicy.MODE_CUSTOM))
        val customEmptyBuilder = buildBluetoothPage()
        val customEmptyEntry = customEmptyBuilder.entries.firstOrNull { it.indexKey == "page:bluetooth_low_latency" }
        assertNotNull("Custom mode must emit bluetooth_low_latency page entry", customEmptyEntry)
        assertEquals(
            context.getString(R.string.bluetooth_low_latency_summary_default_rules),
            customEmptyEntry!!.indexSummary,
        )

        // Custom mode ("1") deduplicates union across Dual-Mode and A2DP sets:
        // added union = {com.example.one, com.example.two, com.example.a2dp} -> 3
        // excluded union = {com.tencent.ig, com.example.bad} -> 2
        assertTrue(state.set(BluetoothLowLatencyPolicy.KEY_DUAL_MODE_ADD, setOf("com.example.one", "com.example.two")))
        assertTrue(state.set(BluetoothLowLatencyPolicy.KEY_A2DP_ACCEPT, setOf("com.example.one", "com.example.a2dp")))
        assertTrue(state.set(BluetoothLowLatencyPolicy.KEY_DUAL_MODE_DELETE, setOf("com.tencent.ig")))
        assertTrue(state.set(BluetoothLowLatencyPolicy.KEY_A2DP_REJECT, setOf("com.tencent.ig", "com.example.bad")))
        val customCountBuilder = buildBluetoothPage()
        val customCountEntry = customCountBuilder.entries.first { it.indexKey == "page:bluetooth_low_latency" }
        assertEquals(
            context.getString(R.string.bluetooth_low_latency_summary_counts, 3, 2),
            customCountEntry.indexSummary,
        )

        // All-apps mode ("2") shows deduplicated excluded count
        assertTrue(state.set(BluetoothLowLatencyPolicy.KEY_MODE, BluetoothLowLatencyPolicy.MODE_ALL_APPS))
        val allAppsBuilder = buildBluetoothPage()
        val allAppsEntry = allAppsBuilder.entries.first { it.indexKey == "page:bluetooth_low_latency" }
        assertEquals(
            context.getString(R.string.bluetooth_low_latency_summary_all_apps, 2),
            allAppsEntry.indexSummary,
        )
    }

    @Test
    fun `BluetoothLowLatencyPage declares selfRendered and stays reachable when bluetooth is installed`() {
        val spec = ScopePageRegistry["bluetooth_low_latency"]
        assertNotNull(spec)
        assertTrue(spec!!.selfRendered)
        assertNotNull(spec.fullContent)
        assertTrue(spec.restartEnabled)
        assertEquals(listOf(BluetoothLowLatencyPolicy.TARGET_PACKAGE), spec.scopes.toList())
        assertTrue(ScopePageRegistry.buildIndex(context, spec).isEmpty())
        assertTrue(ScopePageRegistry.hasVisibleContent(context, spec))
        assertEquals(R.string.bluetooth_low_latency_whitelist, ScopePageRegistry.treeTitleRes["bluetooth_low_latency"])
        assertEquals("bluetooth_low_latency", ScopePageRegistry.pageTargetMap["bluetooth_low_latency"])
        assertEquals("oplus_bluetooth", ScopePageRegistry.pageTargetMap["oplus_bluetooth"])
        assertEquals(
            listOf(BluetoothLowLatencyPage.ACTION_RESET),
            spec.topActions.map { it.key },
        )

        assertFalse(ScopePageRegistry.isPageReachable(context, "bluetooth_low_latency"))
        installPackage(BluetoothLowLatencyPolicy.TARGET_PACKAGE, "Bluetooth")
        assertTrue(ScopePageRegistry.isPageReachable(context, "bluetooth_low_latency"))
    }

    @Test
    fun `FunctionPageData indexes OplusBluetoothPage in treeOrder and searchEntries`() {
        installPackage(BluetoothLowLatencyPolicy.TARGET_PACKAGE, "Bluetooth")
        installPackage("com.oplus.wirelesssettings", "Wireless")

        rawPrefs.edit()
            .putString(BluetoothLowLatencyPolicy.KEY_MODE, BluetoothLowLatencyPolicy.MODE_CUSTOM)
            .commit()

        val snapshot = FunctionPageData.buildSnapshot(context)
        val btRow = snapshot.rows.firstOrNull { it.pageKey == "oplus_bluetooth" }
        assertNotNull("oplus_bluetooth should appear in FunctionPageData rows", btRow)
        assertEquals(BluetoothLowLatencyPolicy.TARGET_PACKAGE, btRow!!.packName)
        assertNotNull(btRow.summary)
        assertNotEquals(BluetoothLowLatencyPolicy.TARGET_PACKAGE, btRow.summary)

        val wirelessIdx = snapshot.rows.indexOfFirst { it.pageKey == "oplus_wireless_settings" }
        val btIdx = snapshot.rows.indexOfFirst { it.pageKey == "oplus_bluetooth" }
        assertTrue("oplus_bluetooth should follow oplus_wireless_settings", wirelessIdx >= 0 && btIdx > wirelessIdx)

        val btSearchKeys = snapshot.searchEntries
            .filter { it.pageKey == "oplus_bluetooth" }
            .map { it.item.key }
            .toSet()
        assertTrue(BluetoothLowLatencyPolicy.KEY_MODE in btSearchKeys)
        assertTrue("page:bluetooth_low_latency" in btSearchKeys)
    }

    @Test
    fun `OplusGamesPage does not duplicate Bluetooth low-latency entry`() {
        installPackage("com.oplus.games", "Games")
        installPackage(BluetoothLowLatencyPolicy.TARGET_PACKAGE, "Bluetooth")

        val gamesBuilder = PrefScopeBuilder(state).apply {
            this.context = this@BluetoothLowLatencyPageTest.context
            beginBuild()
            OplusGamesPage.spec.content(this)
            computeSegments()
        }
        assertFalse(
            "Bluetooth low-latency settings should live solely under OplusBluetoothPage",
            gamesBuilder.entries.any { it.indexKey == "page:oplus_bluetooth" || it.indexKey == "page:bluetooth_low_latency" },
        )
    }

    @Test
    fun `OplusBluetoothPage repeated build does not write prefs or bump revision`() {
        installPackage(BluetoothLowLatencyPolicy.TARGET_PACKAGE, "Bluetooth")
        val nonDedup = TrackingNonDedupPrefs(rawPrefs)
        val overrideContext = SinglePrefsOverrideContext(context, ModulePrefs, nonDedup)
        val testState = PrefState.ofProvider { nonDedup }

        // First read registers the listener on PrefState (bumps revision once from 0 -> 1);
        // repeated DSL builds must neither write prefs nor advance revision again.
        buildBluetoothPage(overrideContext, testState)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        val afterFirst = testState.revision.value
        buildBluetoothPage(overrideContext, testState)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertEquals(0, nonDedup.writeCount)
        assertEquals(afterFirst, testState.revision.value)
    }

    @Test
    fun `toggleUnifiedPackage symmetrically syncs Dual-Mode and A2DP in Custom mode with zero residue`() {
        val base = BluetoothLowLatencyConfig(mode = BluetoothLowLatencyPolicy.MODE_CUSTOM)

        // User app: OFF -> ON -> OFF
        val userPkg = "com.example.rhythmgame"
        assertFalse(isUnifiedEffective(base, userPkg))

        val enabledUser = toggleUnifiedPackage(base, userPkg)
        assertTrue(isUnifiedEffective(enabledUser, userPkg))
        assertEquals(setOf(userPkg), enabledUser.dualModeAddList)
        assertEquals(setOf(userPkg), enabledUser.a2dpAcceptList)
        assertTrue(enabledUser.dualModeDeleteList.isEmpty())
        assertTrue(enabledUser.a2dpRejectList.isEmpty())

        val revertedUser = toggleUnifiedPackage(enabledUser, userPkg)
        assertFalse(isUnifiedEffective(revertedUser, userPkg))
        assertFalse(revertedUser.hasCustomRules())

        // ROM built-in app: ON -> OFF -> ON
        val builtInPkg = "com.tencent.ig"
        assertTrue(isUnifiedEffective(base, builtInPkg))

        val excludedBuiltIn = toggleUnifiedPackage(base, builtInPkg)
        assertFalse(isUnifiedEffective(excludedBuiltIn, builtInPkg))
        assertEquals(setOf(builtInPkg), excludedBuiltIn.dualModeDeleteList)
        assertEquals(setOf(builtInPkg), excludedBuiltIn.a2dpRejectList)
        assertTrue(excludedBuiltIn.dualModeAddList.isEmpty())
        assertTrue(excludedBuiltIn.a2dpAcceptList.isEmpty())

        val restoredBuiltIn = toggleUnifiedPackage(excludedBuiltIn, builtInPkg)
        assertTrue(isUnifiedEffective(restoredBuiltIn, builtInPkg))
        assertFalse(restoredBuiltIn.hasCustomRules())
    }

    @Test
    fun `toggleUnifiedPackage symmetrically syncs exclusions in All-Apps mode and ignores invalid names`() {
        val base = BluetoothLowLatencyConfig(mode = BluetoothLowLatencyPolicy.MODE_ALL_APPS)
        val pkg = "com.example.podcast"

        assertTrue(isUnifiedEffective(base, pkg))

        val excluded = toggleUnifiedPackage(base, pkg)
        assertFalse(isUnifiedEffective(excluded, pkg))
        assertEquals(setOf(pkg), excluded.dualModeDeleteList)
        assertEquals(setOf(pkg), excluded.a2dpRejectList)

        val reEnabled = toggleUnifiedPackage(excluded, pkg)
        assertTrue(isUnifiedEffective(reEnabled, pkg))
        assertFalse(reEnabled.hasCustomRules())

        // A package rejected only in a2dpRejectList still reflects OFF and toggles cleanly back ON
        val a2dpOnlyReject = base.copy(a2dpRejectList = setOf(pkg))
        assertFalse(isUnifiedEffective(a2dpOnlyReject, pkg))
        val cleared = toggleUnifiedPackage(a2dpOnlyReject, pkg)
        assertTrue(isUnifiedEffective(cleared, pkg))
        assertFalse(cleared.hasCustomRules())

        // Invalid package name is a safe no-op
        assertEquals(base, toggleUnifiedPackage(base, "not a valid pkg!"))
    }

    @Test
    fun `dualModeRowPriorityTier prioritizes installed and user-customized rows ahead of uninstalled built-ins`() {
        val installedBuiltIn = DualModeRowItem(
            packageName = "com.tencent.ig",
            displayName = "PUBG Mobile",
            appInfo = null,
            isInstalled = true,
            isGame = true,
            isSystem = false,
            effectiveEnabled = true,
            origin = DualModePackageOrigin.BUILT_IN_ACTIVE,
        )
        val uninstalledUserAdded = DualModeRowItem(
            packageName = "com.example.custom",
            displayName = "com.example.custom",
            appInfo = null,
            isInstalled = false,
            isGame = false,
            isSystem = false,
            effectiveEnabled = true,
            origin = DualModePackageOrigin.USER_ADDED,
        )
        val uninstalledExcludedBuiltIn = DualModeRowItem(
            packageName = "com.tencent.tmgp.cf",
            displayName = "com.tencent.tmgp.cf",
            appInfo = null,
            isInstalled = false,
            isGame = false,
            isSystem = false,
            effectiveEnabled = false,
            origin = DualModePackageOrigin.BUILT_IN_EXCLUDED,
        )
        val installedOther = DualModeRowItem(
            packageName = "com.example.app",
            displayName = "AccuBattery",
            appInfo = null,
            isInstalled = true,
            isGame = false,
            isSystem = false,
            effectiveEnabled = false,
            origin = null,
        )
        val uninstalledBuiltIn = DualModeRowItem(
            packageName = "com.activision.callofduty.shooter",
            displayName = "com.activision.callofduty.shooter",
            appInfo = null,
            isInstalled = false,
            isGame = false,
            isSystem = false,
            effectiveEnabled = true,
            origin = DualModePackageOrigin.BUILT_IN_ACTIVE,
        )

        val pinned = setOf(
            installedBuiltIn.packageName,
            uninstalledUserAdded.packageName,
            uninstalledExcludedBuiltIn.packageName,
            uninstalledBuiltIn.packageName,
        )

        assertEquals(0, dualModeRowPriorityTier(installedBuiltIn, pinned))
        assertEquals(0, dualModeRowPriorityTier(uninstalledUserAdded, pinned))
        assertEquals(0, dualModeRowPriorityTier(uninstalledExcludedBuiltIn, pinned))
        assertEquals(1, dualModeRowPriorityTier(installedOther, pinned))
        assertEquals(2, dualModeRowPriorityTier(uninstalledBuiltIn, pinned))
    }

    @Test
    fun `mode array entries and search hint are localized and non-empty`() {
        val entries = context.resources.getStringArray(R.array.bluetooth_low_latency_mode_entries)
        assertEquals(3, entries.size)
        entries.forEach { assertTrue(it.isNotBlank()) }

        assertTrue(context.getString(R.string.bluetooth_low_latency_search_hint).isNotBlank())
    }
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
