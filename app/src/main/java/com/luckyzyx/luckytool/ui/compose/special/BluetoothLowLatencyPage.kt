@file:OptIn(ExperimentalLayoutApi::class)

package com.luckyzyx.luckytool.ui.compose.special

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luckyzyx.luckytool.R
import com.luckyzyx.luckytool.data.AppInfo
import com.luckyzyx.luckytool.hook.scopes.bluetooth.BluetoothLowLatencyConfig
import com.luckyzyx.luckytool.hook.scopes.bluetooth.BluetoothLowLatencyPolicy
import com.luckyzyx.luckytool.hook.scopes.bluetooth.BuiltInBluetoothLowLatencyPackages
import com.luckyzyx.luckytool.hook.scopes.bluetooth.DualModePackageOrigin
import com.luckyzyx.luckytool.hook.scopes.bluetooth.PackageNameValidator
import com.luckyzyx.luckytool.ui.compose.components.PrefGroup
import com.luckyzyx.luckytool.ui.compose.components.PrefRow
import com.luckyzyx.luckytool.ui.compose.components.PrefScopeBuilder
import com.luckyzyx.luckytool.ui.compose.components.rememberAppIconPainter
import com.luckyzyx.luckytool.ui.compose.components.material.MaterialItem
import com.luckyzyx.luckytool.ui.compose.components.material.MaterialListItem
import com.luckyzyx.luckytool.ui.compose.components.material.MaterialSwitch
import com.luckyzyx.luckytool.ui.compose.components.miuix.MiuixListItem
import com.luckyzyx.luckytool.ui.compose.components.miuix.MiuixPrefDefaults
import com.luckyzyx.luckytool.ui.compose.components.miuix.MiuixPrefItem
import com.luckyzyx.luckytool.ui.compose.components.miuix.MiuixRadioItem
import com.luckyzyx.luckytool.ui.compose.components.miuix.MiuixSwitchItem
import com.luckyzyx.luckytool.ui.compose.scopes.ScopePageAction
import com.luckyzyx.luckytool.ui.compose.scopes.ScopePageSpec
import com.luckyzyx.luckytool.ui.theme.LocalUiMode
import com.luckyzyx.luckytool.ui.theme.UiMode
import com.luckyzyx.luckytool.utils.ModulePrefs
import com.luckyzyx.luckytool.utils.PackageUtils
import com.luckyzyx.luckytool.utils.PackageUtils.Companion.toAppInfo
import com.luckyzyx.luckytool.utils.checkPackName
import com.luckyzyx.luckytool.utils.sendPrefsKey
import com.luckyzyx.luckytool.utils.showToast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.basic.Switch as MiuixSwitch
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextButton as MiuixTextButton

/**
 * 蓝牙游戏低延迟白名单编辑页（单屏统一开关：同步管理双模超低延迟与 A2DP 低延迟）。
 *
 * 单文件双线（Material 3 Expressive + Miuix）：每次切换同步更新 [BluetoothLowLatencyConfig] 的
 * Dual-Mode 与 A2DP 集合，写入 ModulePrefs（经 PrefState 传递新 HashSet 并推进 revision）后，
 * 立即通过 `sendPrefsKey("com.android.bluetooth", ...)` 热同步至蓝牙进程。
 */
object BluetoothLowLatencyPage {

    internal const val ACTION_RESET = "reset"

    internal var refresh: (suspend () -> Unit)? = null

    val spec = ScopePageSpec(
        pageKey = "bluetooth_low_latency",
        prefsName = ModulePrefs,
        packName = BluetoothLowLatencyPolicy.TARGET_PACKAGE,
        scopes = arrayOf(BluetoothLowLatencyPolicy.TARGET_PACKAGE),
        restartEnabled = true,
        isVisible = { checkPackName(BluetoothLowLatencyPolicy.TARGET_PACKAGE) },
        selfRendered = true,
        onRefresh = { refresh?.invoke() },
        fullContent = { builder -> BluetoothLowLatencyContent(builder) },
        topActions = listOf(
            ScopePageAction(
                key = ACTION_RESET,
                labelRes = R.string.bluetooth_low_latency_action_reset,
            ),
        ),
    ) { }
}

