package com.example.networkmanager

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.networkmanager.core.AcousticDirection
import com.example.networkmanager.core.RadarNodeStatus
import com.example.networkmanager.core.RadarSample
import com.example.networkmanager.core.RadarSensitivity
import com.example.networkmanager.core.RadarSnapshot
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun RadarScreen(
    snapshot: RadarSnapshot,
    isDarkTheme: Boolean,
    targetLabel: String,
    onCalibrate: () -> Unit,
    onSensitivityChange: (RadarSensitivity) -> Unit,
    onToggleAcoustic: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val cardBg = if (isDarkTheme) Color(0xFF151E1A) else Color(0xFFFFFFFF)
    val textColor = if (isDarkTheme) Color(0xFFECF3EF) else Color(0xFF16211B)
    val subTextColor = if (isDarkTheme) Color(0xFF9EB0A6) else Color(0xFF5A6B62)
    val emerald = Color(0xFF10B981)
    val emeraldDark = Color(0xFF0B6E4F)
    val goldBorder = if (isDarkTheme) Color(0xFF8C7332) else Color(0xFFD1B36A)
    val goldIcon = if (isDarkTheme) Color(0xFFD4AF37) else Color(0xFFC49B2A)
    val cyanAcoustic = Color(0xFF38BDF8)
    val dangerRed = Color(0xFFEF4444)

    val motionDetected = !snapshot.isCalibrating && snapshot.isMotionDetected
    val soundDetected = snapshot.acoustic.enabled && snapshot.acoustic.isSoundDetected
    val accentColor = when {
        snapshot.isCalibrating -> goldIcon
        motionDetected -> goldIcon
        soundDetected -> cyanAcoustic
        else -> emerald
    }

    val infiniteTransition = rememberInfiniteTransition(label = "radar_sweep")
    val sweepAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sweep_angle"
    )
    val pulseProgress by infiniteTransition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "acoustic_pulse"
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Ana Hibrit Sonar / Radar Kartı
        Card(
            shape = RoundedCornerShape(16.dp),
            backgroundColor = cardBg,
            border = BorderStroke(
                width = 1.dp,
                color = when {
                    motionDetected -> goldIcon
                    soundDetected -> cyanAcoustic
                    else -> goldBorder.copy(alpha = 0.85f)
                }
            ),
            elevation = 0.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(236.dp)
                        .clip(CircleShape)
                        .background(if (isDarkTheme) Color(0xFF0B110E) else Color(0xFFECF3EF)),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.fillMaxSize().padding(10.dp)) {
                        val w = size.width
                        val h = size.height
                        val center = Offset(w / 2f, h / 2f)
                        val maxRadius = minOf(w, h) / 2f
                        val ringColor = if (motionDetected) goldIcon.copy(alpha = 0.32f) else emerald.copy(alpha = 0.25f)

                        // Eş merkezli halkalar
                        listOf(0.28f, 0.56f, 0.82f, 1f).forEach { factor ->
                            drawCircle(
                                color = if (factor == 1f) accentColor.copy(alpha = 0.72f) else ringColor,
                                radius = maxRadius * factor,
                                center = center,
                                style = Stroke(width = if (factor == 1f) 2.5f else 1.2f)
                            )
                        }

                        // Artı eksen çizgileri
                        drawLine(
                            color = ringColor,
                            start = Offset(center.x - maxRadius, center.y),
                            end = Offset(center.x + maxRadius, center.y),
                            strokeWidth = 1f
                        )
                        drawLine(
                            color = ringColor,
                            start = Offset(center.x, center.y - maxRadius),
                            end = Offset(center.x, center.y + maxRadius),
                            strokeWidth = 1f
                        )

                        // Akustik yön sektörü ve genişleyen ses halkası (Camgöbeği)
                        if (soundDetected) {
                            val startAngle = when (snapshot.acoustic.direction) {
                                AcousticDirection.LEFT -> 125f
                                AcousticDirection.RIGHT -> -55f
                                AcousticDirection.CENTER -> -135f
                                AcousticDirection.NONE -> 0f
                            }
                            val arcSweep = when (snapshot.acoustic.direction) {
                                AcousticDirection.CENTER -> 90f
                                else -> 110f
                            }
                            drawArc(
                                color = cyanAcoustic.copy(alpha = 0.22f * (1f - pulseProgress * 0.4f)),
                                startAngle = startAngle,
                                sweepAngle = arcSweep,
                                useCenter = true,
                                topLeft = Offset(center.x - maxRadius, center.y - maxRadius),
                                size = Size(maxRadius * 2f, maxRadius * 2f)
                            )
                            drawCircle(
                                color = cyanAcoustic.copy(alpha = (1f - pulseProgress) * 0.75f),
                                radius = maxRadius * pulseProgress,
                                center = center,
                                style = Stroke(width = 3f)
                            )

                            // Ses yönünde yanıp sönen akustik izler
                            val acousticCenterAngle = startAngle + (arcSweep / 2f)
                            val aRad = Math.toRadians(acousticCenterAngle.toDouble())
                            val dist = maxRadius * (0.45f + (snapshot.acoustic.levelScore / 100f) * 0.42f)
                            val ax = center.x + (dist * cos(aRad)).toFloat()
                            val ay = center.y + (dist * sin(aRad)).toFloat()
                            drawCircle(
                                color = cyanAcoustic.copy(alpha = 0.3f),
                                radius = 15f,
                                center = Offset(ax, ay)
                            )
                            drawCircle(
                                color = cyanAcoustic,
                                radius = 6f,
                                center = Offset(ax, ay)
                            )
                        }

                        // Dönen tarama yayı (Sweep)
                        drawArc(
                            brush = Brush.sweepGradient(
                                0f to Color.Transparent,
                                0.75f to Color.Transparent,
                                1f to accentColor.copy(alpha = 0.42f)
                            ),
                            startAngle = sweepAngle - 90f,
                            sweepAngle = 72f,
                            useCenter = true,
                            topLeft = Offset(center.x - maxRadius, center.y - maxRadius),
                            size = Size(maxRadius * 2f, maxRadius * 2f)
                        )

                        // Öncü radar çizgisi
                        val rad = Math.toRadians((sweepAngle - 18f).toDouble())
                        val endX = center.x + (maxRadius * cos(rad)).toFloat()
                        val endY = center.y + (maxRadius * sin(rad)).toFloat()
                        drawLine(
                            color = accentColor,
                            start = center,
                            end = Offset(endX, endY),
                            strokeWidth = 2.5f,
                            cap = StrokeCap.Round
                        )

                        // Çoklu referans düğümleri: Modem ve Telefon vektörel simgeleri
                        if (!snapshot.isCalibrating && snapshot.nodeStatuses.isNotEmpty()) {
                            val totalNodes = snapshot.nodeStatuses.size.coerceAtLeast(1)
                            val slice = 360f / totalNodes
                            val iconBg = if (isDarkTheme) Color(0xFF0B110E) else Color(0xFFECF3EF)

                            snapshot.nodeStatuses.forEachIndexed { idx, node ->
                                val angleDeg = (idx * slice) - 90f
                                val nRad = Math.toRadians(angleDeg.toDouble())
                                val distFactor = (0.35f + (node.motionScore / 100f) * 0.50f).coerceIn(0.32f, 0.84f)
                                val nx = center.x + (maxRadius * distFactor * cos(nRad)).toFloat()
                                val ny = center.y + (maxRadius * distFactor * sin(nRad)).toFloat()
                                val iconCenter = Offset(nx, ny)
                                val nodeColor = when {
                                    node.isActive -> goldIcon
                                    node.isGateway -> emerald
                                    else -> emerald.copy(alpha = 0.85f)
                                }

                                if (node.isActive) {
                                    drawCircle(
                                        color = goldIcon.copy(alpha = 0.24f),
                                        radius = 22.dp.toPx(),
                                        center = iconCenter
                                    )
                                }

                                if (node.isGateway) {
                                    drawModemIcon(
                                        center = iconCenter,
                                        color = nodeColor,
                                        ledColor = emerald,
                                        bgColor = iconBg
                                    )
                                } else {
                                    drawPhoneIcon(
                                        center = iconCenter,
                                        color = nodeColor,
                                        bgColor = iconBg
                                    )
                                }
                            }
                        }

                        // Merkez nokta
                        drawCircle(
                            color = accentColor,
                            radius = 5.5f,
                            center = center
                        )
                    }

                    // Radar içi durum rozeti
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = (if (isDarkTheme) Color(0xFF0E1411) else Color.White).copy(alpha = 0.9f),
                        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.8f))
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            when {
                                snapshot.isCalibrating -> {
                                    val pct = (snapshot.calibrationProgress * 100).toInt().coerceIn(0, 100)
                                    Text(
                                        text = "KALİBRE EDİLİYOR %$pct",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = goldIcon
                                    )
                                    Text(
                                        text = "Telefonu sabit tut",
                                        fontSize = 10.sp,
                                        color = subTextColor
                                    )
                                }
                                motionDetected -> {
                                    Text(
                                        text = "HAREKET ALGILANDI!",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = goldIcon
                                    )
                                    val zone = snapshot.activeZoneLabel ?: targetLabel
                                    Text(
                                        text = "Bölge: $zone • %${snapshot.motionScore}",
                                        fontSize = 10.sp,
                                        color = textColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                soundDetected -> {
                                    Text(
                                        text = "SES ALGILANDI!",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = cyanAcoustic
                                    )
                                    Text(
                                        text = "Yön: ${snapshot.acoustic.direction.label} • %${snapshot.acoustic.levelScore}",
                                        fontSize = 10.sp,
                                        color = textColor
                                    )
                                }
                                else -> {
                                    Text(
                                        text = "ORTAM SAKİN",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = emerald
                                    )
                                    Text(
                                        text = "Aktivite: %${snapshot.motionScore}",
                                        fontSize = 10.sp,
                                        color = subTextColor
                                    )
                                }
                            }
                        }
                    }
                }

                // Hareket Şiddeti & Menzil Özeti
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(accentColor)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Şiddet: %${snapshot.motionScore}  •  Menzil: ${snapshot.estimatedRangeText}  •  ${snapshot.nodeStatuses.size.coerceAtLeast(1)} Çapa",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Ses Algılama (Akustik) Kontrol Çubuğu
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = cardBg,
            border = BorderStroke(
                1.dp,
                if (snapshot.acoustic.enabled) cyanAcoustic.copy(alpha = 0.85f) else goldBorder.copy(alpha = 0.7f)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onToggleAcoustic(!snapshot.acoustic.enabled) }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (snapshot.acoustic.enabled) {
                            "Ses Radarı Açık (${if (snapshot.acoustic.isStereo) "Stereo Sol/Sağ" else "Mono"})"
                        } else {
                            "Ses Radarı Kapalı (Mikrofon)"
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (snapshot.acoustic.enabled) cyanAcoustic else textColor
                    )
                    Text(
                        text = if (snapshot.acoustic.enabled) {
                            "Seviye: %${snapshot.acoustic.levelScore} (${String.format(Locale.ROOT, "%.0f", snapshot.acoustic.dbLevel)} dB) • Yön: ${snapshot.acoustic.direction.label}"
                        } else {
                            "Açıldığında sesin geldiği yönde camgöbeği izler belirir"
                        },
                        fontSize = 10.sp,
                        color = subTextColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (snapshot.acoustic.enabled) cyanAcoustic.copy(alpha = 0.2f) else emeraldDark.copy(alpha = 0.2f),
                    border = BorderStroke(1.dp, if (snapshot.acoustic.enabled) cyanAcoustic else emerald)
                ) {
                    Text(
                        text = if (snapshot.acoustic.enabled) "Kapat" else "Aç",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (snapshot.acoustic.enabled) cyanAcoustic else emerald,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }

        // Son 60 Saniye Hareket Isı Haritası / Zaman Çizelgesi
        Card(
            shape = RoundedCornerShape(14.dp),
            backgroundColor = cardBg,
            border = BorderStroke(1.dp, goldBorder.copy(alpha = 0.8f)),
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
                    Text(
                        text = "Son 60 Saniye Isı Haritası",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = textColor
                    )
                    Text(
                        text = "${snapshot.globalHeatHistory.size}/60 sn",
                        fontSize = 11.sp,
                        color = subTextColor,
                        fontFamily = FontFamily.Monospace
                    )
                }

                HeatMapStrip(
                    history = snapshot.globalHeatHistory,
                    emerald = emerald,
                    goldIcon = goldIcon,
                    dangerRed = dangerRed,
                    emptyColor = if (isDarkTheme) Color(0xFF1E2924) else Color(0xFFE3EBE7),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(22.dp)
                )

                // Çoklu referans noktaları durum listesi
                if (snapshot.nodeStatuses.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        snapshot.nodeStatuses.forEach { node ->
                            NodeStatusRow(
                                node = node,
                                textColor = textColor,
                                subTextColor = subTextColor,
                                emerald = emerald,
                                goldIcon = goldIcon,
                                dangerRed = dangerRed,
                                emptyColor = if (isDarkTheme) Color(0xFF1E2924) else Color(0xFFE3EBE7)
                            )
                        }
                    }
                }
            }
        }

        // Sinyal Kırılması & Jitter Dalga Grafiği
        Card(
            shape = RoundedCornerShape(14.dp),
            backgroundColor = cardBg,
            border = BorderStroke(1.dp, goldBorder.copy(alpha = 0.8f)),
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
                    Text(
                        text = "Sinyal Kırılması & Jitter",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = textColor
                    )
                    Text(
                        text = "Sapma: ${String.format(Locale.ROOT, "%.1f", snapshot.rssiDeviationDb)} dB",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (motionDetected) goldIcon else emerald,
                        fontFamily = FontFamily.Monospace
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(80.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isDarkTheme) Color(0xFF0B100E) else Color(0xFFF0F5F2))
                ) {
                    RadarWaveCanvas(
                        samples = snapshot.samples,
                        emerald = emerald,
                        goldIcon = goldIcon,
                        gridColor = if (isDarkTheme) Color(0xFF24332C) else Color(0xFFDCE6E0),
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 8.dp, vertical = 10.dp)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Bazal: ${String.format(Locale.ROOT, "%.0f", snapshot.baselineRssiDbm)} dBm",
                        fontSize = 11.sp,
                        color = subTextColor,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = "Anlık: ${snapshot.currentRssiDbm} dBm",
                        fontSize = 11.sp,
                        color = textColor,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Ping: ${if (snapshot.currentPingMs > 0f) "${String.format(Locale.ROOT, "%.1f", snapshot.currentPingMs)} ms" else "—"}",
                        fontSize = 11.sp,
                        color = subTextColor,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = "Jitter: +${String.format(Locale.ROOT, "%.1f", snapshot.pingDeviationMs)} ms",
                        fontSize = 11.sp,
                        color = if (snapshot.pingDeviationMs >= snapshot.sensitivity.pingThresholdMs) dangerRed else subTextColor,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }

        // Kalibre Et & Hassasiyet Butonları
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onCalibrate,
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = emeraldDark,
                    contentColor = Color.White
                ),
                elevation = ButtonDefaults.elevation(0.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Kalibre Et",
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Kalibre Et",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }

            val nextSensitivity = when (snapshot.sensitivity) {
                RadarSensitivity.LOW -> RadarSensitivity.MEDIUM
                RadarSensitivity.MEDIUM -> RadarSensitivity.HIGH
                RadarSensitivity.HIGH -> RadarSensitivity.LOW
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = cardBg,
                border = BorderStroke(1.dp, goldBorder),
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp)
                    .clickable { onSensitivityChange(nextSensitivity) }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "Hassasiyet: ${snapshot.sensitivity.label}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = goldIcon,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
    }
}

