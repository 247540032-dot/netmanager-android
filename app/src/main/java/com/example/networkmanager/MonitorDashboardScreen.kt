package com.example.networkmanager

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max

@Composable
fun MonitorDashboardScreen(
    targetIp: String,
    trafficEntries: List<TrafficEntry>,
    isDarkTheme: Boolean,
    isMonitorAlive: Boolean,
    onRefresh: () -> Unit,
    onShareReport: () -> Unit,
    onClear: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("Tümü") }

    // Tema renk paleti (NetManager Zümrüt & Altın)
    val bgColor = if (isDarkTheme) Color(0xFF090E0C) else Color(0xFFF2F6F4)
    val surfaceBg = if (isDarkTheme) Color(0xFF111916) else Color(0xFFFFFFFF)
    val elevatedBg = if (isDarkTheme) Color(0xFF16211D) else Color(0xFFEAF0ED)
    val textColor = if (isDarkTheme) Color(0xFFECF3EF) else Color(0xFF121C17)
    val subTextColor = if (isDarkTheme) Color(0xFF8CA096) else Color(0xFF55665E)
    val emerald = Color(0xFF10B981)
    val cyanAccent = Color(0xFF06B6D4)
    val goldAccent = if (isDarkTheme) Color(0xFFD4AF37) else Color(0xFFC49B2A)
    val borderColor = if (isDarkTheme) Color(0xFF26352E) else Color(0xFFD4DFD9)
    val goldBorder = if (isDarkTheme) Color(0xFF6B5926) else Color(0xFFD1B36A)
    val dangerRed = Color(0xFFEF4444)

    // Yanıp sönen canlı durum noktası
    val pulseTransition = rememberInfiniteTransition()
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        )
    )

    // TrafficEntry alanlarıyla doğrudan ve güvenli hesaplama
    val totalRequests = remember(trafficEntries) {
        trafficEntries.sumOf { it.count.coerceAtLeast(1) }
    }
    val dnsCount = remember(trafficEntries) {
        trafficEntries
            .filter { it.type.equals("DNS", ignoreCase = true) }
            .sumOf { it.count.coerceAtLeast(1) }
    }
    val sniCount = remember(trafficEntries) {
        trafficEntries
            .filter {
                it.type.equals("SNI", ignoreCase = true) ||
                    it.type.equals("HTTPS", ignoreCase = true) ||
                    it.type.equals("TLS", ignoreCase = true)
            }
            .sumOf { it.count.coerceAtLeast(1) }
    }
    val httpCount = max(0, totalRequests - dnsCount - sniCount)

    val dnsPercent = if (totalRequests > 0) (dnsCount * 100) / totalRequests else 0
    val sniPercent = if (totalRequests > 0) (sniCount * 100) / totalRequests else 0
    val httpPercent = if (totalRequests > 0) (httpCount * 100) / totalRequests else 0

    val uniqueDomainsCount = remember(trafficEntries) {
        trafficEntries.map { it.domain }.filter { it.isNotBlank() }.toSet().size
    }

    // Dalga grafiği için son 20 dilim
    val wavePoints = remember(trafficEntries) {
        val bins = 20
        val counts = MutableList(bins) { 0f }
        if (trafficEntries.isNotEmpty()) {
            val now = trafficEntries.maxOf { it.timestampMs }
            val windowMs = 20_000L
            val startMs = now - windowMs
            trafficEntries.forEach { entry ->
                val rel = (entry.timestampMs - startMs).coerceIn(0L, windowMs - 1L)
                val bin = ((rel * bins) / windowMs).toInt().coerceIn(0, bins - 1)
                counts[bin] = counts[bin] + entry.count.coerceAtLeast(1).toFloat()
            }
        }
        counts
    }
    val peakPackets = (wavePoints.maxOrNull() ?: 0f).toInt()

    // Filtrelenmiş canlı akış
    val filteredEntries = remember(trafficEntries, searchQuery, selectedFilter) {
        val q = searchQuery.trim()
        trafficEntries.filter { entry ->
            val matchesQuery = q.isBlank() ||
                entry.domain.contains(q, ignoreCase = true) ||
                entry.type.contains(q, ignoreCase = true)

            val matchesFilter = when (selectedFilter) {
                "DNS" -> entry.type.equals("DNS", ignoreCase = true)
                "HTTPS (SNI)" -> entry.type.equals("SNI", ignoreCase = true) ||
                    entry.type.equals("HTTPS", ignoreCase = true) ||
                    entry.type.equals("TLS", ignoreCase = true)
                "HTTP" -> !entry.type.equals("DNS", ignoreCase = true) &&
                    !entry.type.equals("SNI", ignoreCase = true) &&
                    !entry.type.equals("HTTPS", ignoreCase = true) &&
                    !entry.type.equals("TLS", ignoreCase = true)
                "Medya" -> entry.domain.contains("youtube", ignoreCase = true) ||
                    entry.domain.contains("googlevideo", ignoreCase = true) ||
                    entry.domain.contains("instagram", ignoreCase = true) ||
                    entry.domain.contains("tiktok", ignoreCase = true) ||
                    entry.domain.contains("netflix", ignoreCase = true) ||
                    entry.domain.contains("spotify", ignoreCase = true)
                else -> true
            }
            matchesQuery && matchesFilter
        }.sortedByDescending { it.timestampMs }
    }

    // En aktif alan adları (seçili filtreye duyarlı)
    val topDomains = remember(filteredEntries) {
        filteredEntries
            .groupBy { it.domain.ifBlank { "bilinmeyen-hedef" } }
            .mapValues { (_, list) -> list.sumOf { it.count.coerceAtLeast(1) } }
            .entries
            .sortedByDescending { it.value }
            .take(6)
    }

    val mediaCount = remember(trafficEntries) {
        trafficEntries.filter { entry ->
            entry.domain.contains("youtube", ignoreCase = true) ||
                entry.domain.contains("googlevideo", ignoreCase = true) ||
                entry.domain.contains("instagram", ignoreCase = true) ||
                entry.domain.contains("tiktok", ignoreCase = true) ||
                entry.domain.contains("netflix", ignoreCase = true) ||
                entry.domain.contains("spotify", ignoreCase = true)
        }.sumOf { it.count.coerceAtLeast(1) }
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
        ) {
            // ÜST BAR
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(surfaceBg)
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.Default.ArrowBack,
                        contentDescription = "Geri",
                        tint = goldAccent
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isMonitorAlive) emerald.copy(alpha = pulseAlpha)
                                    else dangerRed
                                )
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Trafik Analiz Paneli",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = textColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = "$targetIp • " + if (isMonitorAlive) "Radar Aktif" else "Beklemede",
                        fontSize = 11.sp,
                        color = if (isMonitorAlive) emerald else goldAccent,
                        fontWeight = FontWeight.Medium
                    )
                }

                IconButton(onClick = onRefresh) {
                    Icon(Icons.Default.Refresh, contentDescription = "Yenile", tint = emerald)
                }
                IconButton(onClick = onShareReport) {
                    Icon(Icons.Default.Share, contentDescription = "Rapor Paylaş", tint = goldAccent)
                }
                IconButton(onClick = onClear) {
                    Icon(Icons.Default.Delete, contentDescription = "Temizle", tint = subTextColor)
                }
            }

            Divider(color = borderColor, thickness = 1.dp)

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1) 3 ÖZET KUTUSU
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MetricTile(
                            modifier = Modifier.weight(1f),
                            label = "Toplam İstek",
                            value = "$totalRequests",
                            sub = "$uniqueDomainsCount alan adı",
                            accent = emerald,
                            bg = surfaceBg,
                            border = goldBorder,
                            textColor = textColor,
                            subColor = subTextColor
                        )
                        MetricTile(
                            modifier = Modifier.weight(1f),
                            label = "DNS",
                            value = "%$dnsPercent",
                            sub = "$dnsCount paket",
                            accent = goldAccent,
                            bg = surfaceBg,
                            border = borderColor,
                            textColor = textColor,
                            subColor = subTextColor
                        )
                        MetricTile(
                            modifier = Modifier.weight(1f),
                            label = "HTTPS (SNI)",
                            value = "%$sniPercent",
                            sub = "$sniCount paket",
                            accent = cyanAccent,
                            bg = surfaceBg,
                            border = borderColor,
                            textColor = textColor,
                            subColor = subTextColor
                        )
                    }
                }

                // 2) ANLIK TRAFİK DALGA GRAFİĞİ
                item {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        backgroundColor = surfaceBg,
                        border = BorderStroke(1.dp, borderColor),
                        elevation = 0.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Anlık Trafik Dalgası (Son 20 sn)",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = textColor
                                )
                                Text(
                                    text = "Tepe: $peakPackets paket/sn",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = emerald
                                )
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            TrafficWaveChart(
                                points = wavePoints,
                                lineColor = emerald,
                                gridColor = borderColor.copy(alpha = 0.55f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(82.dp)
                            )
                        }
                    }
                }

                // 3) ARAMA VE HIZLI FİLTRE ÇİPLERİ
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = {
                                Text(
                                    text = "Alan adı veya protokol ara (youtube, dns...)",
                                    fontSize = 13.sp,
                                    color = subTextColor
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Search,
                                    contentDescription = null,
                                    tint = goldAccent
                                )
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = TextFieldDefaults.outlinedTextFieldColors(
                                backgroundColor = surfaceBg,
                                textColor = textColor,
                                focusedBorderColor = emerald,
                                unfocusedBorderColor = goldBorder,
                                cursorColor = emerald
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                "Tümü" to totalRequests,
                                "DNS" to dnsCount,
                                "HTTPS (SNI)" to sniCount,
                                "HTTP" to httpCount,
                                "Medya" to mediaCount
                            ).forEach { (filter, badgeCount) ->
                                val active = selectedFilter == filter
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = if (active) emerald else surfaceBg,
                                    border = BorderStroke(1.dp, if (active) emerald else borderColor),
                                    modifier = Modifier.clickable { selectedFilter = filter }
                                ) {
                                    Text(
                                        text = "$filter ($badgeCount)",
                                        fontSize = 12.sp,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                        color = if (active) Color(0xFF061A12) else textColor,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // 4) EN AKTİF ALAN ADLARI
                if (topDomains.isNotEmpty()) {
                    item {
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            backgroundColor = surfaceBg,
                            border = BorderStroke(1.dp, goldBorder),
                            elevation = 0.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "En Aktif Alan Adları",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = textColor
                                    )
                                    Text(
                                        text = "Chrome'da açmak için dokun",
                                        fontSize = 11.sp,
                                        color = goldAccent
                                    )
                                }

                                val maxCount = topDomains.maxOf { it.value }.coerceAtLeast(1)
                                topDomains.forEachIndexed { index, (domain, count) ->
                                    val ratio = count.toFloat() / maxCount.toFloat()
                                    val barColor = when (index) {
                                        0 -> emerald
                                        1 -> goldAccent
                                        else -> cyanAccent
                                    }

                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                openDomainInBrowser(context, domain)
                                            },
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = domain,
                                                fontSize = 12.sp,
                                                color = textColor,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "×$count",
                                                fontSize = 12.sp,
                                                color = barColor,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = FontFamily.Monospace
                                            )
                                        }
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(6.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(elevatedBg)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth(ratio.coerceIn(0.05f, 1f))
                                                    .fillMaxHeight()
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(barColor)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 5) CANLI AKIŞ BAŞLIĞI
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Canlı Akış (${filteredEntries.size})",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = textColor
                        )
                        if (httpCount > 0) {
                            Text(
                                text = "HTTP: %$httpPercent",
                                fontSize = 11.sp,
                                color = subTextColor
                            )
                        }
                    }
                }

                // 6) CANLI AKIŞ LİSTESİ
                if (filteredEntries.isEmpty()) {
                    item {
                        Card(
                            shape = RoundedCornerShape(14.dp),
                            backgroundColor = surfaceBg,
                            border = BorderStroke(1.dp, borderColor),
                            elevation = 0.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = if (selectedFilter != "Tümü" || searchQuery.isNotBlank()) {
                                        "Seçili filtre ($selectedFilter) için eşleşen kayıt bulunamadı."
                                    } else {
                                        "Trafik bekleniyor... Hedef cihazda bir siteye girildiğinde veriler burada akacak."
                                    },
                                    fontSize = 13.sp,
                                    color = subTextColor
                                )
                                if (selectedFilter != "Tümü" || searchQuery.isNotBlank()) {
                                    Button(
                                        onClick = {
                                            selectedFilter = "Tümü"
                                            searchQuery = ""
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            backgroundColor = emerald,
                                            contentColor = Color(0xFF061A12)
                                        ),
                                        elevation = ButtonDefaults.elevation(0.dp)
                                    ) {
                                        Text("Filtreyi Sıfırla (Tümü)", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    items(filteredEntries.take(100)) { entry ->
                        val proto = entry.type.uppercase().ifBlank { "AĞ" }
                        val badgeColor = when {
                            proto == "DNS" -> goldAccent
                            proto == "SNI" || proto == "HTTPS" || proto == "TLS" -> cyanAccent
                            else -> emerald
                        }
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            backgroundColor = surfaceBg,
                            border = BorderStroke(1.dp, borderColor),
                            elevation = 0.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    clipboard.setText(AnnotatedString(entry.domain))
                                    Toast.makeText(
                                        context,
                                        "Kopyalandı: ${entry.domain}",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = badgeColor.copy(alpha = 0.16f),
                                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.45f))
                                ) {
                                    Text(
                                        text = proto,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = badgeColor,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = entry.domain,
                                    fontSize = 13.sp,
                                    color = textColor,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (entry.count > 1) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "×${entry.count}",
                                        fontSize = 11.sp,
                                        color = badgeColor,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                                if (entry.time.isNotBlank()) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = entry.time,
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

private fun openDomainInBrowser(context: android.content.Context, domain: String) {
    val cleanDomain = domain.trim()
    if (cleanDomain.isBlank() || cleanDomain == "bilinmeyen-hedef") return
    val uri = Uri.parse("https://$cleanDomain")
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
            Toast.makeText(context, "Açılamadı: $cleanDomain", Toast.LENGTH_SHORT).show()
        }
    }
}

@Composable
private fun MetricTile(
    modifier: Modifier = Modifier,
    label: String,
    value: String,
    sub: String,
    accent: Color,
    bg: Color,
    border: Color,
    textColor: Color,
    subColor: Color
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        backgroundColor = bg,
        border = BorderStroke(1.dp, border),
        elevation = 0.dp
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = accent,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = textColor,
                maxLines = 1
            )
            Text(
                text = sub,
                fontSize = 10.sp,
                color = subColor,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun TrafficWaveChart(
    points: List<Float>,
    lineColor: Color,
    gridColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f || points.isEmpty()) return@Canvas

        for (i in 0..2) {
            val y = h * (i / 2f)
            drawLine(
                color = gridColor,
                start = Offset(0f, y),
                end = Offset(w, y),
                strokeWidth = 1f
            )
        }

        val maxVal = (points.maxOrNull() ?: 1f).coerceAtLeast(1f)
        val stepX = if (points.size > 1) w / (points.size - 1) else w

        val linePath = Path()
        val fillPath = Path()

        points.forEachIndexed { idx, value ->
            val x = idx * stepX
            val normalized = value / maxVal
            val y = h - (normalized * (h - 10f)) - 4f

            if (idx == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, h)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        fillPath.lineTo(w, h)
        fillPath.close()

        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(lineColor.copy(alpha = 0.28f), Color.Transparent),
                startY = 0f,
                endY = h
            )
        )
        drawPath(
            path = linePath,
            color = lineColor,
            style = Stroke(width = 3.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}