internal enum class DualModeStatusFilter {
    ALL,
    USER_ADDED,
    BUILT_IN,
    EXCLUDED,
    INSTALLED,
}

private enum class StatusPillTone {
    PRIMARY,
    OUTLINED,
    ERROR,
    MUTED,
}

private data class StatusPillSpec(
    val label: String,
    val tone: StatusPillTone,
)

internal data class InstalledPackageEntry(
    val appInfo: AppInfo,
    val isGame: Boolean,
)

internal data class DualModeRowItem(
    val packageName: String,
    val displayName: String,
    val appInfo: AppInfo?,
    val isInstalled: Boolean,
    val isGame: Boolean,
    val isSystem: Boolean,
    val effectiveEnabled: Boolean,
    val origin: DualModePackageOrigin?,
)

/**
 * 统一开关的当前生效态：
 * - All-Apps 模式下只要未被任一排除列表拒绝即为开启；
 * - Custom / Default 模式下以双模白名单生效态为准（内置基准为 ROM 40 项）。
 */
internal fun isUnifiedEffective(
    config: BluetoothLowLatencyConfig,
    packageName: String,
): Boolean {
    val pkg = PackageNameValidator.normalize(packageName)
    if (pkg.isEmpty()) return false
    return if (config.normalizedMode == BluetoothLowLatencyPolicy.MODE_ALL_APPS) {
        pkg !in config.dualModeDeleteList && pkg !in config.a2dpRejectList
    } else {
        config.isDualModeEffective(pkg)
    }
}

/**
 * 统一开关切换：对称更新 Dual-Mode 与 A2DP 两组列表，回切时不留残留键值。
 */
internal fun toggleUnifiedPackage(
    config: BluetoothLowLatencyConfig,
    packageName: String,
): BluetoothLowLatencyConfig {
    val pkg = PackageNameValidator.normalize(packageName)
    if (!PackageNameValidator.isValid(pkg)) return config
    val currentlyEnabled = isUnifiedEffective(config, pkg)
    return if (config.normalizedMode == BluetoothLowLatencyPolicy.MODE_ALL_APPS) {
        if (currentlyEnabled) {
            config.disableDualMode(pkg).addA2dpReject(pkg)
        } else {
            config.enableDualMode(pkg).removeA2dpReject(pkg)
        }
    } else if (pkg in BuiltInBluetoothLowLatencyPackages.DUAL_MODE_ALL) {
        if (currentlyEnabled) {
            config.disableDualMode(pkg).addA2dpReject(pkg)
        } else {
            config.enableDualMode(pkg).removeA2dpReject(pkg).removeA2dpAccept(pkg)
        }
    } else {
        if (currentlyEnabled) {
            config.disableDualMode(pkg).removeA2dpAccept(pkg).removeA2dpReject(pkg)
        } else {
            config.enableDualMode(pkg).addA2dpAccept(pkg)
        }
    }
}

/**
 * 列表置顶分层：
 * 0 = 已置顶的已安装应用或用户自定义/排除项（保证常用已安装游戏与自定义项始终在最前）；
 * 1 = 其余已安装应用（避免 40 个未安装系统内置包把手机里已安装应用压到屏幕外）；
 * 2 = 未安装的已置顶系统内置包；
 * 3 = 其他未安装包。
 */
internal fun dualModeRowPriorityTier(
    row: DualModeRowItem,
    pinnedPackages: Set<String>,
): Int {
    val isPinned = row.packageName in pinnedPackages
    val isUserCustomized = row.origin == DualModePackageOrigin.USER_ADDED ||
        row.origin == DualModePackageOrigin.USER_EXCLUDED ||
        row.origin == DualModePackageOrigin.BUILT_IN_EXCLUDED
    return when {
        isPinned && (row.isInstalled || isUserCustomized) -> 0
        row.isInstalled -> 1
        isPinned -> 2
        else -> 3
    }
}

