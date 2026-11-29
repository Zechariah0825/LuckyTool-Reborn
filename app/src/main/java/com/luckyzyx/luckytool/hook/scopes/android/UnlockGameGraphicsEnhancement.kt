package com.luckyzyx.luckytool.hook.scopes.android

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Binder
import android.os.Build
import android.os.UserHandle
import android.util.ArraySet
import com.highcapable.kavaref.KavaRef.Companion.asResolver
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.yukihookapi.extension.kavaref.hook
import com.highcapable.yukihookapi.extension.kavaref.toClassOrNull
import com.highcapable.yukihookapi.hook.entity.YukiBaseHooker
import com.highcapable.yukihookapi.hook.log.YLog
import com.luckyzyx.luckytool.hook.scopes.games.GameGraphicsFeature
import com.luckyzyx.luckytool.hook.scopes.games.GameGraphicsWhitelistConfig
import com.luckyzyx.luckytool.hook.scopes.games.GameGraphicsWhitelistPolicy
import com.luckyzyx.luckytool.utils.ModulePrefs
import org.lsposed.lsparanoid.Obfuscate
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

/**
 * Unlocks Global ColorOS Game Frame Interpolation (OFRC / MEMC / FRC) and Super Resolution
 * (DSR / OSR / AISR) whitelists inside `system_server` (`android`):
 *
 * 1. `com.android.server.app.rus.GraphicEnhancementRusConfig`:
 *    - `getBaseCapability(pkg, api)` -> injects/strips OFRC_1_0 (16) and OSR_1_0 (64) for both
 *      `"gles"` and `"vulkan"` (automatically covering `getGamingFunctionCapability`,
 *      `getGameListCapability`, `getColorXFeatures`, and `getColorxVulkanFeatures`).
 *    - `isPkgEnable(rusName, pkg)` -> unlocks common ColorX/MEMC RUS files for enabled packages.
 * 2. `com.android.server.app.features.GameColorx`:
 *    - `getColorxLayerPath(procName)` -> resolves `Colorx.apk` native lib path for enabled games
 *      (including `:process` subprocesses) without mutating `mColorxWhiteList`, and suppresses
 *      loading when both FI and SR are explicitly excluded with no other stock ColorX features.
 *    - `isVerySafe(pkg)` -> returns `false` (SAFE; inverted semantics) for enabled games so root
 *      detection does not zero out ColorX features.
 *    - `isColorXSupport(pkg)` -> bypasses cloud `"colorx_off"` kill-switch for enabled games.
 * 3. `OplusFeatureMEMCDSR` & `OplusMemcDsrHelper`:
 *    - `getDsrCapability(pkg)` -> enforces SR policy for Display Panel DSR (works on arbitrary apps).
 *    - `findPkgConfig(pkg)` -> falls back to command `4` when missing from `sMEMCSRCommandMap`,
 *      preventing a `NumberFormatException` crash in `OplusFeatureMEMCDSR.enableSR()`.
 * 4. Optional legacy ColorOS 14-17 Iris / MTK GPP fallback (`OplusFRCHelper`, `OplusMemcGameHelper`).
 */
@Obfuscate
object UnlockGameGraphicsEnhancement : YukiBaseHooker() {

    private const val CLASS_GRAPHIC_ENHANCEMENT_RUS =
        "com.android.server.app.rus.GraphicEnhancementRusConfig"
    private const val CLASS_GAME_COLORX =
        "com.android.server.app.features.GameColorx"
    private const val CLASS_GAME_MANAGER_RUS_HELPER =
        "com.android.server.app.GameManagerRUSHelper"
    private const val CLASS_GAME_MANAGER_SERVICE_EXT =
        "com.android.server.app.GameManagerServiceExtImpl"
    private const val CLASS_ACTIVITY_THREAD =
        "android.app.ActivityThread"

    private val DISPLAY_MEMC_PACKAGES: Array<String> = arrayOf(
        "com.android.server.display.feature.vrr.memc",
        "com.android.server.display.memc",
        "com.android.server.display.feature",
    )

    internal const val CAP_SUPPORT_OFRC_1_0 = 16
    internal const val CAP_SUPPORT_OFRC_2_0 = 32
    internal const val CAP_SUPPORT_OSR_1_0 = 64
    internal const val CAP_SUPPORT_OSR_2_0 = 256
    internal const val CAP_SUPPORT_OFRC_AI = 1024
    internal const val CAP_SUPPORT_OFRC_LIB = 2048

