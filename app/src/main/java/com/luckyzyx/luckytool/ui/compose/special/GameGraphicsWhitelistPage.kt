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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luckyzyx.luckytool.R
import com.luckyzyx.luckytool.data.AppInfo
import com.luckyzyx.luckytool.hook.scopes.games.GameGraphicsFeature
import com.luckyzyx.luckytool.hook.scopes.games.GameGraphicsPackageOrigin
import com.luckyzyx.luckytool.hook.scopes.games.GameGraphicsWhitelistConfig
import com.luckyzyx.luckytool.hook.scopes.games.GameGraphicsWhitelistPolicy
import com.luckyzyx.luckytool.ui.compose.components.PrefCard
import com.luckyzyx.luckytool.ui.compose.components.PrefScopeBuilder
import com.luckyzyx.luckytool.ui.compose.components.material.LocalListItemShapes
import com.luckyzyx.luckytool.ui.compose.components.material.MaterialItem
import com.luckyzyx.luckytool.ui.compose.components.material.MaterialItemContainer
import com.luckyzyx.luckytool.ui.compose.components.material.MaterialListItem
import com.luckyzyx.luckytool.ui.compose.components.material.MaterialSwitch
import com.luckyzyx.luckytool.ui.compose.components.material.withoutShapeAnimation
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
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import top.yukonga.miuix.kmp.basic.HorizontalDivider as MiuixHorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.basic.Switch as MiuixSwitch
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextButton as MiuixTextButton

/**
 * 游戏插帧（OFRC/MEMC）与超分辨率（DSR/OSR）白名单编辑页。
 *
 * 单文件双线（Material 3 Expressive + Miuix）：
 * - 上半区为应用信息与总开关，点击整行可一键同步启用/关闭插帧与超分，次要状态标签紧贴包名下方；
 * - 下半区为独立等宽功能切换按钮（游戏插帧 / 超分辨率），与状态标签视觉分层且不触发整行总开关；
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

internal enum class GameGraphicsBadgeKind {
    USER_ADDED,
    BUILT_IN,
    EXCLUDED,
    GAME,
    UNINSTALLED,
}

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
 * 计算应用标题区展示的只读状态标签（去重与降噪）：
 * - 永不同时展示 `USER_ADDED` 与 `EXCLUDED`，避免模式切换残留产生矛盾标签；
 * - 全部游戏模式下仅对被排除项展示 `EXCLUDED`，仅对非默认资格却被手动放行的应用展示 `USER_ADDED`；
 * - 默认开启「仅显示游戏」时隐藏冗余的 `GAME` 标签，关闭「仅显示游戏」浏览全量应用时再显示。
 */
