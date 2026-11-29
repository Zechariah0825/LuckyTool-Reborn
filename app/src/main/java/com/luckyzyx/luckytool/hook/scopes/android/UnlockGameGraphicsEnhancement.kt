package com.luckyzyx.luckytool.hook.scopes.android

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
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
import com.luckyzyx.luckytool.BuildConfig
import com.luckyzyx.luckytool.hook.scopes.games.GameGraphicsFeature
import com.luckyzyx.luckytool.hook.scopes.games.GameGraphicsWhitelistConfig
import com.luckyzyx.luckytool.hook.scopes.games.GameGraphicsWhitelistPolicy
import com.luckyzyx.luckytool.utils.ModulePrefs
import org.json.JSONArray
import org.json.JSONObject
import org.lsposed.lsparanoid.Obfuscate
import java.lang.reflect.Method
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * Unlocks Global ColorOS Game Frame Interpolation (OFRC / MEMC / FRC) and Super Resolution
 * (DSR / OSR / AISR) whitelists inside `system_server` (`android`):
 *
 * 1. `com.android.server.app.rus.GraphicEnhancementRusConfig`:
 *    - `getBaseCapability(pkg, api)` -> injects/strips OFRC_1_0 (16) and OSR_1_0 (64) for both
 *      `"gles"` and `"vulkan"` (automatically covering `getGamingFunctionCapability`,
 *      `getGameListCapability`, `getColorXFeatures`, and `getColorxVulkanFeatures`).
 *    - `isPkgEnable(rusName, pkg)` -> unlocks common ColorX/MEMC/OSR2D RUS files (and wildcard
 *      per-game MEMC RUS files for non-INI games) for enabled packages.
 * 2. `com.android.server.app.features.GameColorx`:
 *    - `getColorxLayerPath(procName)` -> resolves `com.oplus.colorx` first on Android 16/17+
 *      (falling back to `GraphicEnhancementRusConfig.getColorxPackageName()`), keeps stock
 *      `Colorx.apk!/lib/<abi>` for the 100 INI-native stock sections ([STOCK_COLORX_INI_PACKAGES]),
 *      routes non-INI whitelisted games to LuckyTool-Reborn's arm64-v8a shim `libcolorx-loader.so`
 *      (`<sourceDir>!/lib/<abi>`, preserving stock `setColorxVersion` and falling back to stock
 *      `Colorx.apk` if unavailable), and suppresses loading when both FI and SR are explicitly
 *      excluded with no other stock ColorX features.
 *    - `getRusFile(pkgName, rusName, rusInnerVersion)` -> returns reversed-Base64 wildcard MEMC
 *      and `colorx_common_config` RUS JSON (`version: "99.9.9"`, `thread_name: ".*"`,
 *      `use_regex_match: true`, `enable_memc_all_scene: true`, `vulkan.yjwujian.filterThread: ".*"`,
 *      empty `scenes.white_list`) for non-INI whitelisted games while leaving INI-native games on
 *      stock RUS configs.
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
    private const val CLASS_GAME_MANAGER_UTILS =
        "com.android.server.app.util.GameManagerUtils"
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
    internal const val DEFAULT_COLORX_PACKAGE = "com.oplus.colorx"
    internal const val API_LEVEL_PREFER_OPLUS_COLORX = 36
    private const val MAX_CATEGORY_CACHE_SIZE = 512

    internal const val RUS_PREFIX_COOLEX_GAMEDATA = "sys_coolex_gamedata_"
    internal const val RUS_SUFFIX_MEMC = "_memc"
    internal const val RUS_SUFFIX_VULKAN_MEMC = "_vulkan_memc"
    internal const val RUS_COMMON_MEMC = "sys_coolex_gamedata_common_memc"
    internal const val RUS_COMMON_VULKAN_MEMC = "sys_coolex_gamedata_common_vulkan_memc"
    internal const val RUS_COMMON_OSR2D = "sys_coolex_gamedata_common_osr2d"
    internal const val RUS_COMMON_COLORX_CONFIG = "sys_coolex_gamedata_colorx_common_config"

    internal const val WILDCARD_RUS_VERSION = "99.9.9"
    // Matches GameColorxRusConfig.parserInnerVersion("99.9.9"): ((99 * 1000) + 9) * 1000 + 9.
    internal const val WILDCARD_RUS_INNER_VERSION = 99_009_009L

    internal val COMMON_COLORX_RUS_FILES: Set<String> = setOf(
        RUS_COMMON_MEMC,
        RUS_COMMON_VULKAN_MEMC,
        RUS_COMMON_OSR2D,
        RUS_COMMON_COLORX_CONFIG,
    )

    internal enum class ColorxLoaderTarget {
        NONE,
        STOCK,
        SHIM,
    }

    /**
     * Exact normalized package names for all 100 stock INI sections embedded in
     * `Colorx.apk!/lib/arm64-v8a/libcolorx-loader.so` (`.rodata` `0x3d79..0x5543`, 6090 bytes;
     * `com.mobile.legends` and `com.mobile.legends:UnityKillsMe` collapse to 99 unique packages).
     *
     * INI-native packages ALWAYS route to stock `Colorx.apk!/lib/<abi>` so native 3D/2D ColorX
     * profiles suffer zero regression; non-INI whitelisted packages route to our shim loader.
     */
    internal val STOCK_COLORX_INI_PACKAGES: Set<String> = sortedSetOf(
        "com.HDRTunning.HDRReader",
        "com.HoYoverse.hkrpgoversea",
        "com.activision.callofduty.shooter",
        "com.aligames.kuang.kybc",
        "com.aligames.kuang.kybc.nearme.gamecenter",
        "com.android.VulkanAPItest",
        "com.android.glesfunctiontest",
        "com.dfjz.moba",
        "com.dfjz.moba.nearme.gamecenter",
        "com.dts.freefiremax",
        "com.dts.freefireth",
        "com.garena.game.codm",
        "com.garena.game.kgth",
        "com.garena.game.kgtw",
        "com.garena.game.kgvn",
        "com.google.android.gapid.arm64v8a",
        "com.google.android.gapid.armeabiv7a",
        "com.hypergryph.arknights",
        "com.innopeaktech.gltestapp",
        "com.kurogame.mingchao",
        "com.kurogame.wutheringwaves.global",
        "com.levelinfinite.sgameGlobal",
        "com.levelinfinite.sgameGlobal.midaspay",
        "com.miHoYo.GenshinImpact",
        "com.miHoYo.Nap",
        "com.miHoYo.Yuanshen",
        "com.miHoYo.bh3.bilibili",
        "com.miHoYo.bh3.nearme.gamecenter",
        "com.miHoYo.enterprise.NGHSoD",
        "com.miHoYo.hkrpg",
        "com.miHoYo.hkrpg.bilibili",
        "com.miHoYo.hkrpgcb",
        "com.miHoYo.ys.bilibili",
        "com.miHoYo.ys.mi",
        "com.miHoYo.yuanshencb",
        "com.mobile.legends",
        "com.netease.aceracer",
        "com.netease.aceracer.nearme.gamecenter",
        "com.netease.dwrg",
        "com.netease.dwrg.nearme.gamecenter",
        "com.netease.l22",
        "com.netease.l22.nearme.gamecenter",
        "com.netease.mrzh",
        "com.netease.mrzh.nearme.gamecenter",
        "com.netease.nshm",
        "com.netease.nshm.nearme.gamecenter",
        "com.netease.onmyoji.nearme.gamecenter",
        "com.netease.party",
        "com.netease.party.nearme.gamecenter",
        "com.netease.race",
        "com.netease.race.nearme.gamecenter",
        "com.netease.sdsbq",
        "com.netease.sdsbq.nearme.gamecenter",
        "com.netease.sky",
        "com.netease.sky.nearme.gamecenter",
        "com.netease.yhtj",
        "com.netease.yhtj.nearme.gamecenter",
        "com.netease.yyslscn",
        "com.ngame.allstar.eu",
        "com.op.colorx_sdk_demo",
        "com.op.sdkdemo.UE",
        "com.oplus.jedi.replay",
        "com.p5x.nearme.gamecenter",
        "com.papegames.infinitynikki",
        "com.papegames.lysk.cn",
        "com.papegames.lysk.cn.nearme.gamecenter",
        "com.pubg.imobile",
        "com.pubg.krmobile",
        "com.pwrd.persona5x.laohu",
        "com.rekoo.pubgm",
        "com.riotgames.league.wildrift",
        "com.riotgames.league.wildrifttw",
        "com.riotgames.league.wildriftvn",
        "com.tencent.KiHan",
        "com.tencent.ig",
        "com.tencent.jkchess",
        "com.tencent.letsgo",
        "com.tencent.lolm",
        "com.tencent.mf.uam",
        "com.tencent.nfsonline",
        "com.tencent.ngr",
        "com.tencent.tmgp.WePop",
        "com.tencent.tmgp.cf",
        "com.tencent.tmgp.cod",
        "com.tencent.tmgp.codev",
        "com.tencent.tmgp.dfm",
        "com.tencent.tmgp.dnf",
        "com.tencent.tmgp.gnyx",
        "com.tencent.tmgp.projectg",
        "com.tencent.tmgp.pubgmhd",
        "com.tencent.tmgp.sgame",
        "com.tencent.tmgp.sgamece",
        "com.tencent.tmgp.speedmobile",
        "com.tencent.tmgp.supercell.brawlstars",
        "com.vng.pubgmobile",
        "com.zulong.yslzm",
        "com.zulong.yslzm.nearme.gamecenter",
        "nn4.nearme.gamecenter",
        "org.renderdoc.renderdoccmd.arm64",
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

                    val resolvedPath = when (
                        selectColorxLoaderTarget(
                            packageName = basePkg,
                            existingPath = existingPath,
                            stockFiEnabled = stockFi,
                            stockSrEnabled = stockSr,
                            config = cfg,
                            eligibleInAllGames = eligible,
                        )
                    ) {
                        ColorxLoaderTarget.NONE -> null
                        ColorxLoaderTarget.STOCK -> resolveColorxLayerPath(gameColorx, ctx)
                        ColorxLoaderTarget.SHIM -> resolveShimLayerPath(gameColorx, ctx)
                    }
                    if (!resolvedPath.isNullOrEmpty()) {
                        result = resolvedPath
                    }
                }
            }

            resolver.firstMethodOrNull {
                name = "getRusFile"
                parameters(String::class, String::class, Long::class)
            }?.hook {
                before {
                    val cfg = config
                    if (!cfg.isEnabled) return@before
                    val pkgName = arg(0).get<String>() ?: return@before
                    val rusName = arg(1).get<String>() ?: return@before
                    val innerVer = arg(2).get<Long>() ?: return@before
                    val basePkg = GameGraphicsWhitelistPolicy.normalizePackageName(pkgName)
                    if (basePkg.isEmpty() || isStockColorxIniPackage(basePkg)) return@before

                    val ctx = extractContextField(instanceOrNull<Any>(), "mContext")
                    if (!isCallerAuthorizedForRusPackage(ctx, basePkg)) return@before

                    val eligible = isEligibleForAllGamesInSystemServer(basePkg, cfg, ctx)
                    val payload = resolveWildcardRusFileContent(
                        pkgName = basePkg,
                        rusName = rusName,
                        innerVer = innerVer,
                        config = cfg,
                        eligibleInAllGames = eligible,
                    )
                    if (!payload.isNullOrEmpty()) {
                        result = payload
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
        // Read calling user BEFORE clearing Binder identity so multi-user / work profiles resolve properly.
        val userId = readCallingUserId()
        val colorxInfo = resolveColorxApplicationInfo(pm, userId) ?: return null

        val sourceDir = colorxInfo.sourceDir
        if (sourceDir.isNullOrBlank()) return null

        updateColorxVersion(gameColorx, colorxInfo)
        val abi = chooseAbiForPackage(gameColorx, colorxInfo)
        return "$sourceDir!/lib/$abi"
    }

    private fun resolveShimLayerPath(gameColorx: Any, contextHint: Context?): String? {
        val ctx = contextHint ?: resolveSystemContext() ?: return null
        val pm = ctx.packageManager ?: return null
        // Read calling user BEFORE clearing Binder identity so multi-user / work profiles resolve properly.
        val userId = readCallingUserId()

        val colorxInfo = resolveColorxApplicationInfo(pm, userId)
        if (colorxInfo != null) {
            // Keep GameColorx.mColorxPkgVersionCode synchronized with stock Colorx.apk for libcolorx.so.
            updateColorxVersion(gameColorx, colorxInfo)
        }

        val shimInfo = resolveApplicationInfo(
            pm = pm,
            packageName = BuildConfig.APPLICATION_ID,
            userId = userId,
            fallbackToOwnerUser = true,
        )
        val shimSourceDir = shimInfo?.sourceDir
        if (!shimSourceDir.isNullOrBlank()) {
            val shimAbi = chooseAbiForPackage(gameColorx, shimInfo)
            return "$shimSourceDir!/lib/$shimAbi"
        }

        // Fallback to stock Colorx.apk if LuckyTool-Reborn's APK metadata cannot be resolved.
        val stockSourceDir = colorxInfo?.sourceDir
        if (stockSourceDir.isNullOrBlank()) return null
        val stockAbi = chooseAbiForPackage(gameColorx, colorxInfo)
        return "$stockSourceDir!/lib/$stockAbi"
    }

    private fun resolveColorxApplicationInfo(pm: PackageManager, userId: Int): ApplicationInfo? {
        for (candidate in resolveColorxPackageCandidates(readColorxPackageName())) {
            val info = resolveApplicationInfo(
                pm = pm,
                packageName = candidate,
                userId = userId,
                fallbackToOwnerUser = false,
            )
            if (info != null) return info
        }
        return null
    }

    private fun readCallingUserId(): Int = runCatching {
        UserHandle::class.java.resolve().firstMethodOrNull {
            name = "getCallingUserId"
            emptyParameters()
        }?.invoke<Int>()
    }.getOrNull() ?: 0

    private fun resolveApplicationInfo(
        pm: PackageManager,
        packageName: String,
        userId: Int,
        fallbackToOwnerUser: Boolean,
    ): ApplicationInfo? {
        val token = Binder.clearCallingIdentity()
        return try {
            val asUserMethod = runCatching {
                pm.asResolver().firstMethodOrNull {
                    name = "getApplicationInfoAsUser"
                    parameters(String::class, Int::class, Int::class)
                    superclass()
                }
            }.getOrNull()

            runCatching { asUserMethod?.invoke<ApplicationInfo>(packageName, 0, userId) }.getOrNull()
                ?: if (fallbackToOwnerUser && userId != 0) {
                    runCatching { asUserMethod?.invoke<ApplicationInfo>(packageName, 0, 0) }.getOrNull()
                } else {
                    null
                }
                ?: runCatching { pm.getApplicationInfo(packageName, 0) }.getOrNull()
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    private fun updateColorxVersion(gameColorx: Any, colorxInfo: ApplicationInfo) {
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
    }

    private fun chooseAbiForPackage(gameColorx: Any, appInfo: ApplicationInfo): String =
        runCatching {
            gameColorx.javaClass.resolve().firstMethodOrNull {
                name = "chooseAbi"
                parameters(ApplicationInfo::class)
            }?.invoke<String>(appInfo)
        }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: Build.SUPPORTED_64_BIT_ABIS.firstOrNull()
            ?: "arm64-v8a"

    /**
     * Preserves stock `GameColorx.getRusFile` caller-UID validation while allowing `:process`
     * subprocesses of the same package (whose normalized base package matches the Binder caller).
     */
    private fun isCallerAuthorizedForRusPackage(contextHint: Context?, basePkg: String): Boolean {
        val ctx = contextHint ?: resolveSystemContext() ?: return false
        val callingUid = Binder.getCallingUid()
        // Call GameManagerUtils.getCallingPkgName BEFORE clearing Binder identity so it sees the caller UID.
        val fromUtils = runCatching {
            CLASS_GAME_MANAGER_UTILS.toClassOrNull(hostClassLoader)
                ?.resolve()
                ?.firstMethodOrNull {
                    name = "getCallingPkgName"
                    parameters(Context::class)
                }?.invoke<String>(ctx)
        }.getOrNull()
        if (!fromUtils.isNullOrEmpty() && fromUtils == basePkg) {
            return true
        }
        val token = Binder.clearCallingIdentity()
        return try {
            val pkgs = runCatching { ctx.packageManager?.getPackagesForUid(callingUid) }.getOrNull()
            pkgs != null && basePkg in pkgs
        } finally {
            Binder.restoreCallingIdentity(token)
        }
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

    internal fun isStockColorxIniPackage(packageName: String?): Boolean {
        val basePkg = GameGraphicsWhitelistPolicy.normalizePackageName(packageName)
        return basePkg.isNotEmpty() && basePkg in STOCK_COLORX_INI_PACKAGES
    }

    internal fun selectColorxLoaderTarget(
        packageName: String?,
        existingPath: String?,
        stockFiEnabled: Boolean,
        stockSrEnabled: Boolean,
        config: GameGraphicsWhitelistConfig,
        eligibleInAllGames: Boolean,
    ): ColorxLoaderTarget {
        if (!config.isEnabled || !existingPath.isNullOrEmpty()) return ColorxLoaderTarget.NONE
        val basePkg = GameGraphicsWhitelistPolicy.normalizePackageName(packageName)
        if (basePkg.isEmpty()) return ColorxLoaderTarget.NONE
        val wantAny = GameGraphicsWhitelistPolicy.isAnyFeatureEnabled(
            packageName = basePkg,
            stockFiEnabled = stockFiEnabled,
            stockSrEnabled = stockSrEnabled,
            config = config,
            eligibleInAllGames = eligibleInAllGames,
        )
        if (!wantAny) return ColorxLoaderTarget.NONE
        return if (isStockColorxIniPackage(basePkg)) {
            ColorxLoaderTarget.STOCK
        } else {
            ColorxLoaderTarget.SHIM
        }
    }

    internal fun isWildcardMemcRusFile(rusName: String?): Boolean {
        if (rusName.isNullOrEmpty()) return false
        if (rusName == RUS_COMMON_MEMC || rusName == RUS_COMMON_VULKAN_MEMC) return true
        if (!rusName.startsWith(RUS_PREFIX_COOLEX_GAMEDATA)) return false
        val tail = rusName.removePrefix(RUS_PREFIX_COOLEX_GAMEDATA)
        val gameKey = when {
            tail.endsWith(RUS_SUFFIX_VULKAN_MEMC) -> tail.removeSuffix(RUS_SUFFIX_VULKAN_MEMC)
            tail.endsWith(RUS_SUFFIX_MEMC) -> {
                val candidate = tail.removeSuffix(RUS_SUFFIX_MEMC)
                if (candidate == "vulkan") return false
                candidate
            }
            else -> return false
        }
        return gameKey.isNotEmpty() && !gameKey.startsWith("_") && !gameKey.endsWith("_")
    }

    internal fun shouldUnlockCommonRusFile(
        rusName: String?,
        packageName: String?,
        stockEnabled: Boolean,
        config: GameGraphicsWhitelistConfig,
        eligibleInAllGames: Boolean,
    ): Boolean {
        if (!config.isEnabled || stockEnabled) return stockEnabled
        val isAllowedRus = rusName in COMMON_COLORX_RUS_FILES ||
            (isWildcardMemcRusFile(rusName) && !isStockColorxIniPackage(packageName))
        if (!isAllowedRus) return false
        return GameGraphicsWhitelistPolicy.isAnyFeatureEnabled(
            packageName = packageName,
            stockFiEnabled = false,
            stockSrEnabled = false,
            config = config,
            eligibleInAllGames = eligibleInAllGames,
        )
    }

    /**
     * Builds the plain wildcard MEMC RUS JSON consumed by `libcolorx.so`'s `JsonParserBase`.
     *
     * Because `JsonParserBase::initialize` replaces the entire embedded JSON object whenever the
     * RUS `"version"` is strictly greater than the embedded version, `common_memc` and
     * `common_vulkan_memc` preserve all stock base defaults from `libcolorx.so` alongside the
     * wildcard `thread_name`, `use_regex_match`, `enable_memc_all_scene`, and empty `scenes`
     * whitelist/blacklist.
     */
    internal fun buildWildcardMemcRusJson(rusName: String?): String? {
        val key = rusName?.takeIf { isWildcardMemcRusFile(it) } ?: return null
        val scenes = JSONObject().apply {
            put("type", "label_exact")
            put("white_list", JSONArray())
            put("black_list", JSONArray())
        }
        val defaultObj = when (key) {
            RUS_COMMON_MEMC -> JSONObject().apply {
                put("use_regex_match", true)
                put("enable", true)
                put("fbo_format", "0x8051")
                put("render", "Memc2D")
                put("algo", "ofme")
                put("loop_cnt", 1)
                put("run", true)
                put("hint_type", 1)
                put("spread", 3.0)
                put("lod", 4.0)
                put("threshold", 0.01)
                put("kernel", 13)
                put("stride", 1)
                put("ngrid", 20)
                put("factor_inter_single", 0.5)
                put("factor_inter_double1", 0.33)
                put("factor_inter_double2", 0.66)
                put("factor_extra_single", 1.5)
                put("factor_extra_double1", 1.33)
                put("factor_extra_double2", 1.66)
                put("low_gamerate_threshold", 20)
                put("surface_change_threshold", 4)
                put("surface_rotation_threshold", 15)
                put("is_inter", true)
                put("disable_timestamp", false)
                put("record_disable", false)
                put("viper_threshold", 0.08)
                put("viper_smart_disable", false)
                put("ai_ui_detection", false)
                put("replace_by_gameeco", true)
                put("hardcode_crosshair_detection", false)
                put("thread_name", ".*")
                put("enable_memc_all_scene", true)
                put("scenes", scenes)
            }
            RUS_COMMON_VULKAN_MEMC -> JSONObject().apply {
                put("algo", "Ofrc2D")
                put("disable_timestamp", false)
                put("enable", true)
                put("factor_inter_single", 0.5)
                put("is_inter", true)
                put("loop_cnt", 1)
                put("spread", 2.0)
                put("lod", 3.0)
                put("threshold", 0.01)
                put("kernel", 13)
                put("stride", 1)
                put("ngrid", 20)
                put("low_gamerate_threshold", 20)
                put("run", true)
                put("surface_change_threshold", 4)
                put("surface_rotation_threshold", 15)
                put("use_regex_match", true)
                put("viper_threshold", 0.08)
                put("viper_smart_disable", false)
                put("ai_ui_detection", false)
                put("replace_by_gameeco", true)
                put("hardcode_crosshair_detection", false)
                put("thread_name", ".*")
                put("enable_memc_all_scene", true)
                put("enable_vertex_count_judge", false)
                put("scenes", scenes)
            }
            else -> JSONObject().apply {
                put("thread_name", ".*")
                put("use_regex_match", true)
                put("enable_memc_all_scene", true)
                if (key.endsWith(RUS_SUFFIX_VULKAN_MEMC)) {
                    put("enable_vertex_count_judge", false)
                }
                put("scenes", scenes)
            }
        }
        return JSONObject().apply {
            put("version", WILDCARD_RUS_VERSION)
            put("default", defaultObj)
        }.toString()
    }

    /**
     * Returns the ordered ColorX APK package candidates to resolve for stock layer path &
     * `setColorxVersion` sync.
     *
     * ColorOS 17 (`oplus-services.jar` `GameColorx.getColorxLayerPath`) hardcodes
     * `"com.oplus.colorx"` on Android 16/17+ even when `GraphicEnhancementRusConfig` still returns
     * the legacy `"com.oppo.colorx"` default, so API 36+ probes `"com.oplus.colorx"` first and
     * falls back to the RUS package; older APIs probe the RUS package first with a fallback to
     * `"com.oplus.colorx"`.
     */
    internal fun resolveColorxPackageCandidates(
        rusPackageName: String?,
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): List<String> {
        val rusPkg = rusPackageName?.trim()?.takeIf { it.isNotEmpty() }
        val ordered = if (sdkInt >= API_LEVEL_PREFER_OPLUS_COLORX) {
            listOfNotNull(DEFAULT_COLORX_PACKAGE, rusPkg)
        } else {
            listOfNotNull(rusPkg, DEFAULT_COLORX_PACKAGE)
        }
        return ordered.distinct()
    }

    /**
     * Builds the plain wildcard `sys_coolex_gamedata_colorx_common_config` RUS JSON consumed by
     * `libcolorx.so`'s `PropertyConfig::initCommonConfig` (`Th_CfgFromOif`).
     *
     * Preserves stock global fields (`gles.edr.cmdTransByWs`, `vulkan.oemize.{QCOM,MTK}`) while
     * relaxing `vulkan.yjwujian.filterThread` to `".*"` so the non-INI Vulkan shim profile
     * (`game_id = 50`, `vk::games::Yjwujian`) accepts render/instance/device creation on any
     * engine or thread name.
     */
    internal fun buildWildcardColorxCommonConfigJson(): String = JSONObject().apply {
        put("version", WILDCARD_RUS_VERSION)
        put(
            "gles",
            JSONObject().apply {
                put("edr", JSONObject().apply { put("cmdTransByWs", true) })
            },
        )
        put(
            "vulkan",
            JSONObject().apply {
                put(
                    "oemize",
                    JSONObject().apply {
                        put("QCOM", true)
                        put("MTK", true)
                    },
                )
                put(
                    "yjwujian",
                    JSONObject().apply {
                        put("filterThread", ".*")
                    },
                )
            },
        )
    }.toString()

    /**
     * Encodes plain UTF-8 RUS JSON using ColorX's exact wire format verified from both
     * `GameColorxRusConfig.parser` (`oplus-services.jar`) and `JsonParserBase::decryptData`
     * (`libcolorx.so` `0x884f10`): standard Base64 followed by full string reversal.
     */
    internal fun encodeColorxRusPayload(rawJson: String): String =
        Base64.getEncoder().encodeToString(rawJson.toByteArray(Charsets.UTF_8)).reversed()

    internal fun resolveWildcardRusFileContent(
        pkgName: String?,
        rusName: String?,
        innerVer: Long,
        config: GameGraphicsWhitelistConfig,
        eligibleInAllGames: Boolean,
    ): String? {
        if (!config.isEnabled) return null
        val basePkg = GameGraphicsWhitelistPolicy.normalizePackageName(pkgName)
        if (basePkg.isEmpty() || isStockColorxIniPackage(basePkg)) return null
        if (innerVer >= WILDCARD_RUS_INNER_VERSION) return null
        val enabled = GameGraphicsWhitelistPolicy.isAnyFeatureEnabled(
            packageName = basePkg,
            stockFiEnabled = false,
            stockSrEnabled = false,
            config = config,
            eligibleInAllGames = eligibleInAllGames,
        )
        if (!enabled) return null
        val rawJson = when (rusName) {
            RUS_COMMON_COLORX_CONFIG -> buildWildcardColorxCommonConfigJson()
            else -> buildWildcardMemcRusJson(rusName)
        } ?: return null
        return encodeColorxRusPayload(rawJson)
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