    internal const val CAP_MASK_OFRC =
        CAP_SUPPORT_OFRC_1_0 or CAP_SUPPORT_OFRC_2_0 or CAP_SUPPORT_OFRC_AI or CAP_SUPPORT_OFRC_LIB
    internal const val CAP_MASK_OSR =
        CAP_SUPPORT_OSR_1_0 or CAP_SUPPORT_OSR_2_0

    internal const val DEFAULT_DSR_COMMAND = 4
    private const val DEFAULT_COLORX_PACKAGE = "com.oplus.colorx"
    private const val MAX_CATEGORY_CACHE_SIZE = 512

    internal val COMMON_COLORX_RUS_FILES: Set<String> = setOf(
        "sys_coolex_gamedata_common_memc",
        "sys_coolex_gamedata_colorx_common_config",
    )

    @Volatile
    private var config: GameGraphicsWhitelistConfig = GameGraphicsWhitelistConfig()

    @Volatile
    private var cachedSystemContext: Context? = null

    @Volatile
    private var gameServiceLookupDone = false

    @Volatile
    private var getGameServiceMethod: Method? = null

    @Volatile
    private var isGamePkgMethod: Method? = null

    private val categoryGameCache = ConcurrentHashMap<String, Boolean>()

    override fun onHook() {
        loadData()
        hookGraphicEnhancementRusConfig()
        hookGameColorx()
        hookMemcDsr()
        hookLegacyFrcAndMemcGameHelpers()
    }

    private fun readConfigFromPrefs(modeOverride: String? = null): GameGraphicsWhitelistConfig {
        val prefs = preferences(ModulePrefs)
        val rawMode = modeOverride ?: prefs.getString(
            GameGraphicsWhitelistPolicy.KEY_MODE,
            GameGraphicsWhitelistPolicy.MODE_DEFAULT,
        )
        return GameGraphicsWhitelistPolicy.sanitized(
            GameGraphicsWhitelistConfig(
                mode = rawMode,
                fiAddList = prefs.getStringSet(GameGraphicsWhitelistPolicy.KEY_FI_ADD, ArraySet()),
                fiExcludeList = prefs.getStringSet(GameGraphicsWhitelistPolicy.KEY_FI_EXCLUDE, ArraySet()),
                srAddList = prefs.getStringSet(GameGraphicsWhitelistPolicy.KEY_SR_ADD, ArraySet()),
                srExcludeList = prefs.getStringSet(GameGraphicsWhitelistPolicy.KEY_SR_EXCLUDE, ArraySet()),
            ),
        )
    }

    private fun loadData() {
        config = readConfigFromPrefs()
        YLog.debug(
            "UnlockGameGraphicsEnhancement init: mode=${config.normalizedMode}, " +
                "fiAdd=${config.fiAddList.size}, fiExcl=${config.fiExcludeList.size}, " +
                "srAdd=${config.srAddList.size}, srExcl=${config.srExcludeList.size}",
        )

        dataChannel.wait<String>(GameGraphicsWhitelistPolicy.KEY_MODE) { newMode ->
            updateConfig(modeOverride = newMode)
        }
        dataChannel.wait(GameGraphicsWhitelistPolicy.KEY_FI_ADD) { updateConfig() }
        dataChannel.wait(GameGraphicsWhitelistPolicy.KEY_FI_EXCLUDE) { updateConfig() }
        dataChannel.wait(GameGraphicsWhitelistPolicy.KEY_SR_ADD) { updateConfig() }
        dataChannel.wait(GameGraphicsWhitelistPolicy.KEY_SR_EXCLUDE) { updateConfig() }
    }

    private fun updateConfig(modeOverride: String? = null) {
        val updated = readConfigFromPrefs(modeOverride)
        config = updated
        categoryGameCache.clear()
        YLog.debug(
            "UnlockGameGraphicsEnhancement live update: mode=${updated.normalizedMode}, " +
                "fiAdd=${updated.fiAddList.size}, fiExcl=${updated.fiExcludeList.size}, " +
                "srAdd=${updated.srAddList.size}, srExcl=${updated.srExcludeList.size}",
        )
    }

