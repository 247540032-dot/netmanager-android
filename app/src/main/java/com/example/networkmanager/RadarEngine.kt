package com.example.networkmanager.core

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.math.abs
import kotlin.math.sqrt

enum class RadarSensitivity(
    val label: String,
    val rssiThresholdDb: Float,
    val pingThresholdMs: Float
) {
    LOW("Düşük", 3.0f, 15.0f),
    MEDIUM("Orta", 1.8f, 8.0f),
    HIGH("Yüksek", 0.9f, 4.0f)
}

data class RadarSample(
    val timestampMs: Long,
    val rssiDbm: Int,
    val pingMs: Float,
    val rssiDelta: Float,
    val pingDelta: Float,
    val motionScore: Int, // 0..100
    val isMotionDetected: Boolean
)

data class RadarSnapshot(
    val targetIp: String = "",
    val isCalibrating: Boolean = false,
    val calibrationProgress: Float = 0f, // 0f..1f
    val baselineRssiDbm: Float = -50f,
    val baselinePingMs: Float = 5f,
    val currentRssiDbm: Int = -50,
    val currentPingMs: Float = 0f,
    val rssiDeviationDb: Float = 0f,
    val pingDeviationMs: Float = 0f,
    val motionScore: Int = 0, // 0..100
    val isMotionDetected: Boolean = false,
    val estimatedRangeText: String = "—",
    val samples: List<RadarSample> = emptyList(),
    val sensitivity: RadarSensitivity = RadarSensitivity.MEDIUM
)

class RadarEngine(private val context: Context) {

    private val maxHistorySize = 48
    private val calibrationTargetCount = 12
    private val ipv4Regex = Regex("""^((25[0-5]|2[0-4]\d|[01]?\d\d?)\.){3}(25[0-5]|2[0-4]\d|[01]?\d\d?)$""")
    private val pingTimeRegex = Regex("""time[=<]\s*([\d.]+)\s*ms""")

    private var rssiCalibrationBuffer = mutableListOf<Int>()
    private var pingCalibrationBuffer = mutableListOf<Float>()
    private val history = mutableListOf<RadarSample>()

    private var baselineRssi: Float = -50f
    private var baselinePing: Float = 5f
    private var baselineRssiStd: Float = 0.8f
    private var baselinePingStd: Float = 1.5f
    private var isCalibrated: Boolean = false

    fun resetCalibration() {
        rssiCalibrationBuffer.clear()
        pingCalibrationBuffer.clear()
        history.clear()
        isCalibrated = false
        baselineRssiStd = 0.8f
        baselinePingStd = 1.5f
    }

    suspend fun sample(
        targetIp: String,
        sensitivity: RadarSensitivity
    ): RadarSnapshot = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val rssi = readWifiRssiDbm()
        val pingMs = measurePingMs(targetIp)

        if (!isCalibrated) {
            if (rssi in -119..-1) {
                rssiCalibrationBuffer.add(rssi)
            }
            if (pingMs > 0f) {
                pingCalibrationBuffer.add(pingMs)
            }

            val progress = (rssiCalibrationBuffer.size.toFloat() / calibrationTargetCount.toFloat())
                .coerceIn(0f, 1f)

            if (rssiCalibrationBuffer.size >= calibrationTargetCount) {
                baselineRssi = rssiCalibrationBuffer.average().toFloat()
                baselineRssiStd = calcStdDev(rssiCalibrationBuffer.map { it.toFloat() }, baselineRssi)
                    .coerceAtLeast(0.5f)

                if (pingCalibrationBuffer.isNotEmpty()) {
                    baselinePing = pingCalibrationBuffer.average().toFloat()
                    baselinePingStd = calcStdDev(pingCalibrationBuffer, baselinePing)
                        .coerceAtLeast(1.0f)
                }
                isCalibrated = true
            }

            return@withContext RadarSnapshot(
                targetIp = targetIp,
                isCalibrating = !isCalibrated,
                calibrationProgress = progress,
                baselineRssiDbm = baselineRssi,
                baselinePingMs = baselinePing,
                currentRssiDbm = rssi,
                currentPingMs = pingMs,
                samples = history.toList(),
                sensitivity = sensitivity
            )
        }