internal fun resolveRowStatusBadges(
    row: GameGraphicsRowItem,
    isAllGamesMode: Boolean,
    gamesOnly: Boolean,
): List<GameGraphicsBadgeKind> {
    val result = ArrayList<GameGraphicsBadgeKind>(3)
    if (row.isBuiltIn) {
        result.add(GameGraphicsBadgeKind.BUILT_IN)
        if (row.isExcluded) {
            result.add(GameGraphicsBadgeKind.EXCLUDED)
        }
    } else if (isAllGamesMode) {
        if (row.isExcluded) {
            result.add(GameGraphicsBadgeKind.EXCLUDED)
        } else if (row.isUserAdded && !GameGraphicsWhitelistPolicy.isEligibleForAllGames(row.packageName)) {
            result.add(GameGraphicsBadgeKind.USER_ADDED)
        }
    } else {
        if (row.isUserAdded) {
            result.add(GameGraphicsBadgeKind.USER_ADDED)
        } else if (row.isExcluded) {
            result.add(GameGraphicsBadgeKind.EXCLUDED)
        }
    }
    if (row.isGame && !gamesOnly) {
        result.add(GameGraphicsBadgeKind.GAME)
    }
    if (!row.isInstalled) {
        result.add(GameGraphicsBadgeKind.UNINSTALLED)
    }
    return result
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

    val listItems: LazyListScope.() -> Unit = {
        itemsIndexed(rows, key = { _, row -> row.packageName }) { index, row ->
            val showDivider = index < rows.lastIndex
            val rowContent: @Composable () -> Unit = {
                GameGraphicsAppRow(
                    row = row,
                    isAllGamesMode = config.isAllGamesMode,
                    gamesOnly = gamesOnly,
                    showDivider = showDivider,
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
            if (miuix) {
                MiuixPrefItem(index = index, count = rows.size) { rowContent() }
            } else {
                MaterialItem(index = index, count = rows.size) { rowContent() }
            }
        }
    }

    Column(Modifier.fillParentMaxHeight()) {
        Column(
            modifier = Modifier.padding(top = 8.dp, start = horizontalPadding, end = horizontalPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // PrefCard 不叠加 MiuixPreferenceGroup 的 14dp 组间距，保证两线顶边距一致为 8dp
            if (config.isAllGamesMode) {
                PrefCard(
                    title = stringResource(R.string.game_graphics_all_games_banner_title),
                    summary = stringResource(
                        R.string.game_graphics_all_games_banner_summary,
                        excludedCount,
                    ),
                )
            } else if (!config.isEnabled) {
                PrefCard(
                    title = stringResource(R.string.game_graphics_mode),
                    summary = stringResource(R.string.game_graphics_default_mode_banner_summary),
                )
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
                    CircularProgressIndicator(
                        modifier = Modifier.size(28.dp),
                        strokeWidth = 3.dp,
                        color = if (miuix) MiuixTheme.colorScheme.primary else MaterialTheme.colorScheme.primary,
                    )
                }
            }

            rows.isEmpty() -> {
                val canRelaxFilters = gamesOnly || statusFilter != GameGraphicsStatusFilter.ALL
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (miuix) {
                            MiuixText(
                                text = stringResource(R.string.appinfo_no_match),
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onBackgroundVariant,
                            )
                            if (canRelaxFilters) {
                                MiuixTextButton(
                                    text = stringResource(R.string.game_graphics_show_all_apps),
                                    onClick = {
                                        gamesOnly = false
                                        statusFilter = GameGraphicsStatusFilter.ALL
                                    },
                                )
                            }
                        } else {
                            Text(
                                text = stringResource(R.string.appinfo_no_match),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (canRelaxFilters) {
                                TextButton(
                                    onClick = {
                                        gamesOnly = false
                                        statusFilter = GameGraphicsStatusFilter.ALL
                                    },
                                ) {
                                    Text(stringResource(R.string.game_graphics_show_all_apps))
                                }
                            }
                        }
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
                    content = listItems,
                )
            }

            else -> {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(MiuixPrefDefaults.ItemGap),
                    content = listItems,
                )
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
    isAllGamesMode: Boolean,
    gamesOnly: Boolean,
    showDivider: Boolean,
    onToggleBoth: () -> Unit,
    onToggleFi: () -> Unit,
    onToggleSr: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val statusBadges = remember(row, isAllGamesMode, gamesOnly) {
        resolveRowStatusBadges(row, isAllGamesMode, gamesOnly)
    }

    if (LocalUiMode.current == UiMode.Miuix) {
        Column(modifier = Modifier.fillMaxWidth()) {
            BasicComponent(
                startAction = {
                    GamePackageRowIcon(appInfo = row.appInfo, isGame = row.isGame)
                },
                endActions = {
                    MiuixSwitch(checked = row.anyEffective, onCheckedChange = null)
                },
                insideMargin = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 8.dp),
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
                    onToggleBoth()
                },
                role = Role.Switch,
            ) {
                MiuixText(
                    text = row.displayName,
                    style = MiuixTheme.textStyles.headline1.copy(fontWeight = FontWeight.Medium),
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = if (row.isInstalled) TextOverflow.Ellipsis else TextOverflow.MiddleEllipsis,
                )
                if (row.isInstalled) {
                    MiuixText(
                        text = row.packageName,
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis,
                    )
                }
                if (statusBadges.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    GameGraphicsStatusTagRow(badges = statusBadges)
                }
            }
            FeatureToggleBar(
                row = row,
                onToggleFi = onToggleFi,
                onToggleSr = onToggleSr,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            )
            if (showDivider) {
                MiuixHorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
        }
    } else {
        val interactionSource = remember { MutableInteractionSource() }
        // 卡片外圆角统一交由 MaterialItemContainer 裁剪，内层头部行保持平角以保证按压水波纹贴合整段顶区
        MaterialItemContainer {
            Column(modifier = Modifier.fillMaxWidth()) {
                CompositionLocalProvider(
                    LocalListItemShapes provides ListItemDefaults.segmentedShapes(0, 1)
                        .withoutShapeAnimation(RectangleShape),
                ) {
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
                                overflow = if (row.isInstalled) TextOverflow.Ellipsis else TextOverflow.MiddleEllipsis,
                            )
                        },
                        supportingContent = if (row.isInstalled || statusBadges.isNotEmpty()) {
                            {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (row.isInstalled) {
                                        Text(
                                            text = row.packageName,
                                            maxLines = 1,
                                            overflow = TextOverflow.MiddleEllipsis,
                                        )
                                    }
                                    if (statusBadges.isNotEmpty()) {
                                        GameGraphicsStatusTagRow(badges = statusBadges)
                                    }
                                }
                            }
                        } else {
                            null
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
                FeatureToggleBar(
                    row = row,
                    onToggleFi = onToggleFi,
                    onToggleSr = onToggleSr,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                )
                if (showDivider) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                    )
                }
            }
        }
    }
}

