package com.luckyzyx.luckytool.hook.hookers

import com.highcapable.yukihookapi.hook.entity.YukiBaseHooker
import com.luckyzyx.luckytool.hook.scopes.bluetooth.BluetoothLowLatencyHook
import org.lsposed.lsparanoid.Obfuscate

@Obfuscate
object HookBluetooth : YukiBaseHooker() {
    override fun onHook() {
        //蓝牙低延迟游戏白名单
        loadHooker(BluetoothLowLatencyHook)
    }
}
