package com.luckyzyx.luckytool.hook.scopes.bluetooth

/**
 * Built-in ColorOS Bluetooth low-latency package lists verified from
 * `/system_ext/framework/oplus_bluetooth_common_ext.jar` (Find X9 Ultra / ColorOS 17):
 * - `com.oplus.bluetooth.btservice.OplusDualModeHelper` (22 domestic + 21 overseas = 40 unique)
 * - `com.oplus.bluetooth.feature.lowlatency.BluetoothA2dpLowLatencyUtil` (17 A2DP accept + 1 LEA reject)
 *
 * Used by the UI as a reference display baseline; the runtime hook snapshots the device's actual
 * ROM collections on initialization so future ColorOS/RUS updates are preserved automatically.
 */
object BuiltInBluetoothLowLatencyPackages {
    val DUAL_MODE_DOMESTIC: Set<String> = linkedSetOf(
        "org.chromium.latency.walt",
        "com.android.sound.localization",
        "com.superpowered.superpoweredlatency",
        "com.tencent.tmgp.pubgmhd",
        "com.tencent.tmgp.dfm",
        "com.garena.game.df",
        "com.proxima.dfm.mobile",
        "com.tencent.tmgp.codev",
        "com.tencent.tmgp.sgame",
        "com.tencent.lolm",
        "com.tencent.tmgp.cod",
        "com.tencent.tmgp.cf",
        "com.netease.hyxd",
        "com.netease.hyxd.nearme.gamecenter",
        "com.netease.dwrg",
        "com.netease.dwrg.nearme.gamecenter",
        "com.tencent.mf.uam",
        "com.gamestar.perfectpiano",
        "com.hermes.mk",
        "com.tencent.tmgp.speedmobile",
        "com.netease.yhtj.nearme.gamecenter",
        "com.netease.mrzh",
    )

    val DUAL_MODE_OVERSEAS: Set<String> = linkedSetOf(
        "org.chromium.latency.walt",
        "com.android.sound.localization",
        "com.superpowered.superpoweredlatency",
        "com.tencent.ig",
        "com.pubg.imobile",
        "com.riotgames.valorant",
        "com.ngame.allstar.eu",
        "com.levelinfinite.sgameGlobal.midaspay",
        "com.levelinfinite.sgameGlobal",
        "com.garena.game.codm",
        "com.activision.callofduty.shooter",
        "com.dfjz.moba",
        "com.dts.freefireth",
        "com.netease.idv.googleplay",
        "moe.low.arc",
        "com.PigeonGames.Phigros",
        "com.sega.ColorfulStage.en",
        "com.sega.pjsekai",
        "com.sega.pjsekai.re",
        "com.hermes.mk.asia",
        "com.hermes.mk.asia.qooapp",
    )

    val DUAL_MODE_ALL: Set<String> = (DUAL_MODE_DOMESTIC + DUAL_MODE_OVERSEAS).toSortedSet()

    val A2DP_ACCEPT_DEFAULT: Set<String> = sortedSetOf(
        "com.tencent.tmgp.cf",
        "com.netease.dwrg.nearme.gamecenter",
        "com.nianticlabs.pokemongo",
        "com.netease.sky.nearme.gamecenter",
        "com.tencent.tmgp.pubgmhd",
        "com.youzu.bs.nearme.gamecenter",
        "com.tencent.KiHan",
        "com.tencent.tmgp.cod",
        "com.gamestar.perfectpiano",
        "com.tencent.tmgp.sgame",
        "com.pubg.imobile",
        "com.tencent.tmgp.speedmobile",
        "com.miHoYo.Yuanshen",
        "com.tencent.lolm",
        "com.tencent.ig",
        "com.activision.callofduty.shooter",
        "com.supercell.clashofclans",
    )

    val A2DP_REJECT_DEFAULT: Set<String> = emptySet()

    val A2DP_REJECT_LEA_DEFAULT: Set<String> = setOf(
        "com.gamestar.perfectpiano",
    )
}

enum class PackageNameValidationError {
    EMPTY,
    TOO_LONG,
    FORBIDDEN_DELIMITER,
    INVALID_FORMAT,
}