    private fun hookGraphicEnhancementRusConfig() {
        runCatching {
            val clazz = CLASS_GRAPHIC_ENHANCEMENT_RUS.toClassOrNull(hostClassLoader) ?: return
            val resolver = clazz.resolve()

            resolver.firstMethodOrNull {
                name = "getBaseCapability"
                parameters(String::class, String::class)
            }?.hook {
                after {
                    val cfg = config
                    if (!cfg.isEnabled) return@after
                    val pkgName = firstArg().get<String>() ?: return@after
                    val origCap = result<Int>() ?: return@after
                    val eligible = isEligibleForAllGamesInSystemServer(pkgName, cfg)
                    val adjusted = adjustBaseCapability(origCap, pkgName, cfg, eligible)
                    if (adjusted != origCap) {
                        result = adjusted
                    }
                }
            }

            resolver.firstMethodOrNull {
                name = "isPkgEnable"
                parameters(String::class, String::class)
            }?.hook {
                after {
                    val cfg = config
                    if (!cfg.isEnabled) return@after
                    val stockEnabled = result<Boolean>() ?: false
                    if (stockEnabled) return@after
                    val rusName = firstArg().get<String>() ?: return@after
                    val pkgName = lastArg().get<String>() ?: return@after
                    val eligible = isEligibleForAllGamesInSystemServer(pkgName, cfg)
                    if (shouldUnlockCommonRusFile(rusName, pkgName, stockEnabled = false, cfg, eligible)) {
                        result = true
                    }
                }
            }

            YLog.debug("UnlockGameGraphicsEnhancement: hooked $CLASS_GRAPHIC_ENHANCEMENT_RUS")
        }.onFailure {
            YLog.error("UnlockGameGraphicsEnhancement: hook $CLASS_GRAPHIC_ENHANCEMENT_RUS failed", it)
        }
    }

    private fun hookGameColorx() {
        runCatching {
            val clazz = CLASS_GAME_COLORX.toClassOrNull(hostClassLoader) ?: return
            val resolver = clazz.resolve()

            resolver.firstMethodOrNull {
                name = "getColorxLayerPath"
                parameters(String::class)
            }?.hook {
                before {
                    val cfg = config
                    if (!cfg.isEnabled) return@before
                    val procName = firstArg().get<String>() ?: return@before
                    val basePkg = GameGraphicsWhitelistPolicy.normalizePackageName(procName)
                    if (basePkg.isEmpty()) return@before
                    val stockCap = readRawStockCombinedCapability(procName)
                    val hasOtherStockFeature = (stockCap and (CAP_MASK_OFRC or CAP_MASK_OSR).inv()) != 0
                    if (shouldSuppressLayerPathForExclusion(basePkg, hasOtherStockFeature, cfg)) {
                        result = ""
                    }
                }
                after {
                    val cfg = config
                    if (!cfg.isEnabled) return@after
                    val existingPath = result<String>()
                    if (!existingPath.isNullOrEmpty()) return@after

                    val procName = firstArg().get<String>() ?: return@after
                    val basePkg = GameGraphicsWhitelistPolicy.normalizePackageName(procName)
                    if (basePkg.isEmpty()) return@after

                    val gameColorx = instanceOrNull<Any>() ?: return@after
                    val ctx = extractContextField(gameColorx, "mContext")
                    val eligible = isEligibleForAllGamesInSystemServer(basePkg, cfg, ctx)
                    val stockCap = readRawStockCombinedCapability(procName)
                    val stockFi = (stockCap and CAP_MASK_OFRC) != 0
                    val stockSr = (stockCap and CAP_MASK_OSR) != 0
                    val wantAny = GameGraphicsWhitelistPolicy.isAnyFeatureEnabled(
                        packageName = basePkg,
                        stockFiEnabled = stockFi,
                        stockSrEnabled = stockSr,
                        config = cfg,
                        eligibleInAllGames = eligible,
                    )
                    if (!wantAny) return@after

                    val resolvedPath = resolveColorxLayerPath(gameColorx, ctx)
                    if (!resolvedPath.isNullOrEmpty()) {
                        result = resolvedPath
                    }
                }
            }

            resolver.firstMethodOrNull {
                name = "isVerySafe"
                parameters(String::class)
            }?.hook {
                before {
                    val cfg = config
                    if (!cfg.isEnabled) return@before
                    val pkgName = firstArg().get<String>() ?: return@before
                    val basePkg = GameGraphicsWhitelistPolicy.normalizePackageName(pkgName)
                    if (basePkg.isEmpty()) return@before
                    val ctx = extractContextField(instanceOrNull<Any>(), "mContext")
                    val eligible = isEligibleForAllGamesInSystemServer(basePkg, cfg, ctx)
                    val stockCap = readRawStockCombinedCapability(pkgName)
                    val stockFi = (stockCap and CAP_MASK_OFRC) != 0
                    val stockSr = (stockCap and CAP_MASK_OSR) != 0
                    if (GameGraphicsWhitelistPolicy.isAnyFeatureEnabled(basePkg, stockFi, stockSr, cfg, eligible)) {
                        // Inverted semantics in GameColorx: `false` means safe, `true` disables ColorX.
                        result = false
                    }
                }
            }

            resolver.firstMethodOrNull {
                name = "isColorXSupport"
                parameters(String::class)
            }?.hook {
                after {
                    val cfg = config
                    if (!cfg.isEnabled) return@after
                    if ((result<Int>() ?: 0) != 0) return@after
                    val pkgName = firstArg().get<String>() ?: return@after
                    val basePkg = GameGraphicsWhitelistPolicy.normalizePackageName(pkgName)
                    if (basePkg.isEmpty()) return@after
                    val ctx = extractContextField(instanceOrNull<Any>(), "mContext")
                    val eligible = isEligibleForAllGamesInSystemServer(basePkg, cfg, ctx)
                    val stockCap = readRawStockCombinedCapability(pkgName)
                    val stockFi = (stockCap and CAP_MASK_OFRC) != 0
                    val stockSr = (stockCap and CAP_MASK_OSR) != 0
                    if (GameGraphicsWhitelistPolicy.isAnyFeatureEnabled(basePkg, stockFi, stockSr, cfg, eligible)) {
                        result = 1
                    }
                }
            }

            YLog.debug("UnlockGameGraphicsEnhancement: hooked $CLASS_GAME_COLORX")
        }.onFailure {
            YLog.error("UnlockGameGraphicsEnhancement: hook $CLASS_GAME_COLORX failed", it)
        }
    }

