package com.example.networkmanager

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Share
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.example.networkmanager.core.IntentAction
import com.example.networkmanager.core.IntentEngine
import com.example.networkmanager.core.LocalAiEngine
import com.example.networkmanager.core.LocalAiStatus
import com.example.networkmanager.core.RadarEngine
import com.example.networkmanager.core.RadarSensitivity
import com.example.networkmanager.core.RadarSnapshot
import com.example.networkmanager.core.RadarTargetNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            NetManagerApp()
        }
    }
}

@Composable
fun NetManagerApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val networkManager = remember { NetworkManager() }
    val intentEngine = remember { IntentEngine() }
    val radarEngine = remember { RadarEngine(context) }

    val localAiState by LocalAiEngine.state.collectAsState()

    var isDarkTheme by remember { mutableStateOf(true) }
    var isScanning by remember { mutableStateOf(false) }
    var isRootAvailable by remember { mutableStateOf<Boolean?>(null) }
    var devices by remember { mutableStateOf<List<NetworkDevice>>(emptyList()) }
    var gatewayInfo by remember { mutableStateOf<GatewayInfo?>(null) }
    var customNames by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var statusMessage by remember { mutableStateOf("Hazır. Cihazları görmek için 'Tara' butonuna dokun.") }

    var selectedMonitorIp by remember { mutableStateOf<String?>(null) }
    var gatewayPanelUrl by remember { mutableStateOf<String?>(null) }
    var trafficEntries by remember { mutableStateOf<List<TrafficEntry>>(emptyList()) }
    var windowSeconds by remember { mutableStateOf(20) }

    var blockedAppsByIp by remember { mutableStateOf<Map<String, Set<AppBlockProfile>>>(emptyMap()) }
    var bandwidthByIp by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var blockedDevices by remember { mutableStateOf<Set<String>>(emptySet()) }
    var surfaceResults by remember { mutableStateOf<Map<String, SurfaceScanResult>>(emptyMap()) }

    var radarSensitivity by remember { mutableStateOf(RadarSensitivity.MEDIUM) }
    var radarSnapshot by remember {
        mutableStateOf(RadarSnapshot(sensitivity = RadarSensitivity.MEDIUM))
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            val ok = radarEngine.setAcousticEnabled(true)
            if (!ok) {
                Toast.makeText(context, "Mikrofon başlatılamadı.", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "Ses Radarı aktif.", Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(context, "Ses Radarı için mikrofon izni gerekli.", Toast.LENGTH_SHORT).show()
        }
    }

    var aiInput by remember { mutableStateOf("") }
    var aiMessages by remember {
        mutableStateOf(
            listOf(
                "AI Komuta Paneli hazır. Komutlar: 'kimler bağlı', '10.150.176.3 youtube kes 15 dk', 'oyun modu 150 kb', 'hepsini aç'.\nYerel sohbet/analiz için üstten bir .gguf modeli seçebilirsin."
            )
        )
    }

    val modelPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
                // Bazı dosya yöneticileri kalıcı izin vermeyebilir, sorun değil
            }
            scope.launch {
                val ok = LocalAiEngine.importAndLoadModel(context, uri)
                if (ok) {
                    val name = LocalAiEngine.state.value.modelName
                    aiMessages = listOf("✓ Yerel model yüklendi: $name") + aiMessages.take(28)
                    Toast.makeText(context, "Yerel model hazır: $name", Toast.LENGTH_SHORT).show()
                } else {
                    val err = LocalAiEngine.state.value.lastError ?: "Model yüklenemedi."
                    aiMessages = listOf("⚠ $err") + aiMessages.take(28)
                    Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // Uygulama kapanırken mikrofonu serbest bırak
    DisposableEffect(Unit) {
        onDispose {
            radarEngine.release()
        }
    }

    var showLogsDialog by remember { mutableStateOf(false) }
    var selectedTab by remember { mutableStateOf(0) } // 0: Cihazlar, 1: AI Komut, 2: Yüzey & Keşif, 3: Wi-Fi Radar

    // Başlangıçta root kontrolü, ağ geçidi özeti ve kayıtlı yerel AI modelini yükle
    LaunchedEffect(Unit) {
        val ok = withContext(Dispatchers.IO) { networkManager.checkRoot() }
        isRootAvailable = ok
        if (!ok) {
            statusMessage = "Root erişimi alınamadı. Magisk / KernelSU iznini kontrol et."
        } else {
            val info = withContext(Dispatchers.IO) { networkManager.getGatewayInfo(context) }
            gatewayInfo = info
        }
        if (LocalAiEngine.isNativeReady()) {
            val (_, savedPath) = LocalAiEngine.getSavedModelInfo(context)
            if (savedPath.isNotBlank()) {
                LocalAiEngine.loadSavedModel(context)
            }
        }
    }

    // Canlı monitör açıkken trafik verilerini periyodik tazele
    LaunchedEffect(selectedMonitorIp) {
        val ip = selectedMonitorIp ?: return@LaunchedEffect
        while (selectedMonitorIp == ip) {
            val list = withContext(Dispatchers.IO) { networkManager.getTrafficEntries(ip) }
            trafficEntries = list
            delay(1200)
        }
    }

    // Wi-Fi Radar sekmesi açıkken çoklu referans + 60 sn ısı haritası + akustik ölçüm
    LaunchedEffect(selectedTab, radarSensitivity, gatewayInfo?.gatewayIp, devices) {
        if (selectedTab != 3) return@LaunchedEffect
        val gwIp = gatewayInfo?.gatewayIp
            ?: devices.firstOrNull { it.isGateway }?.ip
            ?: "192.168.1.1"
        val nodes = buildList {
            add(
                RadarTargetNode(
                    ip = gwIp,
                    label = gatewayInfo?.ssid?.takeIf { it.isNotBlank() } ?: "Modem",
                    isGateway = true
                )
            )
            devices.filter { !it.isSelf && !it.isGateway && it.ip != gwIp }
                .take(3)
                .forEach { dev ->
                    val name = customNames[dev.mac.uppercase(Locale.ROOT)]
                        ?.takeIf { it.isNotBlank() }
                        ?: dev.hostName?.takeIf { it.isNotBlank() }
                        ?: dev.vendor?.takeIf { it.isNotBlank() }
                        ?: dev.ip.substringAfterLast('.')
                    add(
                        RadarTargetNode(
                            ip = dev.ip,
                            label = name,
                            isGateway = false
                        )
                    )
                }
        }
        while (selectedTab == 3) {
            val snap = radarEngine.sampleMulti(
                nodes = nodes,
                sensitivity = radarSensitivity
            )
            radarSnapshot = snap
            delay(250)
        }
    }

    fun refreshGatewayInfo() {
        scope.launch {
            val info = withContext(Dispatchers.IO) { networkManager.getGatewayInfo(context) }
            gatewayInfo = info
        }
    }

    fun scanNetwork() {
        if (isScanning) return
        scope.launch {
            isScanning = true
            statusMessage = "Ağ taranıyor..."
            val (list, info) = withContext(Dispatchers.IO) {
                val devs = networkManager.getConnectedDevices()
                val gw = networkManager.getGatewayInfo(context)
                devs to gw
            }
            devices = list
            gatewayInfo = info
            statusMessage = "${list.size} cihaz bulundu."
            isScanning = false
        }
    }

    fun toggleAppBlock(targetIp: String, profile: AppBlockProfile) {
        scope.launch {
            val currentSet = blockedAppsByIp[targetIp] ?: emptySet()
            val isCurrentlyBlocked = currentSet.contains(profile)
            val (ok, msg) = withContext(Dispatchers.IO) {
                if (isCurrentlyBlocked) {
                    networkManager.unblockAppForDevice(targetIp, profile)
                } else {
                    networkManager.blockAppForDevice(context, targetIp, profile)
                }
            }
            val updated = withContext(Dispatchers.IO) { networkManager.getBlockedApps(targetIp) }
            blockedAppsByIp = blockedAppsByIp + (targetIp to updated)
            statusMessage = msg
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            if (!ok) {
                aiMessages = listOf("⚠ $msg") + aiMessages
            }
        }
    }

    fun applyBandwidthLimit(targetIp: String, kbps: Int) {
        scope.launch {
            val (ok, msg) = withContext(Dispatchers.IO) {
                if (kbps <= 0) {
                    networkManager.clearBandwidthLimit(targetIp)
                } else {
                    networkManager.setBandwidthLimit(context, targetIp, kbps)
                }
            }
            bandwidthByIp = if (kbps <= 0) {
                bandwidthByIp - targetIp
            } else {
                bandwidthByIp + (targetIp to kbps)
            }
            statusMessage = msg
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            if (!ok) {
                aiMessages = listOf("⚠ $msg") + aiMessages
            }
        }
    }

    fun shareSessionReport(targetIp: String) {
        val report = networkManager.exportSessionReport(targetIp)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "NetManager Raporu - $targetIp")
            putExtra(Intent.EXTRA_TEXT, report)
        }
        context.startActivity(Intent.createChooser(sendIntent, "Raporu Paylaş"))
    }

    fun shareFullNetworkReport() {
        val report = networkManager.exportFullNetworkReport(devices, surfaceResults, gatewayInfo)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "NetManager Tüm Ağ Raporu")
            putExtra(Intent.EXTRA_TEXT, report)
        }
        context.startActivity(Intent.createChooser(sendIntent, "Tüm Ağ Raporunu Paylaş"))
    }

    fun toggleAllClientsBlock() {
        val targets = devices.filter { !it.isSelf && !it.isGateway }.map { it.ip }
        if (targets.isEmpty()) {
            Toast.makeText(context, "Kesilecek başka cihaz yok.", Toast.LENGTH_SHORT).show()
            return
        }
        val allBlocked = targets.all { blockedDevices.contains(it) }
        scope.launch {
            if (allBlocked) {
                withContext(Dispatchers.IO) {
                    targets.forEach { networkManager.unblockDevice(it) }
                }
                blockedDevices = blockedDevices - targets.toSet()
                statusMessage = "Tüm cihazların interneti açıldı."
            } else {
                withContext(Dispatchers.IO) {
                    targets.forEach { networkManager.blockDevice(context, it) }
                }
                blockedDevices = blockedDevices + targets
                statusMessage = "${targets.size} cihazın interneti kesildi."
            }
        }
    }

    fun executeAiCommand(raw: String) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return
        aiInput = ""

        val topIp = trafficEntries
            .groupBy { it.targetIp }
            .maxByOrNull { (_, list) -> list.sumOf { it.count } }
            ?.key

        val parsed = intentEngine.parse(
            rawInput = trimmed,
            devices = devices,
            customNames = customNames,
            topTrafficIp = topIp,
            surfaceResults = surfaceResults
        )

        // Bilinmeyen/serbest metin geldiyse ve yerel AI modeli hazırsa canlı akışla (streaming) yanıtla
        if (parsed.action == IntentAction.UNKNOWN && localAiState.status == LocalAiStatus.READY) {
            val placeholder = "⏳ ..."
            // reverseLayout = true olduğu için en yeni mesaj index 0 (asistan), index 1 (kullanıcı)
            aiMessages = listOf(placeholder, "› $trimmed") + aiMessages.take(28)
            scope.launch {
                val lower = trimmed.lowercase(Locale("tr", "TR"))
                val isNetworkQuestion = listOf(
                    "ağ", "ag", "cihaz", "modem", "ip", "mac", "wifi", "wi-fi",
                    "bağlı", "bagli", "kim", "tarama", "port", "ping", "hız", "hiz"
                ).any { lower.contains(it) }

                val systemPrompt = if (isNetworkQuestion && devices.isNotEmpty()) {
                    val deviceList = devices.joinToString(", ") { dev ->
                        val name = customNames[dev.mac.uppercase(Locale.ROOT)]
                            ?.takeIf { it.isNotBlank() }
                            ?: dev.hostName?.takeIf { it.isNotBlank() }
                            ?: dev.vendor?.takeIf { it.isNotBlank() }
                            ?: if (dev.isGateway) "Modem" else "Cihaz"
                        "${dev.ip} ($name)"
                    }
                    "Kısa ve doğal Türkçe cevap ver. Bağlı cihazlar: $deviceList"
                } else {
                    "Kısa ve doğal Türkçe cevap ver."
                }

                val prompt = "<|im_start|>system\n$systemPrompt<|im_end|>\n" +
                    "<|im_start|>user\n$trimmed<|im_end|>\n" +
                    "<|im_start|>assistant\n"

                val reply = LocalAiEngine.generateStream(
                    prompt = prompt,
                    maxTokens = 96,
                    temperature = 0.25f,
                    onPartialText = { partial ->
                        val clean = partial.trimStart()
                        if (clean.isNotEmpty()) {
                            scope.launch(Dispatchers.Main) {
                                val list = aiMessages.toMutableList()
                                if (list.isNotEmpty() && !list[0].startsWith("›")) {
                                    list[0] = clean
                                    aiMessages = list
                                }
                            }
                        }
                    }
                )
                val finalClean = reply.ifBlank { "Yanıt üretilemedi." }
                val list = aiMessages.toMutableList()
                if (list.isNotEmpty() && !list[0].startsWith("›")) {
                    list[0] = finalClean
                    aiMessages = list
                } else {
                    aiMessages = listOf(finalClean) + aiMessages.take(28)
                }
            }
            return
        }

        aiMessages = listOf("› $trimmed", parsed.replyMessage) + aiMessages.take(28)

        scope.launch {
            when (parsed.action) {
                IntentAction.STATUS_REPORT, IntentAction.UNKNOWN -> Unit

                IntentAction.RESET_ALL -> {
                    withContext(Dispatchers.IO) {
                        blockedDevices.forEach { networkManager.unblockDevice(it) }
                        blockedAppsByIp.forEach { (ip, apps) ->
                            apps.forEach { networkManager.unblockAppForDevice(ip, it) }
                        }
                        bandwidthByIp.keys.forEach { networkManager.clearBandwidthLimit(it) }
                        networkManager.stopArpSpoof(null)
                    }
                    blockedDevices = emptySet()
                    blockedAppsByIp = emptyMap()
                    bandwidthByIp = emptyMap()
                    statusMessage = "Tüm oturumlar ve kısıtlamalar sıfırlandı."
                }

                IntentAction.GAME_MODE -> {
                    val limit = parsed.bandwidthKbps ?: 150
                    val targets = devices.filter { !it.isSelf && !it.isGateway }
                    withContext(Dispatchers.IO) {
                        targets.forEach { dev ->
                            networkManager.setBandwidthLimit(context, dev.ip, limit)
                        }
                    }
                    val newMap = bandwidthByIp.toMutableMap()
                    targets.forEach { newMap[it.ip] = limit }
                    bandwidthByIp = newMap
                    statusMessage = "Oyun Modu aktif (${targets.size} cihaz → $limit KB/s)."
                }

                IntentAction.BLOCK_DEVICE -> {
                    val targets = if (parsed.applyToAll) {
                        devices.filter { !it.isSelf && !it.isGateway }.map { it.ip }
                    } else {
                        listOfNotNull(parsed.targetIp)
                    }
                    withContext(Dispatchers.IO) {
                        targets.forEach { networkManager.blockDevice(context, it) }
                    }
                    blockedDevices = blockedDevices + targets
                    statusMessage = "${targets.size} cihaz engellendi."
                }

                IntentAction.UNBLOCK_DEVICE -> {
                    val targets = if (parsed.applyToAll) {
                        devices.filter { !it.isSelf && !it.isGateway }.map { it.ip }
                    } else {
                        listOfNotNull(parsed.targetIp)
                    }
                    withContext(Dispatchers.IO) {
                        targets.forEach { networkManager.unblockDevice(it) }
                    }
                    blockedDevices = blockedDevices - targets.toSet()
                    statusMessage = "${targets.size} cihazın engeli kaldırıldı."
                }

                IntentAction.BLOCK_APP -> {
                    val profile = parsed.appProfile ?: return@launch
                    val targets = if (parsed.applyToAll) {
                        devices.filter { !it.isSelf && !it.isGateway }.map { it.ip }
                    } else {
                        listOfNotNull(parsed.targetIp)
                    }
                    targets.forEach { ip ->
                        withContext(Dispatchers.IO) {
                            networkManager.blockAppForDevice(context, ip, profile)
                        }
                        val updated = withContext(Dispatchers.IO) { networkManager.getBlockedApps(ip) }
                        blockedAppsByIp = blockedAppsByIp + (ip to updated)
                    }
                    statusMessage = "${profile.displayName} engellendi."
                }

                IntentAction.UNBLOCK_APP -> {
                    val profile = parsed.appProfile ?: return@launch
                    val targets = if (parsed.applyToAll) {
                        devices.filter { !it.isSelf && !it.isGateway }.map { it.ip }
                    } else {
                        listOfNotNull(parsed.targetIp)
                    }
                    targets.forEach { ip ->
                        withContext(Dispatchers.IO) {
                            networkManager.unblockAppForDevice(ip, profile)
                        }
                        val updated = withContext(Dispatchers.IO) { networkManager.getBlockedApps(ip) }
                        blockedAppsByIp = blockedAppsByIp + (ip to updated)
                    }
                    statusMessage = "${profile.displayName} açıldı."
                }

                IntentAction.LIMIT_BANDWIDTH -> {
                    val limit = parsed.bandwidthKbps ?: 150
                    val targets = if (parsed.applyToAll) {
                        devices.filter { !it.isSelf && !it.isGateway }.map { it.ip }
                    } else {
                        listOfNotNull(parsed.targetIp)
                    }
                    targets.forEach { ip ->
                        withContext(Dispatchers.IO) {
                            networkManager.setBandwidthLimit(context, ip, limit)
                        }
                        bandwidthByIp = bandwidthByIp + (ip to limit)
                    }
                    statusMessage = "Hız sınırı uygulandı: $limit KB/s."
                }

                IntentAction.CLEAR_BANDWIDTH -> {
                    val targets = if (parsed.applyToAll) {
                        devices.filter { !it.isSelf && !it.isGateway }.map { it.ip }
                    } else {
                        listOfNotNull(parsed.targetIp)
                    }
                    withContext(Dispatchers.IO) {
                        targets.forEach { networkManager.clearBandwidthLimit(it) }
                    }
                    bandwidthByIp = bandwidthByIp - targets.toSet()
                    statusMessage = "Hız sınırı kaldırıldı."
                }

                IntentAction.START_MITM -> {
                    val ip = parsed.targetIp ?: return@launch
                    val (ok, msg) = withContext(Dispatchers.IO) {
                        val arp = networkManager.startArpSpoof(context, ip)
                        if (arp.first) {
                            networkManager.startTrafficMonitor(context, ip)
                        } else {
                            arp
                        }
                    }
                    statusMessage = msg
                    if (ok) {
                        selectedMonitorIp = ip
                    }
                }

                IntentAction.STOP_MITM -> {
                    withContext(Dispatchers.IO) {
                        networkManager.stopArpSpoof(if (parsed.applyToAll) null else parsed.targetIp)
                    }
                    if (parsed.applyToAll || parsed.targetIp == selectedMonitorIp) {
                        selectedMonitorIp = null
                    }
                    statusMessage = "MITM durduruldu."
                }

                IntentAction.SCAN_SURFACE -> {
                    val ip = parsed.targetIp ?: return@launch
                    selectedTab = 2
                    statusMessage = "Yüzey taranıyor: $ip..."
                    val result = withContext(Dispatchers.IO) {
                        networkManager.scanDeviceSurface(ip)
                    }
                    surfaceResults = surfaceResults + (ip to result)
                    statusMessage = "Yüzey taraması bitti: $ip (${result.findings.size} port)"
                }
            }
        }
    }

    val bgColor = if (isDarkTheme) Color(0xFF0E1411) else Color(0xFFF4F7F5)
    val cardBg = if (isDarkTheme) Color(0xFF151E1A) else Color(0xFFFFFFFF)
    val textColor = if (isDarkTheme) Color(0xFFECF3EF) else Color(0xFF16211B)
    val subTextColor = if (isDarkTheme) Color(0xFF9EB0A6) else Color(0xFF5A6B62)
    val emerald = Color(0xFF10B981)
    val emeraldDark = Color(0xFF0B6E4F)
    val goldBorder = if (isDarkTheme) Color(0xFF8C7332) else Color(0xFFD1B36A)
    val goldIcon = if (isDarkTheme) Color(0xFFD4AF37) else Color(0xFFC49B2A)
    val dangerRed = Color(0xFFEF4444)

    // Modem arayüzü gömülü WebView açıksa
    val activeGatewayUrl = gatewayPanelUrl
    if (activeGatewayUrl != null) {
        GatewayWebViewer(
            initialUrl = activeGatewayUrl,
            isDarkTheme = isDarkTheme,
            bgColor = bgColor,
            cardBg = cardBg,
            textColor = textColor,
            subTextColor = subTextColor,
            emerald = emerald,
            goldIcon = goldIcon,
            goldBorder = goldBorder,
            onClose = { gatewayPanelUrl = null }
        )
        return
    }

    // Canlı monitör açıkken telefonun geri tuşu direkt ana menüye dönsün
    BackHandler(enabled = selectedMonitorIp != null) {
        selectedMonitorIp = null
    }

    // Canlı monitör ekranı açıksa onu göster
    val activeMonitor = selectedMonitorIp
    if (activeMonitor != null) {
        MonitorDashboardScreen(
            targetIp = activeMonitor,
            trafficEntries = trafficEntries,
            isDarkTheme = isDarkTheme,
            isMonitorAlive = networkManager.isMonitorActive(activeMonitor),
            windowSeconds = windowSeconds,
            onWindowChange = { windowSeconds = it },
            blockedApps = blockedAppsByIp[activeMonitor] ?: emptySet(),
            onToggleAppBlock = { profile -> toggleAppBlock(activeMonitor, profile) },
            currentBandwidthLimitKbps = bandwidthByIp[activeMonitor],
            onSetBandwidthLimit = { kbps -> applyBandwidthLimit(activeMonitor, kbps) },
            onRefresh = {
                scope.launch {
                    trafficEntries = withContext(Dispatchers.IO) {
                        networkManager.getTrafficEntries(activeMonitor)
                    }
                }
            },
            onShareReport = { shareSessionReport(activeMonitor) },
            onClear = {
                networkManager.clearTrafficEntries(activeMonitor)
                trafficEntries = emptyList()
            },
            onBack = { selectedMonitorIp = null }
        )
        return
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = bgColor
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            // Üst Başlık
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "NetManager",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = textColor
                    )
                    Text(
                        text = when (isRootAvailable) {
                            true -> "Root Aktif • Ağ Kontrol Paneli"
                            false -> "Root Yok • Salt Okunur"
                            null -> "Root kontrol ediliyor..."
                        },
                        fontSize = 11.sp,
                        color = if (isRootAvailable == true) emerald else subTextColor
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = cardBg,
                        border = BorderStroke(1.dp, goldBorder),
                        modifier = Modifier.clickable { showLogsDialog = true }
                    ) {
                        Text(
                            text = "Loglar",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = goldIcon,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = cardBg,
                        border = BorderStroke(1.dp, goldBorder),
                        modifier = Modifier.clickable { isDarkTheme = !isDarkTheme }
                    ) {
                        Text(
                            text = if (isDarkTheme) "Açık" else "Koyu",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = textColor,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Durum Şeridi
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = cardBg,
                border = BorderStroke(1.dp, goldBorder.copy(alpha = 0.7f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = statusMessage,
                        fontSize = 11.sp,
                        color = subTextColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = { scanNetwork() },
                        enabled = !isScanning,
                        colors = ButtonDefaults.buttonColors(
                            backgroundColor = emeraldDark,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        if (isScanning) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Tara",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(text = "Tara", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Sekme Çubuğu
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    0 to "Cihazlar (${devices.size})",
                    1 to "AI Komut",
                    2 to "Yüzey",
                    3 to "Radar"
                ).forEach { (idx, title) ->
                    val selected = selectedTab == idx
                    Button(
                        onClick = { selectedTab = idx },
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, if (selected) emerald else goldBorder),
                        colors = ButtonDefaults.buttonColors(
                            backgroundColor = if (selected) emeraldDark else cardBg,
                            contentColor = if (selected) Color.White else textColor
                        ),
                        contentPadding = PaddingValues(horizontal = 2.dp),
                        elevation = ButtonDefaults.elevation(0.dp)
                    ) {
                        Text(
                            text = title,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // İçerik Alanı
            when (selectedTab) {
                0 -> {
                    if (devices.isEmpty()) {
                        Box(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Henüz cihaz listesi yok. Sağ üstteki 'Tara' butonuna bas.",
                                fontSize = 13.sp,
                                color = subTextColor
                            )
                        }
                    } else {
                        val otherClients = devices.filter { !it.isSelf && !it.isGateway }
                        val allClientsBlocked = otherClients.isNotEmpty() && otherClients.all { blockedDevices.contains(it.ip) }

                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(devices, key = { it.ip }) { dev ->
                                val isBlocked = blockedDevices.contains(dev.ip)
                                val displayName = customNames[dev.mac.uppercase(Locale.ROOT)]
                                    ?.takeIf { it.isNotBlank() }
                                    ?: dev.hostName?.takeIf { it.isNotBlank() }
                                    ?: dev.vendor?.takeIf { it.isNotBlank() }
                                    ?: "Bilinmeyen Cihaz"
                                val activeApps = blockedAppsByIp[dev.ip] ?: emptySet()
                                val bwLimit = bandwidthByIp[dev.ip]

                                if (dev.isGateway) {
                                    val gwPing = gatewayInfo?.gatewayPingMs
                                    val netPing = gatewayInfo?.internetPingMs
                                    val pingColor = when {
                                        gwPing == null -> subTextColor
                                        gwPing < 25 -> emerald
                                        gwPing < 80 -> goldIcon
                                        else -> dangerRed
                                    }

                                    Card(
                                        shape = RoundedCornerShape(12.dp),
                                        backgroundColor = cardBg,
                                        border = BorderStroke(1.dp, goldBorder),
                                        elevation = 0.dp,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = displayName,
                                                        fontSize = 14.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = textColor,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = "${dev.ip} • ${dev.mac}",
                                                        fontSize = 11.sp,
                                                        color = subTextColor,
                                                        fontFamily = FontFamily.Monospace
                                                    )
                                                }
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = pingColor.copy(alpha = 0.16f),
                                                    border = BorderStroke(1.dp, pingColor.copy(alpha = 0.5f))
                                                ) {
                                                    Text(
                                                        text = if (gwPing != null) "${gwPing} ms" else "Ping --",
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = pingColor,
                                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                                    )
                                                }
                                            }

                                            val summaryParts = buildList {
                                                gatewayInfo?.ssid?.let { add(it) }
                                                gatewayInfo?.linkSpeedMbps?.let { add("$it Mbps") }
                                                gatewayInfo?.rssiDbm?.let { add("$it dBm") }
                                                netPing?.let { add("Dış: ${it}ms") }
                                            }
                                            if (summaryParts.isNotEmpty()) {
                                                Text(
                                                    text = summaryParts.joinToString(" • "),
                                                    fontSize = 11.sp,
                                                    color = emerald,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }

                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Button(
                                                    onClick = { gatewayPanelUrl = "http://${dev.ip}" },
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(34.dp),
                                                    colors = ButtonDefaults.buttonColors(
                                                        backgroundColor = emeraldDark,
                                                        contentColor = Color.White
                                                    ),
                                                    shape = RoundedCornerShape(8.dp),
                                                    contentPadding = PaddingValues(0.dp)
                                                ) {
                                                    Text("Arayüz", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                                }

                                                Button(
                                                    onClick = { refreshGatewayInfo() },
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(34.dp),
                                                    colors = ButtonDefaults.buttonColors(
                                                        backgroundColor = if (isDarkTheme) Color(0xFF1E2B24) else Color(0xFFE7F1EB),
                                                        contentColor = textColor
                                                    ),
                                                    border = BorderStroke(1.dp, goldBorder.copy(alpha = 0.7f)),
                                                    shape = RoundedCornerShape(8.dp),
                                                    contentPadding = PaddingValues(0.dp)
                                                ) {
                                                    Text("Ping Test", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                                }

                                                if (otherClients.isNotEmpty()) {
                                                    Button(
                                                        onClick = { toggleAllClientsBlock() },
                                                        modifier = Modifier
                                                            .weight(1f)
                                                            .height(34.dp),
                                                        colors = ButtonDefaults.buttonColors(
                                                            backgroundColor = if (allClientsBlocked) emeraldDark else dangerRed,
                                                            contentColor = Color.White
                                                        ),
                                                        shape = RoundedCornerShape(8.dp),
                                                        contentPadding = PaddingValues(0.dp)
                                                    ) {
                                                        Text(
                                                            text = if (allClientsBlocked) "Hepsini Aç" else "Hepsini Kes",
                                                            fontSize = 11.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            maxLines = 1
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    Card(
                                        shape = RoundedCornerShape(12.dp),
                                        backgroundColor = cardBg,
                                        border = BorderStroke(
                                            1.dp,
                                            if (isBlocked) dangerRed else goldBorder.copy(alpha = 0.8f)
                                        ),
                                        elevation = 0.dp,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = displayName,
                                                        fontSize = 14.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = textColor,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = buildString {
                                                            append("${dev.ip} • ${dev.mac}")
                                                            dev.osGuess?.let { append(" • $it") }
                                                        },
                                                        fontSize = 11.sp,
                                                        color = subTextColor,
                                                        fontFamily = FontFamily.Monospace,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                if (isBlocked) {
                                                    Surface(
                                                        shape = RoundedCornerShape(6.dp),
                                                        color = dangerRed.copy(alpha = 0.2f)
                                                    ) {
                                                        Text(
                                                            text = "KESİLDİ",
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = dangerRed,
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                        )
                                                    }
                                                } else if (bwLimit != null && bwLimit > 0) {
                                                    Surface(
                                                        shape = RoundedCornerShape(6.dp),
                                                        color = emerald.copy(alpha = 0.2f)
                                                    ) {
                                                        Text(
                                                            text = "$bwLimit KB/s",
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = emerald,
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                        )
                                                    }
                                                }
                                            }

                                            if (activeApps.isNotEmpty()) {
                                                Text(
                                                    text = "Engelli: ${activeApps.joinToString { it.displayName }}",
                                                    fontSize = 11.sp,
                                                    color = dangerRed
                                                )
                                            }

                                            if (!dev.isSelf) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Button(
                                                        onClick = {
                                                            scope.launch {
                                                                if (isBlocked) {
                                                                    withContext(Dispatchers.IO) {
                                                                        networkManager.unblockDevice(dev.ip)
                                                                    }
                                                                    blockedDevices = blockedDevices - dev.ip
                                                                    statusMessage = "Engel kaldırıldı: ${dev.ip}"
                                                                } else {
                                                                    val (_, msg) = withContext(Dispatchers.IO) {
                                                                        networkManager.blockDevice(context, dev.ip)
                                                                    }
                                                                    blockedDevices = blockedDevices + dev.ip
                                                                    statusMessage = msg
                                                                }
                                                            }
                                                        },
                                                        modifier = Modifier
                                                            .weight(1f)
                                                            .height(34.dp),
                                                        colors = ButtonDefaults.buttonColors(
                                                            backgroundColor = if (isBlocked) emeraldDark else dangerRed,
                                                            contentColor = Color.White
                                                        ),
                                                        shape = RoundedCornerShape(8.dp),
                                                        contentPadding = PaddingValues(0.dp)
                                                    ) {
                                                        Text(
                                                            text = if (isBlocked) "İnterneti Aç" else "Kes",
                                                            fontSize = 12.sp,
                                                            fontWeight = FontWeight.SemiBold
                                                        )
                                                    }

                                                    Button(
                                                        onClick = {
                                                            scope.launch {
                                                                val (ok, msg) = withContext(Dispatchers.IO) {
                                                                    val arp = networkManager.startArpSpoof(context, dev.ip)
                                                                    if (arp.first) {
                                                                        networkManager.startTrafficMonitor(context, dev.ip)
                                                                    } else {
                                                                        arp
                                                                    }
                                                                }
                                                                statusMessage = msg
                                                                if (ok) {
                                                                    selectedMonitorIp = dev.ip
                                                                } else {
                                                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                                }
                                                            }
                                                        },
                                                        modifier = Modifier
                                                            .weight(1f)
                                                            .height(34.dp),
                                                        colors = ButtonDefaults.buttonColors(
                                                            backgroundColor = emeraldDark,
                                                            contentColor = Color.White
                                                        ),
                                                        shape = RoundedCornerShape(8.dp),
                                                        contentPadding = PaddingValues(0.dp)
                                                    ) {
                                                        Text(
                                                            text = "Monitör",
                                                            fontSize = 12.sp,
                                                            fontWeight = FontWeight.SemiBold
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                1 -> {
                    Column(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Yerel AI Model Durum ve Seçim Kartı
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = cardBg,
                            border = BorderStroke(
                                1.dp,
                                when (localAiState.status) {
                                    LocalAiStatus.READY, LocalAiStatus.GENERATING -> emerald
                                    LocalAiStatus.ERROR -> dangerRed
                                    else -> goldBorder.copy(alpha = 0.8f)
                                }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    val statusText = when (localAiState.status) {
                                        LocalAiStatus.READY -> "Yerel AI Hazır"
                                        LocalAiStatus.LOADING -> "Model Yükleniyor..."
                                        LocalAiStatus.GENERATING -> "Yanıt Üretiliyor..."
                                        LocalAiStatus.ERROR -> "Hata"
                                        LocalAiStatus.UNLOADED -> "Yerel AI Kapalı"
                                    }
                                    Text(
                                        text = statusText,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = when (localAiState.status) {
                                            LocalAiStatus.READY, LocalAiStatus.GENERATING -> emerald
                                            LocalAiStatus.ERROR -> dangerRed
                                            else -> goldIcon
                                        }
                                    )
                                    Text(
                                        text = localAiState.lastError ?: localAiState.modelName,
                                        fontSize = 10.sp,
                                        color = subTextColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Button(
                                    onClick = { modelPickerLauncher.launch(arrayOf("*/*")) },
                                    enabled = localAiState.status != LocalAiStatus.LOADING &&
                                        localAiState.status != LocalAiStatus.GENERATING,
                                    colors = ButtonDefaults.buttonColors(
                                        backgroundColor = emeraldDark,
                                        contentColor = Color.White
                                    ),
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.height(32.dp)
                                ) {
                                    Text(
                                        text = if (localAiState.status == LocalAiStatus.READY) "Model Değiştir" else ".gguf Seç",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }

                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            reverseLayout = true,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(aiMessages) { msg ->
                                val isUser = msg.startsWith("›")
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (isUser) emeraldDark.copy(alpha = 0.3f) else cardBg,
                                    border = BorderStroke(1.dp, if (isUser) emerald else goldBorder.copy(alpha = 0.6f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = msg,
                                        fontSize = 12.sp,
                                        color = textColor,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = aiInput,
                                onValueChange = { aiInput = it },
                                placeholder = {
                                    Text(
                                        "Örn: 10.150.176.3 youtube kes veya soru sor",
                                        fontSize = 12.sp,
                                        color = subTextColor
                                    )
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                colors = TextFieldDefaults.outlinedTextFieldColors(
                                    textColor = textColor,
                                    backgroundColor = cardBg,
                                    focusedBorderColor = emerald,
                                    unfocusedBorderColor = goldBorder,
                                    cursorColor = emerald
                                ),
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { executeAiCommand(aiInput) },
                                enabled = localAiState.status != LocalAiStatus.GENERATING,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(emeraldDark)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Send,
                                    contentDescription = "Gönder",
                                    tint = Color.White
                                )
                            }
                        }
                    }
                }

                2 -> {
                    val targets = devices.filter { !it.isSelf }
                    Column(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        if (devices.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 8.dp),
                                horizontalArrangement = Arrangement.End
                            ) {
                                Button(
                                    onClick = { shareFullNetworkReport() },
                                    colors = ButtonDefaults.buttonColors(
                                        backgroundColor = cardBg,
                                        contentColor = goldIcon
                                    ),
                                    border = BorderStroke(1.dp, goldBorder),
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    modifier = Modifier.height(34.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Share,
                                        contentDescription = "Paylaş",
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Tüm Ağ Raporu", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }

                        if (targets.isEmpty()) {
                            Box(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Yüzey taraması için önce cihazları tara.",
                                    fontSize = 13.sp,
                                    color = subTextColor
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(targets, key = { it.ip }) { dev ->
                                    val result = surfaceResults[dev.ip]
                                    val displayName = customNames[dev.mac.uppercase(Locale.ROOT)]
                                        ?.takeIf { it.isNotBlank() }
                                        ?: dev.hostName?.takeIf { it.isNotBlank() }
                                        ?: dev.vendor?.takeIf { it.isNotBlank() }
                                        ?: "Bilinmeyen Cihaz"

                                    Card(
                                        shape = RoundedCornerShape(12.dp),
                                        backgroundColor = cardBg,
                                        border = BorderStroke(1.dp, goldBorder.copy(alpha = 0.8f)),
                                        elevation = 0.dp,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = displayName,
                                                        fontSize = 14.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = textColor,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = "${dev.ip} • ${dev.mac}",
                                                        fontSize = 11.sp,
                                                        color = subTextColor,
                                                        fontFamily = FontFamily.Monospace
                                                    )
                                                }
                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    if (!dev.isGateway) {
                                                        Button(
                                                            onClick = {
                                                                scope.launch {
                                                                    val (_, msg) = withContext(Dispatchers.IO) {
                                                                        networkManager.sendWakeOnLan(dev.mac)
                                                                    }
                                                                    statusMessage = msg
                                                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                                }
                                                            },
                                                            colors = ButtonDefaults.buttonColors(
                                                                backgroundColor = cardBg,
                                                                contentColor = goldIcon
                                                            ),
                                                            border = BorderStroke(1.dp, goldBorder),
                                                            shape = RoundedCornerShape(8.dp),
                                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                                            modifier = Modifier.height(34.dp)
                                                        ) {
                                                            Text("WoL", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                                        }
                                                    }
                                                    Button(
                                                        onClick = {
                                                            scope.launch {
                                                                statusMessage = "Yüzey taranıyor: ${dev.ip}..."
                                                                val res = withContext(Dispatchers.IO) {
                                                                    networkManager.scanDeviceSurface(dev.ip)
                                                                }
                                                                surfaceResults = surfaceResults + (dev.ip to res)
                                                                statusMessage = "Tarama bitti: ${dev.ip} (${res.findings.size} port)"
                                                            }
                                                        },
                                                        colors = ButtonDefaults.buttonColors(
                                                            backgroundColor = emeraldDark,
                                                            contentColor = Color.White
                                                        ),
                                                        shape = RoundedCornerShape(8.dp),
                                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                        modifier = Modifier.height(34.dp)
                                                    ) {
                                                        Text("Port Tara", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                                    }
                                                }
                                            }

                                            if (result != null) {
                                                Text(
                                                    text = "Sınıf: ${result.deviceClass} • Risk: ${result.riskLevel} • ${result.findings.size} açık port",
                                                    fontSize = 11.sp,
                                                    color = when (result.riskLevel) {
                                                        "Yüksek" -> dangerRed
                                                        "Orta" -> goldIcon
                                                        else -> emerald
                                                    },
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                result.findings.forEach { f ->
                                                    Text(
                                                        text = "• ${f.port} (${f.service})${if (f.banner.isNotBlank()) " — ${f.banner}" else ""}",
                                                        fontSize = 11.sp,
                                                        color = subTextColor,
                                                        fontFamily = FontFamily.Monospace
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                3 -> {
                    val gwIp = gatewayInfo?.gatewayIp
                        ?: devices.firstOrNull { it.isGateway }?.ip
                        ?: "192.168.1.1"
                    val targetLabel = if (gatewayInfo?.ssid != null) {
                        "${gatewayInfo?.ssid} ($gwIp)"
                    } else {
                        "Modem ($gwIp)"
                    }

                    RadarScreen(
                        snapshot = radarSnapshot,
                        isDarkTheme = isDarkTheme,
                        targetLabel = targetLabel,
                        onCalibrate = {
                            radarEngine.resetCalibration()
                            radarSnapshot = RadarSnapshot(
                                targetIp = gwIp,
                                isCalibrating = true,
                                calibrationProgress = 0f,
                                sensitivity = radarSensitivity,
                                acoustic = radarSnapshot.acoustic
                            )
                        },
                        onSensitivityChange = { newSens ->
                            radarSensitivity = newSens
                        },
                        onToggleAcoustic = { enable ->
                            if (!enable) {
                                radarEngine.setAcousticEnabled(false)
                                radarSnapshot = radarSnapshot.copy(
                                    acoustic = radarSnapshot.acoustic.copy(enabled = false)
                                )
                            } else {
                                val hasPerm = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                if (hasPerm) {
                                    val ok = radarEngine.setAcousticEnabled(true)
                                    if (!ok) {
                                        Toast.makeText(context, "Mikrofon başlatılamadı.", Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }

    if (showLogsDialog) {
        AlertDialog(
            onDismissRequest = { showLogsDialog = false },
            backgroundColor = cardBg,
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Sistem Logları", color = textColor, fontWeight = FontWeight.Bold)
                    IconButton(onClick = { showLogsDialog = false }) {
                        Icon(Icons.Default.Close, contentDescription = "Kapat", tint = goldIcon)
                    }
                }
            },
            text = {
                val logs = networkManager.logs
                Box(modifier = Modifier.heightIn(max = 320.dp)) {
                    if (logs.isEmpty()) {
                        Text("Henüz log yok.", color = subTextColor, fontSize = 12.sp)
                    } else {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            items(logs) { line ->
                                Text(
                                    text = line,
                                    color = subTextColor,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    networkManager.clearLogs()
                    showLogsDialog = false
                }) {
                    Text("Temizle", color = dangerRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogsDialog = false }) {
                    Text("Kapat", color = emerald)
                }
            }
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun GatewayWebViewer(
    initialUrl: String,
    isDarkTheme: Boolean,
    bgColor: Color,
    cardBg: Color,
    textColor: Color,
    subTextColor: Color,
    emerald: Color,
    goldIcon: Color,
    goldBorder: Color,
    onClose: () -> Unit
) {
    var currentUrl by remember { mutableStateOf(initialUrl) }
    var pageTitle by remember { mutableStateOf("Modem Arayüzü") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    BackHandler(enabled = true) {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onClose()
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = bgColor) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(cardBg)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = {
                    val wv = webViewRef
                    if (wv != null && wv.canGoBack()) wv.goBack() else onClose()
                }) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Geri", tint = goldIcon)
                }
                Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text(
                        text = pageTitle,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = currentUrl,
                        fontSize = 10.sp,
                        color = subTextColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = { webViewRef?.reload() }) {
                    Icon(Icons.Default.Refresh, contentDescription = "Yenile", tint = emerald)
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Default.Close, contentDescription = "Kapat", tint = Color(0xFFEF4444))
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(goldBorder.copy(alpha = 0.6f))
            )
            AndroidView(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(
                            if (isDarkTheme) android.graphics.Color.parseColor("#0E1411")
                            else android.graphics.Color.parseColor("#F4F7F5")
                        )
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                if (!url.isNullOrBlank()) currentUrl = url
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onReceivedTitle(view: WebView?, title: String?) {
                                super.onReceivedTitle(view, title)
                                if (!title.isNullOrBlank()) pageTitle = title
                            }
                        }
                        loadUrl(initialUrl)
                        webViewRef = this
                    }
                }
            )
        }
    }
}
