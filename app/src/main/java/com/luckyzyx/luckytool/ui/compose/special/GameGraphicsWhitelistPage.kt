@file:OptIn(ExperimentalLayoutApi::class)

package com.luckyzyx.luckytool.ui.compose.special

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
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
import com.luckyzyx.luckytool.hook.scopes.games.GameGraphicsFeature
import com.luckyzyx.luckytool.hook.scopes.games.GameGraphicsPackageOrigin
import com.luckyzyx.luckytool.hook.scopes.games.GameGraphicsWhitelistConfig
import com.luckyzyx.luckytool.hook.scopes.games.GameGraphicsWhitelistPolicy
import com.luckyzyx.luckytool.ui.compose.components.PrefGroup
import com.luckyzyx.luckytool.ui.compose.components.PrefRow
import com.luckyzyx.luckytool.ui.compose.components.PrefScopeBuilder
import com.luckyzyx.luckytool.ui.compose.components.material.MaterialItem
import com.luckyzyx.luckytool.ui.compose.components.material.MaterialListItem
import com.luckyzyx.luckytool.ui.compose.components.material.MaterialSwitch
import com.luckyzyx.luckytool.ui.compose.components.miuix.MiuixListItem
import com.luckyzyx.luckytool.ui.compose.components.miuix.MiuixPrefDefaults
import com.luckyzyx.luckytool.ui.compose.components.miuix.MiuixPrefItem
import com.luckyzyx.luckytool.ui.compose.components.miuix.MiuixRadioItem
import com.luckyzyx.luckytool.ui.compose.components.miuix.MiuixSwitchItem
import com.luckyzyx.luckytool.ui.compose.components.rememberAppIconPainter
import com.luckyzyx.luckytool.ui.compose.scopes.ScopePageAction
import com.luckyzyx.luckytool.ui.compose.scopes.ScopePageSpec
import com.luckyzyx.luckytool.ui.theme.LocalUiMode
import com.luckyzyx.luckytool.ui.theme.UiMode
import com.luckyzyx.luckytool.utils.ModulePrefs
import com.luckyzyx.luckytool.utils.PackageUtils
import com.luckyzyx.luckytool.utils.PackageUtils.Companion.toAppInfo
import com.luckyzyx.luckytool.utils.checkPackName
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
 * 游戏插帧（OFRC/MEMC）与超分辨率（DSR/OSR）白名单编辑页。
 *
 * 单文件双线（Material 3 Expressive + Miuix）：
 * - 点击整行开关可一键同步启用/关闭插帧与超分；
 * - 行内提供独立的「游戏插帧」「超分辨率」快捷切换胶囊，支持按游戏单独微调；
 * - 每次修改经 `PrefState` 写入 `HashSet`（Binder 安全），并实时热同步至
 *   `android`、`com.oplus.games`、`com.oplus.cosa`。
 */
object GameGraphicsWhitelistPage {

    internal const val ACTION_RESET = "reset"

    internal var refresh: (suspend () -> Unit)? = null

    val spec = ScopePageSpec(
        pageKey = "game_graphics_whitelist",
        prefsName = ModulePrefs,
        packName = GameGraphicsWhitelistPolicy.PACKAGE_GAMES,
        scopes = GameGraphicsWhitelistPolicy.RESTART_SCOPE_PACKAGES,
        restartEnabled = true,
        isVisible = { checkPackName(GameGraphicsWhitelistPolicy.PACKAGE_GAMES) },
        selfRendered = true,
        onRefresh = { refresh?.invoke() },
        fullContent = { builder -> GameGraphicsWhitelistContent(builder) },
        topActions = listOf(
            ScopePageAction(
                key = ACTION_RESET,
                labelRes = R.string.game_graphics_action_reset,
            ),
        ),
    ) { }
}

internal enum class GameGraphicsStatusFilter {
    ALL,
    USER_ADDED,
    BUILT_IN,
    EXCLUDED,
    INSTALLED,
}