    private fun hookMemcDsr() {
        runCatching {
            val dsrFeatureClass = findDisplayMemcClassOrNull("OplusFeatureMEMCDSR")
            dsrFeatureClass?.resolve()?.firstMethodOrNull {
                name = "getDsrCapability"
                parameters(String::class)
            }?.hook {
                after {
                    val cfg = config
                    if (!cfg.isEnabled) return@after
                    val pkgName = firstArg().get<String>() ?: return@after
                    val stockEnabled = result<Boolean>() ?: false
                    val ctx = readStaticContextField(dsrFeatureClass, "sContext")
                    val eligible = isEligibleForAllGamesInSystemServer(pkgName, cfg, ctx)
                    result = GameGraphicsWhitelistPolicy.isSuperResolutionEnabled(
                        packageName = pkgName,
                        stockEnabled = stockEnabled,
                        config = cfg,
                        eligibleInAllGames = eligible,
                    )
                }
            }
            if (dsrFeatureClass != null) {
                YLog.debug("UnlockGameGraphicsEnhancement: hooked ${dsrFeatureClass.name}")
            }
        }.onFailure {
            YLog.error("UnlockGameGraphicsEnhancement: hook OplusFeatureMEMCDSR failed", it)
        }

        runCatching {
            val dsrHelperClass = findDisplayMemcClassOrNull("OplusMemcDsrHelper") ?: return
            dsrHelperClass.resolve().firstMethodOrNull {
                name = "findPkgConfig"
                parameters(String::class)
            }?.hook {
                before {
                    val cfg = config
                    if (!cfg.isEnabled) return@before
                    val pkgName = firstArg().get<String>() ?: return@before
                    val stockValue = readDsrCommandMapValue(dsrHelperClass, pkgName)
                    val ctx = extractContextField(instanceOrNull<Any>(), "mContext")
                    val eligible = isEligibleForAllGamesInSystemServer(pkgName, cfg, ctx)
                    val resolved = resolveDsrPkgConfig(stockValue, pkgName, cfg, eligible)
                    if (resolved != null) {
                        result = resolved
                    }
                }
            }
            YLog.debug("UnlockGameGraphicsEnhancement: hooked ${dsrHelperClass.name}")
        }.onFailure {
            YLog.error("UnlockGameGraphicsEnhancement: hook OplusMemcDsrHelper failed", it)
        }
    }

