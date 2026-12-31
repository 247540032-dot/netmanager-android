package com.example.networkmanager.core

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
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

enum class AcousticDirection(val label: String) {
    NONE("Sessiz"),
    LEFT("Sol"),
    CENTER("Merkez"),
    RIGHT("Sağ")
}

data class RadarTargetNode(
    val ip: String,
    val label: String,
    val isGateway: Boolean = false
)

data class RadarNodeStatus(
    val ip: String,
    val label: String,
    val isGateway: Boolean,
    val baselinePingMs: Float,
    val currentPingMs: Float,
    val pingDeltaMs: Float,
    val motionScore: Int, // 0..100
    val isActive: Boolean,
    val hasObstacle: Boolean = false, // Duvar / engel / ani kırılma tahmini (mavi nokta)
    val obstacleStrength: Float = 0f, // 0f..1f
    val heatHistory: List<Int> = emptyList() // Son 60 saniye yoğunluk (0..100)
)

data class RadarAcousticState(
    val enabled: Boolean = false,
    val isStereo: Boolean = false,
    val levelScore: Int = 0, // 0..100
    val leftLevel: Int = 0,
    val rightLevel: Int = 0,
    val dbLevel: Float = -90f,
    val isSoundDetected: Boolean = false,
    val direction: AcousticDirection = AcousticDirection.NONE
)

data class RadarSample(
    val timestampMs: Long,
    val rssiDbm: Int,
    val pingMs: Float,
    val rssiDelta: Float,
    val pingDelta: Float,
    val motionScore: Int, // 0..100
    val isMotionDetected: Boolean,
    val acousticScore: Int = 0,
    val acousticDirection: AcousticDirection = AcousticDirection.NONE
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
    val estimatedDistanceMeters: Float = 1.0f,
    val estimatedRangeText: String = "~1.0 m",
    val headingDegrees: Float = 0f, // Pusula yönü (0..360)
    val activeZoneLabel: String? = null,
    val nodeStatuses: List<RadarNodeStatus> = emptyList(),
    val globalHeatHistory: List<Int> = emptyList(), // Son 60 sn genel yoğunluk
    val acoustic: RadarAcousticState = RadarAcousticState(),
    val samples: List<RadarSample> = emptyList(),
    val sensitivity: RadarSensitivity = RadarSensitivity.MEDIUM
)

class RadarEngine(private val context: Context) {

    private val maxHistorySize = 48
    private val maxHeatBuckets = 60 // 60 saniyelik ısı haritası
    private val calibrationTargetCount = 12
    private val ipv4Regex = Regex("""^((25[0-5]|2[0-4]\d|[01]?\d\d?)\.){3}(25[0-5]|2[0-4]\d|[01]?\d\d?)$""")
    private val pingTimeRegex = Regex("""time[=<]\s*([\d.]+)\s*ms""")

    private val rssiCalibrationBuffer = mutableListOf<Int>()
    private val pingCalibrationBuffers = mutableMapOf<String, MutableList<Float>>()
    private val baselinePings = mutableMapOf<String, Float>()
    private val nodeHeatHistories = mutableMapOf<String, MutableList<Int>>()
    private val globalHeatHistory = mutableListOf<Int>()
    private val history = mutableListOf<RadarSample>()

    private var baselineRssi: Float = -50f
    private var baselinePing: Float = 5f
    private var isCalibrated: Boolean = false
    private var lastHeatSecondMs: Long = 0L
    private var currentSecondMaxScore: Int = 0
    private val currentSecondNodeMax = mutableMapOf<String, Int>()
    private var smoothedDistanceMeters: Float = 1.5f

    // Akustik (Mikrofon) durumu
    private var audioRecord: AudioRecord? = null
    private var audioIsStereo: Boolean = false
    private var acousticEnabled: Boolean = false
    private var audioBufferSize: Int = 0
    private var audioShortBuffer: ShortArray = ShortArray(0)

