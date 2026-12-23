package com.example.networkmanager

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Saray Stili Renk Paleti (Zümrüt Yeşili + Mat Altın)
val EmeraldPrimary = Color(0xFF2ECC71)
val EmeraldDark = Color(0xFF1E8449)
val GoldAccent = Color(0xFFD4AF37)
val GoldBorderDark = Color(0x55D4AF37)
val GoldBorderLight = Color(0x88B7950B)
val RubyBlocked = Color(0xFFE74C3C)

class MainActivity : ComponentActivity() {
    private val networkManager = NetworkManager()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            NetworkManagerApp(
                networkManager = networkManager,
                runAsync = { block ->
                    lifecycleScope.launch(Dispatchers.IO) { block() }
                }
            )
        }
    }
}

@Composable
fun NetworkManagerApp(
    networkManager: NetworkManager,
    runAsync: (suspend () -> Unit) -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("netmanager_prefs", Context.MODE_PRIVATE) }

    var isDarkMode by remember { mutableStateOf(prefs.getBoolean("dark_mode", true)) }
    var hideIpv6 by remember { mutableStateOf(prefs.getBoolean("hide_ipv6", true)) }
    var interfaceName by remember { mutableStateOf(prefs.getString("iface", "wlan0") ?: "wlan0") }

    var devices by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var blockedIps by remember { mutableStateOf<Set<String>>(emptySet()) }
    var deviceNames by remember {
        val map = mutableMapOf<String, String>()
        prefs.all.forEach { (key, value) ->
            if (key.startsWith("name_") && value is String) {
                map[key.removePrefix("name_")] = value
            }
        }
        mutableStateOf(map.toMap())
    }

    var selectedTab by remember { mutableStateOf(0) } // 0: Tümü, 1: Engellenenler
    var statusText by remember { mutableStateOf("Taramak için butona dokunun.") }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var editingDeviceMac by remember { mutableStateOf<String?>(null) }
    var editingNameText by remember { mutableStateOf("") }

    // Tema Renkleri
    val bgColor = if (isDarkMode) Color(0xFF0E1311) else Color(0xFFF2F6F4)
    val cardColor = if (isDarkMode) Color(0xFF161F1B) else Color(0xFFFFFFFF)
    val textColor = if (isDarkMode) Color(0xFFF0F4F1) else Color(0xFF14211B)
    val subTextColor = if (isDarkMode) Color(0xFF9EB0A6) else Color(0xFF566B61)
    val borderColor = if (isDarkMode) GoldBorderDark else GoldBorderLight

    val filteredDevices = if (selectedTab == 0) {
        devices
    } else {
        devices.filter { blockedIps.contains(it.first) }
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
            // Üst Başlık ve Altın Ayarlar Çarkı
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(EmeraldPrimary)
                            .border(1.dp, GoldAccent, CircleShape)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "NetManager",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = textColor
                    )
                }

                IconButton(
                    onClick = { showSettingsDialog = true },
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(cardColor)
                        .border(1.dp, GoldAccent.copy(alpha = 0.7f), CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = "Ayarlar",
                        tint = GoldAccent
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Özet Kartları (Aktif / Engelli)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Card(
                    modifier = Modifier.weight(1f),
                    backgroundColor = cardColor,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, borderColor),
                    elevation = 0.dp
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "${devices.size}",
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            color = EmeraldPrimary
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
                    backgroundColor = cardColor,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, borderColor),
                    elevation = 0.dp
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "${blockedIps.size}",
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            color = RubyBlocked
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

            // Cihazları Tara Butonu
            Button(
                onClick = {
                    statusText = "Ağ taranıyor..."
                    runAsync {
                        val found = networkManager.getConnectedDevices(
                            interfaceName = interfaceName,
                            hideIpv6 = hideIpv6
                        )
                        withContext(Dispatchers.Main) {
                            devices = found
                            statusText = "${found.size} cihaz listelendi ($interfaceName)"
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = EmeraldPrimary,
                    contentColor = Color(0xFF0A1F12)
                ),
                border = BorderStroke(1.dp, GoldAccent.copy(alpha = 0.6f))
            ) {
                Text(
                    text = "Cihazları Tara",
                    fontSize = 15.sp,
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

            // Sekmeler (Tümü / Engellenenler)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { selectedTab = 0 },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        backgroundColor = if (selectedTab == 0) EmeraldDark else cardColor,
                        contentColor = if (selectedTab == 0) Color.White else subTextColor
                    ),
                    border = BorderStroke(
                        1.dp,
                        if (selectedTab == 0) GoldAccent else borderColor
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
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        backgroundColor = if (selectedTab == 1) RubyBlocked else cardColor,
                        contentColor = if (selectedTab == 1) Color.White else subTextColor
                    ),
                    border = BorderStroke(
                        1.dp,
                        if (selectedTab == 1) GoldAccent else borderColor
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

            // Cihaz Listesi
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (filteredDevices.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (selectedTab == 1) "Henüz engellenen cihaz yok." else "Listelenecek cihaz yok.",
                                color = subTextColor,
                                fontSize = 14.sp
                            )
                        }
                    }
                } else {
                    items(filteredDevices) { (ip, mac) ->
                        val isBlocked = blockedIps.contains(ip)
                        val customName = deviceNames[mac]

                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            backgroundColor = cardColor,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(
                                1.dp,
                                if (isBlocked) RubyBlocked.copy(alpha = 0.7f) else borderColor
                            ),
                            elevation = 0.dp
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .clip(CircleShape)
                                            .background(if (isBlocked) RubyBlocked else EmeraldPrimary)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                text = if (!customName.isNullOrBlank()) customName else ip,
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = textColor
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            IconButton(
                                                onClick = {
                                                    editingDeviceMac = mac
                                                    editingNameText = customName ?: ""
                                                },
                                                modifier = Modifier.size(24.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Edit,
                                                    contentDescription = "İsim Ver",
                                                    tint = GoldAccent,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            }
                                        }
                                        if (!customName.isNullOrBlank()) {
                                            Text(
                                                text = "IP: $ip",
                                                fontSize = 12.sp,
                                                color = subTextColor
                                            )
                                        }
                                        Text(
                                            text = "MAC: $mac",
                                            fontSize = 12.sp,
                                            color = subTextColor
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.width(8.dp))

                                Button(
                                    onClick = {
                                        runAsync {
                                            val success = if (isBlocked) {
                                                networkManager.unblockDevice(ip)
                                            } else {
                                                networkManager.blockDevice(ip)
                                            }
                                            if (success) {
                                                withContext(Dispatchers.Main) {
                                                    blockedIps = if (isBlocked) {
                                                        blockedIps - ip
                                                    } else {
                                                        blockedIps + ip
                                                    }
                                                }
                                            }
                                        }
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        backgroundColor = if (isBlocked) EmeraldPrimary else RubyBlocked,
                                        contentColor = if (isBlocked) Color(0xFF0A1F12) else Color.White
                                    )
                                ) {
                                    Text(
                                        text = if (isBlocked) "Aç" else "Kes",
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Tümünü Sıfırla Butonu
            Button(
                onClick = {
                    val ipsToReset = blockedIps.toList()
                    runAsync {
                        ipsToReset.forEach { ip ->
                            networkManager.unblockDevice(ip)
                        }
                        withContext(Dispatchers.Main) {
                            blockedIps = emptySet()
                            statusText = "Tüm engeller kaldırıldı."
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
                shape = RoundedCornerShape(12.dp),
                enabled = blockedIps.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = GoldAccent,
                    contentColor = Color(0xFF141414),
                    disabledBackgroundColor = cardColor,
                    disabledContentColor = subTextColor.copy(alpha = 0.5f)
                )
            ) {
                Text(
                    text = "Tüm Engelleri Sıfırla",
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }

    // Ayar
