package com.luckyzyx.luckytool.hook.scopes.opluscosa

import android.os.Bundle
import android.util.ArraySet
import com.highcapable.kavaref.KavaRef.Companion.asResolver
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.kavaref.condition.type.Modifiers
import com.highcapable.yukihookapi.extension.kavaref.hook
import com.highcapable.yukihookapi.extension.kavaref.toClassOrNull
import com.highcapable.yukihookapi.hook.entity.YukiBaseHooker
import com.highcapable.yukihookapi.hook.log.YLog
import com.luckyzyx.luckytool.hook.scopes.games.GameGraphicsWhitelistConfig
import com.luckyzyx.luckytool.hook.scopes.games.GameGraphicsWhitelistPolicy
import com.luckyzyx.luckytool.utils.ModulePrefs
import org.json.JSONObject
import org.lsposed.lsparanoid.Obfuscate
import java.lang.reflect.Modifier

/**
 * Pure JSON policy synthesizer and patcher for COSA `HyperGraphicFeature` (`sys_game_manager_config.json` v2).
 *
 * Kept free of Xposed runtime dependencies so COSA policy synthesis and stock-config preservation
 * can be verified cleanly in unit tests.
 */
internal object CosaHyperGraphicPolicyBuilder {

    const val ENHANCER_OFRC = "OfrcEnhancer"
    const val ENHANCER_MFRC = "MFRCEnhancer"
    const val ENHANCER_DSR = "DsrEnhancer"
    const val ENHANCER_OSR = "OsrEnhancer"
    const val ENHANCER_OSRT = "OsrtEnhancer"

    const val POLICY_CUSTOM_FI = "custom_fi"
    const val POLICY_CUSTOM_SR = "custom_sr"
    const val POLICY_CUSTOM_FI_SR = "custom_fi_sr"
    const val POLICY_CUSTOM_FI_HDR = "custom_fi_hdr"
    const val POLICY_CUSTOM_SR_HDR = "custom_sr_hdr"
    const val POLICY_CUSTOM_FI_SR_HDR = "custom_fi_sr_hdr"

    private const val KEY_SPEC = "spec"
    private const val SPEC_SR = "SR"
    private const val KEY_COMMON = "common"

    private val THERMAL_TIERS: List<Pair<String, String>> = listOf(
        "balance_low" to "45",
        "high" to "49",
        "xMode" to "49",
    )

    /**
     * Explicit `"30"`, `"45"`, `"60"` keys are required by `HyperGraphicFeature.getCurFpsFrameInsertEnable`
     * (which does not fall back to `"common"`). `"common"` handles any other FPS in `PolicyParserV1`.
     * Uses spec `"9"` (60->120) rather than `"11"` (72->144) for high-FPS buckets so 120Hz panels/modes
     * never fail `OfrcEnhancer`'s `refreshRate < specTargetInsertFps` check.
     */
    private val FI_FPS_SPECS: List<Pair<String, String>> = listOf(
        "30" to "6",
        "40" to "10",
        "45" to "7",
        "60" to "9",
        "90" to "9",
        "120" to "9",
        KEY_COMMON to "9",
    )

    private val FI_ENHANCERS: Set<String> = setOf(ENHANCER_OFRC, ENHANCER_MFRC)
    private val SR_ENHANCERS: Set<String> = setOf(ENHANCER_DSR, ENHANCER_OSR, ENHANCER_OSRT)

    fun hasStockFiPolicy(gameConfig: JSONObject?): Boolean {
        if (gameConfig == null || gameConfig.length() == 0) return false
        if (gameConfig.optJSONObject(POLICY_CUSTOM_FI) != null) return true
        return containsAnyEnhancer(gameConfig.optJSONObject(POLICY_CUSTOM_FI_SR), FI_ENHANCERS)
    }

    fun hasStockSrPolicy(gameConfig: JSONObject?): Boolean {
        if (gameConfig == null || gameConfig.length() == 0) return false
        if (gameConfig.optJSONObject(POLICY_CUSTOM_SR) != null) return true
        return containsAnyEnhancer(gameConfig.optJSONObject(POLICY_CUSTOM_FI_SR), SR_ENHANCERS)
    }