    // Pusula / Yön Sensörü (Sağa-sola dönüşte radar kadranını döndürmek için)
    private val sensorManager: SensorManager? =
        context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private var rotationSensor: Sensor? =
        sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private var compassActive: Boolean = false
    @Volatile
    private var latestHeadingDegrees: Float = 0f
    private val rotationMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            if (event == null || event.sensor.type != Sensor.TYPE_ROTATION_VECTOR) return
            try {
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                SensorManager.getOrientation(rotationMatrix, orientationAngles)
                var azimuthDeg = Math.toDegrees(orientationAngles[0].toDouble()).toFloat()
                if (azimuthDeg < 0f) azimuthDeg += 360f
                latestHeadingDegrees = azimuthDeg
            } catch (_: Exception) {
                // Sensör hatasını yoksay
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    fun startCompass() {
        if (compassActive) return
        val sm = sensorManager ?: return
        val sensor = rotationSensor ?: sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: return
        rotationSensor = sensor
        try {
            sm.registerListener(sensorListener, sensor, SensorManager.SENSOR_DELAY_UI)
            compassActive = true
        } catch (_: Exception) {
            compassActive = false
        }
    }

    fun stopCompass() {
        if (!compassActive) return
        try {
            sensorManager?.unregisterListener(sensorListener)
        } catch (_: Exception) {
            // Sessizce kapat
        } finally {
            compassActive = false
        }
    }

    fun resetCalibration() {
        rssiCalibrationBuffer.clear()
        pingCalibrationBuffers.clear()
        baselinePings.clear()
        nodeHeatHistories.clear()
        globalHeatHistory.clear()
        history.clear()
        currentSecondNodeMax.clear()
        currentSecondMaxScore = 0
        lastHeatSecondMs = 0L
        isCalibrated = false
    }

    @SuppressLint("MissingPermission")
    fun setAcousticEnabled(enabled: Boolean): Boolean {
        if (!enabled) {
            stopAudioInternal()
            acousticEnabled = false
            return true
        }
        if (acousticEnabled && audioRecord != null) {
            return true
        }
        return startAudioInternal().also { ok ->
            acousticEnabled = ok
        }
    }

    fun release() {
        stopAudioInternal()
        stopCompass()
        acousticEnabled = false
    }

    @SuppressLint("MissingPermission")
    private fun startAudioInternal(): Boolean {
        stopAudioInternal()
        val sampleRate = 16000
        val encoding = AudioFormat.ENCODING_PCM_16BIT

        val attempts = listOf(
            AudioFormat.CHANNEL_IN_STEREO to true,
            AudioFormat.CHANNEL_IN_MONO to false
        )

        for ((channelConfig, isStereo) in attempts) {
            try {
                val minBuf = AudioRecord.getMinBufferSize(sampleRate, channelConfig, encoding)
                if (minBuf <= 0) continue
                val bufSize = (minBuf * 2).coerceAtLeast(if (isStereo) 4096 else 2048)
                val recorder = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    channelConfig,
                    encoding,
                    bufSize
                )
                if (recorder.state == AudioRecord.STATE_INITIALIZED) {
                    recorder.startRecording()
                    audioRecord = recorder
                    audioIsStereo = isStereo
                    audioBufferSize = bufSize
                    audioShortBuffer = ShortArray((bufSize / 2).coerceAtLeast(512))
                    return true
                } else {
                    recorder.release()
                }
            } catch (_: Exception) {
                // Bir sonraki kanal yapılandırmasını dene
            }
        }
        return false
    }

    private fun stopAudioInternal() {
        try {
            audioRecord?.let { rec ->
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
                rec.release()
            }
        } catch (_: Exception) {
            // Sessizce kapat
        } finally {
            audioRecord = null
            audioIsStereo = false
            audioBufferSize = 0
        }
    }