private enum class GameGraphicsPillTone {
    PRIMARY,
    OUTLINED,
    ERROR,
    MUTED,
}

private data class GameGraphicsPillSpec(
    val label: String,
    val tone: GameGraphicsPillTone,
)

internal data class InstalledGameEntry(
    val appInfo: AppInfo,
    val isGame: Boolean,
)

internal data class GameGraphicsRowItem(
    val packageName: String,
    val displayName: String,
    val appInfo: AppInfo?,
    val isInstalled: Boolean,
    val isGame: Boolean,
    val isSystem: Boolean,
    val fiEffective: Boolean,
    val srEffective: Boolean,
    val fiOrigin: GameGraphicsPackageOrigin?,
    val srOrigin: GameGraphicsPackageOrigin?,
) {
    val anyEffective: Boolean
        get() = fiEffective || srEffective

    val isBuiltIn: Boolean
        get() = fiOrigin == GameGraphicsPackageOrigin.BUILT_IN_ACTIVE ||
            fiOrigin == GameGraphicsPackageOrigin.BUILT_IN_EXCLUDED ||
            srOrigin == GameGraphicsPackageOrigin.BUILT_IN_ACTIVE ||
            srOrigin == GameGraphicsPackageOrigin.BUILT_IN_EXCLUDED

    val isUserAdded: Boolean
        get() = fiOrigin == GameGraphicsPackageOrigin.USER_ADDED ||
            srOrigin == GameGraphicsPackageOrigin.USER_ADDED

    val isExcluded: Boolean
        get() = fiOrigin == GameGraphicsPackageOrigin.BUILT_IN_EXCLUDED ||
            fiOrigin == GameGraphicsPackageOrigin.USER_EXCLUDED ||
            srOrigin == GameGraphicsPackageOrigin.BUILT_IN_EXCLUDED ||
            srOrigin == GameGraphicsPackageOrigin.USER_EXCLUDED

    val isUserCustomized: Boolean
        get() = isUserAdded || isExcluded
}

internal fun toggleGameGraphicsBoth(
    config: GameGraphicsWhitelistConfig,
    packageName: String,
): GameGraphicsWhitelistConfig = config.toggleBoth(packageName)

internal fun toggleGameGraphicsFeature(
    config: GameGraphicsWhitelistConfig,
    feature: GameGraphicsFeature,
    packageName: String,
): GameGraphicsWhitelistConfig = config.toggleFeature(feature, packageName)

internal fun computePinnedPackages(config: GameGraphicsWhitelistConfig): Set<String> =
    if (config.isAllGamesMode) {
        config.fiExcludeList + config.srExcludeList + config.fiAddList + config.srAddList
    } else {
        config.effectiveDisplaySet(GameGraphicsFeature.FRAME_INTERPOLATION) +
            config.effectiveDisplaySet(GameGraphicsFeature.SUPER_RESOLUTION) +
            config.fiExcludeList +
            config.srExcludeList +
            config.fiAddList +
            config.srAddList
    }

/**
 * 列表置顶分层：
 * 0 = 已置顶的已安装应用或用户自定义/排除项（保证常用已安装游戏与自定义项始终在最前）；
 * 1 = 其余已安装应用（避免未安装系统内置包把手机里已安装游戏压到屏幕外）；
 * 2 = 未安装的已置顶系统内置包；
 * 3 = 其他未安装包。
 */
internal fun gameGraphicsRowPriorityTier(
    row: GameGraphicsRowItem,
    pinnedPackages: Set<String>,
): Int {
    val isPinned = row.packageName in pinnedPackages
    return when {
        isPinned && (row.isInstalled || row.isUserCustomized) -> 0
        row.isInstalled -> 1
        isPinned -> 2
        else -> 3
    }
}

