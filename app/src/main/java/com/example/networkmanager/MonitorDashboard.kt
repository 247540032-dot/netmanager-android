package com.example.networkmanager

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun MonitorDashboardScreen(
    targetIp: String,
    trafficEntries: List<TrafficEntry>,
    isDarkTheme: Boolean,
    hideNoiseDomains: Boolean,
    onToggleNoise: (Boolean) -> Unit,
    onClear: () -> Unit,
    onBack: () -> Unit
) {
    // Zümrüt Yeşili + Mat Altın Palet
    val bgColor = if (isDarkTheme) Color(0xFF0E1411) else Color(0xFFF4F7F5)
    val cardBg = if (isDarkTheme) Color(0xFF151E1A) else Color(0xFFFFFFFF)
    val innerBg = if (isDarkTheme) Color(0xFF0E1411) else Color(0xFFEAF0EC)
    val textColor = if (isDarkTheme) Color(0xFFECF3EF) else Color(0xFF16211B)
    val subTextColor = if (isDarkTheme) Color(0xFF9EB0A6) else Color(0xFF5A6B62)
    val emerald = Color(0xFF10B981)
    val emeraldLight = Color(0xFF34D399)
    val emeraldDark = Color(0xFF0B6E4F)
    val gold = if (isDarkTheme) Color(0xFFD4AF37) else Color(0xFFC49B2A)
    val goldBorder = if (isDarkTheme) Color(0xFF8C7332) else Color(0xFFD1B36A)

    val noiseKeywords = listOf(
        "doubleclick", "fbcdn", "cloudfront", "mncdn",
        "google-analytics", "googletagmanager", "googlesyndication",
        "gstatic", "crashlytics", "app-measurement", "istatistik",
        "metrics", "telemetry", "adservice", "pagead", "pixel"
    )

    val filteredEntries = if (hideNoiseDomains) {
        trafficEntries.filter { entry ->
            val d = entry.domain.lowercase()
            noiseKeywords.none { d.contains(it) }
        }
    } else {
        trafficEntries
    }

    // İstatistik Hesaplamaları
    val totalRequests = trafficEntries.sumOf { it.count }
    val dnsRequests = trafficEntries.filter { it.type == "DNS" }.sumOf { it.count }
    val sniRequests = trafficEntries.filter { it.type == "SNI" }.sumOf { it.count }
    val safeTotal = totalRequests.coerceAtLeast(1)
    val dnsPercent = (dnsRequests * 100f / safeTotal)
    val sniPercent = (sniRequests * 100f / safeTotal)

    // Son 20 saniyelik dalgalı aktivite verisi (.filter().size kullanarak çakışma önlendi)
    val nowMs = System.currentTimeMillis()
    val wavePoints = List(20) { idx ->
        val start = nowMs - (20 - idx) * 1000L
        val end = start + 1000L
        trafficEntries.filter { it.timestampMs in start..end }.size.toFloat()
    }
    val maxWave = (wavePoints.maxOrNull() ?: 1f).coerceAtLeast(1f)

    // En çok çağrılan ilk 4 site
    val topDomains = filteredEntries
        .groupBy { it.domain }
        .mapValues { (_, list) -> list.sumOf { it.count } }
        .entries
        .sortedByDescending { it.value }
        .take(4)
    val maxDomainCount = (topDomains.firstOrNull()?.value ?: 1).coerceAtLeast(1)

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = bgColor
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            // Üst Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = "Geri",
                            tint = gold
                        )
                    }
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(emerald)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Trafik Analiz Paneli",
                                color = textColor,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp
                            )
                        }
                        Text(
                            text = "Hedef: $targetIp • Canlı Akış",
                            color = subTextColor,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }

                IconButton(onClick = onClear) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Temizle",
                        tint = subTextColor
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // 1. Kart: 3'lü Dairesel Gösterge (Halkalar)
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                backgroundColor = cardBg,
                border = BorderStroke(1.dp, goldBorder.copy(alpha = 0.7f)),
                elevation = 0.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 14.dp, horizontal = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularStatRing(
                        label = "Toplam İstek",
                        valueText = "$totalRequests",
                        progress = (totalRequests / 100f).coerceIn(0.08f, 1f),
                        ringColor = emerald,
                        trackColor = innerBg,
                        textColor = textColor,
                        subTextColor = subTextColor
                    )
                    CircularStatRing(
                        label = "DNS Oranı",
                        valueText = "%${dnsPercent.toInt()}",
                        progress = (dnsPercent / 100f).coerceIn(0.02f, 1f),
                        ringColor = gold,
                        trackColor = innerBg,
                        textColor = textColor,
                        subTextColor = subTextColor
                    )
                    CircularStatRing(
                        label = "HTTPS (SNI)",
                        valueText = "%${sniPercent.toInt()}",
                        progress = (sniPercent / 100f).coerceIn(0.02f, 1f),
                        ringColor = emeraldLight,
                        trackColor = innerBg,
                        textColor = textColor,
                        subTextColor = subTextColor
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 2. Kart: Yumuşak Dalgalı Canlı Trafik Grafiği
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                backgroundColor = cardBg,
                border = BorderStroke(1.dp, goldBorder.copy(alpha = 0.6f)),
                elevation = 0.dp
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Anlık Trafik Dalgası (Son 20 sn)",
                            color = textColor,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Maks: ${maxWave.toInt()} paket/sn",
                            color = emerald,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    WaveAreaChart(
                        points = wavePoints,
                        maxValue = maxWave,
                        lineColor = emerald,
                        fillStart = emerald.copy(alpha = 0.45f),
                        fillEnd = emeraldDark.copy(alpha = 0.02f),
                        gridColor = subTextColor.copy(alpha = 0.15f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(86.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 3. Kart: En Çok Çağrılan Siteler (Yatay Mini Barlar)
            if (topDomains.isNotEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    backgroundColor = cardBg,
                    border = BorderStroke(1.dp, goldBorder.copy(alpha = 0.6f)),
                    elevation = 0.dp
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Text(
                            text = "En Aktif Alan Adları",
                            color = textColor,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        topDomains.forEachIndexed { idx, (domain, count) ->
                            val ratio = (count.toFloat() / maxDomainCount.toFloat()).coerceIn(0.08f, 1f)
                            val barColor = if (idx % 2 == 0) emerald else gold
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = domain,
                                        color = subTextColor,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "×$count",
                                        color = barColor,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(innerBg)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(ratio)
                                            .fillMaxHeight()
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(barColor)
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            // Sade Mod Satırı
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Canlı Akış (${filteredEntries.size})",
                    color = textColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Sade Mod",
                        color = subTextColor,
                        fontSize = 11.sp
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Switch(
                        checked = hideNoiseDomains,
                        onCheckedChange = onToggleNoise,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = emerald,
                            checkedTrackColor = emeraldDark
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // 4. Canlı Alan Adı Listesi
            Box(modifier = Modifier.weight(1f)) {
                if (filteredEntries.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (trafficEntries.isEmpty()) {
                                "Trafik bekleniyor... Hedef cihazda bir siteye girildiğinde veriler burada akacak."
                            } else {
                                "Kayıtlar Sade Mod filtresinde gizlendi."
                            },
                            color = subTextColor,
                            fontSize = 12.sp
                        )
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(filteredEntries, key = { "${it.type}_${it.domain}" }) { item ->
                            val badgeColor = if (item.type == "DNS") gold else emerald
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = cardBg,
                                border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.35f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(5.dp),
                                        color = badgeColor.copy(alpha = 0.16f)
                                    ) {
                                        Text(
                                            text = item.type,
                                            color = badgeColor,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = item.domain,
                                        color = textColor,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (item.count > 1) {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = gold.copy(alpha = 0.18f)
                                        ) {
                                            Text(
                                                text = "×${item.count}",
                                                color = gold,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = FontFamily.Monospace,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = item.time,
                                        color = subTextColor,
                                        fontSize = 10.sp,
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

@Composable
private fun CircularStatRing(
    label: String,
    valueText: String,
    progress: Float,
    ringColor: Color,
    trackColor: Color,
    textColor: Color,
    subTextColor: Color
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier.size(72.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokeWidth = 7.dp.toPx()
                val inset = strokeWidth / 2f
                val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
                drawArc(
                    color = trackColor,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )
                drawArc(
                    color = ringColor,
                    startAngle = -90f,
                    sweepAngle = 360f * progress.coerceIn(0f, 1f),
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )
            }
            Text(
                text = valueText,
                color = textColor,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(modifier = Modifier.height(5.dp))
        Text(
            text = label,
            color = subTextColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun WaveAreaChart(
    points: List<Float>,
    maxValue: Float,
    lineColor: Color,
    fillStart: Color,
    fillEnd: Color,
    gridColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (points.size < 2 || w <= 0f || h <= 0f) return@Canvas

        // Yatay kılavuz çizgileri
        for (i in 1..3) {
            val y = h * (i / 4f)
            drawLine(
                color = gridColor,
                start = Offset(0f, y),
                end = Offset(w, y),
                strokeWidth = 1f
            )
        }

        val stepX = w / (points.size - 1).toFloat()
        val coords = points.mapIndexed { idx, value ->
            val x = idx * stepX
            val normalized = (value / maxValue).coerceIn(0f, 1f)
            val y = h - (normalized * (h - 10f)) - 4f
            Offset(x, y)
        }

        val linePath = Path().apply {
            moveTo(coords.first().x, coords.first().y)
            for (i in 0 until coords.size - 1) {
                val p0 = coords[i]
                val p1 = coords[i + 1]
                val midX = (p0.x + p1.x) / 2f
                cubicTo(midX, p0.y, midX, p1.y, p1.x, p1.y)
            }
        }

        val fillPath = Path().apply {
            addPath(linePath)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }

        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(fillStart, fillEnd),
                startY = 0f,
                endY = h
            )
        )

        drawPath(
            path = linePath,
            color = lineColor,
            style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}
