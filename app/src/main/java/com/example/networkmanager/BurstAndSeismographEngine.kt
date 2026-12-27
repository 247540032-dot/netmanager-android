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
    private val samplesByMac = mutableMapOf<String, ArrayDeque<TrafficSample>>()
    private val cooldownUntilByMac = mutableMapOf<String, Long>()
    private val activeBurstByMac = mutableMapOf<String, BurstEvent>()
    private var peakHoldUpper = 0f
    private var peakHoldLower = 0f

    fun updateWindowSeconds(seconds: Int) {
        if (seconds in listOf(10, 20, 60)) {
            peakHoldUpper = 0f
            peakHoldLower = 0f
        }
    }

    fun recordSample(mac: String, sample: TrafficSample): BurstEvent? {
        val key = mac.trim().uppercase()
        val windowMs = config.windowSeconds * 1000L
        val deque = samplesByMac.getOrPut(key) { ArrayDeque() }
        deque.addLast(sample)

        while (deque.isNotEmpty() && sample.timestampMs - deque.first().timestampMs > windowMs) {
            deque.removeFirst()
        }

        val currentCooldown = cooldownUntilByMac[key] ?: 0L
        if (sample.timestampMs < currentCooldown) {
            return activeBurstByMac[key]
        }

        val dnsSum = deque.sumOf { it.dnsEvents }.toFloat()
        val connSum = deque.sumOf { it.sniOrConnEvents }.toFloat()
        val score = dnsSum * 1.2f + connSum

        val upperVal = sample.dnsEvents.toFloat()
        val lowerVal = sample.sniOrConnEvents.toFloat()
        peakHoldUpper = max(peakHoldUpper, upperVal)
        peakHoldLower = max(peakHoldLower, lowerVal)

        if (score >= config.threshold || sample.hasUnknownDns || sample.isAnomalous) {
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
            val cooldownUntil = sample.timestampMs + config.cooldownMs
            val event = BurstEvent(
                mac = key,
                startedAtMs = sample.timestampMs,
                peakScore = max(score, config.threshold),
                reason = reason,
                cooldownUntilMs = cooldownUntil,
                honestyNote = honestyNote
            )
            cooldownUntilByMac[key] = cooldownUntil
            activeBurstByMac[key] = event
            return event
        }

        return null
    }

    fun buildFrame(mac: String, windowSeconds: Int = config.windowSeconds): SeismographFrame {
        val key = mac.trim().uppercase()
        val validWindow = if (windowSeconds in listOf(10, 20, 60)) windowSeconds else config.windowSeconds
        val deque = samplesByMac[key].orEmpty()

        val points = deque.map { sample ->
            val isBlind = sample.captureHonesty != CaptureHonesty.CAPTURED
            SeismographPoint(
                timestampMs = sample.timestampMs,
                upperDns = sample.dnsEvents.toFloat(),
                lowerConnSni = sample.sniOrConnEvents.toFloat(),
                isBlind = isBlind,
                honesty = sample.captureHonesty
            )
        }

        val active = activeBurstByMac[key]?.let { burst ->
            val lastTs = deque.lastOrNull()?.timestampMs ?: burst.startedAtMs
            if (lastTs <= burst.cooldownUntilMs) burst else null
        }

        return SeismographFrame(
            points = points,
            threshold = config.threshold,
            peakHoldUpper = peakHoldUpper,
            peakHoldLower = peakHoldLower,
            blindBandRatio = config.blindBandRatio,
            activeBurst = active
        )
    }
}
