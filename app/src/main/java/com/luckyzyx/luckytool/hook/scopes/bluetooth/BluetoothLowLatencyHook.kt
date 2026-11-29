package com.luckyzyx.luckytool.hook.scopes.bluetooth

import android.util.ArraySet
import com.highcapable.kavaref.KavaRef.Companion.asResolver
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.yukihookapi.extension.kavaref.hook
import com.highcapable.yukihookapi.extension.kavaref.toClassOrNull
import com.highcapable.yukihookapi.hook.entity.YukiBaseHooker
import com.highcapable.yukihookapi.hook.log.YLog
import com.luckyzyx.luckytool.utils.ModulePrefs
import org.lsposed.lsparanoid.Obfuscate
import java.lang.ref.WeakReference

/**
 * Hooks ColorOS Bluetooth low-latency game whitelists inside `com.android.bluetooth`:
 * - `com.oplus.bluetooth.btservice.OplusDualModeHelper` (Ultra Low Latency / Dual-Mode)
 * - `com.oplus.bluetooth.btservice.OplusDualModeManagerImpl` (defense-in-depth for CHA inlining)
 * - `com.oplus.bluetooth.feature.lowlatency.BluetoothA2dpLowLatencyUtil` (A2DP / LEA low latency)
 *
 * `/system_ext/framework/oplus_bluetooth_common_ext.jar` is appended lazily to `BaseDexClassLoader`
 * by `OplusBTFactory.newInstance(String, String)` on first `OplusBTFactory.getInstance()`.
 * We probe `appClassLoader` immediately (hot-reload / older ColorOS) and also hook `OplusBTFactory`
 * so hooks attach right after dynamic dex loading on cold boot.
 */
@Obfuscate
object BluetoothLowLatencyHook : YukiBaseHooker() {

    private const val CLASS_OPLUS_BT_FACTORY = "com.oplus.bluetooth.common.OplusBTFactory"
    private const val CLASS_DUAL_MODE_HELPER = "com.oplus.bluetooth.btservice.OplusDualModeHelper"
    private const val CLASS_DUAL_MODE_MANAGER_IMPL = "com.oplus.bluetooth.btservice.OplusDualModeManagerImpl"
    private const val CLASS_A2DP_LOW_LATENCY_UTIL =
        "com.oplus.bluetooth.feature.lowlatency.BluetoothA2dpLowLatencyUtil"

    private const val MAX_FACTORY_PROBES = 8

    private class DualModeInstanceRecord(
        val ref: WeakReference<Any>,
        val romBaseline: Set<String>,
    )

    private class A2dpInstanceRecord(
        val ref: WeakReference<Any>,
        val acceptBaseline: Set<String>,
        val rejectBaseline: Set<String>,
        val rejectLeaBaseline: Set<String>,
        val fromStartUp: Boolean,
    )

    private val hookLock = Any()
    private val instanceLock = Any()

    @Volatile
    private var config: BluetoothLowLatencyConfig = BluetoothLowLatencyConfig()

    @Volatile
    private var dualModeHooked = false

    @Volatile
    private var dualModeManagerHooked = false

    @Volatile
    private var a2dpHooked = false

    @Volatile
    private var factoryProbeCompleted = false

    private var factoryProbeAttempts = 0

    private val dualModeInstances = ArrayList<DualModeInstanceRecord>()
    private val a2dpInstances = ArrayList<A2dpInstanceRecord>()

    override fun onHook() {
        loadData()
        tryApplyExtHooks(hostClassLoader, fromFactory = false)
        if (!allTargetsHooked()) {
            hookOplusBtFactory()
        }
    }

    private fun allTargetsHooked(): Boolean =
        dualModeHooked && dualModeManagerHooked && a2dpHooked