private fun DrawScope.drawModemIcon(
    center: Offset,
    color: Color,
    ledColor: Color,
    bgColor: Color
) {
    val bodyW = 24.dp.toPx()
    val bodyH = 9.dp.toPx()
    val strokeW = 1.6.dp.toPx()
    val left = center.x - bodyW / 2f
    val top = center.y + 1.dp.toPx()

    // Simgenin arkasında radardan ayırmak için koyu arka plan
    drawCircle(
        color = bgColor.copy(alpha = 0.88f),
        radius = 16.dp.toPx(),
        center = center
    )

    // Sol ve sağ antenler
    drawLine(
        color = color,
        start = Offset(left + bodyW * 0.20f, top),
        end = Offset(left + bodyW * 0.08f, top - 11.dp.toPx()),
        strokeWidth = strokeW,
        cap = StrokeCap.Round
    )
    drawLine(
        color = color,
        start = Offset(left + bodyW * 0.80f, top),
        end = Offset(left + bodyW * 0.92f, top - 11.dp.toPx()),
        strokeWidth = strokeW,
        cap = StrokeCap.Round
    )

    // Antenler arası 2 adet Wi-Fi sinyal yayı
    val arcCenterX = center.x
    val arcCenterY = top - 2.dp.toPx()
    drawArc(
        color = color.copy(alpha = 0.85f),
        startAngle = 225f,
        sweepAngle = 90f,
        useCenter = false,
        topLeft = Offset(arcCenterX - 5.dp.toPx(), arcCenterY - 5.dp.toPx()),
        size = Size(10.dp.toPx(), 10.dp.toPx()),
        style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round)
    )
    drawArc(
        color = color,
        startAngle = 225f,
        sweepAngle = 90f,
        useCenter = false,
        topLeft = Offset(arcCenterX - 8.5.dp.toPx(), arcCenterY - 8.5.dp.toPx()),
        size = Size(17.dp.toPx(), 17.dp.toPx()),
        style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round)
    )

    // Router gövdesi
    drawRoundRect(
        color = bgColor,
        topLeft = Offset(left, top),
        size = Size(bodyW, bodyH),
        cornerRadius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())
    )
    drawRoundRect(
        color = color,
        topLeft = Offset(left, top),
        size = Size(bodyW, bodyH),
        cornerRadius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx()),
        style = Stroke(width = strokeW)
    )

    // Ön panel LED ışıkları
    val ledY = top + bodyH / 2f
    drawLine(
        color = color.copy(alpha = 0.85f),
        start = Offset(left + 3.dp.toPx(), ledY),
        end = Offset(left + 6.dp.toPx(), ledY),
        strokeWidth = 1.4.dp.toPx(),
        cap = StrokeCap.Round
    )
    drawCircle(color = color.copy(alpha = 0.8f), radius = 1.dp.toPx(), center = Offset(left + 12.5.dp.toPx(), ledY))
    drawCircle(color = color.copy(alpha = 0.8f), radius = 1.dp.toPx(), center = Offset(left + 16.dp.toPx(), ledY))
    drawCircle(color = ledColor, radius = 1.3.dp.toPx(), center = Offset(left + 19.5.dp.toPx(), ledY))
}