    /**
     * Returns an updated copy of [stockConfig] aligned with `(fiEnabled, srEnabled)`.
     * Never mutates [stockConfig] in place (COSA caches stock per-game JSON objects in memory).
     */
    fun applyPolicyToGameConfig(
        stockConfig: JSONObject?,
        fiEnabled: Boolean,
        srEnabled: Boolean,
        fiEnhancer: String = ENHANCER_OFRC,
        srEnhancer: String = ENHANCER_DSR,
    ): JSONObject {
        if (stockConfig == null || stockConfig.length() == 0) {
            if (!fiEnabled && !srEnabled) return stockConfig ?: JSONObject()
            return buildSynthesizedGameConfig(
                fiEnabled = fiEnabled,
                srEnabled = srEnabled,
                fiEnhancer = fiEnhancer,
                srEnhancer = srEnhancer,
            )
        }

        val stockHasFi = hasStockFiPolicy(stockConfig)
        val stockHasSr = hasStockSrPolicy(stockConfig)
        if (fiEnabled == stockHasFi && srEnabled == stockHasSr) {
            return stockConfig
        }

        val working = cloneJsonObject(stockConfig)
        if (fiEnabled) {
            if (working.optJSONObject(POLICY_CUSTOM_FI) == null) {
                working.put(POLICY_CUSTOM_FI, buildFiPolicy(fiEnhancer))
            }
        } else {
            working.remove(POLICY_CUSTOM_FI)
            working.remove(POLICY_CUSTOM_FI_SR)
            working.remove(POLICY_CUSTOM_FI_HDR)
            working.remove(POLICY_CUSTOM_FI_SR_HDR)
        }

        if (srEnabled) {
            if (working.optJSONObject(POLICY_CUSTOM_SR) == null) {
                working.put(POLICY_CUSTOM_SR, buildSrPolicy(srEnhancer))
            }
        } else {
            working.remove(POLICY_CUSTOM_SR)
            working.remove(POLICY_CUSTOM_FI_SR)
            working.remove(POLICY_CUSTOM_SR_HDR)
            working.remove(POLICY_CUSTOM_FI_SR_HDR)
        }

        // When both FI and SR are enabled on a partial stock config (e.g. stock had FI only),
        // leaving `custom_fi_sr` absent lets `PolicyParserV1` merge stock `custom_fi` with
        // synthesized `custom_sr` without clobbering stock per-game FPS specs.
        return working
    }

    fun buildSynthesizedGameConfig(
        fiEnabled: Boolean,
        srEnabled: Boolean,
        fiEnhancer: String = ENHANCER_OFRC,
        srEnhancer: String = ENHANCER_DSR,
    ): JSONObject = JSONObject().apply {
        if (fiEnabled) {
            put(POLICY_CUSTOM_FI, buildFiPolicy(fiEnhancer))
        }
        if (srEnabled) {
            put(POLICY_CUSTOM_SR, buildSrPolicy(srEnhancer))
        }
        if (fiEnabled && srEnabled) {
            put(POLICY_CUSTOM_FI_SR, buildFiSrPolicy(fiEnhancer, srEnhancer))
        }
    }

    fun buildFiPolicy(fiEnhancer: String = ENHANCER_OFRC): JSONObject =
        buildTieredPolicy {
            JSONObject().apply {
                for ((fpsKey, specValue) in FI_FPS_SPECS) {
                    put(
                        fpsKey,
                        JSONObject().put(fiEnhancer, JSONObject().put(KEY_SPEC, specValue)),
                    )
                }
            }
        }

    fun buildSrPolicy(srEnhancer: String = ENHANCER_DSR): JSONObject =
        buildTieredPolicy {
            JSONObject().put(
                KEY_COMMON,
                JSONObject().put(srEnhancer, JSONObject().put(KEY_SPEC, SPEC_SR)),
            )
        }

    fun buildFiSrPolicy(
        fiEnhancer: String = ENHANCER_OFRC,
        srEnhancer: String = ENHANCER_DSR,
    ): JSONObject =
        buildTieredPolicy {
            JSONObject().apply {
                for ((fpsKey, specValue) in FI_FPS_SPECS) {
                    put(
                        fpsKey,
                        JSONObject()
                            .put(fiEnhancer, JSONObject().put(KEY_SPEC, specValue))
                            .put(srEnhancer, JSONObject().put(KEY_SPEC, SPEC_SR)),
                    )
                }
            }
        }

    private inline fun buildTieredPolicy(fpsBucketsFactory: () -> JSONObject): JSONObject =
        JSONObject().apply {
            for ((perfMode, thermalLimit) in THERMAL_TIERS) {
                put(perfMode, JSONObject().put(thermalLimit, fpsBucketsFactory()))
            }
        }

