package com.ymusicfree.ui.components

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/**
 * Активен ли сейчас Bluetooth-выход звука (наушники, колонка, слуховой аппарат,
 * BLE-трансляция). Нужно для компенсации задержки текста: на Bluetooth звук
 * приходит к слушателю с задержкой, и текст должен следовать за слышимым звуком.
 */
@Composable
fun rememberBluetoothAudioActive(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) {
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    var active by remember(manager) { mutableStateOf(manager?.hasBluetoothOutput() ?: false) }
    DisposableEffect(manager) {
        val audioManager = manager
        if (audioManager == null) {
            onDispose { }
        } else {
            val callback = object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                    active = audioManager.hasBluetoothOutput()
                }

                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                    active = audioManager.hasBluetoothOutput()
                }
            }
            audioManager.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
            // Подключение могло произойти между первым чтением и регистрацией.
            active = audioManager.hasBluetoothOutput()
            onDispose { audioManager.unregisterAudioDeviceCallback(callback) }
        }
    }
    return active
}

/** Есть ли среди выходных аудиоустройств хоть одно Bluetooth-устройство. */
private fun AudioManager.hasBluetoothOutput(): Boolean {
    val devices = runCatching { getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull() ?: return false
    return devices.any { device ->
        if (!device.isSink) return@any false
        when (device.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            -> true
            AudioDeviceInfo.TYPE_HEARING_AID -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_BLE_BROADCAST,
            -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            else -> false
        }
    }
}
