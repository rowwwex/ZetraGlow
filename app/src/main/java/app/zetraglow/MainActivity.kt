package app.zetraglow

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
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
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

private val Bg = Color(0xFF080D0B)
private val Panel = Color(0xFF121B16)
private val Mint = Color(0xFF9BE7B5)
private val Muted = Color(0xFF91A097)
private val HueColors = listOf(Color.Red, Color(0xFFFF8A00), Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)

private val LOTUS_SERVICE = UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb")
private val LOTUS_WRITE = UUID.fromString("0000fff3-0000-1000-8000-00805f9b34fb")
private const val KNOWN_BLEDOM_ADDRESS = "BE:67:00:70:09:E2"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ZetraGlowApp() }
    }
}

/** BLE transport for the Lotus Lantern / BLEDOM nine-byte command protocol. */
private class BledomController(
    context: Context,
    private val onStatus: (String, Boolean) -> Unit
) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private var writeCharacteristic: BluetoothGattCharacteristic? = null
    private val pendingWrites = ArrayDeque<ByteArray>()
    private var writeInProgress = false
    private var writeWithoutResponse = false

    private fun status(message: String, connected: Boolean = false) {
        main.post { onStatus(message, connected) }
    }

    fun connect(device: BluetoothDevice) {
        close()
        status("Подключаемся к ${safeName(device)}…")
        try {
            gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                device.connectGatt(appContext, false, callback, BluetoothDevice.TRANSPORT_LE)
            } else {
                @Suppress("DEPRECATION")
                device.connectGatt(appContext, false, callback)
            }
            if (gatt == null) status("Не удалось начать BLE-подключение")
        } catch (_: SecurityException) {
            status("Нет разрешения Bluetooth")
        }
    }

    private fun safeName(device: BluetoothDevice): String = try {
        device.name ?: "BLEDOM"
    } catch (_: SecurityException) { "BLEDOM" }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, statusCode: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && statusCode == BluetoothGatt.GATT_SUCCESS) {
                status("BLEDOM найден · проверяем протокол…")
                try {
                    if (!g.discoverServices()) status("Не удалось запустить поиск BLE-служб")
                } catch (_: SecurityException) {
                    status("Нет разрешения на чтение BLE-служб")
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                if (gatt === g) {
                    writeCharacteristic = null
                    pendingWrites.clear()
                    writeInProgress = false
                    status(if (statusCode == BluetoothGatt.GATT_SUCCESS) "Контроллер отключён" else "Ошибка BLE-соединения: $statusCode")
                    gatt = null
                }
                g.close()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, statusCode: Int) {
            if (gatt !== g) return
            if (statusCode != BluetoothGatt.GATT_SUCCESS) {
                status("Не удалось прочитать службы контроллера")
                return
            }
            val service = g.getService(LOTUS_SERVICE)
            val characteristic = service?.getCharacteristic(LOTUS_WRITE)
            if (characteristic == null) {
                status("BLEDOM обнаружен, но FFF0/FFF3 не найдены · протокол не подтверждён")
                return
            }
            val properties = characteristic.properties
            writeWithoutResponse = properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
            val canWrite = writeWithoutResponse || properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0
            if (!canWrite) {
                status("FFF3 найдена, но запись не поддерживается")
                return
            }
            writeCharacteristic = characteristic
            status("BLEDOM02 подключён · протокол Lotus Lantern готов", true)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, statusCode: Int) {
            if (gatt !== g || characteristic.uuid != LOTUS_WRITE) return
            if (statusCode != BluetoothGatt.GATT_SUCCESS) {
                status("Ошибка отправки команды: $statusCode", true)
            }
            if (!writeWithoutResponse) {
                writeInProgress = false
                sendNext()
            }
        }
    }

    fun sendColor(red: Int, green: Int, blue: Int) {
        enqueue(byteArrayOf(0x7E, 0x07, 0x05, 0x03, red.toByte(), green.toByte(), blue.toByte(), 0x10, 0xEF.toByte()))
    }

    fun sendBrightness(level: Int) {
        enqueue(byteArrayOf(0x7E, 0x04, 0x01, level.coerceIn(0, 100).toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x00, 0xEF.toByte()))
    }

    fun sendPower(on: Boolean) {
        val bit = if (on) 1 else 0
        enqueue(byteArrayOf(0x7E, 0x04, 0x04, bit.toByte(), 0x00, bit.toByte(), 0xFF.toByte(), 0x00, 0xEF.toByte()))
    }

    private fun enqueue(frame: ByteArray) {
        if (writeCharacteristic == null || gatt == null) return
        pendingWrites.addLast(frame)
        sendNext()
    }

    private fun sendNext() {
        val g = gatt ?: return
        val characteristic = writeCharacteristic ?: return
        if (writeInProgress || pendingWrites.isEmpty()) return
        val frame = pendingWrites.removeFirst()
        val writeType = if (writeWithoutResponse) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        try {
            val accepted = if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(characteristic, frame, writeType) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run {
                    characteristic.value = frame
                    characteristic.writeType = writeType
                    g.writeCharacteristic(characteristic)
                }
            }
            if (!accepted) {
                status("Контроллер занят · команда не отправлена", true)
                return
            }
            if (writeWithoutResponse) {
                main.postDelayed({ sendNext() }, 55)
            } else {
                writeInProgress = true
            }
        } catch (_: SecurityException) {
            status("Нет разрешения на запись BLE-команд", true)
        }
    }

    fun close() {
        try { gatt?.disconnect() } catch (_: SecurityException) { }
        try { gatt?.close() } catch (_: Exception) { }
        gatt = null
        writeCharacteristic = null
        pendingWrites.clear()
        writeInProgress = false
    }
}

