package com.example.networkmanager

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.runtime.*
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private fun isCdnOrInfraDomain(domain: String): Boolean {
    val d = domain.lowercase()
    val markers = listOf(
        "byteglb", "akamaiedge", "akamaihd", "googlevideo", "fbcdn",
        "cdninstagram", "tiktokcdn", "twimg", "cloudfront", "gstatic",
        "googleapis", "nflxvideo", "scdn.co", "quic", "edgekey", "edgesuite"
    )
    return markers.any { d.contains(it) }
}

private fun detectServiceLabel(domain: String): String {
    val d = domain.lowercase()
    return when {
        d.contains("googlevideo") -> "YouTube Video"
        d.contains("youtube") || d.contains("youtu.be") || d.contains("ytimg") -> "YouTube"
        d.contains("cdninstagram") -> "Instagram CDN"
        d.contains("instagram") -> "Instagram"
        d.contains("whatsapp") || d.contains("wa.me") -> "WhatsApp"
        d.contains("fbcdn") -> "Facebook CDN"
        d.contains("facebook") || d.contains("fb.com") -> "Facebook"
        d.contains("byteglb") || d.contains("tiktokcdn") -> "TikTok CDN"
        d.contains("tiktok") -> "TikTok"
        d.contains("twitter") || d.contains("twimg") || d.contains("t.co") || d.endsWith(".x.com") || d == "x.com" -> "X"
        d.contains("akamaiedge") || d.contains("akamaihd") -> "Akamai CDN"
        d.contains("cloudfront") -> "CloudFront CDN"
        d.contains("gstatic") || d.contains("googleapis") -> "Google Altyapı"
        d.contains("google") -> "Google"
        d.contains("nflxvideo") -> "Netflix Video"
        d.contains("netflix") -> "Netflix"
        d.contains("spotify") || d.contains("scdn.co") -> "Spotify"
        d.contains("telegram") || d.contains("t.me") -> "Telegram"
        d.contains("amazon") -> "Amazon"
        d.contains("apple") || d.contains("icloud") -> "Apple"
        else -> {
            val parts = d.split(".").filter { it.isNotBlank() }
            val root = when {
                parts.size >= 3 && parts[parts.size - 2] in listOf("com", "co", "net", "org", "gov", "edu") -> parts[parts.size - 3]
                parts.size >= 2 -> parts[parts.size - 2]
                else -> d
            }
            root.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }
    }
}

private fun detectBehaviorRadar(entries: List<TrafficEntry>): String {
    if (entries.isEmpty()) return "Radar: Beklemede"
    val joined = entries.take(25).joinToString(" ") { it.domain.lowercase() }
    return when {
        joined.contains("googlevideo") || joined.contains("nflxvideo") || joined.contains("byteglb") ->
            "Radar: Video / Akış Yoğunluğu"
        joined.contains("instagram") || joined.contains("tiktok") || joined.contains("fbcdn") || joined.contains("twimg") ->
            "Radar: Sosyal Medya Akışı"
        joined.contains("whatsapp") || joined.contains("telegram") ->
            "Radar: Mesajlaşma / Çağrı"
        else -> "Radar: Genel Web / Altyapı"
    }
}

private fun openInChrome(context: Context, domain: String) {
    val cleanDomain = domain.trim().removePrefix("https://").removePrefix("http://").substringBefore("/")
    if (cleanDomain.isBlank()) return
    val uri = Uri.parse("https://$cleanDomain")
    try {
        val chromeIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage("com.android.chrome")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chromeIntent)
    } catch (_: Exception) {
        try {
            val fallback = Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(fallback)
        } catch (_: Exception) {
            Toast.makeText(context, "Bağlantı açılamadı: $cleanDomain", Toast.LENGTH_SHORT).show()
        }
    }
}

