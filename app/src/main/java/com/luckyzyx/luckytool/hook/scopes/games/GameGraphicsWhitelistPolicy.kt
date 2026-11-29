package com.luckyzyx.luckytool.hook.scopes.games

import android.content.Context
import com.luckyzyx.luckytool.utils.sendPrefsKey
import com.luckyzyx.luckytool.utils.sendPrefsValue
import org.json.JSONObject
import java.util.Locale

/**
 * Verified built-in Global ColorOS Game Frame Interpolation (OFRC) & Super Resolution (DSR)
 * package baseline observed on CPH2841 (Global ColorOS 17, SM8850):
 * - `/my_product/etc/extension/sys_graphic_enhancement_config.json` (`colorx.ofrc_1_0_white_list`)
 * - `/my_product/vendor/etc/display_frc_white_list.xml` (`mConfigMEMCDSRPackage type="4"`)
 *
 * The 11 stock entries collapse to 10 normalized package names after stripping the
 * `com.mobile.legends:UnityKillsMe` subprocess suffix. Used by the UI as a reference display
 * baseline; runtime hooks evaluate against live device ROM/RUS baselines so OTA/RUS updates
 * and regional/SoC differences are preserved automatically.
 */
object BuiltInGameGraphicsPackages {
    val GLOBAL_DEFAULT: Set<String> = sortedSetOf(
        "com.garena.game.kgtw",
        "com.levelinfinite.sgameGlobal",
        "com.levelinfinite.sgameGlobal.midaspay",
        "com.mobile.legends",
        "com.ngame.allstar.eu",
        "com.pubg.imobile",
        "com.pubg.krmobile",
        "com.rekoo.pubgm",
        "com.tencent.ig",
        "com.vng.pubgmobile",
    )

    val FI_GLOBAL_DEFAULT: Set<String> = GLOBAL_DEFAULT

    val SR_GLOBAL_DEFAULT: Set<String> = GLOBAL_DEFAULT

    val ALL_GLOBAL_DEFAULT: Set<String> = (FI_GLOBAL_DEFAULT + SR_GLOBAL_DEFAULT).toSortedSet()

    fun defaultBaseline(feature: GameGraphicsFeature): Set<String> = when (feature) {
        GameGraphicsFeature.FRAME_INTERPOLATION -> FI_GLOBAL_DEFAULT
        GameGraphicsFeature.SUPER_RESOLUTION -> SR_GLOBAL_DEFAULT
    }
}

enum class GamePackageNameValidationError {
    EMPTY,
    TOO_LONG,
    FORBIDDEN_DELIMITER,
    INVALID_FORMAT,
}