    private fun readAcousticState(): RadarAcousticState {
        val rec = audioRecord
        if (!acousticEnabled || rec == null) {
            return RadarAcousticState(enabled = false)
        }
        return try {
            val readCount = rec.read(
                audioShortBuffer,
                0,
                audioShortBuffer.size.coerceAtMost(2048)
            )
            if (readCount <= 0) {
                return RadarAcousticState(enabled = true, isStereo = audioIsStereo)
            }

            if (audioIsStereo && readCount >= 2) {
                var sumL = 0.0
                var sumR = 0.0
                var pairs = 0
                var i = 0
                while (i + 1 < readCount) {
                    val l = audioShortBuffer[i].toDouble()
                    val r = audioShortBuffer[i + 1].toDouble()
                    sumL += l * l
                    sumR += r * r
                    pairs++
                    i += 2
                }
                if (pairs == 0) {
                    return RadarAcousticState(enabled = true, isStereo = true)
                }
                val rmsL = sqrt(sumL / pairs).coerceAtLeast(1.0)
                val rmsR = sqrt(sumR / pairs).coerceAtLeast(1.0)
                val rmsMax = maxOf(rmsL, rmsR)

                val db = (20.0 * log10(rmsMax / 32767.0)).toFloat().coerceIn(-90f, 0f)
                val leftScore = (((20.0 * log10(rmsL / 32767.0)) + 60.0) / 50.0 * 100.0)
                    .toInt().coerceIn(0, 100)
                val rightScore = (((20.0 * log10(rmsR / 32767.0)) + 60.0) / 50.0 * 100.0)
                    .toInt().coerceIn(0, 100)
                val levelScore = maxOf(leftScore, rightScore)
                val isDetected = levelScore >= 32

                val direction = when {
                    !isDetected -> AcousticDirection.NONE
                    rmsL > rmsR * 1.28 -> AcousticDirection.LEFT
                    rmsR > rmsL * 1.28 -> AcousticDirection.RIGHT
                    else -> AcousticDirection.CENTER
                }

                RadarAcousticState(
                    enabled = true,
                    isStereo = true,
                    levelScore = levelScore,
                    leftLevel = leftScore,
                    rightLevel = rightScore,
                    dbLevel = db,
                    isSoundDetected = isDetected,
                    direction = direction
                )
            } else {
                var sum = 0.0
                for (i in 0 until readCount) {
                    val s = audioShortBuffer[i].toDouble()
                    sum += s * s
                }
                val rms = sqrt(sum / readCount).coerceAtLeast(1.0)
                val db = (20.0 * log10(rms / 32767.0)).toFloat().coerceIn(-90f, 0f)
                val score = ((db + 60f) / 50f * 100f).toInt().coerceIn(0, 100)
                val isDetected = score >= 32
                RadarAcousticState(
                    enabled = true,
                    isStereo = false,
                    levelScore = score,
                    leftLevel = score,
                    rightLevel = score,
                    dbLevel = db,
                    isSoundDetected = isDetected,
                    direction = if (isDetected) AcousticDirection.CENTER else AcousticDirection.NONE
                )
            }
        } catch (_: Exception) {
            RadarAcousticState(enabled = true, isStereo = audioIsStereo)
        }
    }