    private fun cloneJsonObject(source: JSONObject): JSONObject =
        runCatching { JSONObject(source.toString()) }.getOrElse { JSONObject() }

    private fun containsAnyEnhancer(policyObj: JSONObject?, enhancers: Set<String>): Boolean {
        if (policyObj == null) return false
        val modes = policyObj.keys()
        while (modes.hasNext()) {
            val thermals = policyObj.optJSONObject(modes.next()) ?: continue
            val thermalKeys = thermals.keys()
            while (thermalKeys.hasNext()) {
                val fpsMap = thermals.optJSONObject(thermalKeys.next()) ?: continue
                val fpsKeys = fpsMap.keys()
                while (fpsKeys.hasNext()) {
                    val enhancerMap = fpsMap.optJSONObject(fpsKeys.next()) ?: continue
                    for (name in enhancers) {
                        if (enhancerMap.optJSONObject(name) != null) return true
                    }
                }
            }
        }
        return false
    }
}

/**
 * Unlocks Global ColorOS Game Frame Interpolation (OFRC/MFRC) and Super Resolution (DSR/OSR)
 * inside `com.oplus.cosa` (`HyperGraphicFeature` & `COSAExported`) according to
 * [GameGraphicsWhitelistPolicy].
 *
 * All hook points target unobfuscated classes/methods or unique parameter/return signatures so
 * hooks stay resilient across R8-obfuscated COSA releases (ColorOS 14–17).
 */
@Obfuscate
object HookOplusCosaGraphics : YukiBaseHooker() {

    private const val CLASS_HYPER_GRAPHIC_FEATURE = "com.oplus.feature.hypergraphic.HyperGraphicFeature"
    private const val CLASS_FRAME_QUALITY_UTILS = "com.oplus.feature.hypergraphic.FrameQualityUtils"
    private const val CLASS_FRAME_INSERT_CONFIG = "com.oplus.feature.hypergraphic.FrameInsertConfig"
    private const val CLASS_OFRC_ENHANCER = "com.oplus.feature.hypergraphic.enhancer.OfrcEnhancer"
    private const val CLASS_COSA_EXPORTED = "com.oplus.cosa.exported.COSAExported"
    private const val CLASS_OIFACE_CONSTANTS = "com.oplus.utils.constants.OifaceConstants"
    private const val CLASS_OPLUS_FEATURE_CONFIG_MANAGER = "com.oplus.content.OplusFeatureConfigManager"

    private const val ACTION_GET_IRIS_CAPABILITY = "get_iris_capability"
    private const val KEY_IRIS_CAPABILITY_PKG = "iris_capability_pkg"
    private const val KEY_IRIS_CAPABILITY = "iris_capability"

    private const val FEATURE_DSR_SUPPORT = "oplus.software.display.dsr_support"
    private const val FEATURE_OFRC_ENABLE = "oplus.software.display.game.ofrc_enable"
    private const val FEATURE_MFRC_ENABLE = "oplus.software.display.game.mfrc_enable"

    private val GENSHIN_TGPA_PACKAGES: Set<String> = setOf(
        "com.miHoYo.GenshinImpact",
        "com.miHoYo.Yuanshen",
        "com.miHoYo.ys.mi",
        "com.miHoYo.ys.bilibili",
        "com.miHoYo.yuanshencb",
    )

    @Volatile
    private var config: GameGraphicsWhitelistConfig = GameGraphicsWhitelistConfig()

    @Volatile
    private var cachedPreferDsr: Boolean? = null

    @Volatile
    private var cachedFiEnhancer: String? = null

    private val previousFrameInsertConfig = ThreadLocal<Any?>()

    override fun onHook() {
        loadData()
        hookHyperGraphicLoadGameConfig()
        hookOfrcExportNoTgpa()
        hookCosaExportedCapability()
        hookFrameQualityUtilsInit()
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
            "HookOplusCosaGraphics init: mode=${config.normalizedMode}, " +
                "fiAdd=${config.fiAddList.size}, fiEx=${config.fiExcludeList.size}, " +
                "srAdd=${config.srAddList.size}, srEx=${config.srExcludeList.size}",
        )