object PackageNameValidator {
    private val PACKAGE_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z_][a-zA-Z0-9_]*)+$")
    const val MAX_LENGTH: Int = 255

    fun normalize(raw: String): String = raw.trim()

    fun validate(raw: String): PackageNameValidationError? {
        val trimmed = normalize(raw)
        if (trimmed.isEmpty()) return PackageNameValidationError.EMPTY
        if (trimmed.length > MAX_LENGTH) return PackageNameValidationError.TOO_LONG
        if (trimmed.any { it == ',' || it == '=' || it == '[' || it == ']' }) {
            return PackageNameValidationError.FORBIDDEN_DELIMITER
        }
        if (!PACKAGE_REGEX.matches(trimmed)) return PackageNameValidationError.INVALID_FORMAT
        return null
    }

    fun isValid(packageName: String): Boolean = validate(packageName) == null

    fun sanitizePackages(packages: Collection<String>): Set<String> {
        val result = LinkedHashSet<String>()
        for (raw in packages) {
            val normalized = normalize(raw)
            if (isValid(normalized)) {
                result.add(normalized)
            }
        }
        return result
    }
}

enum class DualModePackageOrigin {
    USER_ADDED,
    BUILT_IN_ACTIVE,
    BUILT_IN_EXCLUDED,
    USER_EXCLUDED,
}

enum class A2dpPackageOrigin {
    USER_ACCEPTED,
    USER_REJECTED,
    BUILT_IN_ACCEPTED,
    BUILT_IN_REJECTED_LEA,
}