@Suppress("DEPRECATION")
private fun loadInstalledEntries(context: Context): Map<String, InstalledPackageEntry> {
    val pm = context.packageManager
    val packageUtils = PackageUtils(pm)
    val result = LinkedHashMap<String, InstalledPackageEntry>()
    packageUtils.getInstalledPackages(0).forEach { pkgInfo ->
        val appInfoObj = pkgInfo.applicationInfo ?: return@forEach
        val info = pkgInfo.toAppInfo(pm) ?: return@forEach
        if (info.isOverlay) return@forEach
        val isGame = appInfoObj.category == ApplicationInfo.CATEGORY_GAME ||
            (appInfoObj.flags and ApplicationInfo.FLAG_IS_GAME) != 0
        result[info.packageName] = InstalledPackageEntry(info, isGame)
    }
    return result
}

private fun compareDualModeRows(
    sortMode: Int,
    reverse: Boolean,
): Comparator<DualModeRowItem> {
    val base = when (sortMode) {
        1 -> compareBy<DualModeRowItem> { it.packageName.lowercase() }
        2 -> compareBy<DualModeRowItem> { it.appInfo?.size ?: -1L }.thenBy { it.displayName.lowercase() }
        3 -> compareBy<DualModeRowItem> { it.appInfo?.installTime ?: -1L }.thenBy { it.displayName.lowercase() }
        4 -> compareBy<DualModeRowItem> { it.appInfo?.lastInstallTime ?: -1L }.thenBy { it.displayName.lowercase() }
        5 -> compareBy<DualModeRowItem> { it.appInfo?.target ?: -1 }.thenBy { it.displayName.lowercase() }
        else -> compareBy<DualModeRowItem> { it.displayName.lowercase() }.thenBy { it.packageName.lowercase() }
    }
    return if (reverse) base.reversed() else base
}