@Composable
fun MonitorDashboardScreen(
    targetIp: String,
    trafficEntries: List<TrafficEntry>,
    isDarkTheme: Boolean,
    isMonitorAlive: Boolean = true,
    onRefresh: () -> Unit,
    onShareReport: () -> Unit,
    onClear: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current

    var searchQuery by remember { mutableStateOf("") }
    var pendingChromeDomain by remember { mutableStateOf<String?>(null) }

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
    val dangerRed = Color(0xFFEF4444)

    val q = searchQuery.trim().lowercase()
    val filteredEntries = if (q.isEmpty()) {
        trafficEntries
    } else {
        trafficEntries.filter {
            it.domain.lowercase().contains(q) ||
                it.type.lowercase().contains(q) ||
                detectServiceLabel(it.domain).lowercase().contains(q)
        }
    }

    // İstatistik Hesaplamaları
    val totalRequests = trafficEntries.sumOf { it.count }
    val dnsRequests = trafficEntries.filter { it.type == "DNS" }.sumOf { it.count }
    val sniRequests = trafficEntries.filter { it.type == "SNI" }.sumOf { it.count }
    val safeTotal = totalRequests.coerceAtLeast(1)
    val dnsPercent = (dnsRequests * 100f / safeTotal)
    val sniPercent = (sniRequests * 100f / safeTotal)

    // Son 20 saniyelik dalgalı aktivite verisi + Spike tespiti
    val nowMs = System.currentTimeMillis()
    val wavePoints = List(20) { idx ->
        val start = nowMs - (20 - idx) * 1000L
        val end = start + 1000L
        trafficEntries.filter { it.timestampMs in start..end }.size.toFloat()
    }
    val maxWave = (wavePoints.maxOrNull() ?: 1f).coerceAtLeast(1f)
    val avgWave = wavePoints.average().toFloat().coerceAtLeast(0.1f)
    val latestWave = wavePoints.lastOrNull() ?: 0f
    val isSpike = latestWave >= avgWave * 3.5f && latestWave >= 3f

    // En çok çağrılan ilk 4 site (arama varsa filtrelenmiş listeden)
    val topDomains = filteredEntries
        .groupBy { it.domain }
        .mapValues { (_, list) -> list.sumOf { it.count } }
        .entries
        .sortedByDescending { it.value }
        .take(4)
    val maxDomainCount = (topDomains.firstOrNull()?.value ?: 1).coerceAtLeast(1)

    fun requestOpenChrome(domain: String) {
        if (isCdnOrInfraDomain(domain)) {
            pendingChromeDomain = domain
        } else {
            openInChrome(context, domain)
        }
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
                                    .background(if (isMonitorAlive) emerald else dangerRed)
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
                            text = "Hedef: $targetIp • ${if (isMonitorAlive) "Canlı" else "Durdu"}",
                            color = subTextColor,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onRefresh) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Yenile",
                            tint = emerald
                        )
                    }
                    IconButton(onClick = onShareReport) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = "Rapor Paylaş",
                            tint = gold
                        )
                    }
                    IconButton(onClick = onClear) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Temizle",
                            tint = subTextColor
                        )
                    }
                }
            }

            // Davranış Radarı & Spike Şeridi
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = detectBehaviorRadar(trafficEntries),
                    color = emeraldLight,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
                if (isSpike) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = dangerRed.copy(alpha = 0.2f)
                    ) {
                        Text(
                            text = "PATLAMA",
                            color = dangerRed,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // 1. Kart: 3'lü Dairesel Gösterge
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
                        .padding(vertical = 12.dp, horizontal = 8.dp),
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

            Spacer(modifier = Modifier.height(8.dp))

            // 2. Kart: Yumuşak Dalgalı Canlı Trafik Grafiği
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                backgroundColor = cardBg,
                border = BorderStroke(1.dp, goldBorder.copy(alpha = 0.6f)),
                elevation = 0.dp
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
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
                            text = "En yüksek: ${maxWave.toInt()} paket/sn",
                            color = emerald,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    WaveAreaChart(
                        points = wavePoints,
                        maxValue = maxWave,
                        lineColor = emerald,
                        fillStart = emerald.copy(alpha = 0.45f),
                        fillEnd = emeraldDark.copy(alpha = 0.02f),
                        gridColor = subTextColor.copy(alpha = 0.15f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(74.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Arama Çubuğu
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                placeholder = {
                    Text(
                        text = "Alan adı veya servis ara (örn: youtube, dns)...",
                        color = subTextColor,
                        fontSize = 12.sp
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = "Ara",
                        tint = gold
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(
                                imageVector = Icons.Default.Clear,
                                contentDescription = "Aramayı Temizle",
                                tint = subTextColor
                            )
                        }
                    }
                },
                colors = TextFieldDefaults.outlinedTextFieldColors(
                    textColor = textColor,
                    backgroundColor = cardBg,
                    focusedBorderColor = emerald,
                    unfocusedBorderColor = goldBorder.copy(alpha = 0.6f)
                )
            )

            Spacer(modifier = Modifier.height(8.dp))

            // 3. Kart: En Çok Çağrılan Siteler
            if (topDomains.isNotEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    backgroundColor = cardBg,
                    border = BorderStroke(1.dp, goldBorder.copy(alpha = 0.6f)),
                    elevation = 0.dp
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "En Aktif Alan Adları",
                                color = textColor,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Chrome'da açmak için dokun",
                                color = gold,
                                fontSize = 10.sp
                            )
                        }
                        topDomains.forEachIndexed { idx, (domain, count) ->
                            val ratio = (count.toFloat() / maxDomainCount.toFloat()).coerceIn(0.08f, 1f)
                            val barColor = if (idx % 2 == 0) emerald else gold
                            val serviceLabel = detectServiceLabel(domain)
                            Column(
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { requestOpenChrome(domain) }
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = domain,
                                        color = subTextColor,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Surface(
                                        shape = RoundedCornerShape(5.dp),
                                        color = barColor.copy(alpha = 0.16f)
                                    ) {
                                        Text(
                                            text = serviceLabel,
                                            color = barColor,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "×$count",
                                        color = textColor,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(5.dp)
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
                Spacer(modifier = Modifier.height(8.dp))
            }

            // Canlı Akış Başlığı
            Text(
                text = "Canlı Akış (${filteredEntries.size})",
                color = textColor,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
            )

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
                                "Arama kriterine uygun kayıt bulunamadı."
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
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { requestOpenChrome(item.domain) }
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

    // CDN / Altyapı Domaini İçin Chrome Onay Diyaloğu
    if (pendingChromeDomain != null) {
        val domain = pendingChromeDomain!!
        AlertDialog(
            onDismissRequest = { pendingChromeDomain = null },
            backgroundColor = cardBg,
            title = {
                Text(
                    text = "Altyapı / CDN Adresi",
                    color = gold,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "$domain bir CDN veya arka plan altyapı adresi (${detectServiceLabel(domain)}). Google Chrome'da boş veya hata sayfası açılabilir. Yine de açılsın mı?",
                    color = textColor,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingChromeDomain = null
                        openInChrome(context, domain)
                    }
                ) {
                    Text("Yine de Aç", color = emerald, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingChromeDomain = null }) {
                    Text("İptal", color = subTextColor)
                }
            }
        )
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
            modifier = Modifier.size(68.dp),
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
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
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