    private fun readConfigFromPrefs(modeOverride: String? = null): BluetoothLowLatencyConfig {
        val prefs = preferences(ModulePrefs)
        val rawMode = modeOverride ?: prefs.getString(
            BluetoothLowLatencyPolicy.KEY_MODE,
            BluetoothLowLatencyPolicy.MODE_DEFAULT,
        )
        return BluetoothLowLatencyPolicy.sanitized(
            BluetoothLowLatencyConfig(
                mode = rawMode,
                dualModeAddList = prefs.getStringSet(
                    BluetoothLowLatencyPolicy.KEY_DUAL_MODE_ADD,
                    ArraySet(),
                ),
                dualModeDeleteList = prefs.getStringSet(
                    BluetoothLowLatencyPolicy.KEY_DUAL_MODE_DELETE,
                    ArraySet(),
                ),
                a2dpAcceptList = prefs.getStringSet(
                    BluetoothLowLatencyPolicy.KEY_A2DP_ACCEPT,
                    ArraySet(),
                ),
                a2dpRejectList = prefs.getStringSet(
                    BluetoothLowLatencyPolicy.KEY_A2DP_REJECT,
                    ArraySet(),
                ),
            ),
        )
    }

    private fun loadData() {
        config = readConfigFromPrefs()
        YLog.debug(
            "BluetoothLowLatencyHook init: mode=${config.normalizedMode}, " +
                "dualAdd=${config.dualModeAddList.size}, dualDel=${config.dualModeDeleteList.size}, " +
                "a2dpAccept=${config.a2dpAcceptList.size}, a2dpReject=${config.a2dpRejectList.size}",
        )

        dataChannel.wait<String>(BluetoothLowLatencyPolicy.KEY_MODE) { newMode ->
            updateConfigAndSyncLive(modeOverride = newMode)
        }
        dataChannel.wait(BluetoothLowLatencyPolicy.KEY_DUAL_MODE_ADD) {
            updateConfigAndSyncLive()
        }
        dataChannel.wait(BluetoothLowLatencyPolicy.KEY_DUAL_MODE_DELETE) {
            updateConfigAndSyncLive()
        }
        dataChannel.wait(BluetoothLowLatencyPolicy.KEY_A2DP_ACCEPT) {
            updateConfigAndSyncLive()
        }
        dataChannel.wait(BluetoothLowLatencyPolicy.KEY_A2DP_REJECT) {
            updateConfigAndSyncLive()
        }
    }

    private fun updateConfigAndSyncLive(modeOverride: String? = null) {
        val updated = readConfigFromPrefs(modeOverride)
        config = updated
        YLog.debug(
            "BluetoothLowLatencyHook live update: mode=${updated.normalizedMode}, " +
                "dualAdd=${updated.dualModeAddList.size}, dualDel=${updated.dualModeDeleteList.size}, " +
                "a2dpAccept=${updated.a2dpAcceptList.size}, a2dpReject=${updated.a2dpRejectList.size}",
        )
        syncAllDualModeInstances(updated)
        syncAllA2dpInstances(updated)
    }

    private fun hookOplusBtFactory() {
        runCatching {
            val factoryClass = CLASS_OPLUS_BT_FACTORY.toClassOrNull(hostClassLoader)
            if (factoryClass == null) {
                YLog.debug("BluetoothLowLatencyHook: $CLASS_OPLUS_BT_FACTORY not present")
                return
            }
            val resolver = factoryClass.resolve()
            val newInstanceMethod = resolver.firstMethodOrNull {
                name = "newInstance"
                parameters(String::class, String::class)
            } ?: resolver.firstMethodOrNull {
                name = "newInstance"
            }
            newInstanceMethod?.hook {
                after {
                    if (factoryProbeCompleted) return@after
                    val instanceLoader = result<Any>()?.javaClass?.classLoader
                    probeAfterFactory(instanceLoader)
                }
            }
            resolver.firstMethodOrNull {
                name = "getInstance"
                emptyParameters()
            }?.hook {
                after {
                    if (factoryProbeCompleted) return@after
                    val instanceLoader = result<Any>()?.javaClass?.classLoader
                    probeAfterFactory(instanceLoader)
                }
            }
        }.onFailure {
            YLog.error("BluetoothLowLatencyHook: hook $CLASS_OPLUS_BT_FACTORY failed", it)
        }
    }