        dataChannel.wait<String>(GameGraphicsWhitelistPolicy.KEY_MODE) { newMode ->
            updateConfig(modeOverride = newMode)
        }
        dataChannel.wait(GameGraphicsWhitelistPolicy.KEY_FI_ADD) {
            updateConfig()
        }
        dataChannel.wait(GameGraphicsWhitelistPolicy.KEY_FI_EXCLUDE) {
            updateConfig()
        }
        dataChannel.wait(GameGraphicsWhitelistPolicy.KEY_SR_ADD) {
            updateConfig()
        }
        dataChannel.wait(GameGraphicsWhitelistPolicy.KEY_SR_EXCLUDE) {
            updateConfig()
        }
    }

    private fun updateConfig(modeOverride: String? = null) {
        val updated = readConfigFromPrefs(modeOverride)
        config = updated
        YLog.debug(
            "HookOplusCosaGraphics live update: mode=${updated.normalizedMode}, " +
                "fiAdd=${updated.fiAddList.size}, fiEx=${updated.fiExcludeList.size}, " +
                "srAdd=${updated.srAddList.size}, srEx=${updated.srExcludeList.size}",
        )
    }

    /**
     * Hook 1: `HyperGraphicFeature.loadGameConfig(String): JSONObject` (unique `(String) -> JSONObject`
     * signature, obfuscated as `m` in COSA v17.0.36).
     *
     * Stock COSA returns `{}` for any game missing from `sys_game_manager_config.json`, disabling
     * `OfrcEnhancer`, `get_cur_frame_insert_enable`, and proper thermal thresholds.
     */
    private fun hookHyperGraphicLoadGameConfig() {
        runCatching {
            val clazz = CLASS_HYPER_GRAPHIC_FEATURE.toClassOrNull() ?: return@runCatching
            clazz.resolve().firstMethodOrNull {
                parameters(String::class)
                returnType = JSONObject::class
            }?.hook {
                after {
                    val cfg = config
                    if (!cfg.isEnabled) return@after

                    val rawPkg = firstArg().get<String>()
                    val pkg = GameGraphicsWhitelistPolicy.normalizePackageName(rawPkg)
                    if (pkg.isEmpty()) return@after

                    val stockJson = result<JSONObject>()
                    val stockHasFi = CosaHyperGraphicPolicyBuilder.hasStockFiPolicy(stockJson)
                    val stockHasSr = CosaHyperGraphicPolicyBuilder.hasStockSrPolicy(stockJson)

                    val fiOn = GameGraphicsWhitelistPolicy.isFrameInterpolationEnabled(pkg, stockHasFi, cfg)
                    val srOn = GameGraphicsWhitelistPolicy.isSuperResolutionEnabled(pkg, stockHasSr, cfg)

                    val preferDsr = resolvePreferDsr()
                    val srEnhancer = if (preferDsr) {
                        CosaHyperGraphicPolicyBuilder.ENHANCER_DSR
                    } else {
                        CosaHyperGraphicPolicyBuilder.ENHANCER_OSR
                    }
                    val fiEnhancer = resolveFiEnhancer()

                    val updated = CosaHyperGraphicPolicyBuilder.applyPolicyToGameConfig(
                        stockConfig = stockJson,
                        fiEnabled = fiOn,
                        srEnabled = srOn,
                        fiEnhancer = fiEnhancer,
                        srEnhancer = srEnhancer,
                    )
                    if (updated !== stockJson) {
                        result = updated
                    }
                }
            }
        }.onFailure {
            YLog.error("HookOplusCosaGraphics: hook $CLASS_HYPER_GRAPHIC_FEATURE failed", it)
        }
    }

    /**
     * Hook 2: `OfrcEnhancer.exportNoTgpa(): Boolean`.
     *
     * Without `exportNoTgpa() == true`, non-TGPA games running at 90/120fps are not frame-pressed
     * down to `specTargetFps` (60fps) via `PressFpsControl` because `HyperGraphicFeature` defaults
     * unknown target FPS to 60.
     */
    private fun hookOfrcExportNoTgpa() {
        runCatching {
            val clazz = CLASS_OFRC_ENHANCER.toClassOrNull() ?: return@runCatching
            clazz.resolve().firstMethodOrNull {
                name = "exportNoTgpa"
                emptyParameters()
                returnType = Boolean::class
            }?.hook {
                after {
                    if (result<Boolean>() == true) return@after
                    val cfg = config
                    if (!cfg.isEnabled) return@after

                    val enhancer = instanceOrNull<Any>() ?: return@after
                    val rawPkg = enhancer.asResolver().firstMethodOrNull {
                        name = "getPkg"
                        emptyParameters()
                        superclass()
                    }?.invoke<String>()
                    val pkg = GameGraphicsWhitelistPolicy.normalizePackageName(rawPkg)
                    if (pkg.isEmpty()) return@after

                    if (
                        GameGraphicsWhitelistPolicy.isFrameInterpolationEnabled(
                            packageName = pkg,
                            stockEnabled = false,
                            config = cfg,
                        ) && !isTgpaGame(pkg)
                    ) {
                        result = true
                    }
                }
            }
        }.onFailure {
            YLog.error("HookOplusCosaGraphics: hook $CLASS_OFRC_ENHANCER failed", it)
        }
    }

    /**
     * Hook 3: `COSAExported.onCall(String, Bundle): Response`.
     *
     * Aligns `get_iris_capability` JSON with [GameGraphicsWhitelistPolicy] (defense-in-depth,
     * promotes `GAME_DSR="1"` to `FUNCTION_SR.SR="1"`, and zeroes flags for excluded packages).
     */
    private fun hookCosaExportedCapability() {
        runCatching {
            val clazz = CLASS_COSA_EXPORTED.toClassOrNull() ?: return@runCatching
            clazz.resolve().firstMethodOrNull {
                name = "onCall"
                parameters(String::class, Bundle::class)
            }?.hook {
                after {
                    val cfg = config
                    if (!cfg.isEnabled) return@after

                    val action = firstArg().get<String>()
                    if (action != ACTION_GET_IRIS_CAPABILITY) return@after

                    val reqBundle = arg(1).get<Bundle>() ?: return@after
                    val pkg = reqBundle.getString(KEY_IRIS_CAPABILITY_PKG)
                    if (pkg.isNullOrBlank()) return@after

                    val response = result<Any>() ?: return@after
                    val respBundle = extractResponseBundle(response) ?: return@after
                    val rawJson = respBundle.getString(KEY_IRIS_CAPABILITY)
                    val patched = GameGraphicsWhitelistPolicy.patchIrisCapabilityJson(
                        rawJson = rawJson,
                        packageName = pkg,
                        config = cfg,
                        preferDsr = resolvePreferDsr(),
                    )
                    if (patched != rawJson.orEmpty()) {
                        respBundle.putString(KEY_IRIS_CAPABILITY, patched)
                    }
                }
            }
        }.onFailure {
            YLog.error("HookOplusCosaGraphics: hook $CLASS_COSA_EXPORTED failed", it)
        }
    }

    /**
     * Hook 4: `FrameQualityUtils.initGameConfig(String): Unit` (unique `(String) -> void`
     * signature, obfuscated as `e` in COSA v17.0.36).
     *
     * Keeps `FrameQualityUtils`'s unique static `String` capability cache aligned with policy and
     * resets its unique static `FrameInsertConfig` field to fresh defaults whenever a policy-enabled
     * game has no DB `PackageConfigBean` row (preventing stale thermal limits from a previous game).
     */
    private fun hookFrameQualityUtilsInit() {
        runCatching {
            val fquClass = CLASS_FRAME_QUALITY_UTILS.toClassOrNull() ?: return@runCatching
            val configClass = CLASS_FRAME_INSERT_CONFIG.toClassOrNull()
            val resolver = fquClass.resolve()

            val capabilityField = resolver.field {
                type = String::class
                modifiers(Modifiers.STATIC)
            }.firstOrNull { !Modifier.isFinal(it.self.modifiers) }
            val frameInsertConfigField = configClass?.let { cfgClazz ->
                resolver.field {
                    type = cfgClazz
                    modifiers(Modifiers.STATIC)
                }.firstOrNull { !Modifier.isFinal(it.self.modifiers) }
            }

            resolver.firstMethodOrNull {
                parameters(String::class)
                returnType = Void.TYPE
            }?.hook {
                before {
                    if (!config.isEnabled || frameInsertConfigField == null) {
                        previousFrameInsertConfig.remove()
                        return@before
                    }
                    previousFrameInsertConfig.set(
                        runCatching { frameInsertConfigField.get<Any>() }.getOrNull(),
                    )
                }
                after {
                    val prevConfig = previousFrameInsertConfig.get()
                    previousFrameInsertConfig.remove()

                    val cfg = config
                    if (!cfg.isEnabled) return@after

                    val rawPkg = firstArg().get<String>()
                    val pkg = GameGraphicsWhitelistPolicy.normalizePackageName(rawPkg)
                    if (pkg.isEmpty()) return@after

                    val preferDsr = resolvePreferDsr()
                    var anyEnabled = false

                    if (capabilityField != null) {
                        runCatching {
                            val rawCap = capabilityField.get<String>()
                            val flags = GameGraphicsWhitelistPolicy.parseIrisCapabilityFlags(rawCap)
                            anyEnabled = GameGraphicsWhitelistPolicy.isAnyFeatureEnabled(
                                packageName = pkg,
                                stockFiEnabled = flags.stockFiEnabled,
                                stockSrEnabled = flags.stockSrEnabled,
                                config = cfg,
                            )
                            val patched = GameGraphicsWhitelistPolicy.patchIrisCapabilityJson(
                                rawJson = rawCap,
                                packageName = pkg,
                                config = cfg,
                                preferDsr = preferDsr,
                            )
                            if (patched != rawCap.orEmpty()) {
                                capabilityField.set(patched)
                            }
                        }.onFailure {
                            YLog.error("HookOplusCosaGraphics: patch FrameQualityUtils capability failed", it)
                        }
                    } else {
                        anyEnabled = GameGraphicsWhitelistPolicy.isAnyFeatureEnabled(
                            packageName = pkg,
                            stockFiEnabled = false,
                            stockSrEnabled = false,
                            config = cfg,
                        )
                    }

                    if (anyEnabled && configClass != null && frameInsertConfigField != null) {
                        runCatching {
                            val currentConfig = frameInsertConfigField.get<Any>()
                            if (currentConfig === prevConfig) {
                                val fresh = configClass.getDeclaredConstructor().apply {
                                    isAccessible = true
                                }.newInstance()
                                frameInsertConfigField.set(fresh)
                            }
                        }.onFailure {
                            YLog.error("HookOplusCosaGraphics: reset stale FrameInsertConfig failed", it)
                        }
                    }
                }
            }
        }.onFailure {
            YLog.error("HookOplusCosaGraphics: hook $CLASS_FRAME_QUALITY_UTILS failed", it)
        }
    }

    private fun extractResponseBundle(response: Any): Bundle? = runCatching {
        val resolver = response.asResolver()
        resolver.firstMethodOrNull {
            name = "getBundle"
            emptyParameters()
        }?.invoke<Bundle>()
            ?: resolver.firstFieldOrNull {
                name = "mBundle"
                type = Bundle::class
            }?.get<Bundle>()
    }.getOrNull()

    private fun resolvePreferDsr(): Boolean {
        cachedPreferDsr?.let { return it }
        val dsrSupported = hasOplusFeature(FEATURE_DSR_SUPPORT)
        val resolved = dsrSupported ?: true
        if (dsrSupported != null) {
            cachedPreferDsr = resolved
        }
        return resolved
    }

    private fun resolveFiEnhancer(): String {
        cachedFiEnhancer?.let { return it }
        val ofrcSupported = hasOplusFeature(FEATURE_OFRC_ENABLE)
        val mfrcSupported = hasOplusFeature(FEATURE_MFRC_ENABLE)
        val resolved = if (ofrcSupported == false && mfrcSupported == true) {
            CosaHyperGraphicPolicyBuilder.ENHANCER_MFRC
        } else {
            CosaHyperGraphicPolicyBuilder.ENHANCER_OFRC
        }
        if (ofrcSupported != null || mfrcSupported != null) {
            cachedFiEnhancer = resolved
        }
        return resolved
    }

    private fun hasOplusFeature(featureName: String): Boolean? = runCatching {
        val managerClass = CLASS_OPLUS_FEATURE_CONFIG_MANAGER.toClassOrNull()
            ?: return@runCatching null
        val manager = managerClass.resolve().firstMethodOrNull {
            name = "getInstance"
            emptyParameters()
        }?.invoke<Any>() ?: return@runCatching null
        manager.asResolver().firstMethodOrNull {
            name = "hasFeature"
            parameters(String::class)
            returnType = Boolean::class
        }?.invoke<Boolean>(featureName)
    }.getOrNull()

    private fun isTgpaGame(packageName: String): Boolean {
        if (packageName in GENSHIN_TGPA_PACKAGES) return true
        return runCatching {
            val clazz = CLASS_OIFACE_CONSTANTS.toClassOrNull() ?: return@runCatching false
            clazz.resolve().firstMethodOrNull {
                parameters(String::class)
                returnType = Boolean::class
                modifiers(Modifiers.STATIC)
            }?.invoke<Boolean>(packageName) == true
        }.getOrDefault(false)
    }
}
