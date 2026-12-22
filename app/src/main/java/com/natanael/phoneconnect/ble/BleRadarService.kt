package com.natanael.phoneconnect.ble

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.ParcelUuid
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.natanael.phoneconnect.MainActivity
import com.natanael.phoneconnect.R
import com.natanael.phoneconnect.data.DevicePrefs
import com.natanael.phoneconnect.ui.AlertFullScreenActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class DetectedDevice(
    val id: String,
    val name: String,
    val rawRssi: Int?,
    val smoothedRssi: Double?,
    val distanceMeters: Float?,
    val isSaved: Boolean,
    val isOnline: Boolean,
    val isOutOfRange: Boolean,
    val isSignalLost: Boolean,
    val isAcknowledged: Boolean,
    val lastSeenElapsedMs: Long?
)

data class RadarUiState(
    val isRunning: Boolean = false,
    val isAdvertising: Boolean = false,
    val isScanning: Boolean = false,
    val isBluetoothEnabled: Boolean = false,
    val isAlertRinging: Boolean = false,
    val activeAlertDeviceId: String? = null,
    val activeAlertDeviceName: String? = null,
    val activeAlertDistance: Float? = null,
    val activeAlertReason: String? = null,
    val myDeviceId: String = "",
    val myDeviceName: String = "",
    val thresholdMeters: Float = DevicePrefs.DEFAULT_THRESHOLD_METERS,
    val devices: List<DetectedDevice> = emptyList(),
    val statusMessage: String = "Siap memantau",
    val errorMessage: String? = null
)

