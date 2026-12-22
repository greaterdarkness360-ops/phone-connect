package com.natanael.phoneconnect.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothDisabled
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.natanael.phoneconnect.ble.DetectedDevice
import com.natanael.phoneconnect.ble.RadarUiState
import com.natanael.phoneconnect.ble.RssiFilter
import com.natanael.phoneconnect.data.DevicePrefs
import kotlin.math.roundToInt

private val BgDeep = Color(0xFF0B1020)
private val CardSurface = Color(0xFF131B31)
private val CardSurfaceElevated = Color(0xFF1A2542)
private val AccentBlue = Color(0xFF3B82F6)
private val AccentCyan = Color(0xFF38BDF8)
private val AccentGreen = Color(0xFF22C55E)
private val AccentAmber = Color(0xFFF59E0B)
private val AccentRed = Color(0xFFEF4444)
private val TextPrimary = Color(0xFFF8FAFC)
private val TextSecondary = Color(0xFF94A3B8)

@Composable
fun MainScreen(
    uiState: RadarUiState,
    txPowerAt1m: Int,
    needsFullScreenIntentPermission: Boolean,
    onToggleRadar: () -> Unit,
    onEnableBluetooth: () -> Unit,
    onTestAlert: () -> Unit,
    onStopActiveAlert: () -> Unit,
    onAddDevice: (id: String, name: String) -> Unit,
    onRemoveDevice: (id: String) -> Unit,
    onThresholdChanged: (Float) -> Unit,
    onRenameMyDevice: (String) -> Unit,
    onTxPowerChanged: (Int) -> Unit,
    onOpenFullScreenIntentSettings: () -> Unit
) {
    var showAddDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showCalibrateDialog by remember { mutableStateOf(false) }
    var deviceToDelete by remember { mutableStateOf<DetectedDevice?>(null) }

    val savedDevices = remember(uiState.devices) { uiState.devices.filter { it.isSaved } }
    val nearbyUnsaved = remember(uiState.devices) { uiState.devices.filter { !it.isSaved } }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF101933), BgDeep, Color(0xFF070B16))
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header aplikasi
            item {
                AppHeader(
                    myDeviceName = uiState.myDeviceName,
                    myDeviceId = uiState.myDeviceId,
                    onRenameClick = { showRenameDialog = true }
                )
            }

            // Banner alarm aktif (ketika "Tetap bunyikan" dipilih)
            item {
                AnimatedVisibility(visible = uiState.isAlertRinging) {
                    ActiveAlarmBanner(
                        deviceName = uiState.activeAlertDeviceName ?: "Perangkat",
                        reason = uiState.activeAlertReason ?: "Alarm aktif di background",
                        onStopClick = onStopActiveAlert
                    )
                }
            }

            // Pengingat izin layar penuh khusus Android 14+
            if (needsFullScreenIntentPermission) {
                item {
                    FullScreenPermissionBanner(onClick = onOpenFullScreenIntentSettings)
                }
            }

            // Kartu kontrol radar utama
            item {
                RadarControlCard(
                    uiState = uiState,
                    onToggleRadar = onToggleRadar,
                    onEnableBluetooth = onEnableBluetooth,
                    onTestAlert = onTestAlert
                )
            }

            // Pengaturan batas jarak
            item {
                DistanceThresholdCard(
                    thresholdMeters = uiState.thresholdMeters,
                    txPowerAt1m = txPowerAt1m,
                    onThresholdChanged = onThresholdChanged,
                    onCalibrateClick = { showCalibrateDialog = true }
                )
            }

            // Daftar perangkat tersimpan / dipantau
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Perangkat Dipantau (${savedDevices.size})",
                        color = TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    TextButton(onClick = { showAddDialog = true }) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = AccentCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Tambah Manual",
                            color = AccentCyan,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            if (savedDevices.isEmpty()) {
                item {
                    EmptyDeviceHint(
                        message = "Belum ada HP yang dipantau. Nyalakan radar di 2 HP yang sama-sama menginstal Phone Connect, lalu tekan Tambah pada perangkat yang terdeteksi."
                    )
                }
            } else {
                items(savedDevices, key = { "saved_${it.id}" }) { device ->
                    DeviceCard(
                        device = device,
                        thresholdMeters = uiState.thresholdMeters,
                        onPrimaryAction = { deviceToDelete = device }
                    )
                }
            }

            // Daftar HP Phone Connect terdeteksi di sekitar
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Terdeteksi di Sekitar (${nearbyUnsaved.size})",
                        color = TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    if (uiState.isRunning && uiState.isScanning) {
                        Text(
                            text = "Memindai...",
                            color = AccentCyan,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            if (nearbyUnsaved.isEmpty()) {
                item {
                    EmptyDeviceHint(
                        message = if (uiState.isRunning) {
                            "Menunggu sinyal dari HP lain yang menjalankan Phone Connect..."
                        } else {
                            "Tekan \"Mulai Radar\" untuk mendeteksi HP Phone Connect di sekitar."
                        }
                    )
                }
            } else {
                items(nearbyUnsaved, key = { "nearby_${it.id}" }) { device ->
                    DeviceCard(
                        device = device,
                        thresholdMeters = uiState.thresholdMeters,
                        onPrimaryAction = { onAddDevice(device.id, device.name) }
                    )
                }
            }

            item {
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }

    if (showAddDialog) {
        AddDeviceDialog(
            onDismiss = { showAddDialog = false },
            onConfirm = { id, name ->
                onAddDevice(id, name)
                showAddDialog = false
            }
        )
    }

    if (showRenameDialog) {
        RenameDeviceDialog(
            currentName = uiState.myDeviceName,
            onDismiss = { showRenameDialog = false },
            onConfirm = { newName ->
                onRenameMyDevice(newName)
                showRenameDialog = false
            }
        )
    }

    if (showCalibrateDialog) {
        CalibrationDialog(
            currentTxPower = txPowerAt1m,
            onDismiss = { showCalibrateDialog = false },
            onConfirm = { newTx ->
                onTxPowerChanged(newTx)
                showCalibrateDialog = false
            }
        )
    }

    deviceToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { deviceToDelete = null },
            containerColor = CardSurfaceElevated,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
            title = { Text("Hapus Perangkat?") },
            text = {
                Text("Hapus \"${target.name}\" (${target.id}) dari daftar pantauan Phone Connect?")
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRemoveDevice(target.id)
                        deviceToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentRed)
                ) {
                    Text("Hapus", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { deviceToDelete = null }) {
                    Text("Batal", color = TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun AppHeader(
    myDeviceName: String,
    myDeviceId: String,
    onRenameClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Ikon kursor putih aplikasi
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        Brush.radialGradient(
                            colors = listOf(Color(0xFF23386E), Color(0xFF0E162B))
                        )
                    )
            ) {
                WhiteCursorIcon(modifier = Modifier.size(28.dp))
            }
            Column {
                Text(
                    text = "Phone Connect",
                    color = TextPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = "by Natanael",
                    color = AccentCyan,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // Badge ID perangkat ini + tombol ubah nama
        Surface(
            color = CardSurface,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, Color(0xFF253252)),
            modifier = Modifier.clickable(onClick = onRenameClick)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = myDeviceName.ifBlank { "HP Ini" },
                        color = TextPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "ID: ${myDeviceId.ifBlank { "--------" }}",
                        color = TextSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.Edit,
                    contentDescription = "Ubah nama HP",
                    tint = TextSecondary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

@Composable
private fun ActiveAlarmBanner(
    deviceName: String,
    reason: String,
    onStopClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF7F1D1D)),
        border = BorderStroke(1.dp, AccentRed)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.NotificationsActive,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(26.dp)
                )
                Column {
                    Text(
                        text = "Alarm Aktif: $deviceName",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                    Text(
                        text = reason,
                        color = Color(0xFFFECACA),
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Button(
                onClick = onStopClick,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = Color(0xFF7F1D1D)
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.VolumeOff,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("Matikan", fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun FullScreenPermissionBanner(onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF3B2806)),
        border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.6f))
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.NotificationsOff,
                contentDescription = null,
                tint = AccentAmber
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Aktifkan Izin Peringatan Layar Penuh",
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Ketuk di sini agar alarm bisa muncul penuh saat layar terkunci (Android 14+).",
                    color = Color(0xFFFDE68A),
                    fontSize = 11.sp
                )
            }
        }
    }
}