private fun DrawScope.drawPhoneIcon(
    center: Offset,
    color: Color,
    bgColor: Color
) {
    val phoneW = 13.dp.toPx()
    val phoneH = 22.dp.toPx()
    val strokeW = 1.6.dp.toPx()
    val left = center.x - phoneW / 2f
    val top = center.y - phoneH / 2f

    // Simgenin arkasında radardan ayırmak için koyu arka plan
    drawCircle(
        color = bgColor.copy(alpha = 0.88f),
        radius = 15.dp.toPx(),
        center = center
    )

    // Dış kasa
    drawRoundRect(
        color = bgColor,
        topLeft = Offset(left, top),
        size = Size(phoneW, phoneH),
        cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
    )
    drawRoundRect(
        color = color,
        topLeft = Offset(left, top),
        size = Size(phoneW, phoneH),
        cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
        style = Stroke(width = strokeW)
    )

    // Üst ahize çizgisi
    drawLine(
        color = color.copy(alpha = 0.9f),
        start = Offset(center.x - 2.6.dp.toPx(), top + 3.dp.toPx()),
        end = Offset(center.x + 2.6.dp.toPx(), top + 3.dp.toPx()),
        strokeWidth = 1.1.dp.toPx(),
        cap = StrokeCap.Round
    )

    // Alt home / gezinme çubuğu
    drawLine(
        color = color.copy(alpha = 0.8f),
        start = Offset(center.x - 2.8.dp.toPx(), top + phoneH - 3.dp.toPx()),
        end = Offset(center.x + 2.8.dp.toPx(), top + phoneH - 3.dp.toPx()),
        strokeWidth = 1.1.dp.toPx(),
        cap = StrokeCap.Round
    )
}

