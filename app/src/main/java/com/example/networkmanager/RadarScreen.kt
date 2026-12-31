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
    modifier: Modifier = Modifier
) {
    val bgColor = if (isDarkTheme) Color(0xFF0E1411) else Color(0xFFF4F7F5)
    val cardBg = if (isDarkTheme) Color(0xFF151E1A) else Color(0xFFFFFFFF)
    val textColor = if (isDarkTheme) Color(0xFFECF3EF) else Color(0xFF16211B)
    val subTextColor = if (isDarkTheme) Color(0xFF9EB0A6) else Color(0xFF5A6B62)
    val emerald = Color(0xFF10B981)
    val emeraldDark = Color(0xFF0B6E4F)
    val goldBorder = if (isDarkTheme) Color(0xFF8C7332) else Color(0xFFD1B36A)
    val goldIcon = if (isDarkTheme) Color(0xFFD4AF37) else Color(0xFFC49B2A)
    val dangerRed = Color(0xFFEF4444)

    val motionDetected = !snapshot.isCalibrating && snapshot.isMotionDetected
    val accentColor = when {
        snapshot.isCalibrating -> goldIcon
        motionDetected -> goldIcon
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

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Ana Sonar / Radar Kartı
        Card(
            shape = RoundedCornerShape(16.dp),
            backgroundColor = cardBg,
            border = BorderStroke(
                width = 1.dp,
                color = if (motionDetected) goldIcon else goldBorder.copy(alpha = 0.85f)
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
                        .size(230.dp)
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
                                color = if (factor == 1f) accentColor.copy(alpha = 0.7f) else ringColor,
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

                        // Hareket izi noktaları (blip)
                        if (!snapshot.isCalibrating && snapshot.samples.isNotEmpty()) {
                            val recent = snapshot.samples.takeLast(5)
                            recent.forEachIndexed { idx, s ->
                                if (s.motionScore >= 25) {
                                    val angleRad = Math.toRadians(((idx * 68) + 25).toDouble())
                                    val distFactor = (0.25f + (s.motionScore / 100f) * 0.65f).coerceIn(0.2f, 0.9f)
                                    val bx = center.x + (maxRadius * distFactor * cos(angleRad)).toFloat()
                                    val by = center.y + (maxRadius * distFactor * sin(angleRad)).toFloat()
                                    val dotColor = if (s.isMotionDetected) goldIcon else emerald
                                    drawCircle(
                                        color = dotColor.copy(alpha = 0.25f),
                                        radius = 12f,
                                        center = Offset(bx, by)
                                    )
                                    drawCircle(
                                        color = dotColor,
                                        radius = 5f,
                                        center = Offset(bx, by)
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
                        color = (if (isDarkTheme) Color(0xFF0E1411) else Color.White).copy(alpha = 0.88f),
                        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.75f))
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
                                    Text(
                                        text = "Aktivite: %${snapshot.motionScore} • Dalga Kırılması",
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
                        text = "Hareket Şiddeti: %${snapshot.motionScore}  •  Menzil: ${snapshot.estimatedRangeText}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = textColor
                    )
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
                        .height(86.dp)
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

        // Hedef Bilgisi & Kısa Açıklama
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = cardBg,
            border = BorderStroke(1.dp, goldBorder.copy(alpha = 0.7f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "Hedef: $targetLabel",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = textColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Modem ile cihaz arasındaki Wi-Fi sinyal (RSSI) ve ping gecikme dalgalanmalarını ölçerek ortam hareketini tahmin eder.",
                    fontSize = 11.sp,
                    color = subTextColor
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))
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