data class BluetoothLowLatencyConfig(
    val mode: String = BluetoothLowLatencyPolicy.MODE_DEFAULT,
    val dualModeAddList: Set<String> = emptySet(),
    val dualModeDeleteList: Set<String> = emptySet(),
    val a2dpAcceptList: Set<String> = emptySet(),
    val a2dpRejectList: Set<String> = emptySet(),
) {
    val normalizedMode: String
        get() = BluetoothLowLatencyPolicy.normalizeMode(mode)

    val isEnabled: Boolean
        get() = normalizedMode != BluetoothLowLatencyPolicy.MODE_DEFAULT

    fun effectiveDualModeDisplaySet(
        baseline: Collection<String> = BuiltInBluetoothLowLatencyPackages.DUAL_MODE_ALL,
    ): Set<String> = BluetoothLowLatencyPolicy.resolveDualModeList(baseline, this).toSortedSet()

    fun isDualModeEffective(
        packageName: String,
        baseline: Collection<String> = BuiltInBluetoothLowLatencyPackages.DUAL_MODE_ALL,
    ): Boolean = BluetoothLowLatencyPolicy.isDualModeAllowed(packageName, baseline, this)

    fun dualModeOrigin(
        packageName: String,
        baseline: Collection<String> = BuiltInBluetoothLowLatencyPackages.DUAL_MODE_ALL,
    ): DualModePackageOrigin? {
        val pkg = PackageNameValidator.normalize(packageName)
        if (pkg.isEmpty()) return null
        val isBuiltIn = baseline.contains(pkg)
        return when {
            isBuiltIn && dualModeDeleteList.contains(pkg) -> DualModePackageOrigin.BUILT_IN_EXCLUDED
            isBuiltIn -> DualModePackageOrigin.BUILT_IN_ACTIVE
            dualModeDeleteList.contains(pkg) -> DualModePackageOrigin.USER_EXCLUDED
            dualModeAddList.contains(pkg) -> DualModePackageOrigin.USER_ADDED
            else -> null
        }
    }

    fun a2dpOrigin(packageName: String): A2dpPackageOrigin? {
        val pkg = PackageNameValidator.normalize(packageName)
        if (pkg.isEmpty()) return null
        return when {
            a2dpRejectList.contains(pkg) -> A2dpPackageOrigin.USER_REJECTED
            a2dpAcceptList.contains(pkg) -> A2dpPackageOrigin.USER_ACCEPTED
            BuiltInBluetoothLowLatencyPackages.A2DP_REJECT_LEA_DEFAULT.contains(pkg) ->
                A2dpPackageOrigin.BUILT_IN_REJECTED_LEA
            BuiltInBluetoothLowLatencyPackages.A2DP_ACCEPT_DEFAULT.contains(pkg) ->
                A2dpPackageOrigin.BUILT_IN_ACCEPTED
            else -> null
        }
    }

    fun enableDualMode(
        rawPackage: String,
        baseline: Collection<String> = BuiltInBluetoothLowLatencyPackages.DUAL_MODE_ALL,
    ): BluetoothLowLatencyConfig {
        val pkg = PackageNameValidator.normalize(rawPackage)
        require(PackageNameValidator.isValid(pkg)) { "Invalid package name: $rawPackage" }
        if (normalizedMode == BluetoothLowLatencyPolicy.MODE_ALL_APPS) {
            return copy(dualModeDeleteList = (dualModeDeleteList - pkg).toSortedSet())
        }
        return if (baseline.contains(pkg)) {
            copy(
                dualModeAddList = (dualModeAddList - pkg).toSortedSet(),
                dualModeDeleteList = (dualModeDeleteList - pkg).toSortedSet(),
            )
        } else {
            copy(
                dualModeAddList = (dualModeAddList + pkg).toSortedSet(),
                dualModeDeleteList = (dualModeDeleteList - pkg).toSortedSet(),
            )
        }
    }

    fun disableDualMode(
        rawPackage: String,
        baseline: Collection<String> = BuiltInBluetoothLowLatencyPackages.DUAL_MODE_ALL,
    ): BluetoothLowLatencyConfig {
        val pkg = PackageNameValidator.normalize(rawPackage)
        if (pkg.isEmpty()) return this
        if (normalizedMode == BluetoothLowLatencyPolicy.MODE_ALL_APPS) {
            val nextDelete = if (PackageNameValidator.isValid(pkg)) {
                (dualModeDeleteList + pkg).toSortedSet()
            } else {
                dualModeDeleteList
            }
            return copy(
                dualModeAddList = (dualModeAddList - pkg).toSortedSet(),
                dualModeDeleteList = nextDelete,
            )
        }
        return if (baseline.contains(pkg)) {
            copy(
                dualModeAddList = (dualModeAddList - pkg).toSortedSet(),
                dualModeDeleteList = (dualModeDeleteList + pkg).toSortedSet(),
            )
        } else {
            copy(
                dualModeAddList = (dualModeAddList - pkg).toSortedSet(),
                dualModeDeleteList = (dualModeDeleteList - pkg).toSortedSet(),
            )
        }
    }

    fun excludeDualMode(rawPackage: String): BluetoothLowLatencyConfig {
        val pkg = PackageNameValidator.normalize(rawPackage)
        require(PackageNameValidator.isValid(pkg)) { "Invalid package name: $rawPackage" }
        return copy(
            dualModeAddList = (dualModeAddList - pkg).toSortedSet(),
            dualModeDeleteList = (dualModeDeleteList + pkg).toSortedSet(),
        )
    }

    fun toggleDualMode(
        rawPackage: String,
        baseline: Collection<String> = BuiltInBluetoothLowLatencyPackages.DUAL_MODE_ALL,
    ): BluetoothLowLatencyConfig {
        val pkg = PackageNameValidator.normalize(rawPackage)
        return if (isDualModeEffective(pkg, baseline)) {
            disableDualMode(pkg, baseline)
        } else {
            enableDualMode(pkg, baseline)
        }
    }

    fun addA2dpAccept(rawPackage: String): BluetoothLowLatencyConfig {
        val pkg = PackageNameValidator.normalize(rawPackage)
        require(PackageNameValidator.isValid(pkg)) { "Invalid package name: $rawPackage" }
        return copy(
            a2dpAcceptList = (a2dpAcceptList + pkg).toSortedSet(),
            a2dpRejectList = (a2dpRejectList - pkg).toSortedSet(),
        )
    }

    fun removeA2dpAccept(rawPackage: String): BluetoothLowLatencyConfig {
        val pkg = PackageNameValidator.normalize(rawPackage)
        if (pkg.isEmpty()) return this
        return copy(a2dpAcceptList = (a2dpAcceptList - pkg).toSortedSet())
    }

    fun addA2dpReject(rawPackage: String): BluetoothLowLatencyConfig {
        val pkg = PackageNameValidator.normalize(rawPackage)
        require(PackageNameValidator.isValid(pkg)) { "Invalid package name: $rawPackage" }
        return copy(
            a2dpAcceptList = (a2dpAcceptList - pkg).toSortedSet(),
            a2dpRejectList = (a2dpRejectList + pkg).toSortedSet(),
        )
    }

    fun removeA2dpReject(rawPackage: String): BluetoothLowLatencyConfig {
        val pkg = PackageNameValidator.normalize(rawPackage)
        if (pkg.isEmpty()) return this
        return copy(a2dpRejectList = (a2dpRejectList - pkg).toSortedSet())
    }

    fun resetCustomizations(resetMode: Boolean = false): BluetoothLowLatencyConfig = copy(
        mode = if (resetMode) BluetoothLowLatencyPolicy.MODE_DEFAULT else normalizedMode,
        dualModeAddList = emptySet(),
        dualModeDeleteList = emptySet(),
        a2dpAcceptList = emptySet(),
        a2dpRejectList = emptySet(),
    )

    fun hasCustomRules(): Boolean =
        dualModeAddList.isNotEmpty() ||
            dualModeDeleteList.isNotEmpty() ||
            a2dpAcceptList.isNotEmpty() ||
            a2dpRejectList.isNotEmpty()

    fun allKnownDualModePackages(
        installedPackages: Collection<String> = emptyList(),
        baseline: Collection<String> = BuiltInBluetoothLowLatencyPackages.DUAL_MODE_ALL,
    ): Set<String> = (installedPackages + baseline + dualModeAddList + dualModeDeleteList).toSortedSet()
}