/**
 * 过滤规则：
 * - 关闭系统应用时仍保留内置项与用户自定义项；
 * - 默认开启「仅显示游戏」时，保留 `isGame`、ROM 内置项（未安装时无 PackageManager isGame 标记）
 *   以及用户已自定义/排除项（避免未声明 CATEGORY_GAME 的模拟器/侧载游戏在重开页面后消失）。
 */
internal fun matchesGameGraphicsFilters(
    row: GameGraphicsRowItem,
    gamesOnly: Boolean,
    showSystemApps: Boolean,
    statusFilter: GameGraphicsStatusFilter,
    query: String,
): Boolean {
    if (!showSystemApps && row.isSystem && !row.isBuiltIn && !row.isUserCustomized) {
        return false
    }
    if (gamesOnly && !row.isGame && !row.isBuiltIn && !row.isUserCustomized) {
        return false
    }
    val matchesStatus = when (statusFilter) {
        GameGraphicsStatusFilter.ALL -> true
        GameGraphicsStatusFilter.USER_ADDED -> row.isUserAdded
        GameGraphicsStatusFilter.BUILT_IN -> row.isBuiltIn
        GameGraphicsStatusFilter.EXCLUDED -> row.isExcluded
        GameGraphicsStatusFilter.INSTALLED -> row.isInstalled
    }
    if (!matchesStatus) return false
    val q = query.trim().lowercase()
    return q.isEmpty() ||
        row.displayName.lowercase().contains(q) ||
        row.packageName.lowercase().contains(q)
}

@Suppress("DEPRECATION")
private fun loadInstalledGameEntries(context: Context): Map<String, InstalledGameEntry> {
    val pm = context.packageManager
    val packageUtils = PackageUtils(pm)
    val result = LinkedHashMap<String, InstalledGameEntry>()
    packageUtils.getInstalledPackages(0).forEach { pkgInfo ->
        val appInfoObj = pkgInfo.applicationInfo ?: return@forEach
        val info = pkgInfo.toAppInfo(pm) ?: return@forEach
        if (info.isOverlay) return@forEach
        val isGame = appInfoObj.category == ApplicationInfo.CATEGORY_GAME ||
            (appInfoObj.flags and ApplicationInfo.FLAG_IS_GAME) != 0
        result[info.packageName] = InstalledGameEntry(info, isGame)
    }
    return result
}

private fun compareGameGraphicsRows(
    sortMode: Int,
    reverse: Boolean,
): Comparator<GameGraphicsRowItem> {
    val base = when (sortMode) {
        1 -> compareBy<GameGraphicsRowItem> { it.packageName.lowercase() }
        2 -> compareBy<GameGraphicsRowItem> { it.appInfo?.size ?: -1L }.thenBy { it.displayName.lowercase() }
        3 -> compareBy<GameGraphicsRowItem> { it.appInfo?.installTime ?: -1L }.thenBy { it.displayName.lowercase() }
        4 -> compareBy<GameGraphicsRowItem> { it.appInfo?.lastInstallTime ?: -1L }.thenBy { it.displayName.lowercase() }
        5 -> compareBy<GameGraphicsRowItem> { it.appInfo?.target ?: -1 }.thenBy { it.displayName.lowercase() }
        else -> compareBy<GameGraphicsRowItem> { it.displayName.lowercase() }.thenBy { it.packageName.lowercase() }
    }
    return if (reverse) base.reversed() else base
}

