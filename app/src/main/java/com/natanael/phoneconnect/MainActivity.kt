package com.natanael.phoneconnect

import android.Manifest
import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.natanael.phoneconnect.ble.BleRadarService
import com.natanael.phoneconnect.data.DevicePrefs
import com.natanael.phoneconnect.ui.MainScreen

class MainActivity : ComponentActivity() {

    private lateinit var prefs: DevicePrefs
    private var bluetoothAdapter: BluetoothAdapter? = null
    private var txPowerState by mutableIntStateOf(DevicePrefs.DEFAULT_TX_POWER_1M)
    private var thresholdState by mutableStateOf(DevicePrefs.DEFAULT_THRESHOLD_METERS)
    private var myDeviceNameState by mutableStateOf("")
    private var bluetoothEnabledState by mutableStateOf(false)
    private var needsFullScreenIntentPermission by mutableStateOf(false)
    private var autoPromptedBluetooth = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val allBleGranted = hasRequiredBlePermissions()
        if (allBleGranted) {
            promptEnableBluetoothIfNeeded()
        }
        if (results.values.any { it }) {
            BleRadarService.sendAction(this, BleRadarService.ACTION_REFRESH_PREFS)
        }
    }

    private val enableBluetoothLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        bluetoothEnabledState = bluetoothAdapter?.isEnabled == true
        BleRadarService.sendAction(this, BleRadarService.ACTION_REFRESH_PREFS)
        if (bluetoothEnabledState && hasRequiredBlePermissions() && !BleRadarService.state.value.isRunning) {
            BleRadarService.sendAction(this, BleRadarService.ACTION_START_RADAR)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = DevicePrefs(this)
        txPowerState = prefs.txPowerAt1m
        thresholdState = prefs.thresholdMeters
        myDeviceNameState = prefs.myDeviceName

        val btManager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        bluetoothAdapter = btManager?.adapter
        bluetoothEnabledState = bluetoothAdapter?.isEnabled == true

        updateFullScreenIntentStatus()
        requestMissingPermissions()

        setContent {
            val radarState by BleRadarService.state.collectAsStateWithLifecycle()

            MaterialTheme(colorScheme = darkColorScheme()) {
                MainScreen(
                    uiState = radarState.copy(
                        myDeviceId = radarState.myDeviceId.ifBlank { prefs.myDeviceId },
                        myDeviceName = myDeviceNameState.ifBlank { prefs.myDeviceName },
                        thresholdMeters = thresholdState,
                        isBluetoothEnabled = if (radarState.isRunning) radarState.isBluetoothEnabled else bluetoothEnabledState
                    ),
                    txPowerAt1m = txPowerState,
                    needsFullScreenIntentPermission = needsFullScreenIntentPermission,
                    onToggleRadar = ::toggleRadar,
                    onEnableBluetooth = ::launchEnableBluetooth,
                    onTestAlert = ::triggerTestAlert,
                    onStopActiveAlert = {
                        BleRadarService.sendAction(this, BleRadarService.ACTION_ACK_ALERT)
                    },
                    onAddDevice = { id, name ->
                        prefs.addOrUpdateDevice(id, name)
                        BleRadarService.sendAction(this, BleRadarService.ACTION_REFRESH_PREFS)
                    },
                    onRemoveDevice = { id ->
                        prefs.removeDevice(id)
                        BleRadarService.sendAction(this, BleRadarService.ACTION_REFRESH_PREFS)
                    },
                    onThresholdChanged = { meters ->
                        thresholdState = meters
                        prefs.thresholdMeters = meters
                        BleRadarService.sendAction(this, BleRadarService.ACTION_REFRESH_PREFS)
                    },
                    onRenameMyDevice = { newName ->
                        prefs.myDeviceName = newName
                        myDeviceNameState = prefs.myDeviceName
                        BleRadarService.sendAction(this, BleRadarService.ACTION_REFRESH_PREFS)
                    },
                    onTxPowerChanged = { newTx ->
                        prefs.txPowerAt1m = newTx
                        txPowerState = newTx
                        BleRadarService.sendAction(this, BleRadarService.ACTION_REFRESH_PREFS)
                    },
                    onOpenFullScreenIntentSettings = ::openFullScreenIntentSettings
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        bluetoothEnabledState = bluetoothAdapter?.isEnabled == true
        updateFullScreenIntentStatus()
        if (hasRequiredBlePermissions() && !autoPromptedBluetooth) {
            autoPromptedBluetooth = true
            promptEnableBluetoothIfNeeded()
        }
    }

    private fun toggleRadar() {
        if (BleRadarService.state.value.isRunning) {
            BleRadarService.sendAction(this, BleRadarService.ACTION_STOP_RADAR)
            return
        }

        if (!hasRequiredBlePermissions()) {
            requestMissingPermissions()
            return
        }

        if (bluetoothAdapter?.isEnabled != true) {
            launchEnableBluetooth()
            return
        }

        BleRadarService.sendAction(this, BleRadarService.ACTION_START_RADAR)
    }

    private fun triggerTestAlert() {
        if (!hasRequiredBlePermissions()) {
            requestMissingPermissions()
            return
        }
        BleRadarService.sendAction(this, BleRadarService.ACTION_TEST_ALERT)
    }

    private fun requestMissingPermissions() {
        val required = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_ADVERTISE)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        val missing = required.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun hasRequiredBlePermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) ==
                PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_ADVERTISE) ==
                PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    private fun promptEnableBluetoothIfNeeded() {
        if (bluetoothAdapter?.isEnabled == false) {
            launchEnableBluetooth()
        }
    }

    private fun launchEnableBluetooth() {
        runCatching {
            val enableIntent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
            enableBluetoothLauncher.launch(enableIntent)
        }
    }

    private fun updateFullScreenIntentStatus() {
        needsFullScreenIntentPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val allowed = nm.canUseFullScreenIntent()
            !allowed
        } else {
            false
        }
    }

    private fun openFullScreenIntentSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                        Uri.parse("package:$packageName")
                    )
                )
            }
        }
    }
}