    suspend fun sampleMulti(
        nodes: List<RadarTargetNode>,
        sensitivity: RadarSensitivity
    ): RadarSnapshot = withContext(Dispatchers.IO) {
        startCompass()

        val now = System.currentTimeMillis()
        val effectiveNodes = if (nodes.isNotEmpty()) {
            nodes.take(4)
        } else {
            listOf(RadarTargetNode(ip = "192.168.1.1", label = "Modem", isGateway = true))
        }
        val primaryNode = effectiveNodes.firstOrNull { it.isGateway } ?: effectiveNodes.first()

        val rssi = readWifiRssiDbm()
        val acoustic = readAcousticState()
        val distMeters = updateSmoothedDistanceMeters(rssi)
        val rangeText = formatRangeText(distMeters)
        val heading = latestHeadingDegrees

        // Tüm referans noktalarına paralel ping at
        val pingResults: List<Pair<RadarTargetNode, Float>> = coroutineScope {
            effectiveNodes.map { node ->
                async {
                    node to measurePingMs(node.ip)
                }
            }.awaitAll()
        }

        val primaryPingMs = pingResults.firstOrNull { it.first.ip == primaryNode.ip }?.second ?: 0f

        if (!isCalibrated) {
            if (rssi in -119..-1) {
                rssiCalibrationBuffer.add(rssi)
            }
            pingResults.forEach { (node, ping) ->
                if (ping > 0f) {
                    val buf = pingCalibrationBuffers.getOrPut(node.ip) { mutableListOf() }
                    buf.add(ping)
                }
            }

            val progress = (rssiCalibrationBuffer.size.toFloat() / calibrationTargetCount.toFloat())
                .coerceIn(0f, 1f)

            if (rssiCalibrationBuffer.size >= calibrationTargetCount) {
                baselineRssi = rssiCalibrationBuffer.average().toFloat()
                pingResults.forEach { (node, _) ->
                    val buf = pingCalibrationBuffers[node.ip]
                    if (!buf.isNullOrEmpty()) {
                        baselinePings[node.ip] = buf.average().toFloat()
                    }
                }
                baselinePing = baselinePings[primaryNode.ip] ?: 5f
                isCalibrated = true
                lastHeatSecondMs = now
            }

            val calibratingStatuses = pingResults.map { (node, ping) ->
                RadarNodeStatus(
                    ip = node.ip,
                    label = node.label,
                    isGateway = node.isGateway,
                    baselinePingMs = baselinePings[node.ip] ?: 0f,
                    currentPingMs = ping,
                    pingDeltaMs = 0f,
                    motionScore = 0,
                    isActive = false,
                    hasObstacle = false,
                    obstacleStrength = 0f,
                    heatHistory = nodeHeatHistories[node.ip]?.toList() ?: emptyList()
                )
            }

            return@withContext RadarSnapshot(
                targetIp = primaryNode.ip,
                isCalibrating = !isCalibrated,
                calibrationProgress = progress,
                baselineRssiDbm = baselineRssi,
                baselinePingMs = baselinePing,
                currentRssiDbm = rssi,
                currentPingMs = primaryPingMs,
                estimatedDistanceMeters = distMeters,
                estimatedRangeText = rangeText,
                headingDegrees = heading,
                nodeStatuses = calibratingStatuses,
                globalHeatHistory = globalHeatHistory.toList(),
                acoustic = acoustic,
                samples = history.toList(),
                sensitivity = sensitivity
            )
        }

        val rssiDelta = if (rssi in -119..-1) abs(rssi - baselineRssi) else 0f
        val rssiScore = ((rssiDelta / (sensitivity.rssiThresholdDb * 2.2f)) * 100f).coerceIn(0f, 100f)

        // Her referans noktasının sapmasını, engel (duvar/nesne) durumunu ve skorunu hesapla
        val nodeStatuses = pingResults.map { (node, ping) ->
            val nodeBase = baselinePings[node.ip] ?: if (ping > 0f) ping else baselinePing
            val nodeDelta = if (ping > 0f) abs(ping - nodeBase) else 0f
            val nodePingScore = ((nodeDelta / (sensitivity.pingThresholdMs * 2.2f)) * 100f)
                .coerceIn(0f, 100f)
            val nodeScore = if (node.isGateway) {
                ((rssiScore * 0.55f) + (nodePingScore * 0.45f)).toInt().coerceIn(0, 100)
            } else {
                nodePingScore.toInt().coerceIn(0, 100)
            }
            val isNodeActive = nodeDelta >= sensitivity.pingThresholdMs ||
                (node.isGateway && rssiDelta >= sensitivity.rssiThresholdDb) ||
                nodeScore >= 55

            // Engel / duvar / araya giren nesne tahmini (mavi nokta için)
            val rssiDrop = if (rssi in -119..-1) (baselineRssi - rssi).coerceAtLeast(0f) else 0f
            val obstacleRaw = ((nodeDelta / (sensitivity.pingThresholdMs * 1.8f)) * 0.65f +
                (rssiDrop / (sensitivity.rssiThresholdDb * 2.0f)) * 0.35f).coerceIn(0f, 1f)
            val hasObstacle = obstacleRaw >= 0.42f || isNodeActive

            if (!isNodeActive && ping > 0f) {
                baselinePings[node.ip] = (nodeBase * 0.96f) + (ping * 0.04f)
            }

            val prevMax = currentSecondNodeMax[node.ip] ?: 0
            if (nodeScore > prevMax) {
                currentSecondNodeMax[node.ip] = nodeScore
            }

            RadarNodeStatus(
                ip = node.ip,
                label = node.label,
                isGateway = node.isGateway,
                baselinePingMs = baselinePings[node.ip] ?: nodeBase,
                currentPingMs = ping,
                pingDeltaMs = nodeDelta,
                motionScore = nodeScore,
                isActive = isNodeActive,
                hasObstacle = hasObstacle,
                obstacleStrength = obstacleRaw,
                heatHistory = nodeHeatHistories[node.ip]?.toList() ?: emptyList()
            )
        }

        val primaryStatus = nodeStatuses.firstOrNull { it.ip == primaryNode.ip } ?: nodeStatuses.first()
        val bestNode = nodeStatuses.maxByOrNull { it.motionScore }
        val combinedScore = maxOf(primaryStatus.motionScore, bestNode?.motionScore ?: 0)
            .coerceIn(0, 100)
        val isMotion = nodeStatuses.any { it.isActive } || combinedScore >= 55

        val activeZoneLabel = if (isMotion) {
            bestNode?.label
        } else {
            null
        }

        if (!isMotion && rssi in -119..-1) {
            baselineRssi = (baselineRssi * 0.96f) + (rssi * 0.04f)
            baselinePing = baselinePings[primaryNode.ip] ?: baselinePing
        }

        if (combinedScore > currentSecondMaxScore) {
            currentSecondMaxScore = combinedScore
        }
        if (lastHeatSecondMs == 0L) {
            lastHeatSecondMs = now
        }
        if (now - lastHeatSecondMs >= 1000L) {
            globalHeatHistory.add(currentSecondMaxScore)
            if (globalHeatHistory.size > maxHeatBuckets) {
                globalHeatHistory.removeAt(0)
            }
            nodeStatuses.forEach { st ->
                val list = nodeHeatHistories.getOrPut(st.ip) { mutableListOf() }
                list.add(currentSecondNodeMax[st.ip] ?: st.motionScore)
                if (list.size > maxHeatBuckets) {
                    list.removeAt(0)
                }
            }
            currentSecondMaxScore = 0
            currentSecondNodeMax.clear()
            lastHeatSecondMs = now
        }

        val finalStatuses = nodeStatuses.map { st ->
            st.copy(heatHistory = nodeHeatHistories[st.ip]?.toList() ?: emptyList())
        }

        val sample = RadarSample(
            timestampMs = now,
            rssiDbm = rssi,
            pingMs = primaryPingMs,
            rssiDelta = rssiDelta,
            pingDelta = primaryStatus.pingDeltaMs,
            motionScore = combinedScore,
            isMotionDetected = isMotion,
            acousticScore = acoustic.levelScore,
            acousticDirection = acoustic.direction
        )

        history.add(sample)
        if (history.size > maxHistorySize) {
            history.removeAt(0)
        }

        RadarSnapshot(
            targetIp = primaryNode.ip,
            isCalibrating = false,
            calibrationProgress = 1f,
            baselineRssiDbm = baselineRssi,
            baselinePingMs = baselinePing,
            currentRssiDbm = rssi,
            currentPingMs = primaryPingMs,
            rssiDeviationDb = rssiDelta,
            pingDeviationMs = primaryStatus.pingDeltaMs,
            motionScore = combinedScore,
            isMotionDetected = isMotion,
            estimatedDistanceMeters = distMeters,
            estimatedRangeText = rangeText,
            headingDegrees = heading,
            activeZoneLabel = activeZoneLabel,
            nodeStatuses = finalStatuses,
            globalHeatHistory = globalHeatHistory.toList(),
            acoustic = acoustic,
            samples = history.toList(),
            sensitivity = sensitivity
        )
    }

