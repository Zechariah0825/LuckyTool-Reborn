package com.luckyzyx.luckytool.hook.scopes.games

import android.util.ArraySet
import com.highcapable.kavaref.KavaRef.Companion.asResolver
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.kavaref.extension.classOf
import com.highcapable.yukihookapi.extension.kavaref.hook
import com.highcapable.yukihookapi.extension.kavaref.toClassOrNull
import com.highcapable.yukihookapi.hook.entity.YukiBaseHooker
import com.highcapable.yukihookapi.hook.log.YLog
import com.luckyzyx.luckytool.utils.ModulePrefs
import org.lsposed.lsparanoid.Obfuscate
import org.luckypray.dexkit.DexKitBridge
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Unlocks Global ColorOS Game Frame Interpolation (OFRC / MEMC) and Super Resolution (DSR / OSR)
 * inside `com.oplus.games` (Game Assistant sidebar & in-game Display Settings) across v9 and v10+:
 *
 * 1. `com.coloros.gamespaceui.config.router.CloudApiImpl.isFunctionEnabledFromCloud(String, Map)`:
 *    Unblocks Global cloud switches (`feature_frame_insert`, `feature_super_resolution`,
 *    `sr_and_frame_insert_open`) and enforces policy for per-game SR cloud gates
 *    (`super_resolution_config_full`, `super_resolution_config`).
 * 2. `com.oplus.cosa.COSASDKManager.getDisplayFunctionCapability(String)`:
 *    Aligns the capability JSON returned to `FeatureFlag` using [GameGraphicsWhitelistPolicy.patchIrisCapabilityJson]
 *    with strictly JSON string `"1"`/`"0"` flags (avoiding Gson `Double` comparison mismatches).
 * 3. `com.oplus.addon.FeatureFlag` cache invalidation:
 *    Clears the static capability `ConcurrentHashMap` on live `YukiHookDataChannel` updates and
 *    whenever [policyRevision] advances on entry to `FeatureFlag`'s `(String) -> Map` getter.
 * 4. `com.coloros.gamespaceui.manager.SuperFrameResolutionCompatManager$isAMXRegionMark$2.invoke()`:
 *    Returns `false` when active so MX/LATAM Global ColorOS devices are not blocked.
 * 5. [LegacySrExportGateHook] (optional DexKit hook):
 *    Bypasses the `isExport` gate on `OplusFeatureHelper`'s legacy `oplus.software.display.game.sr_enable`
 *    check only when the device actually reports `sr_enable` hardware support.
 */
@Obfuscate
object HookGameGraphicsWhitelist : YukiBaseHooker() {

    private const val CLASS_CLOUD_API_IMPL = "com.coloros.gamespaceui.config.router.CloudApiImpl"
    private const val CLASS_COSA_SDK_MANAGER = "com.oplus.cosa.COSASDKManager"
    private const val CLASS_FEATURE_FLAG = "com.oplus.addon.FeatureFlag"
    private const val CLASS_AMX_REGION_MARK_LAMBDA =
        "com.coloros.gamespaceui.manager.SuperFrameResolutionCompatManager\$isAMXRegionMark\$2"
    private const val CLASS_OPLUS_FEATURE_HELPER = "com.oplus.addon.OplusFeatureHelper"
    private const val CLASS_OPLUS_FEATURE_CONFIG_MANAGER =
        "com.oplus.content.OplusFeatureConfigManager"

    private const val FEATURE_DISPLAY_DSR_SUPPORT = "oplus.software.display.dsr_support"
    private const val FEATURE_GAME_SR_ENABLE = "oplus.software.display.game.sr_enable"

    internal const val CLOUD_KEY_FEATURE_FRAME_INSERT = "feature_frame_insert"
    internal const val CLOUD_KEY_FEATURE_SUPER_RESOLUTION = "feature_super_resolution"
    internal const val CLOUD_KEY_SR_AND_FRAME_INSERT_OPEN = "sr_and_frame_insert_open"
    internal const val CLOUD_KEY_SUPER_RESOLUTION_CONFIG_FULL = "super_resolution_config_full"
    internal const val CLOUD_KEY_SUPER_RESOLUTION_CONFIG = "super_resolution_config"

    @Volatile
    private var config: GameGraphicsWhitelistConfig = GameGraphicsWhitelistConfig()