object BluetoothLowLatencyPolicy {
    const val TARGET_PACKAGE = "com.android.bluetooth"

    const val KEY_MODE = "bluetooth_low_latency_mode"
    const val KEY_DUAL_MODE_ADD = "bluetooth_low_latency_dualmode_add_list"
    const val KEY_DUAL_MODE_DELETE = "bluetooth_low_latency_dualmode_delete_list"
    const val KEY_A2DP_ACCEPT = "bluetooth_low_latency_a2dp_accept_list"
    const val KEY_A2DP_REJECT = "bluetooth_low_latency_a2dp_reject_list"

    val ALL_PREF_KEYS: List<String> = listOf(
        KEY_MODE,
        KEY_DUAL_MODE_ADD,
        KEY_DUAL_MODE_DELETE,
        KEY_A2DP_ACCEPT,
        KEY_A2DP_REJECT,
    )

    const val MODE_DEFAULT = "0"
    const val MODE_CUSTOM = "1"
    const val MODE_ALL_APPS = "2"

    const val A2DP_ENGINE_REJECT_MODE = "1"
    const val A2DP_ENGINE_ACCEPT_MODE = "2"

    fun normalizeMode(raw: String?): String = when (raw?.trim()) {
        MODE_CUSTOM -> MODE_CUSTOM
        MODE_ALL_APPS -> MODE_ALL_APPS
        else -> MODE_DEFAULT
    }

    fun sanitized(config: BluetoothLowLatencyConfig): BluetoothLowLatencyConfig = BluetoothLowLatencyConfig(
        mode = normalizeMode(config.mode),
        dualModeAddList = PackageNameValidator.sanitizePackages(config.dualModeAddList),
        dualModeDeleteList = PackageNameValidator.sanitizePackages(config.dualModeDeleteList),
        a2dpAcceptList = PackageNameValidator.sanitizePackages(config.a2dpAcceptList),
        a2dpRejectList = PackageNameValidator.sanitizePackages(config.a2dpRejectList),
    )

    fun resolveDualModeList(
        romBaseline: Collection<String>,
        config: BluetoothLowLatencyConfig,
    ): Set<String> {
        val base = LinkedHashSet<String>(romBaseline)
        return when (normalizeMode(config.mode)) {
            MODE_DEFAULT -> base
            MODE_CUSTOM, MODE_ALL_APPS -> {
                base.addAll(PackageNameValidator.sanitizePackages(config.dualModeAddList))
                base.removeAll(PackageNameValidator.sanitizePackages(config.dualModeDeleteList))
                base
            }
            else -> base
        }
    }