    suspend fun sample(
        targetIp: String,
        sensitivity: RadarSensitivity
    ): RadarSnapshot = sampleMulti(
        nodes = listOf(RadarTargetNode(ip = targetIp, label = "Modem", isGateway = true)),
        sensitivity = sensitivity
    )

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

    // Log-distance yol kaybı (path loss) modeli ile anlık mesafe hesabı (yumuşatılmış)
    private fun updateSmoothedDistanceMeters(rssi: Int): Float {
        val txPowerAt1m = -36.0 // Referans 1 metre sinyal gücü (dBm)
        val pathLossExponent = 2.7 // İç mekan (ev/oda) zayıflama katsayısı
        val rawMeters = 10.0.pow((txPowerAt1m - rssi.toDouble()) / (10.0 * pathLossExponent))
            .toFloat()
            .coerceIn(0.5f, 35.0f)
        smoothedDistanceMeters = (smoothedDistanceMeters * 0.72f) + (rawMeters * 0.28f)
        return smoothedDistanceMeters
    }

    private fun formatRangeText(meters: Float): String {
        return when {
            meters < 1.0f -> "~${String.format(Locale.ROOT, "%.1f", meters)} m"
            meters < 10.0f -> "~${String.format(Locale.ROOT, "%.1f", meters)} m"
            else -> "~${meters.toInt()} m"
        }
    }
}
