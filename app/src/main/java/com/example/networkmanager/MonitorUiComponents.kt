package com.example.networkmanager.core

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

data class MonitoredDeviceUi(
    val mac: String,
    val ip: String,
    val ipv6: String? = null,
    val identity: DeviceLabelRecord,
    val frame: SeismographFrame,
    val isBlocked: Boolean = false
)

@Composable
fun DoublePoleSeismographCanvas(
    frame: SeismographFrame,
    nightMode: Boolean,
    onWindowChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (nightMode) Color(0xFF0B0E14) else Color(0xFFF4F6F9)
    val upperColor = Color(0xFF38BDF8)
    val lowerColor = Color(0xFFF59E0B)
    val blindColor = Color(0xFF64748B).copy(alpha = 0.28f)
    val thresholdColor = Color(0xFFEF4444)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(bg, MaterialTheme.shapes.medium)
            .padding(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Sismograf (DNS ↑ / SNI ↓)",
                color = if (nightMode) Color.White else Color.Black,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(10, 20, 60).forEach { sec ->
                    FilterChip(
                        selected = frame.activeBurst != null && sec == 20 || false,
                        onClick = { onWindowChange(sec) },
                        label = { Text("${sec}sn") }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(132.dp)
        ) {
            val midY = size.height * 0.5f
            val bandHeight = size.height * frame.blindBandRatio.coerceIn(0.05f, 0.35f)

            // Körlük bandı (şifreli/SNI yok veya yakalanamayan bölge)
            drawRect(
                color = blindColor,
                topLeft = Offset(0f, midY - bandHeight * 0.5f),
                size = androidx.compose.ui.geometry.Size(size.width, bandHeight)
            )

            // Merkez eksen
            drawLine(
                color = Color.Gray.copy(alpha = 0.5f),
                start = Offset(0f, midY),
                end = Offset(size.width, midY),
                strokeWidth = 1.5f
            )

            // Eşik çizgisi (üst kutup referansı)
            val thresholdY = (midY - frame.threshold * 3f).coerceAtLeast(8f)
            drawLine(
                color = thresholdColor.copy(alpha = 0.8f),
                start = Offset(0f, thresholdY),
                end = Offset(size.width, thresholdY),
                strokeWidth = 1.2f
            )

            // Tepe sabitleme (Peak Hold)
            val peakUpperY = (midY - frame.peakHoldUpper * 6f).coerceAtLeast(4f)
            drawLine(
                color = upperColor.copy(alpha = 0.7f),
                start = Offset(0f, peakUpperY),
                end = Offset(size.width, peakUpperY),
                strokeWidth = 1f
            )

            val peakLowerY = (midY + frame.peakHoldLower * 6f).coerceAtMost(size.height - 4f)
            drawLine(
                color = lowerColor.copy(alpha = 0.7f),
                start = Offset(0f, peakLowerY),
                end = Offset(size.width, peakLowerY),
                strokeWidth = 1f
            )

            val pts = frame.points
            if (pts.isNotEmpty()) {
                val stepX = size.width / pts.size.coerceAtLeast(1)
                pts.forEachIndexed { idx, p ->
                    val x = idx * stepX + stepX * 0.5f
                    val upperLen = (p.upperDns * 6f).coerceAtMost(midY - bandHeight * 0.5f)
                    val lowerLen = (p.lowerConnSni * 6f).coerceAtMost(size.height - (midY + bandHeight * 0.5f))

                    drawLine(
                        color = if (p.isBlind) Color.Gray else upperColor,
                        start = Offset(x, midY - bandHeight * 0.5f),
                        end = Offset(x, (midY - bandHeight * 0.5f - upperLen).coerceAtLeast(0f)),
                        strokeWidth = 3f
                    )
                    drawLine(
                        color = if (p.isBlind) Color.Gray else lowerColor,
                        start = Offset(x, midY + bandHeight * 0.5f),
                        end = Offset(x, (midY + bandHeight * 0.5f + lowerLen).coerceAtMost(size.height)),
                        strokeWidth = 3f
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        val burst = frame.activeBurst
        val statusText = when {
            burst != null -> "PATLAMA: ${burst.reason.name} · ${burst.honestyNote}"
            ptsEmptyOrBlind(frame) -> "HTTPS/SNI şifreli veya yakalanamayan akış (körlük aktif)"
            else -> "Normal akış"
        }
        Text(
            text = statusText,
            color = if (burst != null) thresholdColor else Color(0xFF94A3B8),
            style = MaterialTheme.typography.bodySmall
        )
    }
}

private fun ptsEmptyOrBlind(frame: SeismographFrame): Boolean =
    frame.points.isNotEmpty() && frame.points.all { it.isBlind }

@Composable
fun MonitorSettingsPanel(
    settings: MonitorSettings,
    savedLabels: List<DeviceLabelRecord>,
    auditLogs: List<CommandResult>,
    onUpdateSettings: (MonitorSettings) -> Unit,
    onDeleteLabel: (String) -> Unit,
    onClearAllLabels: () -> Unit,
    onRollbackAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Card(colors = CardDefaults.cardColors()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Arayüz ve Gizlilik", fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = settings.interfaceMode == CaptureInterfaceMode.WLAN0,
                            onClick = { onUpdateSettings(settings.copy(interfaceMode = CaptureInterfaceMode.WLAN0)) },
                            label = { Text("wlan0") }
                        )
                        FilterChip(
                            selected = settings.interfaceMode == CaptureInterfaceMode.HOTSPOT_TETHERING,
                            onClick = { onUpdateSettings(settings.copy(interfaceMode = CaptureInterfaceMode.HOTSPOT_TETHERING)) },
                            label = { Text("Hotspot") }
                        )
                    }
                    SettingSwitch("Gece Modu", settings.nightMode) {
                        onUpdateSettings(settings.copy(nightMode = it))
                    }
                    SettingSwitch("IPv6 Gizle", settings.hideIpv6) {
                        onUpdateSettings(settings.copy(hideIpv6 = it))
                    }
                    SettingSwitch("SNI'siz şifreli satırları gizle", settings.hideEncryptedWithoutSni) {
                        onUpdateSettings(settings.copy(hideEncryptedWithoutSni = it))
                    }
                    SettingSwitch("5353 mDNS Keşfi", settings.enableMdns5353) {
                        onUpdateSettings(settings.copy(enableMdns5353 = it))
                    }
                }
            }
        }

        item {
            Card(colors = CardDefaults.cardColors()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("PATLAMA Eşiği: ${settings.burstThreshold.toInt()}", fontWeight = FontWeight.Bold)
                    Slider(
                        value = settings.burstThreshold,
                        onValueChange = { onUpdateSettings(settings.copy(burstThreshold = it)) },
                        valueRange = 4f..40f
                    )
                    OutlinedButton(onClick = onRollbackAll, modifier = Modifier.fillMaxWidth()) {
                        Text("Güvenli Geri Al (Rollback)")
                    }
                }
            }
        }

        item {
            Card(colors = CardDefaults.cardColors()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("MAC Hafızası (${savedLabels.size})", fontWeight = FontWeight.Bold)
                        if (savedLabels.isNotEmpty()) {
                            OutlinedButton(onClick = onClearAllLabels) { Text("Tümünü Sil") }
                        }
                    }
                }
            }
        }

        items(savedLabels, key = { it.mac }) { rec ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("${rec.mac} → ${rec.label}")
                OutlinedButton(onClick = { onDeleteLabel(rec.mac) }) { Text("Sil") }
            }
        }

        item {
            Text("İşlem Günlüğü (Son ${auditLogs.size})", fontWeight = FontWeight.Bold)
        }

        items(auditLogs.takeLast(15)) { log ->
            val mark = if (log.verified) "OK" else "HATA(${log.exitCode})"
            Text(
                text = "[$mark] ${log.command} — ${log.detail}",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun SettingSwitch(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
fun ManualLabelDialog(
    mac: String,
    currentLabel: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var text by remember(mac, currentLabel) { mutableStateOf(currentLabel) }
    Card(modifier = Modifier.padding(16.dp)) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Kalıcı MAC Etiketi ($mac)", fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                label = { Text("Etiket (örn. iPhone, Android, PC)") }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onDismiss) { Text("İptal") }
                Button(onClick = { onSave(text) }) { Text("Kaydet") }
            }
        }
    }
}