    private fun probeAfterFactory(instanceLoader: ClassLoader?) {
        if (instanceLoader != null) {
            tryApplyExtHooks(instanceLoader, fromFactory = true)
        }
        if (!factoryProbeCompleted && instanceLoader !== hostClassLoader) {
            tryApplyExtHooks(hostClassLoader, fromFactory = true)
        }
    }

    private fun tryApplyExtHooks(loader: ClassLoader?, fromFactory: Boolean) {
        if (factoryProbeCompleted || allTargetsHooked()) return
        synchronized(hookLock) {
            if (factoryProbeCompleted || allTargetsHooked()) return

            if (!dualModeHooked) {
                dualModeHooked = hookDualModeHelper(loader)
            }
            if (!dualModeManagerHooked) {
                dualModeManagerHooked = hookDualModeManagerImpl(loader)
            }
            if (!a2dpHooked) {
                a2dpHooked = hookA2dpLowLatencyUtil(loader)
            }

            if (allTargetsHooked()) {
                factoryProbeCompleted = true
                return
            }

            if (fromFactory) {
                if (dualModeHooked || a2dpHooked) {
                    // Ext jar was loaded and every target present on this ColorOS version is hooked.
                    factoryProbeCompleted = true
                } else {
                    factoryProbeAttempts++
                    if (factoryProbeAttempts >= MAX_FACTORY_PROBES) {
                        factoryProbeCompleted = true
                        YLog.debug("BluetoothLowLatencyHook: no low-latency classes found after $factoryProbeAttempts probes")
                    }
                }
            }
        }
    }

    private fun hookDualModeHelper(loader: ClassLoader?): Boolean {
        return runCatching {
            val clazz = CLASS_DUAL_MODE_HELPER.toClassOrNull(loader) ?: return false
            val resolver = clazz.resolve()

            val ctor = resolver.firstConstructorOrNull { parameterCount = 2 }
                ?: resolver.firstConstructorOrNull {}
            ctor?.hook {
                after {
                    val helper = instanceOrNull<Any>() ?: return@after
                    val (record, _) = registerDualModeInstance(helper, overwriteBaseline = true)
                    val cfg = config
                    if (cfg.isEnabled) {
                        runCatching { applyConfigToDualModeInstance(helper, record, cfg) }
                            .onFailure { YLog.error("BluetoothLowLatencyHook: DualMode init sync failed", it) }
                    }
                }
            }

            resolver.firstMethodOrNull {
                name = "isDualModeAcceptPackage"
                parameters(String::class)
            }?.hook {
                before {
                    val helper = instanceOrNull<Any>() ?: return@before
                    val record = ensureDualModeInstanceTracked(helper)
                    val cfg = config
                    if (!cfg.isEnabled) return@before
                    val pkg = firstArg().get<String>()
                    result = BluetoothLowLatencyPolicy.isDualModeAllowed(pkg, record.romBaseline, cfg)
                }
            }

            resolver.firstMethodOrNull {
                name = "hasLowLatencyPackage"
                emptyParameters()
            }?.hook {
                before {
                    val helper = instanceOrNull<Any>() ?: return@before
                    ensureDualModeInstanceTracked(helper)
                    val cfg = config
                    if (cfg.normalizedMode == BluetoothLowLatencyPolicy.MODE_ALL_APPS &&
                        cfg.dualModeDeleteList.isEmpty()
                    ) {
                        result = true
                    }
                }
            }

            YLog.debug("BluetoothLowLatencyHook: hooked $CLASS_DUAL_MODE_HELPER")
            true
        }.onFailure {
            YLog.error("BluetoothLowLatencyHook: hook $CLASS_DUAL_MODE_HELPER failed", it)
        }.getOrDefault(false)
    }