@Composable
private fun FeatureToggleBar(
    row: GameGraphicsRowItem,
    onToggleFi: () -> Unit,
    onToggleSr: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val fiExcluded = row.fiOrigin == GameGraphicsPackageOrigin.BUILT_IN_EXCLUDED ||
        row.fiOrigin == GameGraphicsPackageOrigin.USER_EXCLUDED
    val srExcluded = row.srOrigin == GameGraphicsPackageOrigin.BUILT_IN_EXCLUDED ||
        row.srOrigin == GameGraphicsPackageOrigin.USER_EXCLUDED

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FeatureToggleButton(
            label = stringResource(R.string.game_graphics_chip_fi),
            active = row.fiEffective,
            excluded = fiExcluded,
            onClick = onToggleFi,
            modifier = Modifier.weight(1f),
        )
        FeatureToggleButton(
            label = stringResource(R.string.game_graphics_chip_sr),
            active = row.srEffective,
            excluded = srExcluded,
            onClick = onToggleSr,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun resolveFeatureToggleColors(
    miuix: Boolean,
    active: Boolean,
    excluded: Boolean,
): Triple<Color, Color, Color?> {
    return if (miuix) {
        when {
            active -> Triple(
                MiuixTheme.colorScheme.primary.copy(alpha = 0.22f),
                MiuixTheme.colorScheme.primary,
                MiuixTheme.colorScheme.primary.copy(alpha = 0.85f),
            )
            excluded -> Triple(
                MiuixTheme.colorScheme.errorContainer,
                MiuixTheme.colorScheme.onErrorContainer,
                MiuixTheme.colorScheme.error.copy(alpha = 0.38f),
            )
            else -> Triple(
                MiuixTheme.colorScheme.secondaryVariant,
                MiuixTheme.colorScheme.onSurfaceVariantSummary,
                null,
            )
        }
    } else {
        when {
            active -> Triple(
                MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                MaterialTheme.colorScheme.primary,
                MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
            )
            excluded -> Triple(
                MaterialTheme.colorScheme.errorContainer,
                MaterialTheme.colorScheme.onErrorContainer,
                MaterialTheme.colorScheme.error.copy(alpha = 0.35f),
            )
            else -> Triple(
                MaterialTheme.colorScheme.surfaceContainerHigh,
                MaterialTheme.colorScheme.onSurfaceVariant,
                MaterialTheme.colorScheme.outlineVariant,
            )
        }
    }
}

@Composable
private fun FeatureToggleButton(
    label: String,
    active: Boolean,
    excluded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val miuix = LocalUiMode.current == UiMode.Miuix
    val shape = RoundedCornerShape(10.dp)
    val (bgColor, contentColor, borderColor) = resolveFeatureToggleColors(
        miuix = miuix,
        active = active,
        excluded = excluded,
    )
    val stateIcon = when {
        active -> Icons.Rounded.Check
        excluded -> Icons.Rounded.Close
        else -> null
    }
    val labelWeight = when {
        active -> FontWeight.Bold
        excluded -> FontWeight.Medium
        else -> FontWeight.Normal
    }

    Row(
        modifier = modifier
            .heightIn(min = 36.dp)
            .clip(shape)
            .background(bgColor)
            .then(if (borderColor != null) Modifier.border(1.dp, borderColor, shape) else Modifier)
            .semantics { selected = active }
            .clickable(role = Role.Checkbox) {
                haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
                onClick()
            }
            .padding(horizontal = 6.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
    ) {
        if (stateIcon != null) {
            if (miuix) {
                MiuixIcon(
                    imageVector = stateIcon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(13.dp),
                )
            } else {
                Icon(
                    imageVector = stateIcon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
        if (miuix) {
            MiuixText(
                text = label,
                style = MiuixTheme.textStyles.footnote1.copy(
                    fontSize = 11.5.sp,
                    fontWeight = labelWeight,
                ),
                color = contentColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 11.5.sp,
                    fontWeight = labelWeight,
                ),
                color = contentColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun GameGraphicsStatusTagRow(
    badges: List<GameGraphicsBadgeKind>,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        badges.forEach { badge ->
            GameGraphicsStatusTag(kind = badge)
        }
    }
}

@Composable
private fun GameGraphicsStatusTag(kind: GameGraphicsBadgeKind) {
    val miuix = LocalUiMode.current == UiMode.Miuix
    val label = when (kind) {
        GameGraphicsBadgeKind.USER_ADDED -> stringResource(R.string.game_graphics_badge_user_added)
        GameGraphicsBadgeKind.BUILT_IN -> stringResource(R.string.game_graphics_badge_built_in)
        GameGraphicsBadgeKind.EXCLUDED -> stringResource(R.string.game_graphics_badge_excluded)
        GameGraphicsBadgeKind.GAME -> stringResource(R.string.game_graphics_badge_game)
        GameGraphicsBadgeKind.UNINSTALLED -> stringResource(R.string.game_graphics_badge_uninstalled)
    }
    val (bgColor, textColor) = if (miuix) {
        when (kind) {
            GameGraphicsBadgeKind.USER_ADDED ->
                MiuixTheme.colorScheme.primary.copy(alpha = 0.10f) to MiuixTheme.colorScheme.primary
            GameGraphicsBadgeKind.EXCLUDED ->
                MiuixTheme.colorScheme.errorContainer.copy(alpha = 0.85f) to MiuixTheme.colorScheme.onErrorContainer
            GameGraphicsBadgeKind.BUILT_IN,
            GameGraphicsBadgeKind.GAME,
            GameGraphicsBadgeKind.UNINSTALLED ->
                MiuixTheme.colorScheme.onBackground.copy(alpha = 0.06f) to MiuixTheme.colorScheme.onSurfaceVariantSummary
        }
    } else {
        when (kind) {
            GameGraphicsBadgeKind.USER_ADDED ->
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.70f) to MaterialTheme.colorScheme.onPrimaryContainer
            GameGraphicsBadgeKind.EXCLUDED ->
                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f) to MaterialTheme.colorScheme.onErrorContainer
            GameGraphicsBadgeKind.BUILT_IN,
            GameGraphicsBadgeKind.GAME,
            GameGraphicsBadgeKind.UNINSTALLED ->
                MaterialTheme.colorScheme.surfaceContainerHighest to MaterialTheme.colorScheme.onSurfaceVariant
        }
    }

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(bgColor)
            .padding(horizontal = 5.dp, vertical = 1.dp),
    ) {
        if (miuix) {
            MiuixText(
                text = label,
                style = MiuixTheme.textStyles.footnote2,
                color = textColor,
                maxLines = 1,
            )
        } else {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = textColor,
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
            MiuixHorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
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