    private fun hookLegacyFrcAndMemcGameHelpers() {
        runCatching {
            val frcHelperClass = findDisplayMemcClassOrNull("OplusFRCHelper")
            frcHelperClass?.resolve()?.apply {
                firstMethodOrNull {
                    name = "isInConfigpackageList"
                    parameters(String::class)
                }?.hook {
                    after {
                        val cfg = config
                        if (!cfg.isEnabled) return@after
                        val pkgName = firstArg().get<String>() ?: return@after
                        val stockEnabled = result<Boolean>() ?: false
                        val ctx = extractContextField(instanceOrNull<Any>(), "mContext")
                        val eligible = isEligibleForAllGamesInSystemServer(pkgName, cfg, ctx)
                        result = GameGraphicsWhitelistPolicy.isFrameInterpolationEnabled(
                            packageName = pkgName,
                            stockEnabled = stockEnabled,
                            config = cfg,
                            eligibleInAllGames = eligible,
                        )
                    }
                }
                firstMethodOrNull {
                    name = "isInConfigAISRPackageList"
                    parameters(String::class)
                }?.hook {
                    after {
                        val cfg = config
                        if (!cfg.isEnabled) return@after
                        val pkgName = firstArg().get<String>() ?: return@after
                        val stockEnabled = result<Boolean>() ?: false
                        val ctx = extractContextField(instanceOrNull<Any>(), "mContext")
                        val eligible = isEligibleForAllGamesInSystemServer(pkgName, cfg, ctx)
                        result = GameGraphicsWhitelistPolicy.isSuperResolutionEnabled(
                            packageName = pkgName,
                            stockEnabled = stockEnabled,
                            config = cfg,
                            eligibleInAllGames = eligible,
                        )
                    }
                }
            }
        }.onFailure {
            YLog.error("UnlockGameGraphicsEnhancement: hook OplusFRCHelper failed", it)
        }

        runCatching {
            val memcGameHelperClass = findDisplayMemcClassOrNull("OplusMemcGameHelper")
            memcGameHelperClass?.resolve()?.apply {
                firstMethodOrNull {
                    name = "isInConfigpackageList"
                    parameters(String::class)
                }?.hook {
                    after {
                        val cfg = config
                        if (!cfg.isEnabled) return@after
                        val pkgName = firstArg().get<String>() ?: return@after
                        val stockEnabled = result<Boolean>() ?: false
                        val ctx = extractContextField(instanceOrNull<Any>(), "mContext")
                        val eligible = isEligibleForAllGamesInSystemServer(pkgName, cfg, ctx)
                        result = GameGraphicsWhitelistPolicy.isFrameInterpolationEnabled(
                            packageName = pkgName,
                            stockEnabled = stockEnabled,
                            config = cfg,
                            eligibleInAllGames = eligible,
                        )
                    }
                }
                firstMethodOrNull {
                    name = "isSupportIMV"
                    parameters(String::class)
                }?.hook {
                    after {
                        val cfg = config
                        if (!cfg.isEnabled) return@after
                        val pkgName = firstArg().get<String>() ?: return@after
                        val stockEnabled = result<Boolean>() ?: false
                        val ctx = extractContextField(instanceOrNull<Any>(), "mContext")
                        val eligible = isEligibleForAllGamesInSystemServer(pkgName, cfg, ctx)
                        result = GameGraphicsWhitelistPolicy.isFrameInterpolationEnabled(
                            packageName = pkgName,
                            stockEnabled = stockEnabled,
                            config = cfg,
                            eligibleInAllGames = eligible,
                        )
                    }
                }
            }
        }.onFailure {
            YLog.error("UnlockGameGraphicsEnhancement: hook OplusMemcGameHelper failed", it)
        }
    }