    private fun hookDualModeManagerImpl(loader: ClassLoader?): Boolean {
        return runCatching {
            val clazz = CLASS_DUAL_MODE_MANAGER_IMPL.toClassOrNull(loader) ?: return false
            val resolver = clazz.resolve()

            resolver.firstMethodOrNull {
                name = "isDualModeAcceptPackage"
                parameters(String::class)
            }?.hook {
                before {
                    val cfg = config
                    if (!cfg.isEnabled) return@before
                    val mgr = instanceOrNull<Any>() ?: return@before
                    val helper = runCatching {
                        mgr.asResolver().firstFieldOrNull { name = "mDualModeHelper" }?.get<Any>()
                    }.getOrNull()
                    val baseline = if (helper != null) {
                        ensureDualModeInstanceTracked(helper).romBaseline
                    } else {
                        BuiltInBluetoothLowLatencyPackages.DUAL_MODE_ALL
                    }
                    val pkg = firstArg().get<String>()
                    result = BluetoothLowLatencyPolicy.isDualModeAllowed(pkg, baseline, cfg)
                }
            }

            YLog.debug("BluetoothLowLatencyHook: hooked $CLASS_DUAL_MODE_MANAGER_IMPL")
            true
        }.onFailure {
            YLog.error("BluetoothLowLatencyHook: hook $CLASS_DUAL_MODE_MANAGER_IMPL failed", it)
        }.getOrDefault(false)
    }

    private fun hookA2dpLowLatencyUtil(loader: ClassLoader?): Boolean {
        return runCatching {
            val clazz = CLASS_A2DP_LOW_LATENCY_UTIL.toClassOrNull(loader) ?: return false
            val resolver = clazz.resolve()

            resolver.firstMethodOrNull {
                name = "startUp"
                emptyParameters()
            }?.hook {
                after {
                    val util = instanceOrNull<Any>() ?: return@after
                    val (record, _) = registerA2dpInstance(util, fromStartUp = true)
                    val cfg = config
                    if (cfg.isEnabled) {
                        runCatching { applyConfigToA2dpInstance(util, record, cfg) }
                            .onFailure { YLog.error("BluetoothLowLatencyHook: A2DP startUp sync failed", it) }
                    }
                }
            }

            resolver.firstMethodOrNull {
                name = "isNeedEnterLowLatencyMode"
                emptyParameters()
            }?.hook {
                before {
                    val util = instanceOrNull<Any>() ?: return@before
                    val record = ensureA2dpInstanceTracked(util)
                    val cfg = config
                    if (cfg.normalizedMode != BluetoothLowLatencyPolicy.MODE_ALL_APPS) return@before
                    val getGameMethod = util.asResolver().firstMethodOrNull {
                        name = "getGamemodeAppPackage"
                        emptyParameters()
                    } ?: return@before
                    val gameApp = runCatching { getGameMethod.invoke<String>() }
                        .getOrElse { return@before }
                    result = BluetoothLowLatencyPolicy.isA2dpLowLatencyAllowed(
                        packageName = gameApp,
                        a2dpEngineMode = null,
                        isLeaMode = false,
                        romAcceptBaseline = record.acceptBaseline,
                        romRejectBaseline = record.rejectBaseline,
                        romRejectLeaBaseline = record.rejectLeaBaseline,
                        config = cfg,
                    )
                }
            }

            YLog.debug("BluetoothLowLatencyHook: hooked $CLASS_A2DP_LOW_LATENCY_UTIL")
            true
        }.onFailure {
            YLog.error("BluetoothLowLatencyHook: hook $CLASS_A2DP_LOW_LATENCY_UTIL failed", it)
        }.getOrDefault(false)
    }

