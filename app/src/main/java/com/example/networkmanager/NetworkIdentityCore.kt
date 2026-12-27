package com.example.networkmanager.core

enum class DeviceSource(val priority: Int) {
    UNKNOWN(0),
    HEURISTIC(1),
    MDNS_OUI(2),
    MANUAL(3)
}

enum class CaptureHonesty {
    CAPTURED,
    ENCRYPTED_BLIND,
    UNAVAILABLE
}

data class DeviceLabelRecord(
    val mac: String,
    val label: String,
    val source: DeviceSource,
    val confidence: Float = 0f,
    val isManual: Boolean = source == DeviceSource.MANUAL
)

data class CommandResult(
    val command: String,
    val exitCode: Int,
    val verified: Boolean,
    val detail: String = ""
)

interface ManualLabelStore {
    fun get(mac: String): DeviceLabelRecord?
    fun saveManual(mac: String, label: String)
    fun remove(mac: String)
    fun clearAll()
    fun all(): List<DeviceLabelRecord>
}

class SharedPrefsLabelStore(
    private val readMap: () -> Map<String, String>,
    private val writeEntry: (mac: String, label: String?) -> Unit,
    private val clearEntries: () -> Unit
) : ManualLabelStore {

    private fun normalizeMac(mac: String): String = mac.trim().uppercase()

    override fun get(mac: String): DeviceLabelRecord? {
        val key = normalizeMac(mac)
        val label = readMap()[key]?.takeIf { it.isNotBlank() } ?: return null
        return DeviceLabelRecord(
            mac = key,
            label = label,
            source = DeviceSource.MANUAL,
            confidence = 1f,
            isManual = true
        )
    }

    override fun saveManual(mac: String, label: String) {
        val key = normalizeMac(mac)
        val clean = label.trim()
        if (clean.isEmpty()) return
        writeEntry(key, clean)
    }

    override fun remove(mac: String) {
        writeEntry(normalizeMac(mac), null)
    }

    override fun clearAll() {
        clearEntries()
    }

    override fun all(): List<DeviceLabelRecord> =
        readMap().mapNotNull { (mac, label) ->
            if (label.isBlank()) null
            else DeviceLabelRecord(
                mac = normalizeMac(mac),
                label = label,
                source = DeviceSource.MANUAL,
                confidence = 1f,
                isManual = true
            )
        }
}

class DeviceIdentityResolver(
    private val manualStore: ManualLabelStore
) {
    private val elapsedSeconds = mutableMapOf<String, Long>()
    private val iosScore = mutableMapOf<String, Int>()
    private val androidScore = mutableMapOf<String, Int>()
    private val mdnsOuiCache = mutableMapOf<String, Pair<String, Float>>()

    fun setMdnsOrOui(mac: String, label: String, confidence: Float = 0.85f) {
        mdnsOuiCache[mac.trim().uppercase()] = label.trim() to confidence.coerceIn(0f, 1f)
    }

    fun observeDomain(mac: String, domain: String, deltaSeconds: Long) {
        val key = mac.trim().uppercase()
        if (manualStore.get(key) != null) return // Manuel MAC hafızası her şeyin üstünde

        val totalSec = (elapsedSeconds[key] ?: 0L) + deltaSeconds.coerceAtLeast(0L)
        elapsedSeconds[key] = totalSec

        val d = domain.lowercase()
        when {
            d.contains("push.apple.com") || d.contains("icloud.com") || d.contains("itunes.apple.com") -> {
                iosScore[key] = (iosScore[key] ?: 0) + 2
            }
            d.contains("connectivitycheck.gstatic.com") || d.contains("play.googleapis.com") || d.contains("android.clients.google.com") -> {
                androidScore[key] = (androidScore[key] ?: 0) + 2
            }
        }
    }

    fun resolve(mac: String): DeviceLabelRecord {
        val key = mac.trim().uppercase()

        manualStore.get(key)?.let { return it }

        mdnsOuiCache[key]?.let { (label, conf) ->
            return DeviceLabelRecord(key, label, DeviceSource.MDNS_OUI, conf, isManual = false)
        }

        val sec = elapsedSeconds[key] ?: 0L
        if (sec < 3L) {
            return DeviceLabelRecord(key, "Bilinmeyen", DeviceSource.UNKNOWN, 0f, isManual = false)
        }

        val iScore = iosScore[key] ?: 0
        val aScore = androidScore[key] ?: 0
        if (sec in 3L..120L || iScore > 0 || aScore > 0) {
            return when {
                iScore >= 4 && iScore > aScore ->
                    DeviceLabelRecord(key, "iPhone (Tahmini)", DeviceSource.HEURISTIC, 0.65f, isManual = false)
                aScore >= 4 && aScore > iScore ->
                    DeviceLabelRecord(key, "Android (Tahmini)", DeviceSource.HEURISTIC, 0.65f, isManual = false)
                iScore > 0 && aScore > 0 ->
                    DeviceLabelRecord(key, "Karışık / Paylaşımlı (Tahmini)", DeviceSource.HEURISTIC, 0.45f, isManual = false)
                else ->
                    DeviceLabelRecord(key, "Bilinmeyen", DeviceSource.UNKNOWN, 0.1f, isManual = false)
            }
        }

        return DeviceLabelRecord(key, "Bilinmeyen", DeviceSource.UNKNOWN, 0f, isManual = false)
    }
}
