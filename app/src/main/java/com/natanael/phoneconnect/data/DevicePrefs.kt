package com.natanael.phoneconnect.data

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

data class SavedDevice(
    val id: String,
    val name: String,
    val enabled: Boolean = true
)

class DevicePrefs(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var myDeviceId: String
        get() {
            val existing = prefs.getString(KEY_MY_DEVICE_ID, null)
            if (!existing.isNullOrBlank() && existing.length == 8) return existing
            val generated = generateHexId()
            prefs.edit().putString(KEY_MY_DEVICE_ID, generated).apply()
            return generated
        }
        private set(value) {
            prefs.edit().putString(KEY_MY_DEVICE_ID, value.uppercase()).apply()
        }

    var myDeviceName: String
        get() {
            val saved = prefs.getString(KEY_MY_DEVICE_NAME, null)
            if (!saved.isNullOrBlank()) return saved
            val defaultName = buildDefaultDeviceName()
            prefs.edit().putString(KEY_MY_DEVICE_NAME, defaultName).apply()
            return defaultName
        }
        set(value) {
            val clean = value.trim().ifBlank { buildDefaultDeviceName() }.take(MAX_NAME_LENGTH)
            prefs.edit().putString(KEY_MY_DEVICE_NAME, clean).apply()
        }

    var thresholdMeters: Float
        get() = prefs.getFloat(KEY_THRESHOLD_METERS, DEFAULT_THRESHOLD_METERS)
            .coerceIn(MIN_THRESHOLD_METERS, MAX_THRESHOLD_METERS)
        set(value) {
            prefs.edit()
                .putFloat(KEY_THRESHOLD_METERS, value.coerceIn(MIN_THRESHOLD_METERS, MAX_THRESHOLD_METERS))
                .apply()
        }

    var txPowerAt1m: Int
        get() = prefs.getInt(KEY_TX_POWER_1M, DEFAULT_TX_POWER_1M).coerceIn(-85, -35)
        set(value) {
            prefs.edit().putInt(KEY_TX_POWER_1M, value.coerceIn(-85, -35)).apply()
        }

    var pathLossExponent: Float
        get() = prefs.getFloat(KEY_PATH_LOSS_EXP, DEFAULT_PATH_LOSS_EXP).coerceIn(1.5f, 4.0f)
        set(value) {
            prefs.edit().putFloat(KEY_PATH_LOSS_EXP, value.coerceIn(1.5f, 4.0f)).apply()
        }

    fun getSavedDevices(): List<SavedDevice> {
        val raw = prefs.getString(KEY_SAVED_DEVICES, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim().uppercase()
                    if (id.isEmpty()) continue
                    val name = obj.optString("name").ifBlank { "HP $id" }
                    val enabled = obj.optBoolean("enabled", true)
                    add(SavedDevice(id = id, name = name, enabled = enabled))
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveDevices(devices: List<SavedDevice>) {
        val array = JSONArray()
        devices.forEach { device ->
            array.put(
                JSONObject().apply {
                    put("id", device.id.trim().uppercase())
                    put("name", device.name.trim().ifBlank { "HP ${device.id}" })
                    put("enabled", device.enabled)
                }
            )
        }
        prefs.edit().putString(KEY_SAVED_DEVICES, array.toString()).apply()
    }

    fun addOrUpdateDevice(id: String, name: String) {
        val normalizedId = id.trim().uppercase()
        if (normalizedId.isEmpty()) return
        val current = getSavedDevices().toMutableList()
        val index = current.indexOfFirst { it.id == normalizedId }
        val cleanName = name.trim().ifBlank { "HP $normalizedId" }.take(24)
        if (index >= 0) {
            current[index] = current[index].copy(name = cleanName, enabled = true)
        } else {
            current.add(SavedDevice(id = normalizedId, name = cleanName, enabled = true))
        }
        saveDevices(current)
    }

    fun removeDevice(id: String) {
        val normalizedId = id.trim().uppercase()
        val filtered = getSavedDevices().filterNot { it.id == normalizedId }
        saveDevices(filtered)
    }

    fun isSaved(id: String): Boolean {
        val normalizedId = id.trim().uppercase()
        return getSavedDevices().any { it.id == normalizedId }
    }

    private fun generateHexId(): String {
        val bytes = ByteArray(4)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString(separator = "") { "%02X".format(it) }
    }

    private fun buildDefaultDeviceName(): String {
        val model = (Build.MODEL ?: "Android").replace(Regex("\\s+"), " ").trim()
        return model.take(MAX_NAME_LENGTH).ifBlank { "PhoneConnect" }
    }

    companion object {
        private const val PREFS_NAME = "phone_connect_prefs"
        private const val KEY_MY_DEVICE_ID = "my_device_id"
        private const val KEY_MY_DEVICE_NAME = "my_device_name"
        private const val KEY_THRESHOLD_METERS = "threshold_meters"
        private const val KEY_TX_POWER_1M = "tx_power_1m"
        private const val KEY_PATH_LOSS_EXP = "path_loss_exp"
        private const val KEY_SAVED_DEVICES = "saved_devices"

        const val MAX_NAME_LENGTH = 18
        const val MIN_THRESHOLD_METERS = 1f
        const val MAX_THRESHOLD_METERS = 15f
        const val DEFAULT_THRESHOLD_METERS = 10f
        const val DEFAULT_TX_POWER_1M = -59
        const val DEFAULT_PATH_LOSS_EXP = 2.2f
    }
}