    private fun registerDualModeInstance(
        instance: Any,
        overwriteBaseline: Boolean,
    ): Pair<DualModeInstanceRecord, Boolean> {
        val snapshot = readStringCollection(instance, "mDualModePackageList")
        synchronized(instanceLock) {
            dualModeInstances.removeAll { it.ref.get() == null }
            val existingIdx = dualModeInstances.indexOfFirst { it.ref.get() === instance }
            if (existingIdx >= 0 && !overwriteBaseline) {
                return dualModeInstances[existingIdx] to false
            }
            val record = DualModeInstanceRecord(WeakReference(instance), snapshot)
            if (existingIdx >= 0) {
                dualModeInstances[existingIdx] = record
            } else {
                dualModeInstances.add(record)
            }
            return record to true
        }
    }

    private fun ensureDualModeInstanceTracked(instance: Any): DualModeInstanceRecord {
        synchronized(instanceLock) {
            dualModeInstances.removeAll { it.ref.get() == null }
            dualModeInstances.firstOrNull { it.ref.get() === instance }?.let { return it }
        }
        val (record, newlyAdded) = registerDualModeInstance(instance, overwriteBaseline = false)
        val cfg = config
        if (newlyAdded && cfg.isEnabled) {
            runCatching { applyConfigToDualModeInstance(instance, record, cfg) }
                .onFailure { YLog.error("BluetoothLowLatencyHook: lazy DualMode sync failed", it) }
        }
        return record
    }

    private fun registerA2dpInstance(
        instance: Any,
        fromStartUp: Boolean,
    ): Pair<A2dpInstanceRecord, Boolean> {
        synchronized(instanceLock) {
            a2dpInstances.removeAll { it.ref.get() == null }
            val existingIdx = a2dpInstances.indexOfFirst { it.ref.get() === instance }
            if (existingIdx >= 0) {
                val existing = a2dpInstances[existingIdx]
                if (!fromStartUp || existing.fromStartUp) {
                    return existing to false
                }
            }
        }
        val accept = readStringCollection(instance, "mAcceptPackageList")
        val reject = readStringCollection(instance, "mRejectPackageList")
        val rejectLea = readStringCollection(instance, "mRejectPackageLeaList")
        synchronized(instanceLock) {
            a2dpInstances.removeAll { it.ref.get() == null }
            val existingIdx = a2dpInstances.indexOfFirst { it.ref.get() === instance }
            if (existingIdx >= 0) {
                val existing = a2dpInstances[existingIdx]
                if (!fromStartUp || existing.fromStartUp) {
                    return existing to false
                }
            }
            val record = A2dpInstanceRecord(
                ref = WeakReference(instance),
                acceptBaseline = accept,
                rejectBaseline = reject,
                rejectLeaBaseline = rejectLea,
                fromStartUp = fromStartUp,
            )
            if (existingIdx >= 0) {
                a2dpInstances[existingIdx] = record
            } else {
                a2dpInstances.add(record)
            }
            return record to true
        }
    }

    private fun ensureA2dpInstanceTracked(instance: Any): A2dpInstanceRecord {
        synchronized(instanceLock) {
            a2dpInstances.removeAll { it.ref.get() == null }
            a2dpInstances.firstOrNull { it.ref.get() === instance }?.let { return it }
        }
        val (record, newlyAdded) = registerA2dpInstance(instance, fromStartUp = false)
        val cfg = config
        if (newlyAdded && cfg.isEnabled) {
            runCatching { applyConfigToA2dpInstance(instance, record, cfg) }
                .onFailure { YLog.error("BluetoothLowLatencyHook: lazy A2DP sync failed", it) }
        }
        return record
    }

    private fun syncAllDualModeInstances(cfg: BluetoothLowLatencyConfig) {
        val snapshot = synchronized(instanceLock) {
            dualModeInstances.removeAll { it.ref.get() == null }
            dualModeInstances.mapNotNull { rec -> rec.ref.get()?.let { it to rec } }
        }
        for ((instance, record) in snapshot) {
            runCatching { applyConfigToDualModeInstance(instance, record, cfg) }
                .onFailure { YLog.error("BluetoothLowLatencyHook: live DualMode sync failed", it) }
        }
    }

