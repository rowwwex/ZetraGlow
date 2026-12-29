package app.zetraglow

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private val Bg = Color(0xFF080D0B)
private val Panel = Color(0xFF121B16)
private val Mint = Color(0xFF9BE7B5)
private val Muted = Color(0xFF91A097)
private val HueColors = listOf(
    Color.Red, Color(0xFFFF8A00), Color.Yellow, Color.Green,
    Color.Cyan, Color.Blue, Color.Magenta, Color.Red
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ZetraGlowApp() }
    }
}

@Composable
private fun ZetraGlowApp() {
    val context = LocalContext.current
    val bluetoothManager = remember { context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager }
    val adapter = remember { bluetoothManager.adapter }
    var selectedHue by remember { mutableFloatStateOf(155f) }
    var saturation by remember { mutableFloatStateOf(0.55f) }
    var value by remember { mutableFloatStateOf(1f) }
    var brightness by remember { mutableFloatStateOf(1f) }
    var scanning by remember { mutableStateOf(false) }
    var devices by remember { mutableStateOf(listOf<BluetoothDevice>()) }
    var connectedName by remember { mutableStateOf<String?>(null) }
    var connectionStatus by remember { mutableStateOf("Не подключено") }
    var showDevices by remember { mutableStateOf(false) }
    var gatt by remember { mutableStateOf<BluetoothGatt?>(null) }
    var receiverRegistered by remember { mutableStateOf(false) }
    val selectedColor = remember(selectedHue, saturation, value) {
        Color(android.graphics.Color.HSVToColor(floatArrayOf(selectedHue, saturation, value)))
    }

    fun requiredPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) arrayOf(
            Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT
        ) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    fun hasBluetoothPermissions(): Boolean = requiredPermissions().all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    val scanCallback = remember {
        object : android.bluetooth.le.ScanCallback() {
            override fun onScanResult(callbackType: Int, result: android.bluetooth.le.ScanResult) {
                val device = result.device
                if (devices.none { it.address == device.address }) devices = devices + device
            }
            override fun onScanFailed(errorCode: Int) {
                scanning = false
                connectionStatus = "Ошибка поиска: $errorCode"
            }
        }
    }

    val classicReceiver = remember {
        object : BroadcastReceiver() {
            @Suppress("DEPRECATION")
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action != BluetoothDevice.ACTION_FOUND) return
                val device = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                } else {
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                } ?: return
                if (devices.none { it.address == device.address }) devices = devices + device
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result.values.all { it }) {
            devices = emptyList()
            connectionStatus = "Ищем BLE и Bluetooth-устройства…"
            showDevices = true
            scanning = true
            try {
                adapter?.bondedDevices?.let { paired -> devices = paired.toList() }
                if (!receiverRegistered) {
                    ContextCompat.registerReceiver(
                        context, classicReceiver, IntentFilter(BluetoothDevice.ACTION_FOUND),
                        ContextCompat.RECEIVER_EXPORTED
                    )
                    receiverRegistered = true
                }
                adapter?.startDiscovery()
                adapter?.bluetoothLeScanner?.startScan(scanCallback)
                    ?: run { if (devices.isEmpty()) connectionStatus = "BLE-сканер недоступен" }
            } catch (_: SecurityException) {
                scanning = false
                connectionStatus = "Нет разрешения Bluetooth"
            }
        } else connectionStatus = "Нет разрешения Bluetooth"
    }

    fun stopScan() {
        try {
            adapter?.bluetoothLeScanner?.stopScan(scanCallback)
            adapter?.cancelDiscovery()
        } catch (_: SecurityException) { }
        if (receiverRegistered) {
            try { context.unregisterReceiver(classicReceiver) } catch (_: IllegalArgumentException) { }
            receiverRegistered = false
        }
        scanning = false
    }

    fun beginDeviceSearch() {
        devices = emptyList()
        connectionStatus = "Ищем BLE и Bluetooth-устройства…"
        showDevices = true
        scanning = true
        try {
            adapter?.bondedDevices?.let { paired -> devices = paired.toList() }
            if (!receiverRegistered) {
                ContextCompat.registerReceiver(
                    context, classicReceiver, IntentFilter(BluetoothDevice.ACTION_FOUND),
                    ContextCompat.RECEIVER_EXPORTED
                )
                receiverRegistered = true
            }
            adapter?.startDiscovery()
            adapter?.bluetoothLeScanner?.startScan(scanCallback)
                ?: run { if (devices.isEmpty()) connectionStatus = "BLE-сканер недоступен" }
        } catch (_: SecurityException) {
            scanning = false
            connectionStatus = "Нет разрешения Bluetooth"
        }
    }

    fun startScan() {
        if (adapter == null) {
            connectionStatus = "На устройстве нет Bluetooth"
            return
        }
        if (!hasBluetoothPermissions()) {
            permissionLauncher.launch(requiredPermissions())
            return
        }
        if (!adapter.isEnabled) {
            connectionStatus = "Сначала включи Bluetooth телефона"
            return
        }
        beginDeviceSearch()
    }

    val gattCallback = remember {
        object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                    connectedName = try { g.device.name ?: g.device.address } catch (_: SecurityException) { "Устройство" }
                    connectionStatus = "Подключено · изучаем службы"
                    g.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    connectedName = null
                    connectionStatus = if (status == BluetoothGatt.GATT_SUCCESS) "Отключено" else "Ошибка соединения: $status"
                    g.close()
                }
            }
            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                connectionStatus = if (status == BluetoothGatt.GATT_SUCCESS)
                    "Подключено · найдено служб: ${g.services.size}"
                else "Подключено, но службы не прочитаны"
            }
        }
    }

    LaunchedEffect(scanning) {
        if (scanning) {
            delay(20_000)
            stopScan()
            if (devices.isEmpty()) connectionStatus = "Устройства не найдены. Проверь питание контроллера и режим сопряжения."
            else connectionStatus = "Найдено устройств: ${devices.size}"
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Mint, onBackground = Color(0xFFF0F5F1), onSurface = Color(0xFFF0F5F1))) {
        Surface(Modifier.fillMaxSize(), color = Bg) {
            Column(
                Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 22.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("ZetraGlow", fontSize = 30.sp, fontWeight = FontWeight.Bold)
                        Text("Свет под твоим контролем", color = Muted, fontSize = 14.sp)
                    }
                    Icon(Icons.Rounded.Bluetooth, contentDescription = "Bluetooth", tint = Mint, modifier = Modifier.size(28.dp))
                }
                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(26.dp)) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Lightbulb, contentDescription = null, tint = Mint, modifier = Modifier.size(28.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(connectedName ?: "Моя лента", fontWeight = FontWeight.Bold, fontSize = 19.sp)
                                Text(connectionStatus, color = Muted, fontSize = 12.sp)
                            }
                            Button(onClick = { startScan() }, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
                                Text(if (scanning) "Поиск…" else if (connectedName == null) "Найти" else "Сменить")
                            }
                        }
                        Box(Modifier.fillMaxWidth().height(100.dp).clip(RoundedCornerShape(18.dp)).background(if (connectedName != null) selectedColor.copy(alpha = brightness) else Color(0xFF27332C)))
                        Text("Палитра", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        HueWheel(selectedHue, onHueChange = { selectedHue = it })
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Насыщенность", modifier = Modifier.weight(1f), color = Muted)
                            Text("${(saturation * 100).toInt()}%", color = Mint)
                        }
                        Slider(value = saturation, onValueChange = { saturation = it })
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Яркость", modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            Text("${(brightness * 100).toInt()}%", color = Mint)
                        }
                        Slider(value = brightness, onValueChange = { brightness = it })
                        Text("Предпросмотр цвета работает локально. Отправка команд на ленту включится после определения её BLE-протокола.", color = Muted, fontSize = 11.sp)
                    }
                }
                Text("Эффекты", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf("Плавный", "Пульс", "Радуга").forEach {
                        Surface(color = Panel, shape = RoundedCornerShape(16.dp), modifier = Modifier.weight(1f)) {
                            Text(it, modifier = Modifier.padding(vertical = 17.dp), textAlign = TextAlign.Center, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                Text("Поиск поддерживает BLE и обычный Bluetooth. Протокол управления Camelion DSL-006 ещё нужно определить.", color = Color(0xFF718078), fontSize = 11.sp)
            }
        }
    }

    if (showDevices) {
        AlertDialog(
            onDismissRequest = { stopScan(); showDevices = false },
            title = { Text("Bluetooth-устройства") },
            text = {
                Column {
                    Text(connectionStatus, color = Muted, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    if (devices.isEmpty()) Text(if (scanning) "Ищем BLE и обычные Bluetooth-устройства…" else "Пока ничего не найдено")
                    LazyColumn(Modifier.heightIn(max = 280.dp)) {
                        items(devices) { device ->
                            TextButton(onClick = {
                                stopScan()
                                try {
                                    connectionStatus = "Подключаемся…"
                                    gatt?.close()
                                    gatt = device.connectGatt(context, false, gattCallback)
                                    showDevices = false
                                } catch (_: SecurityException) {
                                    connectionStatus = "Нет разрешения Bluetooth"
                                }
                            }, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.fillMaxWidth()) {
                                    Text(try { device.name ?: "Без имени" } catch (_: SecurityException) { "BLE-устройство" })
                                    Text(device.address, color = Muted, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { startScan() }) { Text("Повторить поиск") } },
            dismissButton = { TextButton(onClick = { stopScan(); showDevices = false }) { Text("Закрыть") } }
        )
    }
}

@Composable
private fun HueWheel(hue: Float, onHueChange: (Float) -> Unit) {
    val colors = remember { HueColors }
    Canvas(
        Modifier.size(220.dp).alignCenter()
            .pointerInput(Unit) {
                detectTapGestures { point ->
                    val dx = point.x - size.width / 2f
                    val dy = point.y - size.height / 2f
                    onHueChange(((Math.toDegrees(atan2(dy, dx).toDouble()) + 360.0 + 90.0) % 360.0).toFloat())
                }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    val dx = change.position.x - size.width / 2f
                    val dy = change.position.y - size.height / 2f
                    onHueChange(((Math.toDegrees(atan2(dy, dx).toDouble()) + 360.0 + 90.0) % 360.0).toFloat())
                }
            }
    ) {
        val stroke = size.minDimension * 0.13f
        drawCircle(brush = Brush.sweepGradient(colors), style = Stroke(width = stroke, cap = StrokeCap.Round))
        val angle = Math.toRadians((hue - 90f).toDouble())
        val radius = size.minDimension / 2f - stroke / 2f
        val center = Offset(size.width / 2f, size.height / 2f)
        val marker = Offset(center.x + cos(angle).toFloat() * radius, center.y + sin(angle).toFloat() * radius)
        drawCircle(Color.White, radius = stroke * 0.62f, center = marker)
        drawCircle(Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, 1f))), radius = stroke * 0.40f, center = marker)
    }
}

private fun Modifier.alignCenter() = this.wrapContentSize(Alignment.Center)
