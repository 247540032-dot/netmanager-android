package com.example.networkmanager

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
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
import androidx.compose.ui.viewinterop.AndroidView
import com.example.networkmanager.core.SeismographFrame
import java.util.Locale
import kotlin.math.abs

@Composable
fun MonitorDashboardScreen(
    targetIp: String,
    trafficEntries: List<TrafficEntry>,
    isDarkTheme: Boolean,
    isMonitorAlive: Boolean = true,
    seismographFrame: SeismographFrame? = null,
    windowSeconds: Int = 20,
    onWindowChange: ((Int) -> Unit)? = null,
    blockedApps: Set<AppBlockProfile> = emptySet(),
    onToggleAppBlock: ((AppBlockProfile) -> Unit)? = null,
    currentBandwidthLimitKbps: Int? = null,
    onSetBandwidthLimit: ((Int) -> Unit)? = null,
    onRefresh: () -> Unit,
    onShareReport: () -> Unit = {},
    onClear: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current

    var searchQuery by remember { mutableStateOf("") }
    var activeFilter by remember { mutableStateOf("Tümü") } // "Tümü", "DNS", "SNI"
    var embeddedUrl by remember { mutableStateOf<String?>(null) }

    // Canlı Monitör açıkken (WebView kapalıysa) sistem geri tuşu direkt ana menüye dönsün
    BackHandler(enabled = embeddedUrl == null) {
        onBack()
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

    val dnsCount = remember(trafficEntries) {
        trafficEntries.filter { it.type.equals("DNS", ignoreCase = true) }.sumOf { it.count }
    }
    val sniCount = remember(trafficEntries) {
        trafficEntries.filter {
            it.type.equals("SNI", ignoreCase = true) ||
                it.type.equals("HTTPS", ignoreCase = true) ||
                it.type.equals("TLS", ignoreCase = true)
        }.sumOf { it.count }
    }
    val totalRequests = dnsCount + sniCount

    val topDomains = remember(trafficEntries) {
        trafficEntries
            .groupBy { it.domain.lowercase(Locale.ROOT) }
            .map { (domain, list) -> domain to list.sumOf { it.count } }
            .sortedByDescending { it.second }
            .take(5)
    }

    val filteredEntries = remember(trafficEntries, searchQuery, activeFilter) {
        trafficEntries.filter { entry ->
            val matchesFilter = when (activeFilter) {
                "DNS" -> entry.type.equals("DNS", ignoreCase = true)
                "SNI" -> entry.type.equals("SNI", ignoreCase = true) ||
                    entry.type.equals("HTTPS", ignoreCase = true) ||
                    entry.type.equals("TLS", ignoreCase = true)
                else -> true
            }
            val q = searchQuery.trim().lowercase(Locale.ROOT)
            val matchesQuery = q.isEmpty() ||
                entry.domain.lowercase(Locale.ROOT).contains(q) ||
                entry.type.lowercase(Locale.ROOT).contains(q)
            matchesFilter && matchesQuery
        }
    }

    // Uygulama içi gömülü WebView modu açıksa doğrudan onu göster (Chrome'a çıkmadan)
    if (embeddedUrl != null) {
        EmbeddedWebViewer(
            initialUrl = embeddedUrl!!,
            isDarkTheme = isDarkTheme,
            cardBg = cardBg,
            bgColor = bgColor,
            textColor = textColor,
            subTextColor = subTextColor,
            emerald = emerald,
            goldIcon = goldIcon,
            goldBorder = goldBorder,
            onOpenExternal = { url -> openDomainExternal(context, url) },
            onClose = { embeddedUrl = null }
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
            // Üst Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(cardBg)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = "Geri",
                            tint = goldIcon
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(if (isMonitorAlive) emerald else dangerRed)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Canlı Monitör",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = textColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = buildString {
                                append("$targetIp • ${if (isMonitorAlive) "Aktif" else "Durduruldu"}")
                                if (currentBandwidthLimitKbps != null && currentBandwidthLimitKbps > 0) {
                                    append(" • ${currentBandwidthLimitKbps} KB/s")
                                }
                            },
                            fontSize = 12.sp,
                            color = subTextColor,
                            maxLines = 1
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    IconButton(
                        onClick = onRefresh,
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(cardBg)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Yenile",
                            tint = emerald,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(
                        onClick = onShareReport,
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(cardBg)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = "Rapor Paylaş",
                            tint = goldIcon,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(
                        onClick = onClear,
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(cardBg)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Temizle",
                            tint = dangerRed,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Özet Sayaç Kartları
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricMiniCard(
                    title = "Toplam",
                    value = "$totalRequests",
                    valueColor = textColor,
                    cardBg = cardBg,
                    goldBorder = goldBorder,
                    subTextColor = subTextColor,
                    modifier = Modifier.weight(1f)
                )
                MetricMiniCard(
                    title = "DNS",
                    value = "$dnsCount",
                    valueColor = emerald,
                    cardBg = cardBg,
                    goldBorder = goldBorder,
                    subTextColor = subTextColor,
                    modifier = Modifier.weight(1f)
                )
                MetricMiniCard(
                    title = "SNI / TLS",
                    value = "$sniCount",
                    valueColor = goldIcon,
                    cardBg = cardBg,
                    goldBorder = goldBorder,
                    subTextColor = subTextColor,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // "Çilek": Tek Dokunuşla Uygulama / Servis Kesici & Hız Sınırı (tc)
            if (onToggleAppBlock != null || onSetBandwidthLimit != null) {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    backgroundColor = cardBg,
                    border = BorderStroke(1.dp, goldBorder),
                    elevation = 0.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (onToggleAppBlock != null) {
                            Text(
                                text = "Uygulama Kesici (Diğer internet açık kalır)",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = goldIcon
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                AppBlockProfile.values().forEach { profile ->
                                    val isBlocked = blockedApps.contains(profile)
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (isBlocked) dangerRed.copy(alpha = 0.22f) else if (isDarkTheme) Color(0xFF1C2922) else Color(0xFFE7F3EC),
                                        border = BorderStroke(1.dp, if (isBlocked) dangerRed else goldBorder.copy(alpha = 0.7f)),
                                        modifier = Modifier.clickable {
                                            onToggleAppBlock(profile)
                                        }
                                    ) {
                                        Text(
                                            text = if (isBlocked) "✕ ${profile.displayName}" else profile.displayName,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (isBlocked) dangerRed else textColor,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }
                        }

                        if (onSetBandwidthLimit != null) {
                            Text(
                                text = "Hız Sınırı (tc): ${currentBandwidthLimitKbps?.takeIf { it > 0 }?.let { "$it KB/s" } ?: "Limitsiz"}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = emerald
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(0 to "Limitsiz", 50 to "50 KB/s", 150 to "150 KB/s", 250 to "250 KB/s", 500 to "500 KB/s").forEach { (kbps, label) ->
                                    val active = (currentBandwidthLimitKbps ?: 0) == kbps
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (active) emeraldDark else Color.Transparent,
                                        border = BorderStroke(1.dp, if (active) emerald else goldBorder.copy(alpha = 0.65f)),
                                        modifier = Modifier.clickable {
                                            onSetBandwidthLimit(kbps)
                                        }
                                    ) {
                                        Text(
                                            text = label,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (active) Color.White else subTextColor,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            // Çift Kutuplu Sismograf (DNS ↑ / SNI ↓) + Patlama (Burst) Uyarısı
            BipolarSeismographCard(
                frame = seismographFrame,
                trafficEntries = trafficEntries,
                windowSeconds = windowSeconds,
                onWindowChange = onWindowChange,
                cardBg = cardBg,
                goldBorder = goldBorder,
                textColor = textColor,
                subTextColor = subTextColor,
                emerald = emerald,
                emeraldDark = emeraldDark,
                goldIcon = goldIcon,
                dangerRed = dangerRed,
                isDarkTheme = isDarkTheme
            )

            Spacer(modifier = Modifier.height(10.dp))

            // En Çok İstek Alanlar (varsa) - Gömülü WebView'de açar
            if (topDomains.isNotEmpty()) {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    backgroundColor = cardBg,
                    border = BorderStroke(1.dp, goldBorder),
                    elevation = 0.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "En Aktif Alan Adları (Uygulama içi aç)",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = goldIcon
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            topDomains.take(3).forEach { (domain, cnt) ->
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (isDarkTheme) Color(0xFF1C2922) else Color(0xFFE7F3EC),
                                    border = BorderStroke(1.dp, emerald.copy(alpha = 0.4f)),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            embeddedUrl = normalizeDomainUrl(domain)
                                        }
                                ) {
                                    Text(
                                        text = "$domain (×$cnt)",
                                        fontSize = 10.sp,
                                        color = textColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            // Arama Çubuğu ve Protokol Filtreleri
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Alan adı veya protokol ara...", color = subTextColor, fontSize = 13.sp) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = "Ara",
                        tint = goldIcon,
                        modifier = Modifier.size(18.dp)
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
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("Tümü", "DNS", "SNI").forEach { filter ->
                    val selected = activeFilter == filter
                    Button(
                        onClick = { activeFilter = filter },
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, if (selected) emerald else goldBorder),
                        colors = ButtonDefaults.buttonColors(
                            backgroundColor = if (selected) emeraldDark else cardBg,
                            contentColor = if (selected) Color.White else textColor
                        ),
                        contentPadding = PaddingValues(0.dp),
                        elevation = ButtonDefaults.elevation(0.dp)
                    ) {
                        Text(
                            text = filter,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Canlı Trafik Akışı Listesi
            Box(modifier = Modifier.weight(1f)) {
                if (filteredEntries.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (trafficEntries.isEmpty()) {
                                "Trafik bekleniyor... Hedef cihazda bir site veya uygulama açıldığında burada görünür."
                            } else {
                                "Filtreye uygun kayıt bulunamadı."
                            },
                            fontSize = 13.sp,
                            color = subTextColor
                        )
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(filteredEntries, key = { "${it.targetIp}_${it.type}_${it.domain}" }) { entry ->
                            val isDns = entry.type.equals("DNS", ignoreCase = true)
                            val badgeColor = if (isDns) emerald else goldIcon

                            Card(
                                shape = RoundedCornerShape(12.dp),
                                backgroundColor = cardBg,
                                border = BorderStroke(1.dp, goldBorder.copy(alpha = 0.65f)),
                                elevation = 0.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        embeddedUrl = normalizeDomainUrl(entry.domain)
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = badgeColor.copy(alpha = 0.16f),
                                            border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.6f))
                                        ) {
                                            Text(
                                                text = entry.type.uppercase(Locale.ROOT),
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = badgeColor,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                softWrap = false
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = entry.domain,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = textColor,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = entry.time,
                                                fontSize = 10.sp,
                                                color = subTextColor,
                                                fontFamily = FontFamily.Monospace
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.width(8.dp))

                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (isDarkTheme) Color(0xFF1D2923) else Color(0xFFEAF2EE)
                                    ) {
                                        Text(
                                            text = "×${entry.count}",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = badgeColor,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            softWrap = false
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

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun EmbeddedWebViewer(
    initialUrl: String,
    isDarkTheme: Boolean,
    cardBg: Color,
    bgColor: Color,
    textColor: Color,
    subTextColor: Color,
    emerald: Color,
    goldIcon: Color,
    goldBorder: Color,
    onOpenExternal: (String) -> Unit,
    onClose: () -> Unit
) {
    var currentUrl by remember { mutableStateOf(initialUrl) }
    var pageTitle by remember { mutableStateOf("Yükleniyor...") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    // WebView açıkken sistem geri tuşu önce sayfada geri gitsin, yoksa WebView'ı kapatıp Canlı Monitör'e dönsün
    BackHandler(enabled = true) {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onClose()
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
                    Icon(
                        imageVector = Icons.Default.ArrowBack,
                        contentDescription = "Geri",
                        tint = goldIcon
                    )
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
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Yenile",
                        tint = emerald
                    )
                }
                IconButton(onClick = { onOpenExternal(currentUrl) }) {
                    Icon(
                        imageVector = Icons.Default.Share,
                        contentDescription = "Dışarıda Aç",
                        tint = goldIcon
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Kapat",
                        tint = Color(0xFFEF4444)
                    )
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
                        setBackgroundColor(if (isDarkTheme) android.graphics.Color.parseColor("#0E1411") else android.graphics.Color.parseColor("#F4F7F5"))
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

@Composable
private fun MetricMiniCard(
    title: String,
    value: String,
    valueColor: Color,
    cardBg: Color,
    goldBorder: Color,
    subTextColor: Color,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        backgroundColor = cardBg,
        border = BorderStroke(1.dp, goldBorder),
        elevation = 0.dp
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = valueColor,
                maxLines = 1,
                softWrap = false
            )
            Text(
                text = title,
                fontSize = 11.sp,
                color = subTextColor,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

private data class SeismoBar(
    val dnsUp: Float,
    val sniDown: Float,
    val isBurst: Boolean
)

private fun readPropAny(target: Any?, vararg names: String): Any? {
    if (target == null) return null
    val cls = target.javaClass
    for (name in names) {
        val getterName = "get" + name.replaceFirstChar { it.uppercaseChar() }
        try {
            val m = cls.getMethod(getterName)
            return m.invoke(target)
        } catch (_: Exception) {
        }
        try {
            val m = cls.getMethod(name)
            return m.invoke(target)
        } catch (_: Exception) {
        }
        try {
            val f = cls.getDeclaredField(name)
            f.isAccessible = true
            return f.get(target)
        } catch (_: Exception) {
        }
    }
    return null
}

private fun readFloat(target: Any?, vararg names: String): Float? {
    val v = readPropAny(target, *names) ?: return null
    return when (v) {
        is Number -> v.toFloat()
        is String -> v.toFloatOrNull()
        else -> null
    }
}

private fun readBool(target: Any?, vararg names: String): Boolean? {
    val v = readPropAny(target, *names) ?: return null
    return when (v) {
        is Boolean -> v
        is String -> v.equals("true", ignoreCase = true)
        else -> null
    }
}

private fun readString(target: Any?, vararg names: String): String? {
    val v = readPropAny(target, *names) ?: return null
    return v.toString().takeIf { it.isNotBlank() }
}

private fun extractSeismoBars(
    frame: SeismographFrame?,
    trafficEntries: List<TrafficEntry>,
    windowSeconds: Int
): List<SeismoBar> {
    val rawPoints = readPropAny(frame, "points", "samples", "buckets") as? List<*>
    if (!rawPoints.isNullOrEmpty()) {
        return rawPoints.filterNotNull().map { pt ->
            val dns = readFloat(pt, "dnsUp", "dns", "dnsCount", "dnsEvents", "up") ?: 0f
            val sni = readFloat(pt, "sniDown", "sni", "sniCount", "sniOrConnEvents", "tls", "down") ?: 0f
            val burst = readBool(pt, "isBurst", "burst", "isAnomaly", "alert") ?: false
            SeismoBar(dnsUp = dns, sniDown = sni, isBurst = burst)
        }
    }

    val nowMs = System.currentTimeMillis()
    val bucketCount = 20
    val windowMs = windowSeconds.coerceIn(10, 60) * 1000L
    val bucketMs = (windowMs / bucketCount).coerceAtLeast(250L)

    val dnsBuckets = FloatArray(bucketCount)
    val sniBuckets = FloatArray(bucketCount)

    trafficEntries.forEach { e ->
        val age = nowMs - e.timestampMs
        if (age in 0..windowMs) {
            val idx = ((windowMs - age) / bucketMs).toInt().coerceIn(0, bucketCount - 1)
            if (e.type.equals("DNS", ignoreCase = true)) {
                dnsBuckets[idx] += e.count.coerceAtLeast(1).toFloat()
            } else {
                sniBuckets[idx] += e.count.coerceAtLeast(1).toFloat()
            }
        }
    }

    val totals = FloatArray(bucketCount) { i -> dnsBuckets[i] + sniBuckets[i] }
    val avg = totals.average().toFloat().coerceAtLeast(0.5f)
    return List(bucketCount) { i ->
        SeismoBar(
            dnsUp = dnsBuckets[i],
            sniDown = sniBuckets[i],
            isBurst = totals[i] >= avg * 2.5f && totals[i] >= 3f
        )
    }
}

@Composable
private fun BipolarSeismographCard(
    frame: SeismographFrame?,
    trafficEntries: List<TrafficEntry>,
    windowSeconds: Int,
    onWindowChange: ((Int) -> Unit)?,
    cardBg: Color,
    goldBorder: Color,
    textColor: Color,
    subTextColor: Color,
    emerald: Color,
    emeraldDark: Color,
    goldIcon: Color,
    dangerRed: Color,
    isDarkTheme: Boolean
) {
    val activeBurstObj = readPropAny(frame, "activeBurst", "burstAlert", "burst")
    val bars = remember(frame, trafficEntries, windowSeconds) {
        extractSeismoBars(frame, trafficEntries, windowSeconds)
    }

    val hasBurst = activeBurstObj != null || bars.any { it.isBurst }
    val burstSeverity = readString(activeBurstObj, "severity", "level") ?: "Yüksek"
    val burstRatio = readFloat(activeBurstObj, "ratioToBaseline", "ratio", "multiplier")
    val burstMessage = readString(activeBurstObj, "message", "summary", "reason")
        ?: "Anormal trafik artışı tespit edildi."
    val baselinePerSec = readFloat(frame, "baselinePerSecond", "baselineRate", "baseline")
        ?: (bars.sumOf { (abs(it.dnsUp) + abs(it.sniDown)).toDouble() }.toFloat() / windowSeconds.coerceAtLeast(1))

    val cardBorderColor = if (hasBurst) dangerRed else goldBorder

    Card(
        shape = RoundedCornerShape(14.dp),
        backgroundColor = cardBg,
        border = BorderStroke(1.dp, cardBorderColor),
        elevation = 0.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Sismograf (DNS ↑ / SNI ↓)",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = textColor
                    )
                    Text(
                        text = if (hasBurst) {
                            val ratioText = if (burstRatio != null) {
                                " (${String.format(Locale.ROOT, "%.1f", burstRatio)}× bazal)"
                            } else {
                                ""
                            }
                            "PATLAMA • $burstSeverity$ratioText"
                        } else {
                            "Bazal: ${String.format(Locale.ROOT, "%.1f", baselinePerSec)} istek/sn • Pencere: ${windowSeconds}sn"
                        },
                        fontSize = 11.sp,
                        color = if (hasBurst) dangerRed else subTextColor,
                        fontWeight = if (hasBurst) FontWeight.Bold else FontWeight.Normal
                    )
                }

                // 10 / 20 / 60 sn seçici
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(10, 20, 60).forEach { sec ->
                        val selected = windowSeconds == sec
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (selected) emeraldDark else Color.Transparent,
                            border = BorderStroke(1.dp, if (selected) emerald else goldBorder.copy(alpha = 0.7f)),
                            modifier = Modifier.clickable(enabled = onWindowChange != null) {
                                onWindowChange?.invoke(sec)
                            }
                        ) {
                            Text(
                                text = "${sec}s",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (selected) Color.White else subTextColor,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                softWrap = false
                            )
                        }
                    }
                }
            }

            if (hasBurst) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = dangerRed.copy(alpha = if (isDarkTheme) 0.18f else 0.12f),
                    border = BorderStroke(1.dp, dangerRed.copy(alpha = 0.65f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "⚠ $burstMessage",
                        fontSize = 11.sp,
                        color = dangerRed,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                    )
                }
            }

            val gridColor = if (isDarkTheme) Color(0xFF24332C) else Color(0xFFDCE6E0)

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isDarkTheme) Color(0xFF0B100E) else Color(0xFFF0F5F2))
            ) {
                Canvas(modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 8.dp)) {
                    val w = size.width
                    val h = size.height
                    val midY = h / 2f
                    val maxAmp = (h / 2f) - 4f

                    drawLine(
                        color = gridColor,
                        start = Offset(0f, midY * 0.5f),
                        end = Offset(w, midY * 0.5f),
                        strokeWidth = 1f
                    )
                    drawLine(
                        color = goldBorder.copy(alpha = 0.5f),
                        start = Offset(0f, midY),
                        end = Offset(w, midY),
                        strokeWidth = 1.5f
                    )
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, midY * 1.5f),
                        end = Offset(w, midY * 1.5f),
                        strokeWidth = 1f
                    )

                    if (bars.isNotEmpty()) {
                        val stepX = if (bars.size > 1) w / (bars.size - 1) else w
                        val barWidth = (w / bars.size.coerceAtLeast(10) * 0.55f).coerceIn(2f, 8f)

                        val maxVal = bars.maxOf { maxOf(abs(it.dnsUp), abs(it.sniDown)) }
                            .coerceAtLeast(1f)

                        val dnsPath = Path()
                        val sniPath = Path()

                        bars.forEachIndexed { idx, pt ->
                            val x = idx * stepX
                            val upRatio = (abs(pt.dnsUp) / maxVal).coerceIn(0f, 1f)
                            val downRatio = (abs(pt.sniDown) / maxVal).coerceIn(0f, 1f)

                            val upY = midY - (upRatio * maxAmp)
                            val downY = midY + (downRatio * maxAmp)

                            if (upRatio > 0f) {
                                drawRoundRect(
                                    color = (if (pt.isBurst) dangerRed else emerald).copy(alpha = 0.35f),
                                    topLeft = Offset(x - barWidth / 2f, upY),
                                    size = Size(barWidth, midY - upY),
                                    cornerRadius = CornerRadius(2f, 2f)
                                )
                            }
                            if (downRatio > 0f) {
                                drawRoundRect(
                                    color = (if (pt.isBurst) dangerRed else goldIcon).copy(alpha = 0.35f),
                                    topLeft = Offset(x - barWidth / 2f, midY),
                                    size = Size(barWidth, downY - midY),
                                    cornerRadius = CornerRadius(2f, 2f)
                                )
                            }

                            if (idx == 0) {
                                dnsPath.moveTo(x, upY)
                                sniPath.moveTo(x, downY)
                            } else {
                                dnsPath.lineTo(x, upY)
                                sniPath.lineTo(x, downY)
                            }
                        }

                        drawPath(
                            path = dnsPath,
                            brush = Brush.horizontalGradient(listOf(emeraldDark, emerald)),
                            style = Stroke(width = 2.5f, cap = StrokeCap.Round)
                        )
                        drawPath(
                            path = sniPath,
                            brush = Brush.horizontalGradient(listOf(goldBorder, goldIcon)),
                            style = Stroke(width = 2.5f, cap = StrokeCap.Round)
                        )
                    }
                }
            }
        }
    }
}

private fun normalizeDomainUrl(domain: String): String {
    val clean = domain.trim().removePrefix("http://").removePrefix("https://")
    return if (clean.isEmpty()) "about:blank" else "https://$clean"
}

private fun openDomainExternal(context: android.content.Context, url: String) {
    val uri = Uri.parse(url)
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
            Toast.makeText(context, "Bağlantı açılamadı: $url", Toast.LENGTH_SHORT).show()
        }
    }
}
