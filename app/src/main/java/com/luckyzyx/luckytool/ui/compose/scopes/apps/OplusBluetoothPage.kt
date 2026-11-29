package com.luckyzyx.luckytool.ui.compose.scopes.apps

import com.luckyzyx.luckytool.R
import com.luckyzyx.luckytool.hook.scopes.bluetooth.BluetoothLowLatencyPolicy
import com.luckyzyx.luckytool.hook.scopes.bluetooth.PackageNameValidator
import com.luckyzyx.luckytool.ui.compose.scopes.ScopePageSpec
import com.luckyzyx.luckytool.utils.ModulePrefs
import com.luckyzyx.luckytool.utils.arraySummaryLine
import com.luckyzyx.luckytool.utils.checkPackName
import com.luckyzyx.luckytool.utils.sendPrefsValue

/**
 * 蓝牙页：游戏低延迟音频白名单模式与子页入口。
 * 整页仅在装有 com.android.bluetooth 时出现（见 spec.isVisible）。
 */
object OplusBluetoothPage {

    val spec = ScopePageSpec(
        pageKey = "oplus_bluetooth",
        prefsName = ModulePrefs,
        packName = BluetoothLowLatencyPolicy.TARGET_PACKAGE,
        scopes = arrayOf(BluetoothLowLatencyPolicy.TARGET_PACKAGE),
        restartEnabled = true,
        isVisible = { checkPackName(BluetoothLowLatencyPolicy.TARGET_PACKAGE) },
    ) {
        val c = requireNotNull(context) { "ScopeScreen 未注入 Context" }
        val mode = BluetoothLowLatencyPolicy.normalizeMode(
            state.getString(
                BluetoothLowLatencyPolicy.KEY_MODE,
                BluetoothLowLatencyPolicy.MODE_DEFAULT,
            )
        )

        category(c.getString(R.string.bluetooth_low_latency_category))
        list(
            key = BluetoothLowLatencyPolicy.KEY_MODE,
            title = c.getString(R.string.bluetooth_low_latency_mode),
            entries = c.resources.getStringArray(R.array.bluetooth_low_latency_mode_entries),
            entryValues = arrayOf(
                BluetoothLowLatencyPolicy.MODE_DEFAULT,
                BluetoothLowLatencyPolicy.MODE_CUSTOM,
                BluetoothLowLatencyPolicy.MODE_ALL_APPS,
            ),
            default = BluetoothLowLatencyPolicy.MODE_DEFAULT,
            summary = arraySummaryLine(
                c.getString(R.string.current_mode) + ": %s",
                c.getString(R.string.bluetooth_low_latency_mode_tips),
            ),
            onChange = { value ->
                c.sendPrefsValue(
                    BluetoothLowLatencyPolicy.TARGET_PACKAGE,
                    BluetoothLowLatencyPolicy.KEY_MODE,
                    value,
                )
            },
        )
        if (mode != BluetoothLowLatencyPolicy.MODE_DEFAULT) {
            val dualAdd = PackageNameValidator.sanitizePackages(
                state.getStringSet(BluetoothLowLatencyPolicy.KEY_DUAL_MODE_ADD)
            )
            val dualDelete = PackageNameValidator.sanitizePackages(
                state.getStringSet(BluetoothLowLatencyPolicy.KEY_DUAL_MODE_DELETE)
            )
            val a2dpAccept = PackageNameValidator.sanitizePackages(
                state.getStringSet(BluetoothLowLatencyPolicy.KEY_A2DP_ACCEPT)
            )
            val a2dpReject = PackageNameValidator.sanitizePackages(
                state.getStringSet(BluetoothLowLatencyPolicy.KEY_A2DP_REJECT)
            )
            val addedCount = (dualAdd + a2dpAccept).size
            val excludedCount = (dualDelete + a2dpReject).size
            val summary = when {
                mode == BluetoothLowLatencyPolicy.MODE_ALL_APPS ->
                    c.getString(
                        R.string.bluetooth_low_latency_summary_all_apps,
                        excludedCount,
                    )

                addedCount == 0 && excludedCount == 0 ->
                    c.getString(R.string.bluetooth_low_latency_summary_default_rules)

                else ->
                    c.getString(
                        R.string.bluetooth_low_latency_summary_counts,
                        addedCount,
                        excludedCount,
                    )
            }
            page(
                title = c.getString(R.string.bluetooth_low_latency_whitelist),
                target = "bluetooth_low_latency",
                summary = summary,
            )
        }
        click(
            title = c.getString(R.string.bluetooth_low_latency_info_title),
            summary = c.getString(R.string.bluetooth_low_latency_info_summary),
        )
    }
}