    private fun syncAllA2dpInstances(cfg: BluetoothLowLatencyConfig) {
        val snapshot = synchronized(instanceLock) {
            a2dpInstances.removeAll { it.ref.get() == null }
            a2dpInstances.mapNotNull { rec -> rec.ref.get()?.let { it to rec } }
        }
        for ((instance, record) in snapshot) {
            runCatching { applyConfigToA2dpInstance(instance, record, cfg) }
                .onFailure { YLog.error("BluetoothLowLatencyHook: live A2DP sync failed", it) }
        }
    }

    private fun applyConfigToDualModeInstance(
        instance: Any,
        record: DualModeInstanceRecord,
        cfg: BluetoothLowLatencyConfig,
    ) {
        val resolved = BluetoothLowLatencyPolicy.resolveDualModeList(record.romBaseline, cfg)
        writeHashSetField(instance, "mDualModePackageList", resolved)

        val resolver = instance.asResolver()
        val lock = resolver.firstFieldOrNull { name = "mLowLatencyPackagesLock" }?.get<Any>() ?: instance
        synchronized(lock) {
            @Suppress("UNCHECKED_CAST")
            val installed = resolver.firstFieldOrNull { name = "mInstalledLowLatencyPackages" }
                ?.get<MutableCollection<String>>()
            installed?.clear()
            resolver.firstFieldOrNull { name = "mHasLowLatencyPackage" }?.set(false)
            resolver.firstFieldOrNull { name = "mLowLatencyPackagesInitialized" }?.set(false)
        }
    }

    private fun applyConfigToA2dpInstance(
        instance: Any,
        record: A2dpInstanceRecord,
        cfg: BluetoothLowLatencyConfig,
    ) {
        val resolvedAccept = BluetoothLowLatencyPolicy.resolveA2dpAcceptList(record.acceptBaseline, cfg)
        val resolvedReject = BluetoothLowLatencyPolicy.resolveA2dpRejectList(record.rejectBaseline, cfg)
        val resolvedRejectLea = BluetoothLowLatencyPolicy.resolveA2dpRejectLeaList(record.rejectLeaBaseline, cfg)

        writeArrayListField(instance, "mAcceptPackageList", resolvedAccept)
        writeArrayListField(instance, "mRejectPackageList", resolvedReject)
        if (instance.asResolver().firstFieldOrNull { name = "mRejectPackageLeaList" } != null) {
            writeArrayListField(instance, "mRejectPackageLeaList", resolvedRejectLea)
        }
    }

    private fun readStringCollection(instance: Any, fieldName: String): Set<String> {
        val collection = runCatching {
            instance.asResolver().firstFieldOrNull { name = fieldName }?.get<Collection<*>>()
        }.getOrNull() ?: return emptySet()
        val result = LinkedHashSet<String>(collection.size)
        for (item in collection) {
            if (item is String && item.isNotBlank()) {
                result.add(item)
            }
        }
        return result
    }

    private fun writeHashSetField(instance: Any, fieldName: String, values: Set<String>) {
        val field = instance.asResolver().firstFieldOrNull { name = fieldName } ?: return
        val replaced = runCatching {
            field.set(HashSet(values))
            true
        }.getOrDefault(false)
        if (!replaced) {
            @Suppress("UNCHECKED_CAST")
            val current = field.get<MutableCollection<String>>() ?: return
            current.clear()
            current.addAll(values)
        }
    }

    private fun writeArrayListField(instance: Any, fieldName: String, values: Set<String>) {
        val field = instance.asResolver().firstFieldOrNull { name = fieldName } ?: return
        val replaced = runCatching {
            field.set(ArrayList(values))
            true
        }.getOrDefault(false)
        if (!replaced) {
            @Suppress("UNCHECKED_CAST")
            val current = field.get<MutableCollection<String>>() ?: return
            current.clear()
            current.addAll(values)
        }
    }
}