    fun isDualModeAllowed(
        packageName: String?,
        romBaseline: Collection<String>,
        config: BluetoothLowLatencyConfig,
    ): Boolean {
        val pkg = packageName?.trim().orEmpty()
        if (pkg.isEmpty()) return false
        return when (normalizeMode(config.mode)) {
            MODE_DEFAULT -> romBaseline.contains(pkg)
            MODE_CUSTOM -> {
                val deletes = PackageNameValidator.sanitizePackages(config.dualModeDeleteList)
                if (pkg in deletes) return false
                romBaseline.contains(pkg) || pkg in PackageNameValidator.sanitizePackages(config.dualModeAddList)
            }
            MODE_ALL_APPS -> pkg !in PackageNameValidator.sanitizePackages(config.dualModeDeleteList)
            else -> romBaseline.contains(pkg)
        }
    }

    fun resolveA2dpAcceptList(
        romBaseline: Collection<String>,
        config: BluetoothLowLatencyConfig,
    ): Set<String> {
        val base = LinkedHashSet<String>(romBaseline)
        return when (normalizeMode(config.mode)) {
            MODE_DEFAULT -> base
            MODE_CUSTOM, MODE_ALL_APPS -> {
                base.addAll(PackageNameValidator.sanitizePackages(config.a2dpAcceptList))
                base.removeAll(PackageNameValidator.sanitizePackages(config.a2dpRejectList))
                base
            }
            else -> base
        }
    }

    fun resolveA2dpRejectList(
        romBaseline: Collection<String>,
        config: BluetoothLowLatencyConfig,
    ): Set<String> {
        val base = LinkedHashSet<String>(romBaseline)
        return when (normalizeMode(config.mode)) {
            MODE_DEFAULT -> base
            MODE_CUSTOM -> {
                base.removeAll(PackageNameValidator.sanitizePackages(config.a2dpAcceptList))
                base.addAll(PackageNameValidator.sanitizePackages(config.a2dpRejectList))
                base
            }
            MODE_ALL_APPS -> LinkedHashSet(PackageNameValidator.sanitizePackages(config.a2dpRejectList))
            else -> base
        }
    }

    fun resolveA2dpRejectLeaList(
        romBaseline: Collection<String>,
        config: BluetoothLowLatencyConfig,
    ): Set<String> {
        val base = LinkedHashSet<String>(romBaseline)
        return when (normalizeMode(config.mode)) {
            MODE_DEFAULT -> base
            MODE_CUSTOM -> {
                base.removeAll(PackageNameValidator.sanitizePackages(config.a2dpAcceptList))
                base
            }
            MODE_ALL_APPS -> LinkedHashSet()
            else -> base
        }
    }

    fun isA2dpLowLatencyAllowed(
        packageName: String?,
        a2dpEngineMode: String?,
        isLeaMode: Boolean,
        romAcceptBaseline: Collection<String>,
        romRejectBaseline: Collection<String>,
        romRejectLeaBaseline: Collection<String>,
        config: BluetoothLowLatencyConfig,
    ): Boolean {
        val pkg = packageName?.trim().orEmpty()
        if (pkg.isEmpty()) return false
        return when (normalizeMode(config.mode)) {
            MODE_ALL_APPS -> pkg !in PackageNameValidator.sanitizePackages(config.a2dpRejectList)
            MODE_DEFAULT, MODE_CUSTOM -> {
                if (a2dpEngineMode == A2DP_ENGINE_ACCEPT_MODE) {
                    pkg in resolveA2dpAcceptList(romAcceptBaseline, config)
                } else {
                    val rejectedByLea = isLeaMode && pkg in resolveA2dpRejectLeaList(romRejectLeaBaseline, config)
                    !rejectedByLea && pkg !in resolveA2dpRejectList(romRejectBaseline, config)
                }
            }
            else -> false
        }
    }
}