@Composable
private fun RadarControlCard(
    uiState: RadarUiState,
    onToggleRadar: () -> Unit,
    onEnableBluetooth: () -> Unit,
    onTestAlert: () -> Unit
) {
    val activeRadar = uiState.isRunning && uiState.isBluetoothEnabled
    val transition = rememberInfiniteTransition(label = "radarWave")
    val waveScale by transition.animateFloat(
        initialValue = 0.7f,
        targetValue = 1.45f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "waveScale"
    )
    val waveAlpha by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "waveAlpha"
    )

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        border = BorderStroke(
            width = 1.dp,
            color = if (activeRadar) AccentBlue.copy(alpha = 0.55f) else Color(0xFF222F4D)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Indikator radar animasi
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(92.dp)
            ) {
                if (activeRadar) {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .scale(waveScale)
                            .clip(CircleShape)
                            .background(AccentCyan.copy(alpha = waveAlpha))
                    )
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(
                            if (activeRadar) AccentBlue.copy(alpha = 0.22f)
                            else Color(0xFF1F2A44)
                        )
                ) {
                    Icon(
                        imageVector = if (uiState.isBluetoothEnabled) Icons.Rounded.Radar else Icons.Rounded.BluetoothDisabled,
                        contentDescription = null,
                        tint = when {
                            !uiState.isBluetoothEnabled -> AccentAmber
                            activeRadar -> AccentCyan
                            else -> TextSecondary
                        },
                        modifier = Modifier.size(34.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = uiState.statusMessage,
                color = TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Chip status Bluetooth, Advertise, Scan
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusPill(
                    label = if (uiState.isBluetoothEnabled) "BT Aktif" else "BT Mati",
                    color = if (uiState.isBluetoothEnabled) AccentGreen else AccentAmber
                )
                StatusPill(
                    label = "Advertise",
                    color = if (uiState.isAdvertising) AccentCyan else TextSecondary
                )
                StatusPill(
                    label = "Scan",
                    color = if (uiState.isScanning) AccentCyan else TextSecondary
                )
            }

            if (!uiState.errorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = uiState.errorMessage,
                    color = Color(0xFFFCA5A5),
                    fontSize = 12.sp
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            if (!uiState.isBluetoothEnabled) {
                Button(
                    onClick = onEnableBluetooth,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentAmber)
                ) {
                    Icon(Icons.Rounded.Bluetooth, contentDescription = null, tint = Color.Black)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Aktifkan Bluetooth", color = Color.Black, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onToggleRadar,
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (uiState.isRunning) AccentRed else AccentBlue
                    )
                ) {
                    Icon(
                        imageVector = if (uiState.isRunning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                        contentDescription = null
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (uiState.isRunning) "Hentikan" else "Mulai Radar",
                        fontWeight = FontWeight.Bold
                    )
                }

                OutlinedButton(
                    onClick = onTestAlert,
                    modifier = Modifier.height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, Color(0xFF334155))
                ) {
                    Icon(
                        imageVector = Icons.Rounded.NotificationsActive,
                        contentDescription = null,
                        tint = Color(0xFFFCA5A5),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Uji Alarm", color = TextPrimary, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun DistanceThresholdCard(
    thresholdMeters: Float,
    txPowerAt1m: Int,
    onThresholdChanged: (Float) -> Unit,
    onCalibrateClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        border = BorderStroke(1.dp, Color(0xFF222F4D))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = "Batas Jarak Alarm",
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Kalibrasi TxPower @1m: $txPowerAt1m dBm",
                        color = TextSecondary,
                        fontSize = 11.sp
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        color = AccentBlue.copy(alpha = 0.2f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = "${thresholdMeters.roundToInt()} m",
                            color = AccentCyan,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                    IconButton(onClick = onCalibrateClick) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "Kalibrasi RSSI",
                            tint = TextSecondary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Slider(
                value = thresholdMeters,
                onValueChange = { onThresholdChanged(it.roundToInt().toFloat()) },
                valueRange = DevicePrefs.MIN_THRESHOLD_METERS..DevicePrefs.MAX_THRESHOLD_METERS,
                steps = 13,
                colors = SliderDefaults.colors(
                    thumbColor = AccentCyan,
                    activeTrackColor = AccentBlue,
                    inactiveTrackColor = Color(0xFF253252)
                )
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(5f, 10f, 15f).forEach { preset ->
                    val selected = thresholdMeters.roundToInt() == preset.roundToInt()
                    FilterChip(
                        selected = selected,
                        onClick = { onThresholdChanged(preset) },
                        label = { Text("${preset.roundToInt()} meter") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = AccentBlue.copy(alpha = 0.3f),
                            selectedLabelColor = AccentCyan,
                            labelColor = TextSecondary
                        )
                    )
                }
            }

            Text(
                text = "Estimasi jarak memakai BLE RSSI (dapat berubah karena dinding, tas, atau orientasi HP).",
                color = TextSecondary,
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun DeviceCard(
    device: DetectedDevice,
    thresholdMeters: Float,
    onPrimaryAction: () -> Unit
) {
    val badgeColor = when {
        device.isAcknowledged && (device.isOutOfRange || device.isSignalLost) -> AccentAmber
        device.isSignalLost -> AccentRed
        device.isOutOfRange -> AccentRed
        device.isOnline -> AccentGreen
        else -> TextSecondary
    }
    val statusText = when {
        device.isAcknowledged && (device.isOutOfRange || device.isSignalLost) -> "Diakui (masih jauh)"
        device.isSignalLost -> "Sinyal Hilang"
        device.isOutOfRange -> "Di Luar Batas!"
        device.isOnline -> "Aman"
        else -> "Belum terlihat"
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        border = BorderStroke(
            width = 1.dp,
            color = if (device.isSaved && (device.isOutOfRange || device.isSignalLost) && !device.isAcknowledged) {
                AccentRed.copy(alpha = 0.8f)
            } else {
                Color(0xFF222F4D)
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(badgeColor.copy(alpha = 0.16f))
            ) {
                Icon(
                    imageVector = Icons.Rounded.Smartphone,
                    contentDescription = null,
                    tint = badgeColor
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = device.name,
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "ID: ${device.id}",
                    color = TextSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (device.distanceMeters != null && device.isOnline) {
                        val distText = "%.1f m".format(device.distanceMeters)
                        val rssiText = device.smoothedRssi?.roundToInt()?.let { "$it dBm" } ?: ""
                        val quality = device.smoothedRssi?.let { RssiFilter.signalLabel(it) } ?: ""
                        Text(
                            text = "$distText • $rssiText ($quality)",
                            color = if (device.distanceMeters > thresholdMeters) AccentRed else AccentCyan,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    } else {
                        StatusPill(label = statusText, color = badgeColor)
                    }
                }
                if (device.isOnline && device.isSaved) {
                    Spacer(modifier = Modifier.height(4.dp))
                    StatusPill(label = statusText, color = badgeColor)
                }
            }

            if (device.isSaved) {
                IconButton(onClick = onPrimaryAction) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Hapus perangkat",
                        tint = AccentRed.copy(alpha = 0.85f)
                    )
                }
            } else {
                Button(
                    onClick = onPrimaryAction,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Tambah", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun StatusPill(label: String, color: Color) {
    Surface(
        color = color.copy(alpha = 0.16f),
        shape = RoundedCornerShape(999.dp)
    ) {
        Text(
            text = label,
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun EmptyDeviceHint(message: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = CardSurface.copy(alpha = 0.65f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, Color(0xFF1D2944))
    ) {
        Text(
            text = message,
            color = TextSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            modifier = Modifier.padding(14.dp)
        )
    }
}

@Composable
private fun AddDeviceDialog(
    onDismiss: () -> Unit,
    onConfirm: (id: String, name: String) -> Unit
) {
    var idInput by remember { mutableStateOf("") }
    var nameInput by remember { mutableStateOf("") }
    val normalizedId = idInput.trim().uppercase().filter { it in '0'..'9' || it in 'A'..'F' }.take(8)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardSurfaceElevated,
        titleContentColor = TextPrimary,
        textContentColor = TextSecondary,
        title = { Text("Tambah Perangkat Manual") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Masukkan 8 karakter ID yang tampil di pojok kanan atas aplikasi Phone Connect pada HP pasangan.",
                    fontSize = 12.sp
                )
                OutlinedTextField(
                    value = normalizedId,
                    onValueChange = { idInput = it },
                    label = { Text("ID Perangkat (8 hex)") },
                    placeholder = { Text("Contoh: A1B2C3D4") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        focusedBorderColor = AccentCyan,
                        unfocusedBorderColor = Color(0xFF334155)
                    )
                )
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it.take(24) },
                    label = { Text("Nama Panggilan") },
                    placeholder = { Text("Contoh: HP Natanael 2") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        focusedBorderColor = AccentCyan,
                        unfocusedBorderColor = Color(0xFF334155)
                    )
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(normalizedId, nameInput.ifBlank { "HP $normalizedId" }) },
                enabled = normalizedId.length == 8,
                colors = ButtonDefaults.buttonColors(containerColor = AccentBlue)
            ) {
                Text("Simpan", color = Color.White)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Batal", color = TextSecondary)
            }
        }
    )
}

@Composable
private fun RenameDeviceDialog(
    currentName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var nameInput by remember { mutableStateOf(currentName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardSurfaceElevated,
        titleContentColor = TextPrimary,
        textContentColor = TextSecondary,
        title = { Text("Ubah Nama HP Ini") },
        text = {
            OutlinedTextField(
                value = nameInput,
                onValueChange = { nameInput = it.take(DevicePrefs.MAX_NAME_LENGTH) },
                label = { Text("Nama yang disiarkan BLE") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                    focusedBorderColor = AccentCyan,
                    unfocusedBorderColor = Color(0xFF334155)
                )
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(nameInput) },
                enabled = nameInput.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = AccentBlue)
            ) {
                Text("Simpan", color = Color.White)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Batal", color = TextSecondary)
            }
        }
    )
}

@Composable
private fun CalibrationDialog(
    currentTxPower: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    var txValue by remember { mutableIntStateOf(currentTxPower) }
    var sliderVal by remember { mutableFloatStateOf(currentTxPower.toFloat()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardSurfaceElevated,
        titleContentColor = TextPrimary,
        textContentColor = TextSecondary,
        title = { Text("Kalibrasi Sinyal (TxPower @1m)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Letakkan 2 HP berjarak 1 meter, lalu sesuaikan nilai dengan rata-rata RSSI yang terbaca. Default: -59 dBm.",
                    fontSize = 12.sp
                )
                Text(
                    text = "$txValue dBm",
                    color = AccentCyan,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Slider(
                    value = sliderVal,
                    onValueChange = {
                        sliderVal = it
                        txValue = it.roundToInt()
                    },
                    valueRange = -85f..-35f,
                    colors = SliderDefaults.colors(
                        thumbColor = AccentCyan,
                        activeTrackColor = AccentBlue
                    )
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(txValue) },
                colors = ButtonDefaults.buttonColors(containerColor = AccentBlue)
            ) {
                Text("Terapkan", color = Color.White)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Batal", color = TextSecondary)
            }
        }
    )
}

@Composable
fun WhiteCursorIcon(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.18f, h * 0.10f)
            lineTo(w * 0.18f, h * 0.84f)
            lineTo(w * 0.40f, h * 0.66f)
            lineTo(w * 0.54f, h * 0.92f)
            lineTo(w * 0.67f, h * 0.86f)
            lineTo(w * 0.53f, h * 0.60f)
            lineTo(w * 0.82f, h * 0.58f)
            close()
        }
        drawPath(path = path, color = Color.White)
    }
}