@Composable
internal fun LazyItemScope.BluetoothLowLatencyContent(builder: PrefScopeBuilder) {
    val context = LocalContext.current
    val miuix = LocalUiMode.current == UiMode.Miuix

    val rawMode by builder.state.stringFlow(
        BluetoothLowLatencyPolicy.KEY_MODE,
        BluetoothLowLatencyPolicy.MODE_DEFAULT,
    ).collectAsStateWithLifecycle()
    val rawDualAdd by builder.state.stringSetFlow(
        BluetoothLowLatencyPolicy.KEY_DUAL_MODE_ADD,
    ).collectAsStateWithLifecycle()
    val rawDualDelete by builder.state.stringSetFlow(
        BluetoothLowLatencyPolicy.KEY_DUAL_MODE_DELETE,
    ).collectAsStateWithLifecycle()
    val rawA2dpAccept by builder.state.stringSetFlow(
        BluetoothLowLatencyPolicy.KEY_A2DP_ACCEPT,
    ).collectAsStateWithLifecycle()
    val rawA2dpReject by builder.state.stringSetFlow(
        BluetoothLowLatencyPolicy.KEY_A2DP_REJECT,
    ).collectAsStateWithLifecycle()

    val config = remember(rawMode, rawDualAdd, rawDualDelete, rawA2dpAccept, rawA2dpReject) {
        BluetoothLowLatencyPolicy.sanitized(
            BluetoothLowLatencyConfig(
                mode = rawMode,
                dualModeAddList = rawDualAdd,
                dualModeDeleteList = rawDualDelete,
                a2dpAcceptList = rawA2dpAccept,
                a2dpRejectList = rawA2dpReject,
            )
        )
    }

    var initialized by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var installedMap by remember { mutableStateOf<Map<String, InstalledPackageEntry>>(emptyMap()) }

    var query by remember { mutableStateOf("") }
    var sortMode by remember { mutableIntStateOf(0) }
    var isReverse by remember { mutableStateOf(false) }
    var gamesOnly by remember { mutableStateOf(false) }
    var showSystemApps by remember { mutableStateOf(false) }
    var statusFilter by remember { mutableStateOf(DualModeStatusFilter.ALL) }
    var showSortSheet by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
    // 切换开关时保持当前排序位置稳定，避免行在手指下跳走；刷新或修改排序时重新置顶
    var pinnedPackages by remember { mutableStateOf<Set<String>>(emptySet()) }

    fun computePinned(cfg: BluetoothLowLatencyConfig): Set<String> =
        if (cfg.normalizedMode == BluetoothLowLatencyPolicy.MODE_ALL_APPS) {
            cfg.dualModeDeleteList + cfg.a2dpRejectList
        } else {
            cfg.effectiveDualModeDisplaySet() + cfg.dualModeDeleteList + cfg.a2dpAcceptList + cfg.a2dpRejectList
        }

    fun persistConfig(
        next: BluetoothLowLatencyConfig,
        forceAll: Boolean = false,
    ) {
        val clean = BluetoothLowLatencyPolicy.sanitized(next)
        val targetPkg = BluetoothLowLatencyPolicy.TARGET_PACKAGE
        if (forceAll || clean.dualModeAddList != rawDualAdd) {
            builder.state.set(BluetoothLowLatencyPolicy.KEY_DUAL_MODE_ADD, HashSet(clean.dualModeAddList))
            context.sendPrefsKey(targetPkg, BluetoothLowLatencyPolicy.KEY_DUAL_MODE_ADD)
        }
        if (forceAll || clean.dualModeDeleteList != rawDualDelete) {
            builder.state.set(BluetoothLowLatencyPolicy.KEY_DUAL_MODE_DELETE, HashSet(clean.dualModeDeleteList))
            context.sendPrefsKey(targetPkg, BluetoothLowLatencyPolicy.KEY_DUAL_MODE_DELETE)
        }
        if (forceAll || clean.a2dpAcceptList != rawA2dpAccept) {
            builder.state.set(BluetoothLowLatencyPolicy.KEY_A2DP_ACCEPT, HashSet(clean.a2dpAcceptList))
            context.sendPrefsKey(targetPkg, BluetoothLowLatencyPolicy.KEY_A2DP_ACCEPT)
        }
        if (forceAll || clean.a2dpRejectList != rawA2dpReject) {
            builder.state.set(BluetoothLowLatencyPolicy.KEY_A2DP_REJECT, HashSet(clean.a2dpRejectList))
            context.sendPrefsKey(targetPkg, BluetoothLowLatencyPolicy.KEY_A2DP_REJECT)
        }
    }

    suspend fun reload() {
        loading = true
        val loaded = withContext(Dispatchers.IO) { loadInstalledEntries(context) }
        installedMap = loaded
        pinnedPackages = computePinned(config)
        initialized = true
        loading = false
    }

    BluetoothLowLatencyPage.refresh = { reload() }
    BluetoothLowLatencyPage.spec.actionHandler = { key ->
        if (key == BluetoothLowLatencyPage.ACTION_RESET) {
            if (config.hasCustomRules()) {
                showResetConfirm = true
            } else {
                context.showToast(R.string.bluetooth_low_latency_toast_nothing_to_reset)
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!initialized) reload()
    }

    val rows = remember(
        installedMap,
        config,
        query,
        sortMode,
        isReverse,
        gamesOnly,
        showSystemApps,
        statusFilter,
        pinnedPackages,
    ) {
        val q = query.trim().lowercase()
        val allPackages =
            config.allKnownDualModePackages(installedMap.keys) + config.a2dpAcceptList + config.a2dpRejectList
        allPackages.asSequence()
            .map { pkg ->
                val installed = installedMap[pkg]
                val baseOrigin = config.dualModeOrigin(pkg)
                val origin = when {
                    baseOrigin != null -> baseOrigin
                    pkg in config.a2dpRejectList -> DualModePackageOrigin.USER_EXCLUDED
                    pkg in config.a2dpAcceptList -> DualModePackageOrigin.USER_ADDED
                    else -> null
                }
                DualModeRowItem(
                    packageName = pkg,
                    displayName = installed?.appInfo?.name ?: pkg,
                    appInfo = installed?.appInfo,
                    isInstalled = installed != null,
                    isGame = installed?.isGame == true,
                    isSystem = installed?.appInfo?.isSystem == true,
                    effectiveEnabled = isUnifiedEffective(config, pkg),
                    origin = origin,
                )
            }
            .filter { row ->
                showSystemApps || !row.isSystem || row.origin != null
            }
            .filter { row ->
                !gamesOnly || row.isGame
            }
            .filter { row ->
                when (statusFilter) {
                    DualModeStatusFilter.ALL -> true
                    DualModeStatusFilter.USER_ADDED -> row.origin == DualModePackageOrigin.USER_ADDED
                    DualModeStatusFilter.BUILT_IN ->
                        row.origin == DualModePackageOrigin.BUILT_IN_ACTIVE ||
                            row.origin == DualModePackageOrigin.BUILT_IN_EXCLUDED
                    DualModeStatusFilter.EXCLUDED ->
                        row.origin == DualModePackageOrigin.BUILT_IN_EXCLUDED ||
                            row.origin == DualModePackageOrigin.USER_EXCLUDED
                    DualModeStatusFilter.INSTALLED -> row.isInstalled
                }
            }
            .filter { row ->
                q.isEmpty() ||
                    row.displayName.lowercase().contains(q) ||
                    row.packageName.lowercase().contains(q)
            }
            .sortedWith(
                compareBy<DualModeRowItem> { dualModeRowPriorityTier(it, pinnedPackages) }
                    .then(compareDualModeRows(sortMode, isReverse))
            )
            .toList()
    }

    // Miuix 下 ScopeScreen 外层已提供 CardHorizontalInset，内层水平内缩归 0 避免双倍缩进
    val horizontalPadding = if (miuix) 0.dp else 16.dp
    val effectiveCount = remember(config) { config.effectiveDualModeDisplaySet().size }
    val addedCount = remember(config) { (config.dualModeAddList + config.a2dpAcceptList).size }
    val excludedCount = remember(config) { (config.dualModeDeleteList + config.a2dpRejectList).size }

    Column(Modifier.fillParentMaxHeight()) {
        Column(
            modifier = Modifier.padding(top = 8.dp, start = horizontalPadding, end = horizontalPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (config.normalizedMode == BluetoothLowLatencyPolicy.MODE_ALL_APPS) {
                PrefGroup {
                    item {
                        PrefRow(
                            title = stringResource(R.string.bluetooth_low_latency_all_apps_banner_title),
                            summary = stringResource(
                                R.string.bluetooth_low_latency_all_apps_banner_summary,
                                excludedCount,
                            ),
                        )
                    }
                }
            } else if (config.normalizedMode == BluetoothLowLatencyPolicy.MODE_DEFAULT) {
                PrefGroup {
                    item {
                        PrefRow(
                            title = stringResource(R.string.bluetooth_low_latency_mode),
                            summary = stringResource(R.string.bluetooth_low_latency_default_mode_banner_summary),
                        )
                    }
                }
            }

            AppSearchField(
                query = query,
                enabled = initialized && !loading,
                onQueryChange = { query = it },
                onSortClick = { showSortSheet = true },
                label = stringResource(R.string.bluetooth_low_latency_search_hint),
            )

            val statsText = if (config.normalizedMode == BluetoothLowLatencyPolicy.MODE_ALL_APPS) {
                stringResource(R.string.appinfo_app_count, rows.size)
            } else {
                stringResource(
                    R.string.bluetooth_low_latency_dual_mode_stats,
                    effectiveCount,
                    addedCount,
                    excludedCount,
                ) + " · " + stringResource(R.string.appinfo_app_count, rows.size)
            }
            if (miuix) {
                MiuixText(
                    text = statsText,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text(
                    text = statsText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(Modifier.height(AppListContentGap))

        when {
            // 首次加载完成前不挂载 LazyColumn，避免已安装应用到达后排序插队导致滚动锚点偏离第 0 项、顶部圆角被裁切
            !initialized || (loading && rows.isEmpty()) -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                }
            }

            rows.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    if (miuix) {
                        MiuixText(
                            text = stringResource(R.string.appinfo_no_match),
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onBackgroundVariant,
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.appinfo_no_match),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            miuix -> {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .scrollEndHaptic()
                        .overScrollVertical(),
                    // 水平内缩与底部导航占位已由 ScopeScreen 外层承载，这里只留轻底边距
                    contentPadding = PaddingValues(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(MiuixPrefDefaults.ItemGap),
                    overscrollEffect = null,
                ) {
                    itemsIndexed(rows, key = { _, row -> row.packageName }) { index, row ->
                        MiuixPrefItem(index = index, count = rows.size) {
                            DualModeAppRow(
                                row = row,
                                onToggle = { persistConfig(toggleUnifiedPackage(config, row.packageName)) },
                            )
                        }
                    }
                }
            }

            else -> {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(MiuixPrefDefaults.ItemGap),
                ) {
                    itemsIndexed(rows, key = { _, row -> row.packageName }) { index, row ->
                        MaterialItem(index = index, count = rows.size) {
                            DualModeAppRow(
                                row = row,
                                onToggle = { persistConfig(toggleUnifiedPackage(config, row.packageName)) },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSortSheet) {
        SortFilterSheet(
            reverse = isReverse,
            sortMode = sortMode,
            sortLabels = stringArrayResource(R.array.sort_selector_chips).toList(),
            onReverseChange = {
                isReverse = !isReverse
                pinnedPackages = computePinned(config)
            },
            onSortChange = { mode ->
                sortMode = mode
                pinnedPackages = computePinned(config)
            },
            filterContent = {
                DualModeFilterContent(
                    gamesOnly = gamesOnly,
                    showSystemApps = showSystemApps,
                    statusFilter = statusFilter,
                    onGamesOnlyChange = { gamesOnly = it },
                    onShowSystemAppsChange = { showSystemApps = it },
                    onStatusFilterChange = { statusFilter = it },
                )
            },
            onDismiss = { showSortSheet = false },
        )
    }

    if (showResetConfirm) {
        ResetCustomizationsDialog(
            onDismiss = { showResetConfirm = false },
            onConfirm = {
                showResetConfirm = false
                val resetConfig = config.resetCustomizations(resetMode = false)
                persistConfig(resetConfig, forceAll = true)
                pinnedPackages = computePinned(resetConfig)
                context.showToast(R.string.bluetooth_low_latency_toast_reset)
            },
        )
    }
}

@Composable
private fun DualModeAppRow(
    row: DualModeRowItem,
    onToggle: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val badges = buildDualModePills(row)

    if (LocalUiMode.current == UiMode.Miuix) {
        MiuixListItem(
            title = row.displayName,
            summary = if (row.isInstalled) row.packageName else null,
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
                onToggle()
            },
            startAction = {
                PackageRowIcon(appInfo = row.appInfo, isGame = row.isGame)
            },
            endActions = {
                MiuixSwitch(checked = row.effectiveEnabled, onCheckedChange = null)
            },
            bottomAction = if (badges.isNotEmpty()) {
                {
                    StatusPillRow(
                        pills = badges,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            } else {
                null
            },
        )
    } else {
        val interactionSource = remember { MutableInteractionSource() }
        MaterialListItem(
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
                onToggle()
            },
            interactionSource = interactionSource,
            headlineContent = {
                Text(
                    text = row.displayName,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (row.isInstalled) {
                        Text(
                            text = row.packageName,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (badges.isNotEmpty()) {
                        StatusPillRow(pills = badges)
                    }
                }
            },
            leadingContent = {
                PackageRowIcon(appInfo = row.appInfo, isGame = row.isGame)
            },
            trailingContent = {
                MaterialSwitch(
                    checked = row.effectiveEnabled,
                    onCheckedChange = null,
                    interactionSource = interactionSource,
                )
            },
        )
    }
}

@Composable
private fun buildDualModePills(row: DualModeRowItem): List<StatusPillSpec> {
    val result = ArrayList<StatusPillSpec>(3)
    when (row.origin) {
        DualModePackageOrigin.USER_ADDED ->
            result.add(StatusPillSpec(stringResource(R.string.bluetooth_low_latency_badge_user_added), StatusPillTone.PRIMARY))
        DualModePackageOrigin.BUILT_IN_ACTIVE ->
            result.add(StatusPillSpec(stringResource(R.string.bluetooth_low_latency_badge_built_in), StatusPillTone.OUTLINED))
        DualModePackageOrigin.BUILT_IN_EXCLUDED -> {
            result.add(StatusPillSpec(stringResource(R.string.bluetooth_low_latency_badge_built_in), StatusPillTone.OUTLINED))
            result.add(StatusPillSpec(stringResource(R.string.bluetooth_low_latency_badge_excluded), StatusPillTone.ERROR))
        }
        DualModePackageOrigin.USER_EXCLUDED ->
            result.add(StatusPillSpec(stringResource(R.string.bluetooth_low_latency_badge_excluded), StatusPillTone.ERROR))
        null -> Unit
    }
    if (row.isGame) {
        result.add(StatusPillSpec(stringResource(R.string.bluetooth_low_latency_badge_game), StatusPillTone.MUTED))
    }
    if (!row.isInstalled) {
        result.add(StatusPillSpec(stringResource(R.string.bluetooth_low_latency_badge_uninstalled), StatusPillTone.MUTED))
    }
    return result
}

@Composable
private fun StatusPillRow(
    pills: List<StatusPillSpec>,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        pills.forEach { pill ->
            StatusPill(label = pill.label, tone = pill.tone)
        }
    }
}

@Composable
private fun StatusPill(
    label: String,
    tone: StatusPillTone,
) {
    val miuix = LocalUiMode.current == UiMode.Miuix
    val shape = RoundedCornerShape(6.dp)
    val bgColor: Color
    val contentColor: Color
    val borderColor: Color?

    if (miuix) {
        when (tone) {
            StatusPillTone.PRIMARY -> {
                bgColor = MiuixTheme.colorScheme.primary.copy(alpha = 0.14f)
                contentColor = MiuixTheme.colorScheme.primary
                borderColor = null
            }
            StatusPillTone.OUTLINED -> {
                bgColor = Color.Transparent
                contentColor = MiuixTheme.colorScheme.onSurfaceVariantSummary
                borderColor = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.30f)
            }
            StatusPillTone.ERROR -> {
                bgColor = MiuixTheme.colorScheme.errorContainer
                contentColor = MiuixTheme.colorScheme.onErrorContainer
                borderColor = MiuixTheme.colorScheme.error.copy(alpha = 0.35f)
            }
            StatusPillTone.MUTED -> {
                bgColor = MiuixTheme.colorScheme.onBackground.copy(alpha = 0.08f)
                contentColor = MiuixTheme.colorScheme.onSurfaceVariantSummary
                borderColor = null
            }
        }
    } else {
        when (tone) {
            StatusPillTone.PRIMARY -> {
                bgColor = MaterialTheme.colorScheme.primaryContainer
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                borderColor = null
            }
            StatusPillTone.OUTLINED -> {
                bgColor = Color.Transparent
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                borderColor = MaterialTheme.colorScheme.outlineVariant
            }
            StatusPillTone.ERROR -> {
                bgColor = MaterialTheme.colorScheme.errorContainer
                contentColor = MaterialTheme.colorScheme.onErrorContainer
                borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
            }
            StatusPillTone.MUTED -> {
                bgColor = MaterialTheme.colorScheme.surfaceContainerHighest
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                borderColor = null
            }
        }
    }

    val boxMod = Modifier
        .clip(shape)
        .background(bgColor)
        .then(if (borderColor != null) Modifier.border(1.dp, borderColor, shape) else Modifier)
        .padding(horizontal = 6.dp, vertical = 2.dp)

    Box(modifier = boxMod) {
        if (miuix) {
            MiuixText(
                text = label,
                style = MiuixTheme.textStyles.footnote2.copy(
                    fontWeight = if (tone == StatusPillTone.PRIMARY || tone == StatusPillTone.ERROR) {
                        FontWeight.Medium
                    } else {
                        FontWeight.Normal
                    },
                ),
                color = contentColor,
                maxLines = 1,
            )
        } else {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = if (tone == StatusPillTone.PRIMARY || tone == StatusPillTone.ERROR) {
                        FontWeight.Medium
                    } else {
                        FontWeight.Normal
                    },
                ),
                color = contentColor,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PackageRowIcon(
    appInfo: AppInfo?,
    isGame: Boolean,
) {
    val miuix = LocalUiMode.current == UiMode.Miuix
    val iconSize = 44.dp
    val shape = RoundedCornerShape(iconSize * 0.27f)
    val painter = rememberAppIconPainter(appInfo?.icon)
    if (painter != null) {
        Image(
            painter = painter,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(iconSize)
                .clip(shape),
        )
    } else {
        val bg = if (miuix) {
            MiuixTheme.colorScheme.onBackground.copy(alpha = 0.08f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest
        }
        val tint = if (miuix) {
            MiuixTheme.colorScheme.onSurfaceVariantSummary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
        val res = if (isGame) R.drawable.baseline_videogame_asset_24 else R.drawable.ic_baseline_extension_24
        Box(
            modifier = Modifier
                .size(iconSize)
                .clip(shape)
                .background(bg),
            contentAlignment = Alignment.Center,
        ) {
            if (miuix) {
                MiuixIcon(
                    painter = painterResource(res),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(22.dp),
                )
            } else {
                Icon(
                    painter = painterResource(res),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
private fun DualModeFilterContent(
    gamesOnly: Boolean,
    showSystemApps: Boolean,
    statusFilter: DualModeStatusFilter,
    onGamesOnlyChange: (Boolean) -> Unit,
    onShowSystemAppsChange: (Boolean) -> Unit,
    onStatusFilterChange: (DualModeStatusFilter) -> Unit,
) {
    val miuix = LocalUiMode.current == UiMode.Miuix
    val scopeOptions = listOf(
        DualModeStatusFilter.ALL to stringResource(R.string.all),
        DualModeStatusFilter.USER_ADDED to stringResource(R.string.bluetooth_low_latency_filter_user_added),
        DualModeStatusFilter.BUILT_IN to stringResource(R.string.bluetooth_low_latency_filter_built_in),
        DualModeStatusFilter.EXCLUDED to stringResource(R.string.bluetooth_low_latency_filter_excluded),
        DualModeStatusFilter.INSTALLED to stringResource(R.string.bluetooth_low_latency_filter_installed),
    )

    if (miuix) {
        Column {
            MiuixSwitchItem(
                title = stringResource(R.string.bluetooth_low_latency_filter_games_only),
                checked = gamesOnly,
                onCheckedChange = onGamesOnlyChange,
            )
            MiuixSwitchItem(
                title = stringResource(R.string.appinfo_system_app),
                checked = showSystemApps,
                onCheckedChange = onShowSystemAppsChange,
            )
            scopeOptions.forEach { (option, label) ->
                MiuixRadioItem(
                    title = label,
                    selected = statusFilter == option,
                    onClick = { onStatusFilterChange(option) },
                )
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = gamesOnly,
                    onClick = { onGamesOnlyChange(!gamesOnly) },
                    label = { Text(stringResource(R.string.bluetooth_low_latency_filter_games_only)) },
                )
                FilterChip(
                    selected = showSystemApps,
                    onClick = { onShowSystemAppsChange(!showSystemApps) },
                    label = { Text(stringResource(R.string.appinfo_system_app)) },
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                scopeOptions.forEach { (option, label) ->
                    FilterChip(
                        selected = statusFilter == option,
                        onClick = { onStatusFilterChange(option) },
                        label = { Text(label) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ResetCustomizationsDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    if (LocalUiMode.current == UiMode.Miuix) {
        OverlayDialog(
            show = true,
            title = stringResource(R.string.bluetooth_low_latency_reset_title),
            summary = stringResource(R.string.bluetooth_low_latency_reset_message),
            onDismissRequest = onDismiss,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                MiuixTextButton(
                    text = stringResource(android.R.string.cancel),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(20.dp))
                MiuixTextButton(
                    text = stringResource(R.string.reset),
                    onClick = onConfirm,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.bluetooth_low_latency_reset_title)) },
            text = { Text(stringResource(R.string.bluetooth_low_latency_reset_message)) },
            confirmButton = {
                TextButton(onClick = onConfirm) {
                    Text(stringResource(R.string.reset))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}