@Composable
private fun NodeStatusRow(
    node: RadarNodeStatus,
    textColor: Color,
    subTextColor: Color,
    emerald: Color,
    goldIcon: Color,
    dangerRed: Color,
    emptyColor: Color
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (node.isGateway) "★ ${node.label} (${node.ip})" else "• ${node.label} (${node.ip})",
                fontSize = 11.sp,
                fontWeight = if (node.isActive) FontWeight.Bold else FontWeight.Medium,
                color = if (node.isActive) goldIcon else textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "%${node.motionScore} • +${String.format(Locale.ROOT, "%.1f", node.pingDeltaMs)}ms",
                fontSize = 10.sp,
                color = if (node.isActive) goldIcon else subTextColor,
                fontFamily = FontFamily.Monospace
            )
        }
        HeatMapStrip(
            history = node.heatHistory,
            emerald = emerald,
            goldIcon = goldIcon,
            dangerRed = dangerRed,
            emptyColor = emptyColor,
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
        )
    }
}

@Composable
private fun HeatMapStrip(
    history: List<Int>,
    emerald: Color,
    goldIcon: Color,
    dangerRed: Color,
    emptyColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.clip(RoundedCornerShape(4.dp))) {
        val totalSlots = 60
        val slotW = size.width / totalSlots
        val gap = (slotW * 0.16f).coerceAtLeast(1f)
        val barW = (slotW - gap).coerceAtLeast(1f)
        val padded = if (history.size < totalSlots) {
            List(totalSlots - history.size) { -1 } + history
        } else {
            history.takeLast(totalSlots)
        }

        padded.forEachIndexed { idx, value ->
            val color = when {
                value < 0 -> emptyColor
                value < 30 -> emerald.copy(alpha = 0.55f)
                value < 60 -> emerald
                value < 80 -> goldIcon
                else -> dangerRed
            }
            drawRect(
                color = color,
                topLeft = Offset(idx * slotW, 0f),
                size = Size(barW, size.height)
            )
        }
    }
}

@Composable
private fun RadarWaveCanvas(
    samples: List<RadarSample>,
    emerald: Color,
    goldIcon: Color,
    gridColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val midY = h / 2f

        drawLine(
            color = gridColor,
            start = Offset(0f, midY),
            end = Offset(w, midY),
            strokeWidth = 1.2f
        )

        if (samples.size < 2) return@Canvas

        val stepX = w / (samples.size - 1).coerceAtLeast(1)
        val path = Path()

        samples.forEachIndexed { idx, s ->
            val x = idx * stepX
            val normalized = (s.motionScore / 100f).coerceIn(0f, 1f)
            val sign = if (idx % 2 == 0) -1f else 1f
            val amp = normalized * (h * 0.44f)
            val y = midY + (amp * sign)
            if (idx == 0) {
                path.moveTo(x, y)
            } else {
                path.lineTo(x, y)
            }
        }

        drawPath(
            path = path,
            brush = Brush.horizontalGradient(listOf(emerald, goldIcon)),
            style = Stroke(width = 2.6f, cap = StrokeCap.Round)
        )
    }
}
