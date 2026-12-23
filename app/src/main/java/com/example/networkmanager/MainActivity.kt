package com.example.networkmanager

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.Button
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val networkManager = NetworkManager()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    NetworkManagerScreen(
                        networkManager = networkManager,
                        runAsync = { block ->
                            lifecycleScope.launch(Dispatchers.IO) { block() }
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun NetworkManagerScreen(
    networkManager: NetworkManager,
    runAsync: (suspend () -> Unit) -> Unit
) {
    var devices by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var blockedIps by remember { mutableStateOf<Set<String>>(emptySet()) }
    var statusText by remember { mutableStateOf("Taramak için butona basın.") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Button(
            onClick = {
                statusText = "Taranıyor..."
                runAsync {
                    val found = networkManager.getConnectedDevices()
                    withContext(Dispatchers.Main) {
                        devices = found
                        statusText = "${found.size} cihaz bulundu."
                    }
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Cihazları Tara")
        }

        Spacer(modifier = Modifier.height(8.dp))
        Text(text = statusText)
        Spacer(modifier = Modifier.height(8.dp))

        LazyColumn(modifier = Modifier.weight(1f)) {
            items(devices) { (ip, mac) ->
                val isBlocked = blockedIps.contains(ip)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(text = "IP: $ip")
                        Text(text = "MAC: $mac")
                    }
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
                        }
                    ) {
                        Text(if (isBlocked) "Aç" else "Kes")
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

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
            modifier = Modifier.fillMaxWidth(),
            enabled = blockedIps.isNotEmpty()
        ) {
            Text("Tümünü Sıfırla")
        }
    }
}