    private val policyRevision = AtomicLong(0L)
    private val lastClearedRevision = AtomicLong(0L)
    private val featureSupportCache = ConcurrentHashMap<String, Boolean>()

    override fun onHook() {
        loadData()
        hookCloudApiImpl()
        hookCosaSdkManager()
        hookFeatureFlagCacheInvalidation()
        hookAmxRegionMark()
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
            "HookGameGraphicsWhitelist init: mode=${config.normalizedMode}, " +
                "fiAdd=${config.fiAddList.size}, fiExcl=${config.fiExcludeList.size}, " +
                "srAdd=${config.srAddList.size}, srExcl=${config.srExcludeList.size}",
        )

        dataChannel.wait<String>(GameGraphicsWhitelistPolicy.KEY_MODE) { newMode ->
            updateConfigAndInvalidateCache(modeOverride = newMode)
        }
        dataChannel.wait(GameGraphicsWhitelistPolicy.KEY_FI_ADD) {
            updateConfigAndInvalidateCache()
        }
        dataChannel.wait(GameGraphicsWhitelistPolicy.KEY_FI_EXCLUDE) {
            updateConfigAndInvalidateCache()
        }
        dataChannel.wait(GameGraphicsWhitelistPolicy.KEY_SR_ADD) {
            updateConfigAndInvalidateCache()
        }
        dataChannel.wait(GameGraphicsWhitelistPolicy.KEY_SR_EXCLUDE) {
            updateConfigAndInvalidateCache()
        }
    }

    private fun updateConfigAndInvalidateCache(modeOverride: String? = null) {
        val updated = readConfigFromPrefs(modeOverride)
        config = updated
        policyRevision.incrementAndGet()
        clearFeatureFlagCache()
        YLog.debug(
            "HookGameGraphicsWhitelist live update: mode=${updated.normalizedMode}, " +
                "fiAdd=${updated.fiAddList.size}, fiExcl=${updated.fiExcludeList.size}, " +
                "srAdd=${updated.srAddList.size}, srExcl=${updated.srExcludeList.size}",
        )
    }

    private fun hookCloudApiImpl() {
        runCatching {
            val clazz = CLASS_CLOUD_API_IMPL.toClassOrNull(hostClassLoader) ?: return
            clazz.resolve().firstMethodOrNull {
                name = "isFunctionEnabledFromCloud"
                parameters(String::class, Map::class)
                returnType = Boolean::class
            }?.hook {
                after {
                    val cfg = config
                    if (!cfg.isEnabled) return@after
                    val cloudKey = firstArg().get<String>()
                    val params = arg(1).get<Map<*, *>>()
                    val stockEnabled = result<Boolean>() == true
                    val resolved = resolveCloudFunctionEnabled(cloudKey, params, stockEnabled, cfg)
                    if (resolved != null) {
                        result = resolved
                    }
                }
            }
        }.onFailure {
            YLog.error("HookGameGraphicsWhitelist: hookCloudApiImpl failed", it)
        }
    }

    private fun hookCosaSdkManager() {
        runCatching {
            val clazz = CLASS_COSA_SDK_MANAGER.toClassOrNull(hostClassLoader) ?: return
            clazz.resolve().firstMethodOrNull {
                name = "getDisplayFunctionCapability"
                parameters(String::class)
                returnType = String::class
            }?.hook {
                after {
                    val cfg = config
                    if (!cfg.isEnabled) return@after
                    val pkg = firstArg().get<String>()
                    if (pkg.isNullOrBlank()) return@after
                    val rawJson = result<String>()
                    val patched = GameGraphicsWhitelistPolicy.patchIrisCapabilityJson(
                        rawJson = rawJson,
                        packageName = pkg,
                        config = cfg,
                        preferDsr = isDsrSupported(),
                    )
                    if (patched != rawJson.orEmpty()) {
                        result = patched
                    }
                }
            }
        }.onFailure {
            YLog.error("HookGameGraphicsWhitelist: hookCosaSdkManager failed", it)
        }
    }

    private fun hookFeatureFlagCacheInvalidation() {
        runCatching {
            val clazz = CLASS_FEATURE_FLAG.toClassOrNull(hostClassLoader) ?: return
            val capabilityMethods = clazz.declaredMethods.filter { method ->
                !Modifier.isStatic(method.modifiers) &&
                    !method.isSynthetic &&
                    method.parameterTypes.size == 1 &&
                    method.parameterTypes[0] == String::class.java &&
                    Map::class.java.isAssignableFrom(method.returnType)
            }
            if (capabilityMethods.size != 1) {
                YLog.debug("HookGameGraphicsWhitelist: FeatureFlag getter matches=${capabilityMethods.size}")
                return
            }
            val target = capabilityMethods.single()
            clazz.resolve().firstMethodOrNull {
                name = target.name
                parameters(String::class)
                returnType = target.returnType
            }?.hook {
                before {
                    syncCacheIfPolicyAdvanced(clazz)
                }
            }
        }.onFailure {
            YLog.error("HookGameGraphicsWhitelist: hookFeatureFlagCacheInvalidation failed", it)
        }
    }

    private fun hookAmxRegionMark() {
        runCatching {
            val clazz = CLASS_AMX_REGION_MARK_LAMBDA.toClassOrNull(hostClassLoader) ?: return
            val resolver = clazz.resolve()
            // Function0<Boolean>.invoke compiles to ()Ljava/lang/Boolean; (boxed), with a synthetic ()Ljava/lang/Object; bridge.
            val invokeMethod = resolver.firstMethodOrNull {
                name = "invoke"
                emptyParameters()
                returnType = Boolean::class.javaObjectType
            } ?: resolver.firstMethodOrNull {
                name = "invoke"
                emptyParameters()
                returnType = Boolean::class
            }
            invokeMethod?.hook {
                after {
                    if (config.isEnabled) {
                        result = false
                    }
                }
            }
        }.onFailure {
            YLog.error("HookGameGraphicsWhitelist: hookAmxRegionMark failed", it)
        }
    }

    private fun syncCacheIfPolicyAdvanced(featureFlagClass: Class<*>) {
        while (true) {
            val rev = policyRevision.get()
            val cleared = lastClearedRevision.get()
            if (rev == cleared) return
            if (lastClearedRevision.compareAndSet(cleared, rev)) {
                clearFeatureFlagCache(featureFlagClass)
                return
            }
        }
    }

    private fun clearFeatureFlagCache(featureFlagClass: Class<*>? = null) {
        runCatching {
            val clazz = featureFlagClass
                ?: CLASS_FEATURE_FLAG.toClassOrNull(hostClassLoader)
                ?: return
            var cleared = false
            for (field in clazz.declaredFields) {
                if (!Modifier.isStatic(field.modifiers)) continue
                if (!ConcurrentHashMap::class.java.isAssignableFrom(field.type)) continue
                field.isAccessible = true
                val map = field.get(null) as? ConcurrentHashMap<*, *> ?: continue
                map.clear()
                cleared = true
            }
            if (cleared) return

            // Fallback if future versions change cache field storage: invoke unique declared () -> Unit clearCache method.
            val singleton = clazz.declaredFields
                .firstOrNull { Modifier.isStatic(it.modifiers) && it.type == clazz }
                ?.apply { isAccessible = true }
                ?.get(null) ?: return
            val voidMethods = clazz.declaredMethods.filter { method ->
                !Modifier.isStatic(method.modifiers) &&
                    !method.isSynthetic &&
                    method.parameterTypes.isEmpty() &&
                    method.returnType == Void.TYPE
            }
            if (voidMethods.size == 1) {
                voidMethods[0].apply { isAccessible = true }.invoke(singleton)
            }
        }.onFailure {
            YLog.error("HookGameGraphicsWhitelist: clearFeatureFlagCache failed", it)
        }
    }

    private fun isDsrSupported(): Boolean =
        hasOplusFeatureOrNull(FEATURE_DISPLAY_DSR_SUPPORT, hostClassLoader) ?: true

    private fun hasOplusFeature(featureName: String, loader: ClassLoader?): Boolean =
        hasOplusFeatureOrNull(featureName, loader) == true

    private fun hasOplusFeatureOrNull(featureName: String, loader: ClassLoader?): Boolean? {
        featureSupportCache[featureName]?.let { return it }
        val resolved = runCatching {
            val clazz = CLASS_OPLUS_FEATURE_CONFIG_MANAGER.toClassOrNull(loader) ?: return@runCatching null
            val manager = clazz.resolve()
                .firstMethodOrNull {
                    name = "getInstance"
                    emptyParameters()
                }?.invoke() ?: return@runCatching null
            manager.asResolver()
                .firstMethodOrNull {
                    name = "hasFeature"
                    parameters(String::class)
                    returnType = Boolean::class
                }?.invoke<Boolean>(featureName)
        }.onFailure {
            YLog.error("HookGameGraphicsWhitelist: hasOplusFeature($featureName) failed", it)
        }.getOrNull()
        if (resolved != null) {
            featureSupportCache[featureName] = resolved
        }
        return resolved
    }

    internal fun resolveCloudFunctionEnabled(
        cloudKey: String?,
        params: Map<*, *>?,
        stockEnabled: Boolean,
        cfg: GameGraphicsWhitelistConfig,
    ): Boolean? {
        if (!cfg.isEnabled || cloudKey.isNullOrBlank()) return null
        val pkg = extractCloudPackageName(params)
        return when (cloudKey) {
            CLOUD_KEY_FEATURE_FRAME_INSERT -> {
                if (pkg.isNullOrBlank()) {
                    true
                } else {
                    GameGraphicsWhitelistPolicy.isFrameInterpolationEnabled(pkg, stockEnabled, cfg)
                }
            }
            CLOUD_KEY_FEATURE_SUPER_RESOLUTION,
            CLOUD_KEY_SUPER_RESOLUTION_CONFIG_FULL,
            CLOUD_KEY_SUPER_RESOLUTION_CONFIG -> {
                if (pkg.isNullOrBlank()) {
                    true
                } else {
                    GameGraphicsWhitelistPolicy.isSuperResolutionEnabled(pkg, stockEnabled, cfg)
                }
            }
            CLOUD_KEY_SR_AND_FRAME_INSERT_OPEN -> {
                if (pkg.isNullOrBlank()) {
                    true
                } else {
                    GameGraphicsWhitelistPolicy.isFrameInterpolationEnabled(pkg, stockEnabled, cfg) &&
                        GameGraphicsWhitelistPolicy.isSuperResolutionEnabled(pkg, stockEnabled, cfg)
                }
            }
            else -> null
        }
    }

    private fun extractCloudPackageName(params: Map<*, *>?): String? {
        if (params == null) return null
        val candidate = params["supportedGames"] ?: params["packageName"]
        return (candidate as? String)?.trim()?.takeIf { it.isNotEmpty() }
    }

    /**
     * Optional DexKit-backed fallback for legacy Global devices without full/DSR/OSR support
     * where `OplusFeatureHelper` gates `oplus.software.display.game.sr_enable` behind `!isExport`.
     * Only overrides `false` -> `true` when the device genuinely supports `sr_enable`.
     */
    @Obfuscate
    class LegacySrExportGateHook(
        private val dexKitBridge: DexKitBridge,
    ) : YukiBaseHooker() {
        override fun onHook() {
            runCatching {
                val matches = dexKitBridge.findMethod {
                    matcher {
                        usingStrings(FEATURE_GAME_SR_ENABLE)
                        paramCount(0)
                        returnType(classOf<Boolean>())
                    }
                }.filter {
                    it.className == CLASS_OPLUS_FEATURE_HELPER ||
                        it.className == "$CLASS_OPLUS_FEATURE_HELPER\$Companion"
                }
                if (matches.size != 1) {
                    YLog.debug("HookGameGraphicsWhitelist: legacy sr_enable gate matches=${matches.size}")
                    return
                }
                val loader = hostClassLoader ?: return
                val target = matches.single()
                target.className.toClassOrNull(loader)?.resolve()?.firstMethodOrNull {
                    name = target.methodName
                    emptyParameters()
                    returnType = Boolean::class
                }?.hook {
                    after {
                        if (config.isEnabled &&
                            result<Boolean>() == false &&
                            hasOplusFeature(FEATURE_GAME_SR_ENABLE, loader)
                        ) {
                            result = true
                        }
                    }
                }
            }.onFailure {
                YLog.error("HookGameGraphicsWhitelist: LegacySrExportGateHook failed", it)
            }
        }
    }
}