    private fun findDisplayMemcClassOrNull(simpleName: String): Class<*>? =
        DISPLAY_MEMC_PACKAGES.firstNotNullOfOrNull { pkg ->
            "$pkg.$simpleName".toClassOrNull(hostClassLoader)
        }

    /**
     * Evaluates whether [rawPackage] qualifies as a game in `system_server` when [config] is in
     * [GameGraphicsWhitelistPolicy.MODE_ALL_GAMES].
     *
     * Fast-paths out in non-`ALL_GAMES` modes and on system/OEM prefixes, then checks ColorOS's
     * live in-memory `GameManagerServiceExtImpl.getService().isGamePkg(basePkg)` (covering both
     * auto-detected games and user-added Game Space apps with zero IPC), with a bounded cached
     * `PackageManager` (`CATEGORY_GAME || FLAG_IS_GAME`) fallback for older ColorOS 14-15 ROMs or
     * freshly installed Play Store games prior to COSA sync.
     */
    private fun isEligibleForAllGamesInSystemServer(
        rawPackage: String?,
        cfg: GameGraphicsWhitelistConfig,
        contextHint: Context? = null,
    ): Boolean {
        if (!cfg.isAllGamesMode) return false
        val basePkg = GameGraphicsWhitelistPolicy.normalizePackageName(rawPackage)
        if (!GameGraphicsWhitelistPolicy.isEligibleForAllGames(basePkg)) return false

        if (isGamePkgFromGameManager(basePkg)) return true
        return isPackageCategoryGameCached(basePkg, contextHint)
    }