@Composable
internal fun LazyItemScope.GameGraphicsWhitelistContent(builder: PrefScopeBuilder) {
    val context = LocalContext.current
    val miuix = LocalUiMode.current == UiMode.Miuix

    val rawMode by builder.state.stringFlow(
        GameGraphicsWhitelistPolicy.KEY_MODE,
        GameGraphicsWhitelistPolicy.MODE_DEFAULT,
    ).collectAsStateWithLifecycle()
    val rawFiAdd by builder.state.stringSetFlow(
        GameGraphicsWhitelistPolicy.KEY_FI_ADD,
    ).collectAsStateWithLifecycle()
    val rawFiExclude by builder.state.stringSetFlow(
        GameGraphicsWhitelistPolicy.KEY_FI_EXCLUDE,
    ).collectAsStateWithLifecycle()
    val rawSrAdd by builder.state.stringSetFlow(
        GameGraphicsWhitelistPolicy.KEY_SR_ADD,
    ).collectAsStateWithLifecycle()
    val rawSrExclude by builder.state.stringSetFlow(
        GameGraphicsWhitelistPolicy.KEY_SR_EXCLUDE,
    ).collectAsStateWithLifecycle()

    val config = remember(rawMode, rawFiAdd, rawFiExclude, rawSrAdd, rawSrExclude) {
        GameGraphicsWhitelistPolicy.sanitized(
            GameGraphicsWhitelistConfig(
                mode = rawMode,
                fiAddList = rawFiAdd,
                fiExcludeList = rawFiExclude,
                srAddList = rawSrAdd,
                srExcludeList = rawSrExclude,
            )
        )
    }

    var initialized by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var installedMap by remember { mutableStateOf<Map<String, InstalledGameEntry>>(emptyMap()) }

    var query by remember { mutableStateOf("") }
    var sortMode by remember { mutableIntStateOf(0) }
    var isReverse by remember { mutableStateOf(false) }
    var gamesOnly by remember { mutableStateOf(true) }
    var showSystemApps by remember { mutableStateOf(false) }
    var statusFilter by remember { mutableStateOf(GameGraphicsStatusFilter.ALL) }
    var showSortSheet by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
    // 切换开关时保持当前排序位置稳定，避免行在手指下跳走；刷新、修改排序或重置时重新置顶
    var pinnedPackages by remember { mutableStateOf<Set<String>>(emptySet()) }

    fun persistConfig(
        next: GameGraphicsWhitelistConfig,
        forceAll: Boolean = false,
    ) {
        val clean = GameGraphicsWhitelistPolicy.sanitized(next)
        if (forceAll || clean.fiAddList != rawFiAdd) {
            builder.state.set(GameGraphicsWhitelistPolicy.KEY_FI_ADD, HashSet(clean.fiAddList))
            GameGraphicsWhitelistPolicy.notifyPrefsKey(context, GameGraphicsWhitelistPolicy.KEY_FI_ADD)
        }
        if (forceAll || clean.fiExcludeList != rawFiExclude) {
            builder.state.set(GameGraphicsWhitelistPolicy.KEY_FI_EXCLUDE, HashSet(clean.fiExcludeList))
            GameGraphicsWhitelistPolicy.notifyPrefsKey(context, GameGraphicsWhitelistPolicy.KEY_FI_EXCLUDE)
        }
        if (forceAll || clean.srAddList != rawSrAdd) {
            builder.state.set(GameGraphicsWhitelistPolicy.KEY_SR_ADD, HashSet(clean.srAddList))
            GameGraphicsWhitelistPolicy.notifyPrefsKey(context, GameGraphicsWhitelistPolicy.KEY_SR_ADD)
        }
        if (forceAll || clean.srExcludeList != rawSrExclude) {
            builder.state.set(GameGraphicsWhitelistPolicy.KEY_SR_EXCLUDE, HashSet(clean.srExcludeList))
            GameGraphicsWhitelistPolicy.notifyPrefsKey(context, GameGraphicsWhitelistPolicy.KEY_SR_EXCLUDE)
        }
    }

    suspend fun reload() {
        loading = true
        val loaded = withContext(Dispatchers.IO) { loadInstalledGameEntries(context) }
        installedMap = loaded
        pinnedPackages = computePinnedPackages(config)
        initialized = true
        loading = false
    }

    GameGraphicsWhitelistPage.refresh = { reload() }
    GameGraphicsWhitelistPage.spec.actionHandler = { key ->
        if (key == GameGraphicsWhitelistPage.ACTION_RESET) {
            if (config.hasCustomRules()) {
                showResetConfirm = true
            } else {
                context.showToast(R.string.game_graphics_toast_nothing_to_reset)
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
        val allPackages = config.allKnownPackages(installedMap.keys)
        allPackages.asSequence()
            .map { pkg ->
                val installed = installedMap[pkg]
                GameGraphicsRowItem(
                    packageName = pkg,
                    displayName = installed?.appInfo?.name ?: pkg,
                    appInfo = installed?.appInfo,
                    isInstalled = installed != null,
                    isGame = installed?.isGame == true,
                    isSystem = installed?.appInfo?.isSystem == true,
                    fiEffective = config.isFeatureEffective(GameGraphicsFeature.FRAME_INTERPOLATION, pkg),
                    srEffective = config.isFeatureEffective(GameGraphicsFeature.SUPER_RESOLUTION, pkg),
                    fiOrigin = config.originFor(GameGraphicsFeature.FRAME_INTERPOLATION, pkg),
                    srOrigin = config.originFor(GameGraphicsFeature.SUPER_RESOLUTION, pkg),
                )
            }
            .filter { row ->
                matchesGameGraphicsFilters(
                    row = row,
                    gamesOnly = gamesOnly,
                    showSystemApps = showSystemApps,
                    statusFilter = statusFilter,
                    query = query,
                )
            }
            .sortedWith(
                compareBy<GameGraphicsRowItem> { gameGraphicsRowPriorityTier(it, pinnedPackages) }
                    .then(compareGameGraphicsRows(sortMode, isReverse))
            )
            .toList()
    }

    // Miuix 下 ScopeScreen 外层已提供 CardHorizontalInset，内层水平内缩归 0 避免双倍缩进
    val horizontalPadding = if (miuix) 0.dp else 16.dp
    val fiActiveCount = remember(config) {
        config.effectiveDisplaySet(GameGraphicsFeature.FRAME_INTERPOLATION).size
    }
    val srActiveCount = remember(config) {
        config.effectiveDisplaySet(GameGraphicsFeature.SUPER_RESOLUTION).size
    }
    val addedCount = remember(config) { (config.fiAddList + config.srAddList).size }
    val excludedCount = remember(config) { (config.fiExcludeList + config.srExcludeList).size }

    Column(Modifier.fillParentMaxHeight()) {
        Column(
            modifier = Modifier.padding(top = 8.dp, start = horizontalPadding, end = horizontalPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (config.isAllGamesMode) {
                PrefGroup {
                    item {
                        PrefRow(
                            title = stringResource(R.string.game_graphics_all_games_banner_title),
                            summary = stringResource(
                                R.string.game_graphics_all_games_banner_summary,
                                excludedCount,
                            ),
                        )
                    }
                }
            } else if (!config.isEnabled) {
                PrefGroup {
                    item {
                        PrefRow(
                            title = stringResource(R.string.game_graphics_mode),
                            summary = stringResource(R.string.game_graphics_default_mode_banner_summary),
                        )
                    }
                }
            }

            AppSearchField(
                query = query,
                enabled = initialized && !loading,
                onQueryChange = { query = it },
                onSortClick = { showSortSheet = true },
                label = stringResource(R.string.game_graphics_search_hint),
            )

            val statsText = if (config.isAllGamesMode) {
                stringResource(R.string.game_graphics_all_games_stats, excludedCount) +
                    " · " + stringResource(R.string.appinfo_app_count, rows.size)
            } else {
                stringResource(
                    R.string.game_graphics_stats,
                    fiActiveCount,
                    srActiveCount,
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
                            GameGraphicsAppRow(
                                row = row,
                                onToggleBoth = {
                                    persistConfig(toggleGameGraphicsBoth(config, row.packageName))
                                },
                                onToggleFi = {
                                    persistConfig(
                                        toggleGameGraphicsFeature(
                                            config,
                                            GameGraphicsFeature.FRAME_INTERPOLATION,
                                            row.packageName,
                                        )
                                    )
                                },
                                onToggleSr = {
                                    persistConfig(
                                        toggleGameGraphicsFeature(
                                            config,
                                            GameGraphicsFeature.SUPER_RESOLUTION,
                                            row.packageName,
                                        )
                                    )
                                },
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
                            GameGraphicsAppRow(
                                row = row,
                                onToggleBoth = {
                                    persistConfig(toggleGameGraphicsBoth(config, row.packageName))
                                },
                                onToggleFi = {
                                    persistConfig(
                                        toggleGameGraphicsFeature(
                                            config,
                                            GameGraphicsFeature.FRAME_INTERPOLATION,
                                            row.packageName,
                                        )
                                    )
                                },
                                onToggleSr = {
                                    persistConfig(
                                        toggleGameGraphicsFeature(
                                            config,
                                            GameGraphicsFeature.SUPER_RESOLUTION,
                                            row.packageName,
                                        )
                                    )
                                },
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
                pinnedPackages = computePinnedPackages(config)
            },
            onSortChange = { mode ->
                sortMode = mode
                pinnedPackages = computePinnedPackages(config)
            },
            filterContent = {
                GameGraphicsFilterContent(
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
        GameGraphicsResetDialog(
            onDismiss = { showResetConfirm = false },
            onConfirm = {
                showResetConfirm = false
                val resetConfig = config.resetCustomizations(resetMode = false)
                persistConfig(resetConfig, forceAll = true)
                pinnedPackages = computePinnedPackages(resetConfig)
                context.showToast(R.string.game_graphics_toast_reset)
            },
        )
    }
}

@Composable
private fun GameGraphicsAppRow(
    row: GameGraphicsRowItem,
    onToggleBoth: () -> Unit,
    onToggleFi: () -> Unit,
    onToggleSr: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val metaPills = buildMetadataPills(row)

    if (LocalUiMode.current == UiMode.Miuix) {
        MiuixListItem(
            title = row.displayName,
            summary = if (row.isInstalled) row.packageName else null,
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
                onToggleBoth()
            },
            startAction = {
                GamePackageRowIcon(appInfo = row.appInfo, isGame = row.isGame)
            },
            endActions = {
                MiuixSwitch(checked = row.anyEffective, onCheckedChange = null)
            },
            bottomAction = {
                Column(
                    modifier = Modifier.padding(top = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FeatureTogglePillRow(
                        row = row,
                        onToggleFi = onToggleFi,
                        onToggleSr = onToggleSr,
                    )
                    if (metaPills.isNotEmpty()) {
                        GameGraphicsPillRow(pills = metaPills)
                    }
                }
            },
        )
    } else {
        val interactionSource = remember { MutableInteractionSource() }
        MaterialListItem(
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
                onToggleBoth()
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
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (row.isInstalled) {
                        Text(
                            text = row.packageName,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    FeatureTogglePillRow(
                        row = row,
                        onToggleFi = onToggleFi,
                        onToggleSr = onToggleSr,
                    )
                    if (metaPills.isNotEmpty()) {
                        GameGraphicsPillRow(pills = metaPills)
                    }
                }
            },
            leadingContent = {
                GamePackageRowIcon(appInfo = row.appInfo, isGame = row.isGame)
            },
            trailingContent = {
                MaterialSwitch(
                    checked = row.anyEffective,
                    onCheckedChange = null,
                    interactionSource = interactionSource,
                )
            },
        )
    }
}

@Composable
private fun FeatureTogglePillRow(
    row: GameGraphicsRowItem,
    onToggleFi: () -> Unit,
    onToggleSr: () -> Unit,
) {
    val fiExcluded = row.fiOrigin == GameGraphicsPackageOrigin.BUILT_IN_EXCLUDED ||
        row.fiOrigin == GameGraphicsPackageOrigin.USER_EXCLUDED
    val srExcluded = row.srOrigin == GameGraphicsPackageOrigin.BUILT_IN_EXCLUDED ||
        row.srOrigin == GameGraphicsPackageOrigin.USER_EXCLUDED

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FeatureTogglePill(
            label = stringResource(R.string.game_graphics_chip_fi),
            active = row.fiEffective,
            excluded = fiExcluded,
            onClick = onToggleFi,
        )
        FeatureTogglePill(
            label = stringResource(R.string.game_graphics_chip_sr),
            active = row.srEffective,
            excluded = srExcluded,
            onClick = onToggleSr,
        )
    }
}

@Composable
private fun FeatureTogglePill(
    label: String,
    active: Boolean,
    excluded: Boolean,
    onClick: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val miuix = LocalUiMode.current == UiMode.Miuix
    val shape = RoundedCornerShape(8.dp)
    val tone = when {
        active -> GameGraphicsPillTone.PRIMARY
        excluded -> GameGraphicsPillTone.ERROR
        else -> GameGraphicsPillTone.OUTLINED
    }
    val (bgColor, contentColor, borderColor) = resolvePillColors(miuix, tone)

    val boxMod = Modifier
        .clip(shape)
        .background(bgColor)
        .then(if (borderColor != null) Modifier.border(1.dp, borderColor, shape) else Modifier)
        .clickable {
            haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
            onClick()
        }
        .padding(horizontal = 10.dp, vertical = 5.dp)

    Row(
        modifier = boxMod,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (active) {
            if (miuix) {
                MiuixIcon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(13.dp),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
        if (miuix) {
            MiuixText(
                text = label,
                style = MiuixTheme.textStyles.footnote2.copy(
                    fontWeight = if (active || excluded) FontWeight.Medium else FontWeight.Normal,
                ),
                color = contentColor,
                maxLines = 1,
            )
        } else {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = if (active || excluded) FontWeight.Medium else FontWeight.Normal,
                ),
                color = contentColor,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun buildMetadataPills(row: GameGraphicsRowItem): List<GameGraphicsPillSpec> {
    val result = ArrayList<GameGraphicsPillSpec>(4)
    if (row.isUserAdded) {
        result.add(
            GameGraphicsPillSpec(
                stringResource(R.string.game_graphics_badge_user_added),
                GameGraphicsPillTone.PRIMARY,
            )
        )
    }
    if (row.isBuiltIn) {
        result.add(
            GameGraphicsPillSpec(
                stringResource(R.string.game_graphics_badge_built_in),
                GameGraphicsPillTone.OUTLINED,
            )
        )
    }
    if (row.isExcluded) {
        result.add(
            GameGraphicsPillSpec(
                stringResource(R.string.game_graphics_badge_excluded),
                GameGraphicsPillTone.ERROR,
            )
        )
    }
    if (row.isGame) {
        result.add(
            GameGraphicsPillSpec(
                stringResource(R.string.game_graphics_badge_game),
                GameGraphicsPillTone.MUTED,
            )
        )
    }
    if (!row.isInstalled) {
        result.add(
            GameGraphicsPillSpec(
                stringResource(R.string.game_graphics_badge_uninstalled),
                GameGraphicsPillTone.MUTED,
            )
        )
    }
    return result
}

@Composable
private fun GameGraphicsPillRow(
    pills: List<GameGraphicsPillSpec>,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        pills.forEach { pill ->
            GameGraphicsStatusPill(label = pill.label, tone = pill.tone)
        }
    }
}

@Composable
private fun resolvePillColors(
    miuix: Boolean,
    tone: GameGraphicsPillTone,
): Triple<Color, Color, Color?> {
    return if (miuix) {
        when (tone) {
            GameGraphicsPillTone.PRIMARY -> Triple(
                MiuixTheme.colorScheme.primary.copy(alpha = 0.14f),
                MiuixTheme.colorScheme.primary,
                null,
            )
            GameGraphicsPillTone.OUTLINED -> Triple(
                Color.Transparent,
                MiuixTheme.colorScheme.onSurfaceVariantSummary,
                MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.30f),
            )
            GameGraphicsPillTone.ERROR -> Triple(
                MiuixTheme.colorScheme.errorContainer,
                MiuixTheme.colorScheme.onErrorContainer,
                MiuixTheme.colorScheme.error.copy(alpha = 0.35f),
            )
            GameGraphicsPillTone.MUTED -> Triple(
                MiuixTheme.colorScheme.onBackground.copy(alpha = 0.08f),
                MiuixTheme.colorScheme.onSurfaceVariantSummary,
                null,
            )
        }
    } else {
        when (tone) {
            GameGraphicsPillTone.PRIMARY -> Triple(
                MaterialTheme.colorScheme.primaryContainer,
                MaterialTheme.colorScheme.onPrimaryContainer,
                null,
            )
            GameGraphicsPillTone.OUTLINED -> Triple(
                Color.Transparent,
                MaterialTheme.colorScheme.onSurfaceVariant,
                MaterialTheme.colorScheme.outlineVariant,
            )
            GameGraphicsPillTone.ERROR -> Triple(
                MaterialTheme.colorScheme.errorContainer,
                MaterialTheme.colorScheme.onErrorContainer,
                MaterialTheme.colorScheme.error.copy(alpha = 0.35f),
            )
            GameGraphicsPillTone.MUTED -> Triple(
                MaterialTheme.colorScheme.surfaceContainerHighest,
                MaterialTheme.colorScheme.onSurfaceVariant,
                null,
            )
        }
    }
}

@Composable
private fun GameGraphicsStatusPill(
    label: String,
    tone: GameGraphicsPillTone,
) {
    val miuix = LocalUiMode.current == UiMode.Miuix
    val shape = RoundedCornerShape(6.dp)
    val (bgColor, contentColor, borderColor) = resolvePillColors(miuix, tone)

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
                    fontWeight = if (tone == GameGraphicsPillTone.PRIMARY || tone == GameGraphicsPillTone.ERROR) {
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
                    fontWeight = if (tone == GameGraphicsPillTone.PRIMARY || tone == GameGraphicsPillTone.ERROR) {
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
private fun GamePackageRowIcon(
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
private fun GameGraphicsFilterContent(
    gamesOnly: Boolean,
    showSystemApps: Boolean,
    statusFilter: GameGraphicsStatusFilter,
    onGamesOnlyChange: (Boolean) -> Unit,
    onShowSystemAppsChange: (Boolean) -> Unit,
    onStatusFilterChange: (GameGraphicsStatusFilter) -> Unit,
) {
    val miuix = LocalUiMode.current == UiMode.Miuix
    val scopeOptions = listOf(
        GameGraphicsStatusFilter.ALL to stringResource(R.string.all),
        GameGraphicsStatusFilter.USER_ADDED to stringResource(R.string.game_graphics_filter_user_added),
        GameGraphicsStatusFilter.BUILT_IN to stringResource(R.string.game_graphics_filter_built_in),
        GameGraphicsStatusFilter.EXCLUDED to stringResource(R.string.game_graphics_filter_excluded),
        GameGraphicsStatusFilter.INSTALLED to stringResource(R.string.game_graphics_filter_installed),
    )

    if (miuix) {
        Column {
            MiuixSwitchItem(
                title = stringResource(R.string.game_graphics_filter_games_only),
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
                    label = { Text(stringResource(R.string.game_graphics_filter_games_only)) },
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
private fun GameGraphicsResetDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    if (LocalUiMode.current == UiMode.Miuix) {
        OverlayDialog(
            show = true,
            title = stringResource(R.string.game_graphics_reset_title),
            summary = stringResource(R.string.game_graphics_reset_message),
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
            title = { Text(stringResource(R.string.game_graphics_reset_title)) },
            text = { Text(stringResource(R.string.game_graphics_reset_message)) },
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