@Composable
private fun ZetraGlowApp() {
    val context = LocalContext.current
    val bluetoothManager = remember { context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager }
    val adapter = remember { bluetoothManager.adapter }
    var selectedHue by remember { mutableFloatStateOf(155f) }
    var saturation by remember { mutableFloatStateOf(0.75f) }
    var value by remember { mutableFloatStateOf(1f) }
    var brightness by remember { mutableFloatStateOf(1f) }
    var scanning by remember { mutableStateOf(false) }
    var connected by remember { mutableStateOf(false) }
    var powered by remember { mutableStateOf(true) }
    var connectionStatus by remember { mutableStateOf("Ожидаем разрешение Bluetooth…") }
    var foundDevice by remember { mutableStateOf<BluetoothDevice?>(null) }
    val nearbyDevices = remember { mutableStateListOf<BluetoothDevice>() }
    var showManualConnect by remember { mutableStateOf(false) }
    var scanResultsCount by remember { mutableIntStateOf(0) }
    var scanDiagnostic by remember { mutableStateOf("Сканирование ещё не запускалось") }

    val selectedColor = remember(selectedHue, saturation, value) {
        Color(android.graphics.Color.HSVToColor(floatArrayOf(selectedHue, saturation, value)))
    }
    val controller = remember(context) {
        BledomController(context) { message, isConnected ->
            connectionStatus = message
            connected = isConnected
            if (isConnected) {
                powered = true
            }
        }
    }

    fun requiredPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) arrayOf(
            Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT
        ) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    fun hasPermissions() = requiredPermissions().all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    fun mainThread(action: () -> Unit) {
        Handler(Looper.getMainLooper()).post(action)
    }

    val scanClaimed = remember { AtomicBoolean(false) }
    val scanRunning = remember { AtomicBoolean(false) }
    val scannerCallback = remember {
        object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device
                val advertisedName = result.scanRecord?.deviceName?.takeIf { it.isNotBlank() }
                    ?: try { device.name?.takeIf { it.isNotBlank() } } catch (_: SecurityException) { null }
                val name = advertisedName?.trim()?.uppercase().orEmpty()
                val address = try { device.address } catch (_: SecurityException) { "unknown" }
                val addressMatches = address.equals(KNOWN_BLEDOM_ADDRESS, ignoreCase = true)
                // Some Lotus Lantern controllers advertise a suffix or a variant name.
                // Match the BLEDOM family broadly; the actual address/name is shown in diagnostics.
                val nameMatches = name.contains("BLEDOM") || name.startsWith("ELK-") ||
                    name.startsWith("ELK~") || name.startsWith("LED LIGHT STRIP") ||
                    name.startsWith("XSL-")
                mainThread {
                    scanResultsCount += 1
                    scanDiagnostic = "Получен BLE-ответ: $scanResultsCount"
                    if (nearbyDevices.none { it.address.equals(address, ignoreCase = true) } && nearbyDevices.size < 20) {
                        nearbyDevices.add(device)
                    }
                    if ((addressMatches || nameMatches) && scanClaimed.compareAndSet(false, true)) {
                        if (scanRunning.compareAndSet(true, false)) {
                            try { adapter?.bluetoothLeScanner?.stopScan(this) } catch (_: SecurityException) { }
                            scanning = false
                            showManualConnect = false
                            connectionStatus = "Найден ${if (name.isNotBlank()) name else "BLEDOM02"} · $address"
                            controller.connect(device)
                        }
                    }
                }
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, it) }
            }

            override fun onScanFailed(errorCode: Int) {
                mainThread {
                    if (scanRunning.compareAndSet(true, false)) {
                        scanning = false
                        connectionStatus = when (errorCode) {
                            ScanCallback.SCAN_FAILED_ALREADY_STARTED -> "Ошибка BLE-поиска: сканирование уже запущено (1)"
                            ScanCallback.SCAN_FAILED_APPLICATION_REGISTRATION_FAILED -> "Ошибка BLE-поиска: Android не зарегистрировал приложение (2)"
                            ScanCallback.SCAN_FAILED_INTERNAL_ERROR -> "Ошибка BLE-поиска: внутренняя ошибка Android (3)"
                            ScanCallback.SCAN_FAILED_FEATURE_UNSUPPORTED -> "Ошибка BLE-поиска: режим не поддерживается (4)"
                            ScanCallback.SCAN_FAILED_OUT_OF_HARDWARE_RESOURCES -> "Ошибка BLE-поиска: нет ресурсов Bluetooth (5)"
                            6 -> "Ошибка BLE-поиска: слишком частые запросы (6)"
                            else -> "Ошибка BLE-поиска: $errorCode"
                        }
                        scanDiagnostic = "Сканер Android сообщил код $errorCode"
                    }
                }
            }
        }
    }
    fun stopCurrentScan() {
        val scanner = adapter?.bluetoothLeScanner
        if (scanRunning.getAndSet(false)) {
            try { scanner?.stopScan(scannerCallback) } catch (_: SecurityException) { }
        }
        scanning = false
    }

    fun beginScan() {
        // Defensive stop: Android returns SCAN_FAILED_ALREADY_STARTED (1) if the
        // same callback is registered twice. Always clear the previous session first.
        try { adapter?.bluetoothLeScanner?.stopScan(scannerCallback) } catch (_: SecurityException) { }
        scanRunning.set(false)
        foundDevice = null
        nearbyDevices.clear()
        scanResultsCount = 0
        scanDiagnostic = "Запрашиваем BLE-сканер Android…"
        showManualConnect = false
        scanClaimed.set(false)
        connected = false
        scanning = true
        connectionStatus = "Ищем BLEDOM02…"
        try {
            val scanner = adapter?.bluetoothLeScanner
            if (scanner == null) {
                scanning = false
                connectionStatus = "BLE-сканер недоступен"
                return
            }
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
            scanRunning.set(true)
            scanner.startScan(null, settings, scannerCallback)
            scanDiagnostic = "BLE-сканер запущен · ждём ответы устройств"
        } catch (_: SecurityException) {
            scanRunning.set(false)
            scanning = false
            connectionStatus = "Нет разрешения Bluetooth"
            scanDiagnostic = "Android отказал в доступе к BLE-сканеру"
        } catch (_: IllegalStateException) {
            scanRunning.set(false)
            scanning = false
            connectionStatus = "Не удалось запустить BLE-поиск. Нажми «Найти» ещё раз."
            scanDiagnostic = "Android не смог запустить сканирование"
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result.values.all { it }) beginScan()
        else connectionStatus = "Для поиска нужны разрешения Bluetooth"
    }

    fun startScan() {
        if (adapter == null) {
            connectionStatus = "На устройстве нет Bluetooth"
            scanDiagnostic = "Bluetooth-адаптер не найден"
            return
        }
        if (!hasPermissions()) {
            scanDiagnostic = "Нет разрешения на поиск Bluetooth-устройств"
            permissionLauncher.launch(requiredPermissions())
            return
        }
        if (!adapter.isEnabled) {
            connectionStatus = "Сначала включи Bluetooth телефона"
            scanDiagnostic = "Bluetooth телефона выключен"
            return
        }
        beginScan()
    }

    LaunchedEffect(Unit) {
        if (hasPermissions()) startScan() else permissionLauncher.launch(requiredPermissions())
    }
    LaunchedEffect(scanning) {
        if (scanning) {
            delay(18_000)
            if (scanning && scanRunning.compareAndSet(true, false)) {
                try { adapter?.bluetoothLeScanner?.stopScan(scannerCallback) } catch (_: SecurityException) { }
                scanning = false
                connectionStatus = "BLEDOM02 не найден. Проверь питание ленты и отключи Lotus Lantern."
                scanDiagnostic = if (scanResultsCount == 0) "За 18 секунд Android не передал ни одного BLE-результата" else "Получено BLE-ответов: $scanResultsCount · устройств в списке: ${nearbyDevices.size}"
                showManualConnect = true
            }
        }
    }
    LaunchedEffect(selectedHue, saturation, value, brightness, connected, powered) {
        if (connected && powered) {
            delay(120)
            val rgb = android.graphics.Color.HSVToColor(floatArrayOf(selectedHue, saturation, value))
            controller.sendColor(android.graphics.Color.red(rgb), android.graphics.Color.green(rgb), android.graphics.Color.blue(rgb))
            controller.sendBrightness((brightness * 100).toInt())
        }
    }
    LaunchedEffect(powered, connected) {
        if (connected) controller.sendPower(powered)
    }
    DisposableEffect(controller) {
        onDispose {
            stopCurrentScan()
            controller.close()
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Mint, onBackground = Color(0xFFF0F5F1), onSurface = Color(0xFFF0F5F1))) {
        Surface(Modifier.fillMaxSize(), color = Bg) {
            Column(
                Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                    .verticalScroll(androidx.compose.foundation.rememberScrollState())
                    .padding(horizontal = 22.dp, vertical = 18.dp),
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
                            Spacer(Modifier.width(0.dp))
                            Column(Modifier.weight(1f)) {
                                Text(if (connected) "BLEDOM02" else "Моя лента", fontWeight = FontWeight.Bold, fontSize = 19.sp)
                                Text(connectionStatus, color = Muted, fontSize = 12.sp)
                            }
                            Button(onClick = { startScan() }, enabled = !scanning, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
                                Text(if (scanning) "Поиск…" else if (connected) "Переподключить" else "Найти")
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (powered) "Питание включено" else "Лента выключена", modifier = Modifier.weight(1f), color = Muted)
                            Switch(checked = powered, onCheckedChange = { powered = it }, enabled = connected)
                        }
                        Box(Modifier.fillMaxWidth().height(100.dp).clip(RoundedCornerShape(18.dp))
                            .background(if (connected && powered) selectedColor.copy(alpha = brightness) else Color(0xFF27332C)))
                        Text("Палитра", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        HueWheel(selectedHue, onHueChange = { selectedHue = it })
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Насыщенность", modifier = Modifier.weight(1f), color = Muted)
                            Text("${(saturation * 100).toInt()}%", color = Mint)
                        }
                        Slider(value = saturation, onValueChange = { saturation = it }, enabled = connected && powered)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Яркость", modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            Text("${(brightness * 100).toInt()}%", color = Mint)
                        }
                        Slider(value = brightness, onValueChange = { brightness = it }, enabled = connected && powered)
                        Text(
                            if (connected) "Команды отправляются через BLE. Контроллер не подтверждает фактический цвет — проверяй реакцию самой ленты."
                            else "Управление станет доступно после обнаружения BLEDOM02 и проверки службы FFF0 / характеристики FFF3.",
                            color = Muted, fontSize = 11.sp
                        )
                    }
                }
                Text("Эффекты", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf("Плавный", "Пульс", "Радуга").forEach {
                        Surface(color = Panel, shape = RoundedCornerShape(16.dp), modifier = Modifier.weight(1f)) {
                            Text(it, modifier = Modifier.padding(vertical = 17.dp), textAlign = TextAlign.Center, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Muted)
                        }
                    }
                }
                Text("Диагностика BLE", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = Muted)
                Text("Состояние: $scanDiagnostic", color = Color(0xFF718078), fontSize = 11.sp)
                Text("Получено ответов: $scanResultsCount · устройств в списке: ${nearbyDevices.size}", color = Color(0xFF718078), fontSize = 11.sp)
                if (showManualConnect) {
                    Text("BLEDOM02 не совпал автоматически. Закрой Lotus Lantern полностью и проверь список BLE-устройств ниже.", color = Mint, fontSize = 12.sp)
                    if (nearbyDevices.isEmpty()) {
                        Text("Телефон не передал ZetraGlow ни одного BLE-устройства. Проверь разрешение «Устройства поблизости» и включённый Bluetooth.", color = Muted, fontSize = 12.sp)
                    } else {
                        Text("Устройства поблизости", fontWeight = FontWeight.SemiBold)
                        nearbyDevices.forEach { device ->
                            val deviceName = try { device.name ?: "Без имени" } catch (_: SecurityException) { "Bluetooth-устройство" }
                            val deviceAddress = try { device.address } catch (_: SecurityException) { "Адрес недоступен" }
                            OutlinedButton(
                                onClick = {
                                    showManualConnect = false
                                    stopCurrentScan()
                                    controller.connect(device)
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(Modifier.fillMaxWidth()) {
                                    Text(deviceName, fontWeight = FontWeight.SemiBold)
                                    Text(deviceAddress, color = Muted, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                    TextButton(onClick = { startScan() }) { Text("Повторить поиск") }
                }
            }
        }
    }
}

@Composable
private fun HueWheel(hue: Float, onHueChange: (Float) -> Unit) {
    Canvas(
        Modifier.size(220.dp).wrapContentSize(Alignment.Center)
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
        drawCircle(brush = Brush.sweepGradient(HueColors), style = Stroke(width = stroke, cap = StrokeCap.Round))
        val angle = Math.toRadians((hue - 90f).toDouble())
        val radius = size.minDimension / 2f - stroke / 2f
        val center = Offset(size.width / 2f, size.height / 2f)
        val marker = Offset(center.x + cos(angle).toFloat() * radius, center.y + sin(angle).toFloat() * radius)
        drawCircle(Color.White, radius = stroke * 0.62f, center = marker)
        drawCircle(Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, 1f))), radius = stroke * 0.40f, center = marker)
    }
}
