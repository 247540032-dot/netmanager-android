package com.example.networkmanager

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.example.networkmanager.core.BurstAndSeismographEngine
import com.example.networkmanager.core.CaptureHonesty
import com.example.networkmanager.core.CommandResult
import com.example.networkmanager.core.DeviceIdentityResolver
import com.example.networkmanager.core.MonitorSettings
import com.example.networkmanager.core.NetworkManagerBridge
import com.example.networkmanager.core.RollbackRegistry
import com.example.networkmanager.core.SeismographConfig
import com.example.networkmanager.core.SeismographFrame
import com.example.networkmanager.core.SharedPrefsLabelStore
import com.example.networkmanager.core.TrafficSample
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val networkManager = NetworkManager()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            NetManagerApp(networkManager)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        networkManager.stopArpSpoof(null)
    }
}

@Composable
fun NetManagerApp(networkManager: NetworkManager = remember { NetworkManager() }) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("netmanager_prefs", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()

    var isDarkTheme by remember { mutableStateOf(prefs.getBoolean("dark_theme", true)) }
    var hideIpv6 by remember { mutableStateOf(prefs.getBoolean("hide_ipv6", true)) }
    var interfaceName by remember { mutableStateOf(prefs.getString("iface", "wlan0") ?: "wlan0") }
    var seismographWindowSeconds by remember { mutableStateOf(20) }

    val labelStore = remember {
        SharedPrefsLabelStore(
            readMap = {
                prefs.all.filterKeys { it.startsWith("name_") }
                    .mapKeys { it.key.removePrefix("name_").uppercase() }
                    .mapValues { it.value.toString() }
            },
            writeEntry = { mac, label ->
                val key = "name_${mac.uppercase()}"
                if (label == null) prefs.edit().remove(key).apply()
                else prefs.edit().putString(key, label).apply()
            },
            clearEntries = {
                val editor = prefs.edit()
                prefs.all.keys.filter { it.startsWith("name_") }.forEach { editor.remove(it) }
                editor.apply()
            }
        )
    }

    val identityResolver = remember { DeviceIdentityResolver(labelStore) }
    val burstEngine = remember {
        BurstAndSeismographEngine(SeismographConfig(windowSeconds = seismographWindowSeconds))
    }
    val rollbackRegistry = remember {
        RollbackRegistry { cmd ->
            try {
                val p = Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
                val out = p.inputStream.bufferedReader().readText().trim()
                val err = p.errorStream.bufferedReader().readText().trim()
                val code = p.waitFor()
                CommandResult(
                    command = cmd,
                    exitCode = code,
                    verified = code == 0,
                    detail = if (out.isNotEmpty()) out else err
                )
            } catch (e: Exception) {
                CommandResult(
                    command = cmd,
                    exitCode = -1,
                    verified = false,
                    detail = e.message ?: "Bilinmeyen hata"
                )
            }
        }
    }
    val bridge = remember {
        NetworkManagerBridge(
            identityResolver = identityResolver,
            burstEngine = burstEngine,
            rollbackRegistry = rollbackRegistry,
            settings = MonitorSettings(
                nightMode = isDarkTheme,
                hideIpv6 = hideIpv6,
                seismographWindowSeconds = seismographWindowSeconds
            )
        )
    }

    var devices by remember { mutableStateOf<List<NetworkDevice>>(emptyList()) }
    var blockedIps by remember { mutableStateOf<Set<String>>(emptySet()) }
    var activeMitmIps by remember { mutableStateOf<Set<String>>(emptySet()) }
    var deviceNames by remember {
        mutableStateOf(
            prefs.all.filterKeys { it.startsWith("name_") }
                .mapKeys { it.key.removePrefix("name_").uppercase() }
                .mapValues { it.value.toString() }
        )
    }

    var gatewayIp by remember { mutableStateOf<String?>(null) }
    var rootAvailable by remember { mutableStateOf<Boolean?>(null) }
    var selectedTab by remember { mutableStateOf(0) }
    var isScanning by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("Taramak için butona dokunun.") }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var showLogsDialog by remember { mutableStateOf(false) }
    var logEntries by remember { mutableStateOf<List<String>>(emptyList()) }
    var editingMac by remember { mutableStateOf<String?>(null) }
    var editingNameInput by remember { mutableStateOf("") }
    var monitorTargetIp by remember { mutableStateOf<String?>(null) }
    var trafficEntries by remember { mutableStateOf<List<TrafficEntry>>(emptyList()) }
    var monitorAlive by remember { mutableStateOf(true) }
    var seismographFrame by remember { mutableStateOf<SeismographFrame?>(null) }
    var lastSampleSignature by remember { mutableStateOf("") }
    var surfaceTargetDevice by remember { mutableStateOf<NetworkDevice?>(null) }
    var surfaceScanResult by remember { mutableStateOf<SurfaceScanResult?>(null) }
    var isSurfaceScanning by remember { mutableStateOf(false) }

    val bgColor = if (isDarkTheme) Color(0xFF0E1411) else Color(0xFFF4F7F5)
    val cardBg = if (isDarkTheme) Color(0xFF151E1A) else Color(0xFFFFFFFF)
    val textColor = if (isDarkTheme) Color(0xFFECF3EF) else Color(0xFF16211B)
    val subTextColor = if (isDarkTheme) Color(0xFF9EB0A6) else Color(0xFF5A6B62)
    val emerald = Color(0xFF10B981)
    val emeraldDark = Color(0xFF0B6E4F)
    val goldBorder = if (isDarkTheme) Color(0xFF8C7332) else Color(0xFFD1B36A)
    val goldIcon = if (isDarkTheme) Color(0xFFD4AF37) else Color(0xFFC49B2A)
    val dangerRed = Color(0xFFEF4444)

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            window.statusBarColor = bgColor.toArgb()
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !isDarkTheme
        }
    }

    LaunchedEffect(Unit) {
        val ok = withContext(Dispatchers.IO) {
            val rootOk = networkManager.checkRoot()
            networkManager.checkOrphanedNetworkState()
            rootOk
        }
        rootAvailable = ok
        logEntries = networkManager.logs
    }

    LaunchedEffect(interfaceName) {
        gatewayIp = withContext(Dispatchers.IO) {
            networkManager.findGatewayIpAddress(interfaceName)
        }
    }

    LaunchedEffect(isDarkTheme, hideIpv6, seismographWindowSeconds) {
        bridge.updateSettings(
            bridge.currentSettings().copy(
                nightMode = isDarkTheme,
                hideIpv6 = hideIpv6,
                seismographWindowSeconds = seismographWindowSeconds
            )
        )
    }

    LaunchedEffect(monitorTargetIp, seismographWindowSeconds) {
        lastSampleSignature = ""
        while (monitorTargetIp != null) {
            val target = monitorTargetIp!!
            val targetMac = devices.firstOrNull { it.ip == target }?.mac?.uppercase() ?: target
            val (entries, alive, frame) = withContext(Dispatchers.IO) {
                val e = networkManager.getTrafficEntries(target)
                val a = networkManager.isMonitorActive(target)
                val nowMs = System.currentTimeMillis()
                val dnsSum = e.filter { it.type.equals("DNS", ignoreCase = true) }.sumOf { it.count }
                val sniSum = e.filter {
                    it.type.equals("SNI", ignoreCase = true) ||
                        it.type.equals("HTTPS", ignoreCase = true) ||
                        it.type.equals("TLS", ignoreCase = true)
                }.sumOf { it.count }
                val sig = "$dnsSum:$sniSum:${e.size}"
                if (sig != lastSampleSignature) {
                    lastSampleSignature = sig
                    val recentDns = e.filter {
                        it.type.equals("DNS", ignoreCase = true) && (nowMs - it.timestampMs <= 3000L)
                    }.sumOf { it.count.coerceAtLeast(1) }
                    val recentSni = e.filter {
                        (it.type.equals("SNI", ignoreCase = true) ||
                            it.type.equals("HTTPS", ignoreCase = true) ||
                            it.type.equals("TLS", ignoreCase = true)) &&
                            (nowMs - it.timestampMs <= 3000L)
                    }.sumOf { it.count.coerceAtLeast(1) }
                    if (recentDns > 0 || recentSni > 0) {
                        bridge.ingestTrafficSample(
                            mac = targetMac,
                            sample = TrafficSample(
                                timestampMs = nowMs,
                                dnsEvents = recentDns,
                                sniOrConnEvents = recentSni,
                                captureHonesty = CaptureHonesty.CAPTURED
                            )
                        )
                    }
                }
                val f = bridge.buildSeismograph(targetMac, nowMs)
                Triple(e, a, f)
            }
            trafficEntries = entries
            monitorAlive = alive
            seismographFrame = frame
            delay(350)
        }
    }

    fun refreshLogs() {
        logEntries = networkManager.logs
    }

    fun scanDevices() {
        isScanning = true
        statusText = "Ağ taranıyor ($interfaceName)..."
        scope.launch(Dispatchers.IO) {
            val gw = networkManager.findGatewayIpAddress(interfaceName)
            val result = networkManager.getConnectedDevices(interfaceName, hideIpv6)
            withContext(Dispatchers.Main) {
                gatewayIp = gw
                devices = result
                isScanning = false
                statusText = "${result.size} cihaz listelendi ($interfaceName)"
                refreshLogs()
            }
        }
    }

    val displayedDevices = if (selectedTab == 0) {
        devices
    } else {
        devices.filter { blockedIps.contains(it.ip) }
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
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(
                                    when (rootAvailable) {
                                        true -> emerald
                                        false -> dangerRed
                                        null -> goldIcon
                                    }
                                )
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "NetManager",
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            color = textColor
                        )
                    }
                    Text(
                        text = buildString {
                            append(if (gatewayIp != null) "Ağ Geçidi: $gatewayIp" else "Ağ Geçidi: Bulunamadı")
                            append(" • Root: ")
                            append(
                                when (rootAvailable) {
                                    true -> "OK"
                                    false -> "YOK"
                                    null -> "..."
                                }
                            )
                        },
                        fontSize = 12.sp,
                        color = subTextColor,
                        modifier = Modifier.padding(start = 20.dp, top = 2.dp)
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(cardBg)
                            .clickable {
                                refreshLogs()
                                showLogsDialog = true
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = CircleShape,
                            border = BorderStroke(1.dp, goldBorder),
                            color = Color.Transparent,
                            modifier = Modifier.fillMaxSize()
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Info,
                                    contentDescription = "Loglar",
                                    tint = emerald
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(cardBg)
                            .clickable { showSettingsDialog = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = CircleShape,
                            border = BorderStroke(1.dp, goldBorder),
                            color = Color.Transparent,
                            modifier = Modifier.fillMaxSize()
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Settings,
                                    contentDescription = "Ayarlar",
                                    tint = goldIcon
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Card(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    backgroundColor = cardBg,
                    border = BorderStroke(1.dp, goldBorder),
                    elevation = 0.dp
                ) {
                    Column(
                        modifier = Modifier.padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "${devices.size}",
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            color = emerald
                        )
                        Text(
                            text = "Bulunan Cihaz",
                            fontSize = 12.sp,
                            color = subTextColor
                        )
                    }
                }

                Card(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    backgroundColor = cardBg,
                    border = BorderStroke(1.dp, goldBorder),
                    elevation = 0.dp
                ) {
                    Column(
                        modifier = Modifier.padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "${blockedIps.size}",
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            color = dangerRed
                        )
                        Text(
                            text = "Engellenen",
                            fontSize = 12.sp,
                            color = subTextColor
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Button(
                onClick = { scanDevices() },
                enabled = !isScanning,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = emerald,
                    contentColor = Color(0xFF071A12)
                ),
                elevation = ButtonDefaults.elevation(0.dp)
            ) {
                Text(
                    text = if (isScanning) "Taranıyor..." else "Cihazları Tara",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = statusText,
                fontSize = 13.sp,
                color = subTextColor
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = { selectedTab = 0 },
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, goldBorder),
                    colors = ButtonDefaults.buttonColors(
                        backgroundColor = if (selectedTab == 0) emeraldDark else cardBg,
                        contentColor = if (selectedTab == 0) Color.White else textColor
                    ),
                    elevation = ButtonDefaults.elevation(0.dp)
                ) {
                    Text(
                        text = "Tümü (${devices.size})",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Button(
                    onClick = { selectedTab = 1 },
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, goldBorder),
                    colors = ButtonDefaults.buttonColors(
                        backgroundColor = if (selectedTab == 1) emeraldDark else cardBg,
                        contentColor = if (selectedTab == 1) Color.White else textColor
                    ),
                    elevation = ButtonDefaults.elevation(0.dp)
                ) {
                    Text(
                        text = "Engellenenler (${blockedIps.size})",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Box(modifier = Modifier.weight(1f)) {
                if (displayedDevices.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Listelenecek cihaz yok.",
                            fontSize = 14.sp,
                            color = subTextColor
                        )
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(displayedDevices, key = { it.ip }) { device ->
                            val ip = device.ip
                            val mac = device.mac
                            val macKey = mac.uppercase()
                            val isBlocked = blockedIps.contains(ip)
                            val isMitmActive = activeMitmIps.contains(ip)
                            val isProtected = device.isSelf || device.isGateway
                            val customName = deviceNames[macKey]

                            Card(
                                shape = RoundedCornerShape(16.dp),
                                backgroundColor = cardBg,
                                border = BorderStroke(
                                    1.dp,
                                    if (isMitmActive) emerald else goldBorder
                                ),
                                elevation = 0.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = device.isGateway) {
                                        val uri = Uri.parse("http://$ip")
                                        try {
                                            val chromeIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                                                setPackage("com.android.chrome")
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            }
                                            context.startActivity(chromeIntent)
                                        } catch (_: Exception) {
                                            try {
                                                context.startActivity(
                                                    Intent(Intent.ACTION_VIEW, uri).apply {
                                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                    }
                                                )
                                            } catch (_: Exception) {
                                                Toast.makeText(
                                                    context,
                                                    "Modem arayüzü açılamadı: $ip",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                    }
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(10.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    when {
                                                        isBlocked -> dangerRed
                                                        isProtected -> goldIcon
                                                        else -> emerald
                                                    }
                                                )
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))

                                        Column(modifier = Modifier.weight(1f)) {
                                            val displayTitle = when {
                                                !customName.isNullOrBlank() -> customName
                                                !device.hostName.isNullOrBlank() -> device.hostName
                                                !device.vendor.isNullOrBlank() -> "${device.vendor} Cihazı"
                                                else -> "Bilinmeyen Cihaz"
                                            }
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    text = displayTitle,
                                                    fontSize = 15.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = textColor,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Icon(
                                                    imageVector = Icons.Default.Edit,
                                                    contentDescription = "İsim Düzenle",
                                                    tint = goldIcon,
                                                    modifier = Modifier
                                                        .size(16.dp)
                                                        .clickable {
                                                            editingMac = macKey
                                                            editingNameInput = customName ?: ""
                                                        }
                                                )
                                            }
                                            Text(
                                                text = "IP: $ip",
                                                fontSize = 12.sp,
                                                color = subTextColor,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                            Text(
                                                text = "MAC: $mac" + if (device.state.isNotBlank()) " • ${device.state}" else "",
                                                fontSize = 11.sp,
                                                color = subTextColor,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                            if (device.isGateway) {
                                                Text(
                                                    text = "◆ Modem (Gateway) • Korumalı (Chrome'da açmak için dokun)",
                                                    fontSize = 11.sp,
                                                    color = goldIcon,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            } else if (device.isSelf) {
                                                Text(
                                                    text = "◆ Bu Cihaz • Korumalı",
                                                    fontSize = 11.sp,
                                                    color = goldIcon,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            } else if (isMitmActive) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Text(
                                                        text = "● ARP/MITM Aktif",
                                                        fontSize = 11.sp,
                                                        color = emerald,
                                                        fontWeight = FontWeight.SemiBold,
                                                        softWrap = false
                                                    )
                                                    Text(
                                                        text = "[Canlı Monitör]",
                                                        fontSize = 11.sp,
                                                        color = goldIcon,
                                                        fontWeight = FontWeight.Bold,
                                                        softWrap = false,
                                                        modifier = Modifier.clickable {
                                                            monitorTargetIp = ip
                                                            trafficEntries = networkManager.getTrafficEntries(ip)
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (!isProtected) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            if (isMitmActive) {
                                                Button(
                                                    onClick = {
                                                        monitorTargetIp = ip
                                                        trafficEntries = networkManager.getTrafficEntries(ip)
                                                    },
                                                    modifier = Modifier.weight(1f),
                                                    shape = RoundedCornerShape(10.dp),
                                                    colors = ButtonDefaults.buttonColors(
                                                        backgroundColor = emerald,
                                                        contentColor = Color(0xFF061A12)
                                                    ),
                                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                                                    elevation = ButtonDefaults.elevation(0.dp)
                                                ) {
                                                    Text("Panel", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                                                }
                                            }

                                            Button(
                                                onClick = {
                                                    scope.launch(Dispatchers.IO) {
                                                        if (isMitmActive) {
                                                            networkManager.stopArpSpoof(ip)
                                                            withContext(Dispatchers.Main) {
                                                                activeMitmIps = activeMitmIps - ip
                                                                if (monitorTargetIp == ip) monitorTargetIp = null
                                                                refreshLogs()
                                                                Toast.makeText(context, "ARP durduruldu: $ip", Toast.LENGTH_SHORT).show()
                                                            }
                                                        } else {
                                                            val (ok, msg) = networkManager.startArpSpoof(context, ip, interfaceName)
                                                            withContext(Dispatchers.Main) {
                                                                if (ok) {
                                                                    activeMitmIps = activeMitmIps + ip
                                                                    networkManager.startTrafficMonitor(context, ip, interfaceName)
                                                                    monitorTargetIp = ip
                                                                }
                                                                refreshLogs()
                                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                            }
                                                        }
                                                    }
                                                },
                                                modifier = Modifier.weight(1f),
                                                shape = RoundedCornerShape(10.dp),
                                                colors = ButtonDefaults.buttonColors(
                                                    backgroundColor = if (isMitmActive) goldIcon else emeraldDark,
                                                    contentColor = if (isMitmActive) Color.Black else Color.White
                                                ),
                                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                                                elevation = ButtonDefaults.elevation(0.dp)
                                            ) {
                                                Text(if (isMitmActive) "Durdur" else "MITM", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                                            }

                                            Button(
                                                onClick = {
                                                    scope.launch(Dispatchers.IO) {
                                                        if (isBlocked) {
                                                            val ok = networkManager.unblockDevice(ip)
                                                            networkManager.stopArpSpoof(ip)
                                                            withContext(Dispatchers.Main) {
                                                                if (ok) {
                                                                    blockedIps = blockedIps - ip
                                                                    activeMitmIps = activeMitmIps - ip
                                                                    if (monitorTargetIp == ip) monitorTargetIp = null
                                                                }
                                                                refreshLogs()
                                                                Toast.makeText(context, if (ok) "Cihaz açıldı: $ip" else "Açılamadı", Toast.LENGTH_SHORT).show()
                                                            }
                                                        } else {
                                                            val (ok, msg) = networkManager.blockDevice(context, ip, interfaceName)
                                                            withContext(Dispatchers.Main) {
                                                                if (ok) {
                                                                    blockedIps = blockedIps + ip
                                                                    activeMitmIps = activeMitmIps + ip
                                                                }
                                                                refreshLogs()
                                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                            }
                                                        }
                                                    }
                                                },
                                                modifier = Modifier.weight(1f),
                                                shape = RoundedCornerShape(10.dp),
                                                colors = ButtonDefaults.buttonColors(
                                                    backgroundColor = if (isBlocked) emerald else dangerRed,
                                                    contentColor = Color.White
                                                ),
                                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                                                elevation = ButtonDefaults.elevation(0.dp)
                                            ) {
                                                Text(if (isBlocked) "Aç" else "Kes", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                                            }

                                            Button(
                                                onClick = {
                                                    surfaceTargetDevice = device
                                                    surfaceScanResult = null
                                                    isSurfaceScanning = true
                                                    scope.launch(Dispatchers.IO) {
                                                        val res = networkManager.scanDeviceSurface(ip)
                                                        withContext(Dispatchers.Main) {
                                                            surfaceScanResult = res
                                                            isSurfaceScanning = false
                                                            refreshLogs()
                                                        }
                                                    }
                                                },
                                                modifier = Modifier.weight(1f),
                                                shape = RoundedCornerShape(10.dp),
                                                colors = ButtonDefaults.buttonColors(backgroundColor = cardBg, contentColor = goldIcon),
                                                border = BorderStroke(1.dp, goldBorder),
                                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                                                elevation = ButtonDefaults.elevation(0.dp)
                                            ) {
                                                Text("Yüzey", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Button(
                onClick = {
                    scope.launch(Dispatchers.IO) {
                        blockedIps.forEach { networkManager.unblockDevice(it) }
                        networkManager.stopArpSpoof(null)
                        bridge.rollbackAllSafe()
                        withContext(Dispatchers.Main) {
                            blockedIps = emptySet()
                            activeMitmIps = emptySet()
                            monitorTargetIp = null
                            seismographFrame = null
                            refreshLogs()
                            Toast.makeText(context, "Tüm engeller sıfırlandı.", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                enabled = blockedIps.isNotEmpty() || activeMitmIps.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = cardBg,
                    contentColor = textColor,
                    disabledBackgroundColor = if (isDarkTheme) Color(0xFF1A221E) else Color(0xFFE5EAE7),
                    disabledContentColor = subTextColor
                ),
                elevation = ButtonDefaults.elevation(0.dp)
            ) {
                Text("Tüm Engelleri Sıfırla", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }

    if (monitorTargetIp != null) {
        val target = monitorTargetIp!!
        MonitorDashboardScreen(
            targetIp = target,
            trafficEntries = trafficEntries,
            isDarkTheme = isDarkTheme,
            isMonitorAlive = monitorAlive,
            seismographFrame = seismographFrame,
            windowSeconds = seismographWindowSeconds,
            onWindowChange = { seismographWindowSeconds = it },
            onRefresh = {
                scope.launch(Dispatchers.IO) {
                    val fresh = networkManager.getTrafficEntries(target)
                    val alive = networkManager.isMonitorActive(target)
                    withContext(Dispatchers.Main) {
                        trafficEntries = fresh
                        monitorAlive = alive
                        Toast.makeText(context, "Akış yenilendi", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onShareReport = {
                scope.launch(Dispatchers.IO) {
                    val report = networkManager.exportSessionReport(target)
                    withContext(Dispatchers.Main) {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "NetManager Raporu - $target")
                            putExtra(Intent.EXTRA_TEXT, report)
                        }
                        context.startActivity(Intent.createChooser(intent, "Oturum Raporunu Paylaş"))
                    }
                }
            },
            onClear = {
                networkManager.clearTrafficEntries(target)
                trafficEntries = emptyList()
            },
            onBack = { monitorTargetIp = null }
        )
    }

    if (showLogsDialog) {
        AlertDialog(
            onDismissRequest = { showLogsDialog = false },
            backgroundColor = cardBg,
            title = { Text("İşlem Kayıtları (Log)", color = emerald, fontWeight = FontWeight.Bold) },
            text = {
                Box(modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 320.dp)) {
                    if (logEntries.isEmpty()) {
                        Text("Henüz kayıt yok.", color = subTextColor, fontSize = 13.sp)
                    } else {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(logEntries) { entry ->
                                Text(entry, color = textColor, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showLogsDialog = false }) { Text("Kapat", color = emerald, fontWeight = FontWeight.Bold) } },
            dismissButton = { TextButton(onClick = { networkManager.clearLogs(); refreshLogs() }) { Text("Temizle", color = subTextColor) } }
        )
    }

    if (showSettingsDialog) {
        AlertDialog(
            onDismissRequest = { showSettingsDialog = false },
            backgroundColor = cardBg,
            title = { Text("Ayarlar", color = goldIcon, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Text("Gece Modu", color = textColor)
                        Switch(isDarkTheme, { isDarkTheme = it; prefs.edit().putBoolean("dark_theme", it).apply() }, colors = SwitchDefaults.colors(checkedThumbColor = emerald))
                    }
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Text("IPv6 Adreslerini Gizle", color = textColor)
                        Switch(hideIpv6, { hideIpv6 = it; prefs.edit().putBoolean("hide_ipv6", it).apply() }, colors = SwitchDefaults.colors(checkedThumbColor = emerald))
                    }
                    OutlinedTextField(
                        value = interfaceName,
                        onValueChange = { interfaceName = it.trim(); prefs.edit().putString("iface", interfaceName).apply() },
                        label = { Text("Ağ Arayüzü (Örn: wlan0)", color = subTextColor) },
                        singleLine = true,
                        colors = TextFieldDefaults.outlinedTextFieldColors(textColor = textColor, focusedBorderColor = emerald, unfocusedBorderColor = goldBorder)
                    )
                }
            },
            confirmButton = { TextButton(onClick = { showSettingsDialog = false }) { Text("Kapat", color = emerald, fontWeight = FontWeight.Bold) } }
        )
    }

    if (editingMac != null) {
        val targetMac = editingMac!!
        AlertDialog(
            onDismissRequest = { editingMac = null },
            backgroundColor = cardBg,
            title = { Text("Cihaza İsim Ver", color = goldIcon, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = editingNameInput,
                    onValueChange = { editingNameInput = it },
                    label = { Text("Cihaz Adı (Örn: TV, Laptop)", color = subTextColor) },
                    singleLine = true,
                    colors = TextFieldDefaults.outlinedTextFieldColors(textColor = textColor, focusedBorderColor = emerald, unfocusedBorderColor = goldBorder)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val trimmed = editingNameInput.trim()
                    if (trimmed.isEmpty()) {
                        labelStore.remove(targetMac)
                        deviceNames = deviceNames - targetMac
                    } else {
                        labelStore.saveManual(targetMac, trimmed)
                        deviceNames = deviceNames + (targetMac to trimmed)
                    }
                    editingMac = null
                }) { Text("Kaydet", color = emerald, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { editingMac = null }) { Text("İptal", color = subTextColor) } }
        )
    }

    if (surfaceTargetDevice != null) {
        val targetDev = surfaceTargetDevice!!
        val res = surfaceScanResult
        AlertDialog(
            onDismissRequest = { if (!isSurfaceScanning) { surfaceTargetDevice = null; surfaceScanResult = null } },
            backgroundColor = cardBg,
            title = {
                Column {
                    Text("Yüzey & Keşif • ${targetDev.ip}", color = emerald, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    if (res != null) {
                        Text("${res.deviceClass} • Risk: ${res.riskLevel} (${res.scannedAt})", color = goldIcon, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            },
            text = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                        .heightIn(min = 120.dp, max = 320.dp)
                ) {
                    if (isSurfaceScanning) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 20.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator(color = emerald)
                            Spacer(Modifier.height(12.dp))
                            Text(
                                "Port, banner ve RTSP taranıyor...",
                                color = subTextColor,
                                fontSize = 13.sp
                            )
                        }
                    } else if (res == null || res.findings.isEmpty()) {
                        Text("Açık servis veya kamera portu bulunamadı.", color = subTextColor, fontSize = 13.sp)
                    } else {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(res.findings, key = { it.port }) { finding ->
                                Card(
                                    backgroundColor = bgColor,
                                    border = BorderStroke(1.dp, if (finding.isCameraStream) emerald else goldBorder),
                                    shape = RoundedCornerShape(10.dp),
                                    elevation = 0.dp,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(Modifier.padding(10.dp)) {
                                        Text("Port ${finding.port} • ${finding.service}", color = if (finding.isCameraStream) emerald else textColor, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                        if (finding.banner.isNotBlank()) Text(finding.banner, color = subTextColor, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                                        if (finding.isCameraStream) Text("RTSP: rtsp://${targetDev.ip}:${finding.port}/", color = goldIcon, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { surfaceTargetDevice = null; surfaceScanResult = null }) { Text("Kapat", color = emerald, fontWeight = FontWeight.Bold) } },
            dismissButton = {
                TextButton(
                    enabled = !isSurfaceScanning,
                    onClick = {
                        isSurfaceScanning = true
                        surfaceScanResult = null
                        scope.launch(Dispatchers.IO) {
                            val fresh = networkManager.scanDeviceSurface(targetDev.ip)
                            withContext(Dispatchers.Main) { surfaceScanResult = fresh; isSurfaceScanning = false; refreshLogs() }
                        }
                    }
                ) { Text("Tekrar Tara", color = goldIcon) }
            }
        )
    }
}