class BleRadarService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var prefs: DevicePrefs
    private lateinit var alertManager: AlertManager
    private lateinit var notificationManager: NotificationManager

    private var bluetoothAdapter: BluetoothAdapter? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var scanner: BluetoothLeScanner? = null

    private var isAdvertisingActive = false
    private var isScanningActive = false
    private var watchdogJob: Job? = null

    private class PeerRuntime(
        val id: String,
        var name: String,
        var txPowerAt1m: Int,
        val filter: RssiFilter = RssiFilter(),
        val tracker: DistanceAlertTracker = DistanceAlertTracker(),
        var rawRssi: Int? = null,
        var smoothedRssi: Double? = null,
        var distanceMeters: Float? = null,
        var lastSeenElapsedMs: Long? = null,
        var seenInSession: Boolean = false
    )

    private val peers = ConcurrentHashMap<String, PeerRuntime>()

    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
            when (state) {
                BluetoothAdapter.STATE_ON -> {
                    _state.update { it.copy(isBluetoothEnabled = true, errorMessage = null) }
                    if (_state.value.isRunning) {
                        startBleOperations()
                    }
                }
                BluetoothAdapter.STATE_OFF, BluetoothAdapter.STATE_TURNING_OFF -> {
                    stopBleOperations()
                    _state.update {
                        it.copy(
                            isBluetoothEnabled = false,
                            isAdvertising = false,
                            isScanning = false,
                            statusMessage = "Bluetooth mati — aktifkan untuk melanjutkan radar"
                        )
                    }
                    updateRadarNotification("Bluetooth mati — pemantauan dijeda")
                }
            }
        }
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            isAdvertisingActive = true
            _state.update { it.copy(isAdvertising = true, errorMessage = null) }
            publishUiState()
        }

        override fun onStartFailure(errorCode: Int) {
            isAdvertisingActive = false
            val reason = when (errorCode) {
                ADVERTISE_FAILED_DATA_TOO_LARGE -> "Paket iklan BLE terlalu besar"
                ADVERTISE_FAILED_TOO_MANY_ADVERTISERS -> "Slot advertiser BLE penuh"
                ADVERTISE_FAILED_FEATURE_UNSUPPORTED -> "HP tidak mendukung BLE advertising"
                ADVERTISE_FAILED_INTERNAL_ERROR -> "Error internal Bluetooth advertiser"
                else -> "Advertising gagal (kode $errorCode)"
            }
            _state.update { it.copy(isAdvertising = false, errorMessage = reason) }
            publishUiState()
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult?) {
            if (result != null) handleScanResult(result)
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>?) {
            results?.forEach { handleScanResult(it) }
        }

        override fun onScanFailed(errorCode: Int) {
            isScanningActive = false
            val reason = when (errorCode) {
                SCAN_FAILED_APPLICATION_REGISTRATION_FAILED -> "Registrasi scan BLE gagal"
                SCAN_FAILED_FEATURE_UNSUPPORTED -> "HP tidak mendukung BLE scanning"
                SCAN_FAILED_INTERNAL_ERROR -> "Error internal BLE scanner"
                else -> "Scan BLE gagal (kode $errorCode)"
            }
            _state.update { it.copy(isScanning = false, errorMessage = reason) }
            publishUiState()
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = DevicePrefs(this)
        alertManager = AlertManager(this)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val btManager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        bluetoothAdapter = btManager?.adapter

        createNotificationChannels()
        registerBluetoothReceiver()

        seedSavedPeers()
        _state.update {
            it.copy(
                myDeviceId = prefs.myDeviceId,
                myDeviceName = prefs.myDeviceName,
                thresholdMeters = prefs.thresholdMeters,
                isBluetoothEnabled = bluetoothAdapter?.isEnabled == true
            )
        }
        publishUiState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_RADAR -> startRadar()
            ACTION_STOP_RADAR -> stopRadar()
            ACTION_TEST_ALERT -> triggerTestAlert()
            ACTION_ACK_ALERT -> acknowledgeAndStopAlert()
            ACTION_KEEP_RINGING -> keepAlertRingingInBackground()
            ACTION_REFRESH_PREFS -> refreshFromPrefs()
            else -> {
                if (_state.value.isRunning) {
                    ensureForeground("Radar Phone Connect aktif")
                } else {
                    refreshFromPrefs()
                }
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopWatchdog()
        stopBleOperations()
        alertManager.stopAlert()
        runCatching { unregisterReceiver(bluetoothReceiver) }
        serviceScope.cancel()
        _state.update {
            it.copy(
                isRunning = false,
                isAdvertising = false,
                isScanning = false,
                isAlertRinging = false
            )
        }
        super.onDestroy()
    }

    private fun startRadar() {
        if (!hasRequiredBlePermissions()) {
            _state.update {
                it.copy(
                    isRunning = false,
                    errorMessage = "Izin Bluetooth belum diberikan",
                    statusMessage = "Berikan izin Bluetooth untuk mulai"
                )
            }
            stopSelf()
            return
        }

        ensureForeground("Memantau jarak HP sekitar...")
        seedSavedPeers()

        val btEnabled = bluetoothAdapter?.isEnabled == true
        _state.update {
            it.copy(
                isRunning = true,
                isBluetoothEnabled = btEnabled,
                myDeviceId = prefs.myDeviceId,
                myDeviceName = prefs.myDeviceName,
                thresholdMeters = prefs.thresholdMeters,
                errorMessage = null,
                statusMessage = if (btEnabled) "Radar aktif (advertise + scan)" else "Menunggu Bluetooth diaktifkan"
            )
        }

        if (btEnabled) {
            startBleOperations()
        }
        startWatchdog()
        publishUiState()
    }

    private fun stopRadar() {
        stopWatchdog()
        stopBleOperations()
        alertManager.stopAlert()
        notificationManager.cancel(NOTIF_ID_ALERT)
        peers.values.forEach { it.tracker.reset() }

        _state.update {
            it.copy(
                isRunning = false,
                isAdvertising = false,
                isScanning = false,
                isAlertRinging = false,
                activeAlertDeviceId = null,
                activeAlertDeviceName = null,
                activeAlertDistance = null,
                activeAlertReason = null,
                statusMessage = "Radar dihentikan",
                errorMessage = null
            )
        }
        publishUiState()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun refreshFromPrefs() {
        val currentSaved = prefs.getSavedDevices().associateBy { it.id }
        // Tambahkan perangkat tersimpan baru
        currentSaved.forEach { (id, saved) ->
            val existing = peers[id]
            if (existing == null) {
                peers[id] = PeerRuntime(id = id, name = saved.name, txPowerAt1m = prefs.txPowerAt1m)
            } else {
                existing.name = saved.name
            }
        }
        // Bersihkan perangkat yang tidak tersimpan dan sudah offline lama
        val now = SystemClock.elapsedRealtime()
        peers.entries.removeIf { (id, peer) ->
            !currentSaved.containsKey(id) &&
                (peer.lastSeenElapsedMs == null || now - (peer.lastSeenElapsedMs ?: 0L) > STALE_UNSAVED_MS)
        }

        val nameChanged = _state.value.myDeviceName != prefs.myDeviceName
        _state.update {
            it.copy(
                myDeviceId = prefs.myDeviceId,
                myDeviceName = prefs.myDeviceName,
                thresholdMeters = prefs.thresholdMeters
            )
        }

        // Restart advertising jika nama HP berubah saat radar berjalan
        if (nameChanged && _state.value.isRunning && bluetoothAdapter?.isEnabled == true) {
            stopAdvertising()
            startAdvertising()
        }
        publishUiState()
    }

    private fun seedSavedPeers() {
        prefs.getSavedDevices().forEach { saved ->
            if (!peers.containsKey(saved.id)) {
                peers[saved.id] = PeerRuntime(
                    id = saved.id,
                    name = saved.name,
                    txPowerAt1m = prefs.txPowerAt1m
                )
            }
        }
    }

    private fun startBleOperations() {
        startAdvertising()
        startScanning()
    }

    private fun stopBleOperations() {
        stopAdvertising()
        stopScanning()
    }

    @SuppressLint("MissingPermission")
    private fun startAdvertising() {
        if (isAdvertisingActive) return
        val adapter = bluetoothAdapter ?: return
        if (!adapter.isEnabled || !hasAdvertisePermission()) return

        advertiser = adapter.bluetoothLeAdvertiser
        if (advertiser == null) {
            _state.update { it.copy(errorMessage = "HP tidak mendukung BLE advertising") }
            return
        }

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(false)
            .setTimeout(0)
            .build()

        // Paket iklan utama (30 byte <= batas 31 byte BLE legacy):
        // Flags (3) + Service UUID 128-bit (18) + Manufacturer Data 0xFFFF: 4B ID + 1B txPower (9)
        val idBytes = hexToBytes(prefs.myDeviceId)
        val txByte = prefs.txPowerAt1m.coerceIn(-127, 0).toByte()
        val payload = ByteArray(idBytes.size + 1).apply {
            System.arraycopy(idBytes, 0, this, 0, idBytes.size)
            this[idBytes.size] = txByte
        }

        val advertiseData = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addServiceUuid(ParcelUuid(SERVICE_UUID))
            .addManufacturerData(MFG_ID_IDENTITY, payload)
            .build()

        // Scan response memuat nama HP (UTF-8 max 18 byte) agar tidak melebihi batas 31 byte
        val nameBytes = prefs.myDeviceName.toByteArray(StandardCharsets.UTF_8).let {
            if (it.size > 18) it.copyOf(18) else it
        }
        val scanResponse = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addManufacturerData(MFG_ID_NAME, nameBytes)
            .build()

        runCatching {
            advertiser?.startAdvertising(settings, advertiseData, scanResponse, advertiseCallback)
        }.onFailure { err ->
            _state.update { it.copy(errorMessage = "Gagal mulai advertise: ${err.message}") }
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopAdvertising() {
        if (!isAdvertisingActive) return
        runCatching {
            if (hasAdvertisePermission()) {
                advertiser?.stopAdvertising(advertiseCallback)
            }
        }
        isAdvertisingActive = false
        _state.update { it.copy(isAdvertising = false) }
    }

    @SuppressLint("MissingPermission")
    private fun startScanning() {
        if (isScanningActive) return
        val adapter = bluetoothAdapter ?: return
        if (!adapter.isEnabled || !hasScanPermission()) return

        scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            _state.update { it.copy(errorMessage = "HP tidak mendukung BLE scanning") }
            return
        }

        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(SERVICE_UUID))
            .build()

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setReportDelay(0L)
            .build()

        runCatching {
            scanner?.startScan(listOf(filter), settings, scanCallback)
            isScanningActive = true
            _state.update { it.copy(isScanning = true, statusMessage = "Radar aktif (advertise + scan)") }
        }.onFailure { err ->
            isScanningActive = false
            _state.update { it.copy(isScanning = false, errorMessage = "Gagal mulai scan: ${err.message}") }
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopScanning() {
        if (!isScanningActive) return
        runCatching {
            if (hasScanPermission()) {
                scanner?.stopScan(scanCallback)
            }
        }
        isScanningActive = false
        _state.update { it.copy(isScanning = false) }
    }

    private fun handleScanResult(result: ScanResult) {
        val record = result.scanRecord ?: return
        val identityBytes = record.getManufacturerSpecificData(MFG_ID_IDENTITY) ?: return
        if (identityBytes.size < 4) return

        val peerId = bytesToHex(identityBytes.copyOfRange(0, 4))
        if (peerId.equals(prefs.myDeviceId, ignoreCase = true)) return

        val txPower = if (identityBytes.size >= 5) {
            identityBytes[4].toInt().coerceIn(-85, -35)
        } else {
            prefs.txPowerAt1m
        }

        val advertisedName = record.getManufacturerSpecificData(MFG_ID_NAME)
            ?.toString(StandardCharsets.UTF_8)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        val savedName = prefs.getSavedDevices().firstOrNull { it.id == peerId }?.name
        val now = SystemClock.elapsedRealtime()

        val peer = peers.getOrPut(peerId) {
            PeerRuntime(
                id = peerId,
                name = savedName ?: advertisedName ?: "HP ${peerId.take(4)}",
                txPowerAt1m = txPower
            )
        }

        peer.txPowerAt1m = txPower
        if (savedName != null) {
            peer.name = savedName
        } else if (advertisedName != null) {
            peer.name = advertisedName
        }

        val rawRssi = result.rssi
        val smoothed = peer.filter.addSample(rawRssi)
        val distance = RssiFilter.estimateDistanceMeters(
            rssi = smoothed,
            txPowerAt1m = peer.txPowerAt1m,
            pathLossExponent = prefs.pathLossExponent
        )

        peer.rawRssi = rawRssi
        peer.smoothedRssi = smoothed
        peer.distanceMeters = distance
        peer.lastSeenElapsedMs = now
        peer.seenInSession = true

        // Evaluasi alarm hanya jika perangkat tersimpan & diaktifkan
        val isSavedEnabled = prefs.getSavedDevices().any { it.id == peerId && it.enabled }
        if (isSavedEnabled && peer.tracker.evaluate(distance, prefs.thresholdMeters)) {
            triggerAlert(
                deviceId = peer.id,
                deviceName = peer.name,
                distanceMeters = distance,
                reason = "Jarak terdeteksi %.1f m (batas %.0f m)".format(distance, prefs.thresholdMeters)
            )
        }

        publishUiState()
    }

    private fun startWatchdog() {
        if (watchdogJob?.isActive == true) return
        watchdogJob = serviceScope.launch {
            while (isActive) {
                delay(1_000L)
                val now = SystemClock.elapsedRealtime()
                val savedIds = prefs.getSavedDevices().filter { it.enabled }.map { it.id }.toSet()

                peers.values.forEach { peer ->
                    val lastSeen = peer.lastSeenElapsedMs
                    val elapsed = if (lastSeen != null) now - lastSeen else Long.MAX_VALUE

                    if (peer.id in savedIds && peer.seenInSession && elapsed > SIGNAL_LOST_TIMEOUT_MS) {
                        if (peer.tracker.markSignalLost()) {
                            triggerAlert(
                                deviceId = peer.id,
                                deviceName = peer.name,
                                distanceMeters = peer.distanceMeters ?: prefs.thresholdMeters,
                                reason = "Sinyal hilang (> ${SIGNAL_LOST_TIMEOUT_MS / 1000} dtk) — kemungkinan di luar jangkauan ~10 m"
                            )
                        }
                    }
                }

                // Bersihkan perangkat tidak tersimpan yang sudah tidak terdeteksi
                peers.entries.removeIf { (id, peer) ->
                    id !in savedIds &&
                        !prefs.isSaved(id) &&
                        (peer.lastSeenElapsedMs == null || now - (peer.lastSeenElapsedMs ?: 0L) > STALE_UNSAVED_MS)
                }

                publishUiState()
            }
        }
    }

    private fun stopWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = null
    }

    private fun triggerTestAlert() {
        ensureForeground("Uji alarm Phone Connect")
        triggerAlert(
            deviceId = "TEST",
            deviceName = "Uji Coba Alarm",
            distanceMeters = prefs.thresholdMeters + 2.5f,
            reason = "Simulasi peringatan melewati batas %.0f m".format(prefs.thresholdMeters)
        )
    }

    private fun triggerAlert(
        deviceId: String,
        deviceName: String,
        distanceMeters: Float,
        reason: String
    ) {
        alertManager.startAlert()

        _state.update {
            it.copy(
                isAlertRinging = true,
                activeAlertDeviceId = deviceId,
                activeAlertDeviceName = deviceName,
                activeAlertDistance = distanceMeters,
                activeAlertReason = reason
            )
        }

        val fullScreenIntent = buildAlertActivityIntent(deviceId, deviceName, distanceMeters, reason)
        val fullScreenPendingIntent = PendingIntent.getActivity(
            this,
            REQ_FULL_SCREEN,
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        showAlertNotification(
            deviceName = deviceName,
            reason = reason,
            fullScreenPendingIntent = fullScreenPendingIntent,
            useFullScreen = true
        )

        // Upayakan membuka layar penuh langsung juga bila sistem mengizinkan
        runCatching { startActivity(fullScreenIntent) }
        publishUiState()
    }

    private fun keepAlertRingingInBackground() {
        // Pastikan alarm tetap berbunyi walau layar peringatan sudah ditutup
        if (!alertManager.isRinging.value) {
            alertManager.startAlert()
        }
        val state = _state.value
        val name = state.activeAlertDeviceName ?: "Perangkat"
        val reason = state.activeAlertReason ?: "Alarm tetap dibunyikan di latar belakang"

        val reopenIntent = buildAlertActivityIntent(
            deviceId = state.activeAlertDeviceId ?: "",
            deviceName = name,
            distanceMeters = state.activeAlertDistance ?: prefs.thresholdMeters,
            reason = reason
        )
        val reopenPendingIntent = PendingIntent.getActivity(
            this,
            REQ_FULL_SCREEN,
            reopenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        showAlertNotification(
            deviceName = name,
            reason = "Alarm aktif di background — ketuk Matikan alarm untuk berhenti",
            fullScreenPendingIntent = reopenPendingIntent,
            useFullScreen = false
        )

        _state.update { it.copy(isAlertRinging = true) }
        publishUiState()
    }

    private fun acknowledgeAndStopAlert() {
        val activeId = _state.value.activeAlertDeviceId
        if (!activeId.isNullOrBlank() && activeId != "TEST") {
            peers[activeId]?.tracker?.acknowledge()
        }
        alertManager.stopAlert()
        notificationManager.cancel(NOTIF_ID_ALERT)

        _state.update {
            it.copy(
                isAlertRinging = false,
                activeAlertDeviceId = null,
                activeAlertDeviceName = null,
                activeAlertDistance = null,
                activeAlertReason = null
            )
        }
        publishUiState()

        // Jika layanan hanya dinyalakan untuk uji alarm (radar tidak aktif), matikan service
        if (!_state.value.isRunning) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun buildAlertActivityIntent(
        deviceId: String,
        deviceName: String,
        distanceMeters: Float,
        reason: String
    ): Intent = Intent(this, AlertFullScreenActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_CLEAR_TOP or
            Intent.FLAG_ACTIVITY_SINGLE_TOP
        putExtra(EXTRA_DEVICE_ID, deviceId)
        putExtra(EXTRA_DEVICE_NAME, deviceName)
        putExtra(EXTRA_DISTANCE_METERS, distanceMeters)
        putExtra(EXTRA_REASON, reason)
    }

    private fun showAlertNotification(
        deviceName: String,
        reason: String,
        fullScreenPendingIntent: PendingIntent,
        useFullScreen: Boolean
    ) {
        val stopIntent = Intent(this, BleRadarService::class.java).apply { action = ACTION_ACK_ALERT }
        val stopPendingIntent = PendingIntent.getService(
            this,
            REQ_STOP_ALARM,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ALERT)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("${getString(R.string.alert_title)} ($deviceName)")
            .setContentText(reason)
            .setStyle(NotificationCompat.BigTextStyle().bigText(reason))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(fullScreenPendingIntent)
            .addAction(0, getString(R.string.action_stop_alarm), stopPendingIntent)

        if (useFullScreen) {
            builder.setFullScreenIntent(fullScreenPendingIntent, true)
        } else {
            builder.setOnlyAlertOnce(true)
        }

        notificationManager.notify(NOTIF_ID_ALERT, builder.build())
    }

    private fun ensureForeground(contentText: String) {
        val notification = buildRadarNotification(contentText)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID_RADAR,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } else {
            startForeground(NOTIF_ID_RADAR, notification)
        }
    }

    private fun updateRadarNotification(contentText: String) {
        if (!_state.value.isRunning) return
        notificationManager.notify(NOTIF_ID_RADAR, buildRadarNotification(contentText))
    }

    private fun buildRadarNotification(contentText: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openAppPending = PendingIntent.getActivity(
            this,
            REQ_OPEN_APP,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, BleRadarService::class.java).apply { action = ACTION_STOP_RADAR }
        val stopPending = PendingIntent.getService(
            this,
            REQ_STOP_RADAR,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_RADAR)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("${getString(R.string.app_name)} • ${getString(R.string.app_subtitle)}")
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppPending)
            .addAction(0, getString(R.string.action_stop_radar), stopPending)
            .build()
    }

    private fun createNotificationChannels() {
        val radarChannel = NotificationChannel(
            CHANNEL_RADAR,
            getString(R.string.notif_channel_radar_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_radar_desc)
            setShowBadge(false)
        }

        val alertChannel = NotificationChannel(
            CHANNEL_ALERT,
            getString(R.string.notif_channel_alert_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = getString(R.string.notif_channel_alert_desc)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            enableVibration(false) // Getaran ditangani langsung oleh AlertManager
            setSound(null, null)   // Suara ditangani langsung oleh AlertManager (USAGE_ALARM)
            setBypassDnd(true)
        }

        notificationManager.createNotificationChannel(radarChannel)
        notificationManager.createNotificationChannel(alertChannel)
    }

    private fun registerBluetoothReceiver() {
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(bluetoothReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(bluetoothReceiver, filter)
        }
    }

    private fun publishUiState() {
        val now = SystemClock.elapsedRealtime()
        val savedMap = prefs.getSavedDevices().associateBy { it.id }

        val deviceList = peers.values.map { peer ->
            val lastSeen = peer.lastSeenElapsedMs
            val isOnline = lastSeen != null && (now - lastSeen) <= ONLINE_TIMEOUT_MS
            val isSignalLost = peer.id in savedMap && peer.seenInSession && !isOnline

            DetectedDevice(
                id = peer.id,
                name = savedMap[peer.id]?.name ?: peer.name,
                rawRssi = peer.rawRssi,
                smoothedRssi = peer.smoothedRssi,
                distanceMeters = peer.distanceMeters,
                isSaved = peer.id in savedMap,
                isOnline = isOnline,
                isOutOfRange = peer.tracker.isOutOfRange,
                isSignalLost = isSignalLost,
                isAcknowledged = peer.tracker.isAcknowledged,
                lastSeenElapsedMs = lastSeen
            )
        }.sortedWith(
            compareByDescending<DetectedDevice> { it.isSaved }
                .thenByDescending { it.isOnline }
                .thenBy { it.distanceMeters ?: Float.MAX_VALUE }
        )

        _state.update {
            it.copy(
                devices = deviceList,
                isAlertRinging = alertManager.isRinging.value,
                thresholdMeters = prefs.thresholdMeters,
                myDeviceId = prefs.myDeviceId,
                myDeviceName = prefs.myDeviceName
            )
        }
    }

    private fun hasScanPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, android.Manifest.permission.BLUETOOTH_SCAN) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        }

    private fun hasAdvertisePermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, android.Manifest.permission.BLUETOOTH_ADVERTISE) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    private fun hasRequiredBlePermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val scan = ContextCompat.checkSelfPermission(this, android.Manifest.permission.BLUETOOTH_SCAN) ==
                PackageManager.PERMISSION_GRANTED
            val adv = ContextCompat.checkSelfPermission(this, android.Manifest.permission.BLUETOOTH_ADVERTISE) ==
                PackageManager.PERMISSION_GRANTED
            val conn = ContextCompat.checkSelfPermission(this, android.Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
            scan && adv && conn
        } else {
            ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim().uppercase().padEnd(8, '0').take(8)
        return ByteArray(4) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    private fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02X".format(it) }

    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("7a5c0001-3e4f-4b9a-9c12-6e8b1234abcd")
        private const val MFG_ID_IDENTITY = 0xFFFF
        private const val MFG_ID_NAME = 0xFFFE

        private const val CHANNEL_RADAR = "phone_connect_radar"
        private const val CHANNEL_ALERT = "phone_connect_alert"
        private const val NOTIF_ID_RADAR = 1001
        private const val NOTIF_ID_ALERT = 1002

        private const val REQ_OPEN_APP = 10
        private const val REQ_STOP_RADAR = 11
        private const val REQ_FULL_SCREEN = 12
        private const val REQ_STOP_ALARM = 13

        private const val ONLINE_TIMEOUT_MS = 6_000L
        private const val SIGNAL_LOST_TIMEOUT_MS = 12_000L
        private const val STALE_UNSAVED_MS = 20_000L

        const val ACTION_START_RADAR = "com.natanael.phoneconnect.action.START_RADAR"
        const val ACTION_STOP_RADAR = "com.natanael.phoneconnect.action.STOP_RADAR"
        const val ACTION_TEST_ALERT = "com.natanael.phoneconnect.action.TEST_ALERT"
        const val ACTION_ACK_ALERT = "com.natanael.phoneconnect.action.ACK_ALERT"
        const val ACTION_KEEP_RINGING = "com.natanael.phoneconnect.action.KEEP_RINGING"
        const val ACTION_REFRESH_PREFS = "com.natanael.phoneconnect.action.REFRESH_PREFS"

        const val EXTRA_DEVICE_ID = "extra_device_id"
        const val EXTRA_DEVICE_NAME = "extra_device_name"
        const val EXTRA_DISTANCE_METERS = "extra_distance_meters"
        const val EXTRA_REASON = "extra_reason"

        private val _state = MutableStateFlow(RadarUiState())
        val state: StateFlow<RadarUiState> = _state.asStateFlow()

        fun sendAction(context: Context, action: String) {
            val intent = Intent(context, BleRadarService::class.java).apply { this.action = action }
            if (action == ACTION_START_RADAR || action == ACTION_TEST_ALERT) {
                ContextCompat.startForegroundService(context, intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