    private fun isGamePkgFromGameManager(basePkg: String): Boolean {
        if (!gameServiceLookupDone) {
            synchronized(this) {
                if (!gameServiceLookupDone) {
                    runCatching {
                        val extClass = CLASS_GAME_MANAGER_SERVICE_EXT.toClassOrNull(hostClassLoader)
                        getGameServiceMethod = extClass?.getDeclaredMethod("getService")?.apply {
                            isAccessible = true
                        }
                    }
                    gameServiceLookupDone = true
                }
            }
        }
        val getter = getGameServiceMethod ?: return false
        return runCatching {
            val service = getter.invoke(null) ?: return false
            val checker = isGamePkgMethod ?: service.javaClass.getMethod("isGamePkg", String::class.java).also {
                it.isAccessible = true
                isGamePkgMethod = it
            }
            (checker.invoke(service, basePkg) as? Boolean) == true
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    private fun isPackageCategoryGameCached(basePkg: String, contextHint: Context?): Boolean {
        categoryGameCache[basePkg]?.let { return it }
        val ctx = contextHint ?: resolveSystemContext() ?: return false
        val pm = ctx.packageManager ?: return false
        val token = Binder.clearCallingIdentity()
        val isGame = try {
            val appInfo = pm.getApplicationInfo(basePkg, 0)
            appInfo.category == ApplicationInfo.CATEGORY_GAME ||
                (appInfo.flags and ApplicationInfo.FLAG_IS_GAME) != 0
        } catch (_: Throwable) {
            false
        } finally {
            Binder.restoreCallingIdentity(token)
        }
        if (categoryGameCache.size >= MAX_CATEGORY_CACHE_SIZE) {
            categoryGameCache.clear()
        }
        categoryGameCache[basePkg] = isGame
        return isGame
    }

    private fun resolveColorxLayerPath(gameColorx: Any, contextHint: Context?): String? {
        val ctx = contextHint ?: resolveSystemContext() ?: return null
        val pm = ctx.packageManager ?: return null
        val colorxPkg = readColorxPackageName()
        // Read calling user BEFORE clearing Binder identity so multi-user / work profiles resolve properly.
        val userId = runCatching {
            UserHandle::class.java.resolve().firstMethodOrNull {
                name = "getCallingUserId"
                emptyParameters()
            }?.invoke<Int>()
        }.getOrNull() ?: 0

        val token = Binder.clearCallingIdentity()
        val colorxInfo = try {
            runCatching {
                pm.asResolver().firstMethodOrNull {
                    name = "getApplicationInfoAsUser"
                    parameters(String::class, Int::class, Int::class)
                    superclass()
                }?.invoke<ApplicationInfo>(colorxPkg, 0, userId)
            }.getOrNull() ?: runCatching { pm.getApplicationInfo(colorxPkg, 0) }.getOrNull()
        } finally {
            Binder.restoreCallingIdentity(token)
        } ?: return null

        val sourceDir = colorxInfo.sourceDir
        if (sourceDir.isNullOrBlank()) return null

        runCatching {
            val versionCode = colorxInfo.asResolver()
                .firstFieldOrNull {
                    name = "versionCode"
                    superclass()
                }
                ?.get<Int>()
            if (versionCode != null && versionCode > 0) {
                gameColorx.asResolver().firstMethodOrNull {
                    name = "setColorxVersion"
                    parameters(Int::class)
                }?.invoke(versionCode)
            }
        }

        val abi = runCatching {
            gameColorx.javaClass.resolve().firstMethodOrNull {
                name = "chooseAbi"
                parameters(ApplicationInfo::class)
            }?.invoke<String>(colorxInfo)
        }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: Build.SUPPORTED_64_BIT_ABIS.firstOrNull()
            ?: "arm64-v8a"

        return "$sourceDir!/lib/$abi"
    }

    private fun readColorxPackageName(): String {
        val rusConfig = getGraphicEnhancementRusConfigInstance() ?: return DEFAULT_COLORX_PACKAGE
        return runCatching {
            rusConfig.asResolver().firstMethodOrNull {
                name = "getColorxPackageName"
                emptyParameters()
            }?.invoke<String>()
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: DEFAULT_COLORX_PACKAGE
    }

    /**
     * Reads raw stock capability bitmask directly from `GraphicEnhancementRusConfig.mCapabilityByPkgAndApi`
     * (OR'd across `"gles"` and `"vulkan"`, checking both exact process name and normalized package name)
     * without re-entering the hooked `getBaseCapability` method.
     */
    private fun readRawStockCombinedCapability(rawPkg: String): Int {
        val rusConfig = getGraphicEnhancementRusConfigInstance() ?: return 0
        val basePkg = GameGraphicsWhitelistPolicy.normalizePackageName(rawPkg)
        return runCatching {
            val outer = rusConfig.asResolver()
                .firstFieldOrNull { name = "mCapabilityByPkgAndApi" }
                ?.get<Map<*, *>>() ?: return 0
            var combined = 0
            for (key in listOf(rawPkg, basePkg)) {
                if (key.isEmpty()) continue
                val apiMap = outer[key] as? Map<*, *> ?: continue
                for (value in apiMap.values) {
                    if (value is Int) {
                        combined = combined or value
                    }
                }
            }
            combined
        }.getOrDefault(0)
    }

    private fun getGraphicEnhancementRusConfigInstance(): Any? = runCatching {
        val rusHelperClass = CLASS_GAME_MANAGER_RUS_HELPER.toClassOrNull(hostClassLoader) ?: return null
        val rusHelper = rusHelperClass.resolve().firstMethodOrNull {
            name = "getInstance"
            emptyParameters()
        }?.invoke<Any>() ?: return null
        rusHelper.asResolver().firstMethodOrNull {
            name = "getGraphicEnhancementRusConfig"
            emptyParameters()
        }?.invoke<Any>()
    }.getOrNull()

    private fun readDsrCommandMapValue(dsrHelperClass: Class<*>, pkgName: String): String? = runCatching {
        val map = dsrHelperClass.resolve()
            .firstFieldOrNull { name = "sMEMCSRCommandMap" }
            ?.get<Map<*, *>>() ?: return null
        val exact = map[pkgName] as? String
        if (exact != null) return exact
        val basePkg = GameGraphicsWhitelistPolicy.normalizePackageName(pkgName)
        if (basePkg.isNotEmpty() && basePkg != pkgName) map[basePkg] as? String else null
    }.getOrNull()

    private fun extractContextField(instance: Any?, fieldName: String): Context? {
        val ctx = runCatching {
            instance?.asResolver()?.firstFieldOrNull {
                name = fieldName
                superclass()
            }?.get<Context>()
        }.getOrNull()
        if (ctx != null && cachedSystemContext == null) {
            cachedSystemContext = ctx
        }
        return ctx
    }

    private fun readStaticContextField(clazz: Class<*>, fieldName: String): Context? {
        val ctx = runCatching {
            clazz.resolve().firstFieldOrNull { name = fieldName }?.get<Context>()
        }.getOrNull()
        if (ctx != null && cachedSystemContext == null) {
            cachedSystemContext = ctx
        }
        return ctx
    }

    private fun resolveSystemContext(): Context? {
        cachedSystemContext?.let { return it }
        val resolved = runCatching {
            val atClass = CLASS_ACTIVITY_THREAD.toClassOrNull(hostClassLoader) ?: return null
            val current = atClass.resolve().firstMethodOrNull {
                name = "currentActivityThread"
                emptyParameters()
            }?.invoke<Any>() ?: return null
            current.asResolver().firstMethodOrNull {
                name = "getSystemContext"
                emptyParameters()
            }?.invoke<Context>()
        }.getOrNull()
        if (resolved != null) {
            cachedSystemContext = resolved
        }
        return resolved
    }

    internal fun adjustBaseCapability(
        origCap: Int,
        packageName: String?,
        config: GameGraphicsWhitelistConfig,
        eligibleInAllGames: Boolean,
    ): Int {
        if (!config.isEnabled) return origCap
        val basePkg = GameGraphicsWhitelistPolicy.normalizePackageName(packageName)
        if (basePkg.isEmpty()) return origCap

        val stockFi = (origCap and CAP_MASK_OFRC) != 0
        val stockSr = (origCap and CAP_MASK_OSR) != 0

        val wantFi = GameGraphicsWhitelistPolicy.isFrameInterpolationEnabled(
            packageName = basePkg,
            stockEnabled = stockFi,
            config = config,
            eligibleInAllGames = eligibleInAllGames,
        )
        val wantSr = GameGraphicsWhitelistPolicy.isSuperResolutionEnabled(
            packageName = basePkg,
            stockEnabled = stockSr,
            config = config,
            eligibleInAllGames = eligibleInAllGames,
        )

        var cap = origCap
        cap = when {
            wantFi && !stockFi -> cap or CAP_SUPPORT_OFRC_1_0
            !wantFi && stockFi -> cap and CAP_MASK_OFRC.inv()
            else -> cap
        }
        cap = when {
            wantSr && !stockSr -> cap or CAP_SUPPORT_OSR_1_0
            !wantSr && stockSr -> cap and CAP_MASK_OSR.inv()
            else -> cap
        }
        return cap
    }

    internal fun shouldUnlockCommonRusFile(
        rusName: String?,
        packageName: String?,
        stockEnabled: Boolean,
        config: GameGraphicsWhitelistConfig,
        eligibleInAllGames: Boolean,
    ): Boolean {
        if (!config.isEnabled || stockEnabled) return stockEnabled
        if (rusName !in COMMON_COLORX_RUS_FILES) return false
        return GameGraphicsWhitelistPolicy.isAnyFeatureEnabled(
            packageName = packageName,
            stockFiEnabled = false,
            stockSrEnabled = false,
            config = config,
            eligibleInAllGames = eligibleInAllGames,
        )
    }

    internal fun shouldSuppressLayerPathForExclusion(
        packageName: String?,
        hasOtherStockCapability: Boolean,
        config: GameGraphicsWhitelistConfig,
    ): Boolean {
        if (!config.isEnabled || hasOtherStockCapability) return false
        val basePkg = GameGraphicsWhitelistPolicy.normalizePackageName(packageName)
        if (basePkg.isEmpty()) return false
        return GameGraphicsWhitelistPolicy.isExplicitlyExcluded(
            GameGraphicsFeature.FRAME_INTERPOLATION,
            basePkg,
            config,
        ) && GameGraphicsWhitelistPolicy.isExplicitlyExcluded(
            GameGraphicsFeature.SUPER_RESOLUTION,
            basePkg,
            config,
        )
    }

    internal fun resolveDsrPkgConfig(
        stockValue: String?,
        packageName: String?,
        config: GameGraphicsWhitelistConfig,
        eligibleInAllGames: Boolean,
    ): Int? {
        stockValue?.trim()?.toIntOrNull()?.let { return it }
        if (!config.isEnabled) return null
        val enabled = GameGraphicsWhitelistPolicy.isSuperResolutionEnabled(
            packageName = packageName,
            stockEnabled = false,
            config = config,
            eligibleInAllGames = eligibleInAllGames,
        )
        return if (enabled) DEFAULT_DSR_COMMAND else null
    }
}
