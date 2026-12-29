package com.example.networkmanager.core

import kotlin.math.max

enum class BurstReason {
    DNS_SPIKE,
    SNI_MEDIA_SPIKE,
    UNKNOWN_DNS_ALERT,
    ANOMALOUS_TRAFFIC
}

data class TrafficSample(
    val timestampMs: Long,
    val dnsEvents: Int,
    val sniOrConnEvents: Int,
    val captureHonesty: CaptureHonesty = CaptureHonesty.CAPTURED,
    val hasUnknownDns: Boolean = false,
    val isAnomalous: Boolean = false
)

data class BurstEvent(
    val mac: String,
    val startedAtMs: Long,
    val peakScore: Float,
    val reason: BurstReason,
    val cooldownUntilMs: Long,
    val honestyNote: String
)

data class SeismographConfig(
    val windowSeconds: Int = 20, // 10, 20 veya 60
    val threshold: Float = 12f,
    val cooldownMs: Long = 15_000L,
    val blindBandRatio: Float = 0.15f
)

data class SeismographPoint(
    val timestampMs: Long,
    val upperDns: Float,      // Üst kutup: DNS
    val lowerConnSni: Float,  // Alt kutup: Bağlantı / SNI
    val isBlind: Boolean,
    val honesty: CaptureHonesty
)

data class SeismographFrame(
    val points: List<SeismographPoint>,
    val threshold: Float,
    val peakHoldUpper: Float,
    val peakHoldLower: Float,
    val blindBandRatio: Float,
    val activeBurst: BurstEvent?
)

class BurstAndSeismographEngine(
    private val config: SeismographConfig = SeismographConfig()
) {
    private companion object {
        val ALLOWED_WINDOWS = listOf(10, 20, 60)
        const val MAX_RETENTION_MS = 60_000L
    }

    // Her cihazın (MAC) durumu ayrı tutulur
    private class DeviceState {
        val samples = ArrayDeque<TrafficSample>()
        var activeBurst: BurstEvent? = null
        var peakHoldUpper = 0f
        var peakHoldLower = 0f
    }

    private val devices = mutableMapOf<String, DeviceState>()
    private var activeWindowSeconds: Int =
        if (config.windowSeconds in ALLOWED_WINDOWS) config.windowSeconds else 20

    @Synchronized
    fun getWindowSeconds(): Int = activeWindowSeconds

    @Synchronized
    fun updateWindowSeconds(seconds: Int) {
        if (seconds in ALLOWED_WINDOWS) {
            activeWindowSeconds = seconds
            devices.values.forEach {
                it.peakHoldUpper = 0f
                it.peakHoldLower = 0f
            }
        }
    }

    @Synchronized
    fun resetCounters() {
        devices.clear()
    }

    @Synchronized
    fun recordSample(mac: String, sample: TrafficSample): BurstEvent? {
        val key = normalize(mac)
        val state = devices.getOrPut(key) { DeviceState() }
        val samples = state.samples

        // Geç gelen örnekler de zaman sırasına yerleştirilir
        val index = samples.indexOfLast { it.timestampMs <= sample.timestampMs } + 1
        samples.add(index, sample)

        // Pencere sonradan büyütülebilsin diye 60 sn veri saklanır
        val nowMs = samples.last().timestampMs
        while (samples.isNotEmpty() && nowMs - samples.first().timestampMs > MAX_RETENTION_MS) {
            samples.removeFirst()
        }

        state.peakHoldUpper = max(state.peakHoldUpper, sample.dnsEvents.toFloat())
        state.peakHoldLower = max(state.peakHoldLower, sample.sniOrConnEvents.toFloat())

        val windowMs = activeWindowSeconds * 1000L
        val window = samples.filter { nowMs - it.timestampMs <= windowMs }
        val dnsSum = window.sumOf { it.dnsEvents }.toFloat()
        val connSum = window.sumOf { it.sniOrConnEvents }.toFloat()
        val score = dnsSum * 1.2f + connSum

        val current = state.activeBurst
        if (current != null && sample.timestampMs < current.cooldownUntilMs) {
            val updated = current.copy(peakScore = max(current.peakScore, score))
            state.activeBurst = updated
            return updated
        }

        if (score < config.threshold && !sample.hasUnknownDns && !sample.isAnomalous) {
            return null
        }

        val reason = when {
            sample.hasUnknownDns -> BurstReason.UNKNOWN_DNS_ALERT
            sample.isAnomalous -> BurstReason.ANOMALOUS_TRAFFIC
            dnsSum >= connSum -> BurstReason.DNS_SPIKE
            else -> BurstReason.SNI_MEDIA_SPIKE
        }
        val honestyNote = when (sample.captureHonesty) {
            CaptureHonesty.ENCRYPTED_BLIND -> "HTTPS/SNI şifreli; tam içerik okunamıyor"
            CaptureHonesty.UNAVAILABLE -> "Akış yakalanamadı (kör bölge)"
            CaptureHonesty.CAPTURED -> "Doğrudan yakalandı"
        }
        val event = BurstEvent(
            mac = key,
            startedAtMs = sample.timestampMs,
            peakScore = max(score, config.threshold),
            reason = reason,
            cooldownUntilMs = sample.timestampMs + config.cooldownMs,
            honestyNote = honestyNote
        )
        state.activeBurst = event
        return event
    }

    @Synchronized
    fun buildFrame(
        mac: String,
        windowSeconds: Int = activeWindowSeconds,
        nowMs: Long? = null // Canlı ekranda System.currentTimeMillis() verin
    ): SeismographFrame {
        val state = devices[normalize(mac)]
        val validWindow = if (windowSeconds in ALLOWED_WINDOWS) windowSeconds else activeWindowSeconds
        val windowMs = validWindow * 1000L
        val referenceTs = nowMs ?: state?.samples?.lastOrNull()?.timestampMs

        val points = state?.samples.orEmpty()
            .filter { referenceTs != null && referenceTs - it.timestampMs <= windowMs }
            .map { sample ->
                SeismographPoint(
                    timestampMs = sample.timestampMs,
                    upperDns = sample.dnsEvents.toFloat(),
                    lowerConnSni = sample.sniOrConnEvents.toFloat(),
                    isBlind = sample.captureHonesty != CaptureHonesty.CAPTURED,
                    honesty = sample.captureHonesty
                )
            }

        val active = state?.activeBurst?.takeIf {
            referenceTs != null && referenceTs < it.cooldownUntilMs
        }

        return SeismographFrame(
            points = points,
            threshold = config.threshold,
            peakHoldUpper = state?.peakHoldUpper ?: 0f,
            peakHoldLower = state?.peakHoldLower ?: 0f,
            blindBandRatio = config.blindBandRatio,
            activeBurst = active
        )
    }

    private fun normalize(mac: String): String = mac.trim().uppercase()
}