object GamePackageNameValidator {
    private val PACKAGE_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z_][a-zA-Z0-9_]*)+$")
    const val MAX_LENGTH: Int = 255

    fun normalize(raw: String): String = raw.trim()

    fun validate(raw: String): GamePackageNameValidationError? {
        val trimmed = normalize(raw)
        if (trimmed.isEmpty()) return GamePackageNameValidationError.EMPTY
        if (trimmed.length > MAX_LENGTH) return GamePackageNameValidationError.TOO_LONG
        if (trimmed.any { it == ',' || it == '=' || it == '[' || it == ']' }) {
            return GamePackageNameValidationError.FORBIDDEN_DELIMITER
        }
        if (!PACKAGE_REGEX.matches(trimmed)) return GamePackageNameValidationError.INVALID_FORMAT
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

enum class GameGraphicsFeature {
    FRAME_INTERPOLATION,
    SUPER_RESOLUTION,
}

enum class GameGraphicsPackageOrigin {
    USER_ADDED,
    BUILT_IN_ACTIVE,
    BUILT_IN_EXCLUDED,
    USER_EXCLUDED,
}

/**
 * Capability keys inside COSA's `iris_capability` JSON exchanged between COSA and OplusGames.
 * All flag values MUST be serialized as JSON strings (`"1"` / `"0"`), never unquoted ints:
 * OplusGames parses this JSON with Gson into `Map<String, Object>` and compares values against `"1"`,
 * so numeric JSON values decode as `Double(1.0)` and silently fail checks.
 */
object GameGraphicsCapabilityKeys {
    const val KEY_FUNCTION_MEMC = "FUNCTION_MEMC"
    const val KEY_IMEMC = "iMEMC"
    const val KEY_EMEMC = "eMEMC"

    const val KEY_FUNCTION_SR = "FUNCTION_SR"
    const val KEY_SR = "SR"

    const val KEY_FUNCTION_MEMC_SR = "FUNCTION_MEMC_SR"

    const val KEY_GAME_OFRC_10 = "GAME_OFRC_10"
    const val KEY_GAME_OFRC_20 = "GAME_OFRC_20"
    const val KEY_GAME_OFRC_AI_20 = "GAME_OFRC_AI_20"
    const val KEY_GAME_OFRC_LKMV = "GAME_OFRC_LKMV"

    const val KEY_GAME_DSR = "GAME_DSR"
    const val KEY_GAME_OSR_10 = "GAME_OSR_10"
    const val KEY_GAME_OSR_20 = "GAME_OSR_20"

    const val FLAG_ON = "1"
    const val FLAG_OFF = "0"

    val OFRC_KEYS: List<String> = listOf(
        KEY_GAME_OFRC_10,
        KEY_GAME_OFRC_20,
        KEY_GAME_OFRC_AI_20,
        KEY_GAME_OFRC_LKMV,
    )

    val SR_BACKEND_KEYS: List<String> = listOf(
        KEY_GAME_DSR,
        KEY_GAME_OSR_10,
        KEY_GAME_OSR_20,
    )
}

data class IrisCapabilityFlags(
    val stockFiEnabled: Boolean,
    val stockSrEnabled: Boolean,
    val hasStockOfrc: Boolean,
    val hasStockDsr: Boolean,
    val hasStockOsr: Boolean,
)

data class GameGraphicsWhitelistConfig(
    val mode: String = GameGraphicsWhitelistPolicy.MODE_DEFAULT,
    val fiAddList: Set<String> = emptySet(),
    val fiExcludeList: Set<String> = emptySet(),
    val srAddList: Set<String> = emptySet(),
    val srExcludeList: Set<String> = emptySet(),
) {
    val normalizedMode: String
        get() = GameGraphicsWhitelistPolicy.normalizeMode(mode)

    val isEnabled: Boolean
        get() = normalizedMode != GameGraphicsWhitelistPolicy.MODE_DEFAULT

    val isAllGamesMode: Boolean
        get() = normalizedMode == GameGraphicsWhitelistPolicy.MODE_ALL_GAMES

    fun addListFor(feature: GameGraphicsFeature): Set<String> = when (feature) {
        GameGraphicsFeature.FRAME_INTERPOLATION -> fiAddList
        GameGraphicsFeature.SUPER_RESOLUTION -> srAddList
    }

    fun excludeListFor(feature: GameGraphicsFeature): Set<String> = when (feature) {
        GameGraphicsFeature.FRAME_INTERPOLATION -> fiExcludeList
        GameGraphicsFeature.SUPER_RESOLUTION -> srExcludeList
    }

    fun isExplicitlyAdded(feature: GameGraphicsFeature, packageName: String?): Boolean =
        GameGraphicsWhitelistPolicy.isExplicitlyAdded(feature, packageName, this)

    fun isExplicitlyExcluded(feature: GameGraphicsFeature, packageName: String?): Boolean =
        GameGraphicsWhitelistPolicy.isExplicitlyExcluded(feature, packageName, this)

    fun effectiveDisplaySet(
        feature: GameGraphicsFeature,
        baseline: Collection<String> = BuiltInGameGraphicsPackages.defaultBaseline(feature),
    ): Set<String> = GameGraphicsWhitelistPolicy.resolveAllowedPackages(feature, baseline, this).toSortedSet()

    fun isFeatureEffective(
        feature: GameGraphicsFeature,
        packageName: String?,
        baseline: Collection<String> = BuiltInGameGraphicsPackages.defaultBaseline(feature),
        eligibleInAllGames: Boolean = GameGraphicsWhitelistPolicy.isEligibleForAllGames(packageName),
    ): Boolean = GameGraphicsWhitelistPolicy.isFeatureAllowed(
        feature = feature,
        packageName = packageName,
        romBaseline = baseline,
        config = this,
        eligibleInAllGames = eligibleInAllGames,
    )

    fun originFor(
        feature: GameGraphicsFeature,
        packageName: String?,
        baseline: Collection<String> = BuiltInGameGraphicsPackages.defaultBaseline(feature),
    ): GameGraphicsPackageOrigin? {
        val pkg = GameGraphicsWhitelistPolicy.normalizePackageName(packageName)
        if (pkg.isEmpty()) return null
        val addSet = addListFor(feature)
        val excludeSet = excludeListFor(feature)
        val isBuiltIn = baseline.contains(pkg)
        return when {
            isBuiltIn && pkg in excludeSet -> GameGraphicsPackageOrigin.BUILT_IN_EXCLUDED
            isBuiltIn -> GameGraphicsPackageOrigin.BUILT_IN_ACTIVE
            pkg in excludeSet -> GameGraphicsPackageOrigin.USER_EXCLUDED
            pkg in addSet -> GameGraphicsPackageOrigin.USER_ADDED
            else -> null
        }
    }

    fun enableFeature(
        feature: GameGraphicsFeature,
        rawPackage: String,
        baseline: Collection<String> = BuiltInGameGraphicsPackages.defaultBaseline(feature),
        eligibleInAllGames: Boolean = GameGraphicsWhitelistPolicy.isEligibleForAllGames(rawPackage),
    ): GameGraphicsWhitelistConfig {
        val pkg = GamePackageNameValidator.normalize(rawPackage)
        require(GamePackageNameValidator.isValid(pkg)) { "Invalid package name: $rawPackage" }
        val addSet = addListFor(feature)
        val excludeSet = excludeListFor(feature)
        if (normalizedMode == GameGraphicsWhitelistPolicy.MODE_ALL_GAMES) {
            return if (eligibleInAllGames || baseline.contains(pkg)) {
                withFeatureSets(feature, addSet.toSortedSet(), (excludeSet - pkg).toSortedSet())
            } else {
                withFeatureSets(feature, (addSet + pkg).toSortedSet(), (excludeSet - pkg).toSortedSet())
            }
        }
        return if (baseline.contains(pkg)) {
            withFeatureSets(feature, (addSet - pkg).toSortedSet(), (excludeSet - pkg).toSortedSet())
        } else {
            withFeatureSets(feature, (addSet + pkg).toSortedSet(), (excludeSet - pkg).toSortedSet())
        }
    }

    fun disableFeature(
        feature: GameGraphicsFeature,
        rawPackage: String,
        baseline: Collection<String> = BuiltInGameGraphicsPackages.defaultBaseline(feature),
        eligibleInAllGames: Boolean = GameGraphicsWhitelistPolicy.isEligibleForAllGames(rawPackage),
    ): GameGraphicsWhitelistConfig {
        val pkg = GamePackageNameValidator.normalize(rawPackage)
        if (pkg.isEmpty()) return this
        val addSet = addListFor(feature)
        val excludeSet = excludeListFor(feature)
        if (normalizedMode == GameGraphicsWhitelistPolicy.MODE_ALL_GAMES) {
            if (!eligibleInAllGames && !baseline.contains(pkg)) {
                return withFeatureSets(feature, (addSet - pkg).toSortedSet(), (excludeSet - pkg).toSortedSet())
            }
            val nextExclude = if (GamePackageNameValidator.isValid(pkg)) {
                (excludeSet + pkg).toSortedSet()
            } else {
                excludeSet.toSortedSet()
            }
            return withFeatureSets(feature, (addSet - pkg).toSortedSet(), nextExclude)
        }
        return if (baseline.contains(pkg)) {
            withFeatureSets(feature, (addSet - pkg).toSortedSet(), (excludeSet + pkg).toSortedSet())
        } else {
            withFeatureSets(feature, (addSet - pkg).toSortedSet(), (excludeSet - pkg).toSortedSet())
        }
    }

    fun excludeFeature(
        feature: GameGraphicsFeature,
        rawPackage: String,
    ): GameGraphicsWhitelistConfig {
        val pkg = GamePackageNameValidator.normalize(rawPackage)
        require(GamePackageNameValidator.isValid(pkg)) { "Invalid package name: $rawPackage" }
        return withFeatureSets(
            feature = feature,
            nextAdd = (addListFor(feature) - pkg).toSortedSet(),
            nextExclude = (excludeListFor(feature) + pkg).toSortedSet(),
        )
    }

    fun toggleFeature(
        feature: GameGraphicsFeature,
        rawPackage: String,
        baseline: Collection<String> = BuiltInGameGraphicsPackages.defaultBaseline(feature),
        eligibleInAllGames: Boolean = GameGraphicsWhitelistPolicy.isEligibleForAllGames(rawPackage),
    ): GameGraphicsWhitelistConfig {
        val pkg = GamePackageNameValidator.normalize(rawPackage)
        if (!GamePackageNameValidator.isValid(pkg)) return this
        return if (isFeatureEffective(feature, pkg, baseline, eligibleInAllGames)) {
            disableFeature(feature, pkg, baseline, eligibleInAllGames)
        } else {
            enableFeature(feature, pkg, baseline, eligibleInAllGames)
        }
    }

    fun enableBoth(
        rawPackage: String,
        fiBaseline: Collection<String> = BuiltInGameGraphicsPackages.FI_GLOBAL_DEFAULT,
        srBaseline: Collection<String> = BuiltInGameGraphicsPackages.SR_GLOBAL_DEFAULT,
        eligibleInAllGames: Boolean = GameGraphicsWhitelistPolicy.isEligibleForAllGames(rawPackage),
    ): GameGraphicsWhitelistConfig = this
        .enableFeature(GameGraphicsFeature.FRAME_INTERPOLATION, rawPackage, fiBaseline, eligibleInAllGames)
        .enableFeature(GameGraphicsFeature.SUPER_RESOLUTION, rawPackage, srBaseline, eligibleInAllGames)

    fun disableBoth(
        rawPackage: String,
        fiBaseline: Collection<String> = BuiltInGameGraphicsPackages.FI_GLOBAL_DEFAULT,
        srBaseline: Collection<String> = BuiltInGameGraphicsPackages.SR_GLOBAL_DEFAULT,
        eligibleInAllGames: Boolean = GameGraphicsWhitelistPolicy.isEligibleForAllGames(rawPackage),
    ): GameGraphicsWhitelistConfig = this
        .disableFeature(GameGraphicsFeature.FRAME_INTERPOLATION, rawPackage, fiBaseline, eligibleInAllGames)
        .disableFeature(GameGraphicsFeature.SUPER_RESOLUTION, rawPackage, srBaseline, eligibleInAllGames)

    fun toggleBoth(
        rawPackage: String,
        fiBaseline: Collection<String> = BuiltInGameGraphicsPackages.FI_GLOBAL_DEFAULT,
        srBaseline: Collection<String> = BuiltInGameGraphicsPackages.SR_GLOBAL_DEFAULT,
        eligibleInAllGames: Boolean = GameGraphicsWhitelistPolicy.isEligibleForAllGames(rawPackage),
    ): GameGraphicsWhitelistConfig {
        val pkg = GamePackageNameValidator.normalize(rawPackage)
        if (!GamePackageNameValidator.isValid(pkg)) return this
        val anyActive =
            isFeatureEffective(GameGraphicsFeature.FRAME_INTERPOLATION, pkg, fiBaseline, eligibleInAllGames) ||
                isFeatureEffective(GameGraphicsFeature.SUPER_RESOLUTION, pkg, srBaseline, eligibleInAllGames)
        return if (anyActive) {
            disableBoth(pkg, fiBaseline, srBaseline, eligibleInAllGames)
        } else {
            enableBoth(pkg, fiBaseline, srBaseline, eligibleInAllGames)
        }
    }

    fun resetCustomizations(resetMode: Boolean = false): GameGraphicsWhitelistConfig = copy(
        mode = if (resetMode) GameGraphicsWhitelistPolicy.MODE_DEFAULT else normalizedMode,
        fiAddList = emptySet(),
        fiExcludeList = emptySet(),
        srAddList = emptySet(),
        srExcludeList = emptySet(),
    )

    fun hasCustomRules(): Boolean =
        fiAddList.isNotEmpty() ||
            fiExcludeList.isNotEmpty() ||
            srAddList.isNotEmpty() ||
            srExcludeList.isNotEmpty()

    fun allKnownPackages(
        installedPackages: Collection<String> = emptyList(),
        fiBaseline: Collection<String> = BuiltInGameGraphicsPackages.FI_GLOBAL_DEFAULT,
        srBaseline: Collection<String> = BuiltInGameGraphicsPackages.SR_GLOBAL_DEFAULT,
    ): Set<String> = (
        installedPackages +
            fiBaseline +
            srBaseline +
            fiAddList +
            fiExcludeList +
            srAddList +
            srExcludeList
        ).toSortedSet()

    private fun withFeatureSets(
        feature: GameGraphicsFeature,
        nextAdd: Set<String>,
        nextExclude: Set<String>,
    ): GameGraphicsWhitelistConfig = when (feature) {
        GameGraphicsFeature.FRAME_INTERPOLATION -> copy(fiAddList = nextAdd, fiExcludeList = nextExclude)
        GameGraphicsFeature.SUPER_RESOLUTION -> copy(srAddList = nextAdd, srExcludeList = nextExclude)
    }
}

object GameGraphicsWhitelistPolicy {
    const val PACKAGE_ANDROID = "android"
    const val PACKAGE_GAMES = "com.oplus.games"
    const val PACKAGE_COSA = "com.oplus.cosa"

    /**
     * Hooked processes receiving live `YukiHookDataChannel` updates.
     * `com.oplus.colorx` needs no Xposed hook (native ColorX libraries are loaded into game
     * processes via `system_server`'s `GameColorx.getColorxLayerPath`).
     */
    val SYNC_TARGET_PACKAGES: List<String> = listOf(
        PACKAGE_ANDROID,
        PACKAGE_GAMES,
        PACKAGE_COSA,
    )

    /**
     * Restartable app scopes for `ScopePageSpec.scopes`.
     * NEVER include `"android"` or `"system"` here (`RestartMenuUtils.restartScope` calls
     * `forceStopPackage` on each element and treats `scopes.first() == "system"` as system-only).
     */
    val RESTART_SCOPE_PACKAGES: Array<String> = arrayOf(
        PACKAGE_GAMES,
        PACKAGE_COSA,
    )

    const val KEY_MODE = "game_graphics_whitelist_mode"
    const val KEY_FI_ADD = "game_graphics_fi_add_list"
    const val KEY_FI_EXCLUDE = "game_graphics_fi_exclude_list"
    const val KEY_SR_ADD = "game_graphics_sr_add_list"
    const val KEY_SR_EXCLUDE = "game_graphics_sr_exclude_list"

    val ALL_PREF_KEYS: List<String> = listOf(
        KEY_MODE,
        KEY_FI_ADD,
        KEY_FI_EXCLUDE,
        KEY_SR_ADD,
        KEY_SR_EXCLUDE,
    )

    const val MODE_DEFAULT = "0"
    const val MODE_CUSTOM = "1"
    const val MODE_ALL_GAMES = "2"

    /**
     * System/OEM/infrastructure prefixes denied automatic eligibility under [MODE_ALL_GAMES] so
     * `system_server` never injects ColorX into SystemUI, Launcher, Settings, or vendor services.
     * Explicit entries in `fiAddList` / `srAddList` still override this guard if a user intentionally
     * adds a specific package.
     */
    private val ALL_GAMES_DENIED_PREFIXES: List<String> = listOf(
        "android.",
        "com.android.",
        "com.oplus.",
        "com.coloros.",
        "com.oppo.",
        "com.oneplus.",
        "com.realme.",
        "com.heytap.",
        "com.nearme.",
        "com.google.android.",
        "com.qualcomm.",
        "com.qti.",
        "vendor.qti.",
        "com.mediatek.",
        "com.luckyzyx.",
        "io.github.zechariah0825.",
        "org.lsposed.",
    )

    /**
     * Normalizes either a package name or a process name (stripping `:process` suffixes such as
     * `com.mobile.legends:UnityKillsMe` -> `com.mobile.legends`).
     */
    fun normalizePackageName(raw: String?): String =
        raw?.trim()?.substringBefore(':')?.trim().orEmpty()

    fun normalizeMode(raw: String?): String = when (raw?.trim()) {
        MODE_CUSTOM -> MODE_CUSTOM
        MODE_ALL_GAMES -> MODE_ALL_GAMES
        else -> MODE_DEFAULT
    }

    fun sanitized(config: GameGraphicsWhitelistConfig): GameGraphicsWhitelistConfig =
        GameGraphicsWhitelistConfig(
            mode = normalizeMode(config.mode),
            fiAddList = GamePackageNameValidator.sanitizePackages(config.fiAddList),
            fiExcludeList = GamePackageNameValidator.sanitizePackages(config.fiExcludeList),
            srAddList = GamePackageNameValidator.sanitizePackages(config.srAddList),
            srExcludeList = GamePackageNameValidator.sanitizePackages(config.srExcludeList),
        )

    /**
     * Returns `true` if [rawPackage] is eligible for automatic unlock in [MODE_ALL_GAMES].
     * Rejects empty/invalid names, `android` / `system` / `system_server`, and core system/OEM prefixes.
     */
    fun isEligibleForAllGames(rawPackage: String?): Boolean {
        val pkg = normalizePackageName(rawPackage)
        if (!GamePackageNameValidator.isValid(pkg)) return false
        val lower = pkg.lowercase(Locale.ROOT)
        return ALL_GAMES_DENIED_PREFIXES.none { lower.startsWith(it) }
    }

    fun isExplicitlyAdded(
        feature: GameGraphicsFeature,
        packageName: String?,
        config: GameGraphicsWhitelistConfig,
    ): Boolean {
        val pkg = normalizePackageName(packageName)
        if (pkg.isEmpty()) return false
        val excludes = GamePackageNameValidator.sanitizePackages(config.excludeListFor(feature))
        if (pkg in excludes) return false
        return pkg in GamePackageNameValidator.sanitizePackages(config.addListFor(feature))
    }

    fun isExplicitlyExcluded(
        feature: GameGraphicsFeature,
        packageName: String?,
        config: GameGraphicsWhitelistConfig,
    ): Boolean {
        val pkg = normalizePackageName(packageName)
        if (pkg.isEmpty()) return false
        return pkg in GamePackageNameValidator.sanitizePackages(config.excludeListFor(feature))
    }

    fun resolveAllowedPackages(
        feature: GameGraphicsFeature,
        romBaseline: Collection<String>,
        config: GameGraphicsWhitelistConfig,
    ): Set<String> {
        val base = LinkedHashSet<String>()
        for (raw in romBaseline) {
            val normalized = normalizePackageName(raw)
            if (normalized.isNotEmpty()) base.add(normalized)
        }
        return when (normalizeMode(config.mode)) {
            MODE_DEFAULT -> base
            MODE_CUSTOM, MODE_ALL_GAMES -> {
                base.addAll(GamePackageNameValidator.sanitizePackages(config.addListFor(feature)))
                base.removeAll(GamePackageNameValidator.sanitizePackages(config.excludeListFor(feature)))
                base
            }
            else -> base
        }
    }

    /**
     * Evaluates whether [feature] is enabled for [packageName] given a boolean stock baseline flag
     * (the primary entrypoint for `system_server`, COSA, and OplusGames hooks).
     *
     * Rules:
     * - [MODE_DEFAULT]: returns [stockEnabled] unchanged.
     * - [MODE_CUSTOM]: explicit exclude -> `false`; explicit add -> `true`; otherwise [stockEnabled].
     * - [MODE_ALL_GAMES]: explicit exclude -> `false`; explicit add -> `true`; [stockEnabled] -> `true`;
     *   otherwise [eligibleInAllGames] (defaults to [isEligibleForAllGames]).
     */
    fun isFeatureEnabled(
        feature: GameGraphicsFeature,
        packageName: String?,
        stockEnabled: Boolean,
        config: GameGraphicsWhitelistConfig,
        eligibleInAllGames: Boolean = isEligibleForAllGames(packageName),
    ): Boolean {
        val pkg = normalizePackageName(packageName)
        if (pkg.isEmpty()) return false
        return when (normalizeMode(config.mode)) {
            MODE_DEFAULT -> stockEnabled
            MODE_CUSTOM -> {
                val excludes = GamePackageNameValidator.sanitizePackages(config.excludeListFor(feature))
                if (pkg in excludes) return false
                val adds = GamePackageNameValidator.sanitizePackages(config.addListFor(feature))
                stockEnabled || pkg in adds
            }
            MODE_ALL_GAMES -> {
                val excludes = GamePackageNameValidator.sanitizePackages(config.excludeListFor(feature))
                if (pkg in excludes) return false
                val adds = GamePackageNameValidator.sanitizePackages(config.addListFor(feature))
                stockEnabled || pkg in adds || eligibleInAllGames
            }
            else -> stockEnabled
        }
    }

    fun isFrameInterpolationEnabled(
        packageName: String?,
        stockEnabled: Boolean,
        config: GameGraphicsWhitelistConfig,
        eligibleInAllGames: Boolean = isEligibleForAllGames(packageName),
    ): Boolean = isFeatureEnabled(
        feature = GameGraphicsFeature.FRAME_INTERPOLATION,
        packageName = packageName,
        stockEnabled = stockEnabled,
        config = config,
        eligibleInAllGames = eligibleInAllGames,
    )

    fun isSuperResolutionEnabled(
        packageName: String?,
        stockEnabled: Boolean,
        config: GameGraphicsWhitelistConfig,
        eligibleInAllGames: Boolean = isEligibleForAllGames(packageName),
    ): Boolean = isFeatureEnabled(
        feature = GameGraphicsFeature.SUPER_RESOLUTION,
        packageName = packageName,
        stockEnabled = stockEnabled,
        config = config,
        eligibleInAllGames = eligibleInAllGames,
    )

    fun isAnyFeatureEnabled(
        packageName: String?,
        stockFiEnabled: Boolean,
        stockSrEnabled: Boolean,
        config: GameGraphicsWhitelistConfig,
        eligibleInAllGames: Boolean = isEligibleForAllGames(packageName),
    ): Boolean = isFrameInterpolationEnabled(packageName, stockFiEnabled, config, eligibleInAllGames) ||
        isSuperResolutionEnabled(packageName, stockSrEnabled, config, eligibleInAllGames)

    fun isFeatureAllowed(
        feature: GameGraphicsFeature,
        packageName: String?,
        romBaseline: Collection<String>,
        config: GameGraphicsWhitelistConfig,
        eligibleInAllGames: Boolean = isEligibleForAllGames(packageName),
    ): Boolean {
        val pkg = normalizePackageName(packageName)
        if (pkg.isEmpty()) return false
        val stockEnabled = romBaseline.any { normalizePackageName(it) == pkg }
        return isFeatureEnabled(feature, pkg, stockEnabled, config, eligibleInAllGames)
    }

    fun isAnyFeatureAllowed(
        packageName: String?,
        fiBaseline: Collection<String>,
        srBaseline: Collection<String>,
        config: GameGraphicsWhitelistConfig,
        eligibleInAllGames: Boolean = isEligibleForAllGames(packageName),
    ): Boolean = isFeatureAllowed(
        feature = GameGraphicsFeature.FRAME_INTERPOLATION,
        packageName = packageName,
        romBaseline = fiBaseline,
        config = config,
        eligibleInAllGames = eligibleInAllGames,
    ) || isFeatureAllowed(
        feature = GameGraphicsFeature.SUPER_RESOLUTION,
        packageName = packageName,
        romBaseline = srBaseline,
        config = config,
        eligibleInAllGames = eligibleInAllGames,
    )

    fun parseIrisCapabilityFlags(rawJson: String?): IrisCapabilityFlags {
        val root = parseJsonObjectOrNull(rawJson) ?: return IrisCapabilityFlags(
            stockFiEnabled = false,
            stockSrEnabled = false,
            hasStockOfrc = false,
            hasStockDsr = false,
            hasStockOsr = false,
        )
        return extractIrisCapabilityFlags(root)
    }

    /**
     * Aligns COSA/OplusGames `iris_capability` JSON with [config] using strictly JSON string values
     * (`"1"` / `"0"`). Shared by both `com.oplus.cosa` and `com.oplus.games` hooks so capability
     * flags stay 100% consistent across processes.
     *
     * - In [MODE_DEFAULT], returns [rawJson] untouched.
     * - When FI is enabled: sets `FUNCTION_MEMC.iMEMC="1"`, `FUNCTION_MEMC.eMEMC="0"`, and sets
     *   `GAME_OFRC_10="1"` if no stock OFRC flag is already enabled.
     * - When SR is enabled: sets `FUNCTION_SR.SR="1"` (also fixing COSA's missing `GAME_DSR` ->
     *   `FUNCTION_SR.SR` promotion) and sets `GAME_DSR="1"` when [preferDsr] is true (falling back
     *   to `GAME_OSR_10="1"` when [preferDsr] is false and no OSR flag is already enabled).
     * - When both FI and SR are enabled: sets `FUNCTION_MEMC_SR="1"`.
     * - When a stock-enabled feature is excluded by policy: sets the corresponding keys to `"0"`.
     */
    fun patchIrisCapabilityJson(
        rawJson: String?,
        packageName: String?,
        config: GameGraphicsWhitelistConfig,
        preferDsr: Boolean = true,
        eligibleInAllGames: Boolean = isEligibleForAllGames(packageName),
    ): String {
        val original = rawJson.orEmpty()
        if (!config.isEnabled) return original
        val pkg = normalizePackageName(packageName)
        if (pkg.isEmpty()) return original

        val root = parseJsonObjectOrNull(original) ?: JSONObject()
        val flags = extractIrisCapabilityFlags(root)
        val fiOn = isFrameInterpolationEnabled(pkg, flags.stockFiEnabled, config, eligibleInAllGames)
        val srOn = isSuperResolutionEnabled(pkg, flags.stockSrEnabled, config, eligibleInAllGames)

        if (!fiOn && !srOn && !flags.stockFiEnabled && !flags.stockSrEnabled) {
            return original
        }

        if (fiOn) {
            val memcObj = root.optJSONObject(GameGraphicsCapabilityKeys.KEY_FUNCTION_MEMC)
                ?: JSONObject().also { root.put(GameGraphicsCapabilityKeys.KEY_FUNCTION_MEMC, it) }
            memcObj.put(GameGraphicsCapabilityKeys.KEY_IMEMC, GameGraphicsCapabilityKeys.FLAG_ON)
            memcObj.put(GameGraphicsCapabilityKeys.KEY_EMEMC, GameGraphicsCapabilityKeys.FLAG_OFF)
            if (!flags.hasStockOfrc) {
                root.put(GameGraphicsCapabilityKeys.KEY_GAME_OFRC_10, GameGraphicsCapabilityKeys.FLAG_ON)
            }
        } else if (flags.stockFiEnabled) {
            root.optJSONObject(GameGraphicsCapabilityKeys.KEY_FUNCTION_MEMC)
                ?.put(GameGraphicsCapabilityKeys.KEY_IMEMC, GameGraphicsCapabilityKeys.FLAG_OFF)
            for (key in GameGraphicsCapabilityKeys.OFRC_KEYS) {
                if (root.has(key)) {
                    root.put(key, GameGraphicsCapabilityKeys.FLAG_OFF)
                }
            }
        }

        if (srOn) {
            val srObj = root.optJSONObject(GameGraphicsCapabilityKeys.KEY_FUNCTION_SR)
                ?: JSONObject().also { root.put(GameGraphicsCapabilityKeys.KEY_FUNCTION_SR, it) }
            srObj.put(GameGraphicsCapabilityKeys.KEY_SR, GameGraphicsCapabilityKeys.FLAG_ON)
            if (preferDsr) {
                if (!flags.hasStockDsr) {
                    root.put(GameGraphicsCapabilityKeys.KEY_GAME_DSR, GameGraphicsCapabilityKeys.FLAG_ON)
                }
            } else if (!flags.hasStockOsr) {
                root.put(GameGraphicsCapabilityKeys.KEY_GAME_OSR_10, GameGraphicsCapabilityKeys.FLAG_ON)
            }
        } else if (flags.stockSrEnabled) {
            root.optJSONObject(GameGraphicsCapabilityKeys.KEY_FUNCTION_SR)
                ?.put(GameGraphicsCapabilityKeys.KEY_SR, GameGraphicsCapabilityKeys.FLAG_OFF)
            for (key in GameGraphicsCapabilityKeys.SR_BACKEND_KEYS) {
                if (root.has(key)) {
                    root.put(key, GameGraphicsCapabilityKeys.FLAG_OFF)
                }
            }
        }

        if (fiOn && srOn) {
            root.put(GameGraphicsCapabilityKeys.KEY_FUNCTION_MEMC_SR, GameGraphicsCapabilityKeys.FLAG_ON)
        } else if (root.has(GameGraphicsCapabilityKeys.KEY_FUNCTION_MEMC_SR)) {
            root.put(GameGraphicsCapabilityKeys.KEY_FUNCTION_MEMC_SR, GameGraphicsCapabilityKeys.FLAG_OFF)
        }

        return root.toString()
    }

    fun notifyPrefsValue(context: Context, key: String, value: Any) {
        for (target in SYNC_TARGET_PACKAGES) {
            context.sendPrefsValue(target, key, value)
        }
    }

    fun notifyPrefsKey(context: Context, key: String) {
        for (target in SYNC_TARGET_PACKAGES) {
            context.sendPrefsKey(target, key)
        }
    }

    private fun parseJsonObjectOrNull(rawJson: String?): JSONObject? {
        val trimmed = rawJson?.trim().orEmpty()
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null
        return runCatching { JSONObject(trimmed) }.getOrNull()
    }

    private fun isFlagOn(obj: JSONObject?, key: String): Boolean {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return false
        return obj.opt(key)?.toString() == GameGraphicsCapabilityKeys.FLAG_ON
    }

    private fun extractIrisCapabilityFlags(root: JSONObject): IrisCapabilityFlags {
        val memcObj = root.optJSONObject(GameGraphicsCapabilityKeys.KEY_FUNCTION_MEMC)
        val srObj = root.optJSONObject(GameGraphicsCapabilityKeys.KEY_FUNCTION_SR)
        val hasStockOfrc = GameGraphicsCapabilityKeys.OFRC_KEYS.any { isFlagOn(root, it) }
        val hasStockDsr = isFlagOn(root, GameGraphicsCapabilityKeys.KEY_GAME_DSR)
        val hasStockOsr = isFlagOn(root, GameGraphicsCapabilityKeys.KEY_GAME_OSR_10) ||
            isFlagOn(root, GameGraphicsCapabilityKeys.KEY_GAME_OSR_20)
        return IrisCapabilityFlags(
            stockFiEnabled = hasStockOfrc || isFlagOn(memcObj, GameGraphicsCapabilityKeys.KEY_IMEMC),
            stockSrEnabled = hasStockDsr || hasStockOsr || isFlagOn(srObj, GameGraphicsCapabilityKeys.KEY_SR),
            hasStockOfrc = hasStockOfrc,
            hasStockDsr = hasStockDsr,
            hasStockOsr = hasStockOsr,
        )
    }
}
