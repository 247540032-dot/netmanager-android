package com.example.networkmanager

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.networkmanager.core.CommandResult
import com.example.networkmanager.core.DeviceLabelRecord
import com.example.networkmanager.core.DoublePoleSeismographCanvas
import com.example.networkmanager.core.ManualLabelDialog
import com.example.networkmanager.core.MonitorSettings
import com.example.networkmanager.core.MonitorSettingsPanel
import com.example.networkmanager.core.MonitoredDeviceUi
import com.example.networkmanager.core.PrivacyFormatter

data class MonitorScreenState(
    val settings: MonitorSettings = MonitorSettings(),
    val devices: List<MonitoredDeviceUi> = emptyList(),
    val savedLabels: List<DeviceLabelRecord> = emptyList(),
    val auditLogs: List<CommandResult> = emptyList(),
    val activeWindowSeconds: Int = 20,
    val selectedMacForLabel: String? = null
)

@Composable
fun NetManagerRootScreen(
    state: MonitorScreenState,
    onUpdateSettings: (MonitorSettings) -> Unit,
    onWindowChange: (Int) -> Unit,
    onOpenLabelDialog: (String?) -> Unit,
    onSaveManualLabel: (mac: String, label: String) -> Unit,
    onDeleteLabel: (String) -> Unit,
    onClearAllLabels: () -> Unit,
    onBlockDevice: (MonitoredDeviceUi) -> Unit,
    onUnblockDevice: (MonitoredDeviceUi) -> Unit,
    onRollbackAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Cihazlar", "Sismograf", "Ayarlar")

    Column(modifier = modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = selectedTab) {
            tabs.forEachIndexed { index, title ->
                Tab(
                    selected = selectedTab == index,
                    onClick = { selectedTab = index },
                    text = { Text(title) }
                )
            }
        }

        when (selectedTab) {
            0 -> DevicesTab(
                devices = state.devices,
                hideIpv6 = state.settings.hideIpv6,
                onEditLabel = { mac -> onOpenLabelDialog(mac) },
                onBlockDevice = onBlockDevice,
                onUnblockDevice = onUnblockDevice
            )
            1 -> SeismographTab(
                devices = state.devices,
                nightMode = state.settings.nightMode,
                windowSeconds = state.activeWindowSeconds,
                onWindowChange = onWindowChange
            )
            2 -> MonitorSettingsPanel(
                settings = state.settings,
                savedLabels = state.savedLabels,
                auditLogs = state.auditLogs,
                onUpdateSettings = onUpdateSettings,
                onDeleteLabel = onDeleteLabel,
                onClearAllLabels = onClearAllLabels,
                onRollbackAll = onRollbackAll
            )
        }

        state.selectedMacForLabel?.let { mac ->
            val current = state.savedLabels.firstOrNull { it.mac == mac }?.label ?: ""
            ManualLabelDialog(
                mac = mac,
                currentLabel = current,
                onDismiss = { onOpenLabelDialog(null) },
                onSave = { label -> onSaveManualLabel(mac, label) }
            )
        }
    }
}

@Composable
private fun DevicesTab(
    devices: List<MonitoredDeviceUi>,
    hideIpv6: Boolean,
    onEditLabel: (String) -> Unit,
    onBlockDevice: (MonitoredDeviceUi) -> Unit,
    onUnblockDevice: (MonitoredDeviceUi) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(devices, key = { it.mac }) { dev ->
            val (ipv6Text, hasIpv6) = PrivacyFormatter.formatIpv6(dev.ipv6.orEmpty(), hideIpv6)
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${dev.identity.label} (${dev.identity.source.name})", style = MaterialTheme.typography.titleMedium)
                    Text("IP: ${dev.ip} · MAC: ${dev.mac}", style = MaterialTheme.typography.bodySmall)
                    if (hasIpv6) {
                        Text(if (hideIpv6) "IPv6 var (gizli)" else "IPv6: $ipv6Text", style = MaterialTheme.typography.bodySmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onEditLabel(dev.mac) }) { Text("Etiketle") }
                        if (dev.isBlocked) {
                            Button(onClick = { onUnblockDevice(dev) }) { Text("Engeli Kaldır") }
                        } else {
                            OutlinedButton(onClick = { onBlockDevice(dev) }) { Text("Engelle") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SeismographTab(
    devices: List<MonitoredDeviceUi>,
    nightMode: Boolean,
    windowSeconds: Int,
    onWindowChange: (Int) -> Unit
) {
    var selectedMac by remember(devices) { mutableStateOf(devices.firstOrNull()?.mac) }
    val activeDevice = devices.firstOrNull { it.mac == selectedMac } ?: devices.firstOrNull()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (activeDevice == null) {
            Text("Henüz aktif cihaz verisi yok.")
        } else {
            Text("Cihaz: ${activeDevice.identity.label} (${activeDevice.mac})")
            DoublePoleSeismographCanvas(
                frame = activeDevice.frame,
                nightMode = nightMode,
                onWindowChange = onWindowChange
            )
            Text("Pencere: ${windowSeconds}sn", style = MaterialTheme.typography.bodySmall)
        }
    }
}