        val rssiDelta = if (rssi in -119..-1) abs(rssi - baselineRssi) else 0f
        val pingDelta = if (pingMs > 0f) abs(pingMs - baselinePing) else 0f

        val rssiScore = ((rssiDelta / (sensitivity.rssiThresholdDb * 2.2f)) * 100f).coerceIn(0f, 100f)
        val pingScore = ((pingDelta / (sensitivity.pingThresholdMs * 2.2f)) * 100f).coerceIn(0f, 100f)

        val combinedScore = ((rssiScore * 0.65f) + (pingScore * 0.35f))
            .toInt()
            .coerceIn(0, 100)

        val isMotion = rssiDelta >= sensitivity.rssiThresholdDb ||
            pingDelta >= sensitivity.pingThresholdMs ||
            combinedScore >= 55

        val sample = RadarSample(
            timestampMs = now,
            rssiDbm = rssi,
            pingMs = pingMs,
            rssiDelta = rssiDelta,
            pingDelta = pingDelta,
            motionScore = combinedScore,
            isMotionDetected = isMotion
        )

        history.add(sample)
        if (history.size > maxHistorySize) {
            history.removeAt(0)
        }

        // Ortam hareketsizken bazal değerleri yavaşça güncelle (ortam kaymasını engeller)
        if (!isMotion && rssi in -119..-1) {
            baselineRssi = (baselineRssi * 0.96f) + (rssi * 0.04f)
            if (pingMs > 0f) {
                baselinePing = (baselinePing * 0.96f) + (pingMs * 0.04f)
            }
        }

        val rangeText = estimateRangeText(rssi, isMotion)

        RadarSnapshot(
            targetIp = targetIp,
            isCalibrating = false,
            calibrationProgress = 1f,
            baselineRssiDbm = baselineRssi,
            baselinePingMs = baselinePing,
            currentRssiDbm = rssi,
            currentPingMs = pingMs,
            rssiDeviationDb = rssiDelta,
            pingDeviationMs = pingDelta,
            motionScore = combinedScore,
            isMotionDetected = isMotion,
            estimatedRangeText = rangeText,
            samples = history.toList(),
            sensitivity = sensitivity
        )
    }

    private fun readWifiRssiDbm(): Int {
        return try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            @Suppress("DEPRECATION")
            val rssi = wm?.connectionInfo?.rssi ?: -50
            if (rssi in -120..-1) rssi else -50
        } catch (_: Exception) {
            -50
        }
    }

    private fun measurePingMs(ip: String): Float {
        if (!ipv4Regex.matches(ip.trim())) return 0f
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("ping", "-c", "1", "-W", "1", ip.trim()))
            val out = StringBuilder()
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    out.append(line).append('\n')
                }
            }
            process.waitFor()
            val match = pingTimeRegex.find(out.toString())
            match?.groupValues?.get(1)?.toFloatOrNull()?.coerceAtLeast(0.1f) ?: 0f
        } catch (_: Exception) {
            0f
        }
    }

    private fun calcStdDev(values: List<Float>, mean: Float): Float {
        if (values.size < 2) return 0f
        val variance = values.map { (it - mean) * (it - mean) }.average().toFloat()
        return sqrt(variance)
    }

    private fun estimateRangeText(rssi: Int, isMotion: Boolean): String {
        if (!isMotion) return "Sakin"
        return when {
            rssi >= -45 -> "~1-3 metre"
            rssi >= -60 -> "~3-6 metre"
            rssi >= -72 -> "~6-10 metre"
            else -> "10+ metre"
        }
    }
}
