package com.example.networkmanager.core

import com.example.networkmanager.AppBlockProfile
import com.example.networkmanager.NetworkDevice
import com.example.networkmanager.SurfaceScanResult
import java.util.Locale

enum class IntentAction {
    BLOCK_DEVICE,
    UNBLOCK_DEVICE,
    BLOCK_APP,
    UNBLOCK_APP,
    LIMIT_BANDWIDTH,
    CLEAR_BANDWIDTH,
    GAME_MODE,
    START_MITM,
    STOP_MITM,
    SCAN_SURFACE,
    STATUS_REPORT,
    RESET_ALL,
    UNKNOWN
}

data class ParsedIntent(
    val rawCommand: String,
    val action: IntentAction,
    val targetDevice: NetworkDevice? = null,
    val targetIp: String? = null,
    val targetLabel: String? = null,
    val applyToAll: Boolean = false,
    val appProfile: AppBlockProfile? = null,
    val durationMinutes: Int? = null,
    val bandwidthKbps: Int? = null,
    val replyMessage: String = ""
)

class IntentEngine {

    private val ipv4Regex = Regex("""\b((?:25[0-5]|2[0-4]\d|[01]?\d\d?)\.){3}(?:25[0-5]|2[0-4]\d|[01]?\d\d?)\b""")
    private val lastOctetRegex = Regex("""(?:\.(\d{1,3}))\b""")
    private val durationRegex = Regex("""(\d+)\s*(dk|dakika|saat|sa|sn|saniye)\b""")
    private val bandwidthRegex = Regex("""(\d+)\s*(kb|kbps|kb/s|kbit)\b""")

    fun parse(
        rawInput: String,
        devices: List<NetworkDevice>,
        customNames: Map<String, String> = emptyMap(),
        topTrafficIp: String? = null,
        surfaceResults: Map<String, SurfaceScanResult> = emptyMap()
    ): ParsedIntent {
        val raw = rawInput.trim()
        if (raw.isEmpty()) {
            return ParsedIntent(
                rawCommand = raw,
                action = IntentAction.UNKNOWN,
                replyMessage = "Komut boş. Örn: '10.150.176.3 youtube kes 15 dk' veya 'kimler bağlı'"
            )
        }

        val text = normalizeTurkish(raw)
        val durationMin = extractDurationMinutes(text)
        val bwKbps = extractBandwidthKbps(text)
        val appProfile = extractAppProfile(text)
        val applyToAll = containsAny(text, "herkes", "tum cihaz", "hepsi", "butun cihaz")

        // Hedef cihazı bul
        val matchedDevice = resolveTargetDevice(
            text = text,
            devices = devices,
            customNames = customNames,
            topTrafficIp = topTrafficIp
        )
        val explicitIp = ipv4Regex.find(raw)?.value
        val targetIp = matchedDevice?.ip ?: explicitIp
        val targetLabel = matchedDevice?.let { dev ->
            customNames[dev.mac.uppercase(Locale.ROOT)]
                ?: dev.hostName
                ?: dev.vendor
                ?: dev.ip
        } ?: targetIp

        // 1. Tümünü sıfırlama
        if (containsAny(text, "hepsini ac", "tum engelleri kaldir", "sifirla", "reset")) {
            return ParsedIntent(
                rawCommand = raw,
                action = IntentAction.RESET_ALL,
                applyToAll = true,
                replyMessage = "✓ Tüm engeller, hız sınırları ve MITM oturumları sıfırlanıyor."
            )
        }

        // 2. Durum / özet / şüpheli cihaz raporu
        if (containsAny(text, "kimler bagli", "kim var", "durum", "ozet", "supheli", "riskli", "rapor")) {
            val report = buildStatusSummary(devices, customNames, surfaceResults)
            return ParsedIntent(
                rawCommand = raw,
                action = IntentAction.STATUS_REPORT,
                replyMessage = report
            )
        }

        // 3. Oyun modu (kendi cihazı ve modem hariç herkesi kıs)
        if (containsAny(text, "oyun modu", "game mode")) {
            val limit = bwKbps ?: 150
            return ParsedIntent(
                rawCommand = raw,
                action = IntentAction.GAME_MODE,
                applyToAll = true,
                bandwidthKbps = limit,
                durationMinutes = durationMin,
                replyMessage = "✓ Oyun Modu: Diğer cihazlar $limit KB/s ile sınırlandırılacak."
            )
        }

        // 4. Uygulama / servis bazlı kesme veya açma
        if (appProfile != null) {
            val isUnblock = containsAny(text, " ac", "ac ", "engel kaldir", "izin ver", "serbest") ||
                text == "ac" || text.endsWith("ac")
            val isBlock = containsAny(text, "kes", "engelle", "kapat", "yasakla", "durdur", "blokla")
            if (isUnblock && !isBlock) {
                if (targetIp == null && !applyToAll) {
                    return ParsedIntent(
                        rawCommand = raw,
                        action = IntentAction.UNKNOWN,
                        appProfile = appProfile,
                        replyMessage = "? ${appProfile.displayName} hangi cihazda açılsın? (Örn: 'honor 90 ${appProfile.displayName.lowercase(Locale.ROOT)} aç')"
                    )
                }
                return ParsedIntent(
                    rawCommand = raw,
                    action = IntentAction.UNBLOCK_APP,
                    targetDevice = matchedDevice,
                    targetIp = targetIp,
                    targetLabel = targetLabel,
                    applyToAll = applyToAll,
                    appProfile = appProfile,
                    replyMessage = "✓ ${if (applyToAll) "Tüm cihazlar" else targetLabel} için ${appProfile.displayName} açılıyor."
                )
            } else {
                if (targetIp == null && !applyToAll) {
                    return ParsedIntent(
                        rawCommand = raw,
                        action = IntentAction.UNKNOWN,
                        appProfile = appProfile,
                        durationMinutes = durationMin,
                        replyMessage = "? ${appProfile.displayName} hangi cihazda kesilsin? (Örn: 'tv ${appProfile.displayName.lowercase(Locale.ROOT)} kes 10 dk')"
                    )
                }
                val durText = if (durationMin != null) " ($durationMin dk)" else ""
                return ParsedIntent(
                    rawCommand = raw,
                    action = IntentAction.BLOCK_APP,
                    targetDevice = matchedDevice,
                    targetIp = targetIp,
                    targetLabel = targetLabel,
                    applyToAll = applyToAll,
                    appProfile = appProfile,
                    durationMinutes = durationMin,
                    replyMessage = "✓ ${if (applyToAll) "Tüm cihazlar" else targetLabel} için ${appProfile.displayName} kesiliyor$durText."
                )
            }
        }

        // 5. Hız sınırı (tc)
        if (containsAny(text, "limitsiz", "hiz sinirini kaldir", "hizi ac", "siniri kaldir")) {
            return ParsedIntent(
                rawCommand = raw,
                action = IntentAction.CLEAR_BANDWIDTH,
                targetDevice = matchedDevice,
                targetIp = targetIp,
                targetLabel = targetLabel,
                applyToAll = applyToAll || targetIp == null,
                replyMessage = "✓ ${if (applyToAll || targetIp == null) "Tüm cihazlar" else targetLabel} için hız sınırı kaldırılıyor."
            )
        }
        if (bwKbps != null || containsAny(text, "hizini dusur", "yavaslat", "sinirla", "kis")) {
            val limit = bwKbps ?: 150
            if (targetIp == null && !applyToAll) {
                return ParsedIntent(
                    rawCommand = raw,
                    action = IntentAction.GAME_MODE,
                    applyToAll = true,
                    bandwidthKbps = limit,
                    durationMinutes = durationMin,
                    replyMessage = "✓ Hedef belirtilmedi; diğer tüm cihazlar $limit KB/s ile sınırlandırılacak."
                )
            }
            return ParsedIntent(
                rawCommand = raw,
                action = IntentAction.LIMIT_BANDWIDTH,
                targetDevice = matchedDevice,
                targetIp = targetIp,
                targetLabel = targetLabel,
                applyToAll = applyToAll,
                bandwidthKbps = limit,
                durationMinutes = durationMin,
                replyMessage = "✓ ${if (applyToAll) "Tüm cihazlar" else targetLabel} için hız sınırı: $limit KB/s."
            )
        }

        // 6. MITM / İzleme
        if (containsAny(text, "mitm durdur", "izlemeyi durdur", "monitoru kapat", "dinlemeyi durdur")) {
            return ParsedIntent(
                rawCommand = raw,
                action = IntentAction.STOP_MITM,
                targetDevice = matchedDevice,
                targetIp = targetIp,
                targetLabel = targetLabel,
                applyToAll = applyToAll || targetIp == null,
                replyMessage = "✓ ${if (targetIp == null) "Tüm" else targetLabel} MITM izleme oturumu durduruluyor."
            )
        }
        if (containsAny(text, "mitm", "izle", "dinle", "monitor", "panel ac")) {
            if (targetIp == null) {
                return ParsedIntent(
                    rawCommand = raw,
                    action = IntentAction.UNKNOWN,
                    replyMessage = "? Hangi cihaz izlensin? IP veya cihaz adı yaz."
                )
            }
            return ParsedIntent(
                rawCommand = raw,
                action = IntentAction.START_MITM,
                targetDevice = matchedDevice,
                targetIp = targetIp,
                targetLabel = targetLabel,
                replyMessage = "✓ $targetLabel için MITM ve canlı monitör başlatılıyor."
            )
        }

        // 7. Yüzey / Port taraması
        if (containsAny(text, "yuzey", "port", "tara", "kamera ara")) {
            if (targetIp == null) {
                return ParsedIntent(
                    rawCommand = raw,
                    action = IntentAction.UNKNOWN,
                    replyMessage = "? Hangi cihazda yüzey/port taraması yapılsın?"
                )
            }
            return ParsedIntent(
                rawCommand = raw,
                action = IntentAction.SCAN_SURFACE,
                targetDevice = matchedDevice,
                targetIp = targetIp,
                targetLabel = targetLabel,
                replyMessage = "✓ $targetLabel üzerinde yüzey ve port taraması başlatılıyor."
            )
        }

        // 8. Cihazı tamamen kesme / açma
        if (containsAny(text, "engel kaldir", "baglantiyi ac", "interneti ac", " ac", "ac ")) {
            if (targetIp != null || applyToAll) {
                return ParsedIntent(
                    rawCommand = raw,
                    action = IntentAction.UNBLOCK_DEVICE,
                    targetDevice = matchedDevice,
                    targetIp = targetIp,
                    targetLabel = targetLabel,
                    applyToAll = applyToAll,
                    replyMessage = "✓ ${if (applyToAll) "Tüm cihazların" else "$targetLabel cihazının"} internet erişimi açılıyor."
                )
            }
        }
        if (containsAny(text, "kes", "engelle", "durdur", "internetini kapat", "at", "blokla")) {
            if (targetIp == null && !applyToAll) {
                return ParsedIntent(
                    rawCommand = raw,
                    action = IntentAction.UNKNOWN,
                    replyMessage = "? Hangi cihaz kesilsin? (Örn: '10.150.176.3 kes' veya 'tv kes 10 dk')"
                )
            }
            val durText = if (durationMin != null) " ($durationMin dk)" else ""
            return ParsedIntent(
                rawCommand = raw,
                action = IntentAction.BLOCK_DEVICE,
                targetDevice = matchedDevice,
                targetIp = targetIp,
                targetLabel = targetLabel,
                applyToAll = applyToAll,
                durationMinutes = durationMin,
                replyMessage = "✓ ${if (applyToAll) "Tüm cihazlar" else targetLabel} kesiliyor$durText."
            )
        }

        return ParsedIntent(
            rawCommand = raw,
            action = IntentAction.UNKNOWN,
            replyMessage = "Anlayamadım. Örnekler: 'kimler bağlı', 'tv youtube kes 15 dk', 'oyun modu 150 kb', '10.150.176.3 tara'"
        )
    }

    private fun extractAppProfile(text: String): AppBlockProfile? {
        return when {
            containsAny(text, "youtube", "yt") -> AppBlockProfile.YOUTUBE
            containsAny(text, "instagram", "insta", "ig") -> AppBlockProfile.INSTAGRAM
            containsAny(text, "facebook", "fb") -> AppBlockProfile.FACEBOOK
            containsAny(text, "whatsapp", "wp") -> AppBlockProfile.WHATSAPP
            containsAny(text, "tiktok", "tik tok") -> AppBlockProfile.TIKTOK
            else -> null
        }
    }

    private fun extractDurationMinutes(text: String): Int? {
        val m = durationRegex.find(text) ?: return null
        val value = m.groupValues[1].toIntOrNull() ?: return null
        val unit = m.groupValues[2]
        return when {
            unit.startsWith("sa") -> (value * 60).coerceAtLeast(1)
            unit.startsWith("sn") || unit.startsWith("saniye") -> 1
            else -> value.coerceAtLeast(1)
        }
    }

    private fun extractBandwidthKbps(text: String): Int? {
        val m = bandwidthRegex.find(text) ?: return null
        return m.groupValues[1].toIntOrNull()?.coerceIn(8, 50_000)
    }

    private fun resolveTargetDevice(
        text: String,
        devices: List<NetworkDevice>,
        customNames: Map<String, String>,
        topTrafficIp: String?
    ): NetworkDevice? {
        val targets = devices.filter { !it.isSelf && !it.isGateway }
        if (targets.isEmpty()) return null

        // Tam IP eşleşmesi
        ipv4Regex.find(text)?.value?.let { ip ->
            devices.firstOrNull { it.ip == ip }?.let { return it }
        }

        // Son oktet eşleşmesi (örn: ".223")
        lastOctetRegex.find(text)?.groupValues?.getOrNull(1)?.let { oct ->
            targets.firstOrNull { it.ip.endsWith(".$oct") }?.let { return it }
        }

        // En çok trafik çeken cihaz
        if (containsAny(text, "en cok trafik", "en aktif", "en cok veri") && topTrafficIp != null) {
            targets.firstOrNull { it.ip == topTrafficIp }?.let { return it }
        }

        // Özel isim / hostname / vendor eşleşmesi
        for (dev in targets) {
            val custom = customNames[dev.mac.uppercase(Locale.ROOT)]?.let { normalizeTurkish(it) }
            val host = dev.hostName?.let { normalizeTurkish(it) }
            val vendor = dev.vendor?.let { normalizeTurkish(it) }

            if (!custom.isNullOrBlank() && text.contains(custom)) return dev
            if (!host.isNullOrBlank() && text.contains(host)) return dev
            if (!vendor.isNullOrBlank() && text.contains(vendor)) return dev
        }

        return null
    }

    private fun buildStatusSummary(
        devices: List<NetworkDevice>,
        customNames: Map<String, String>,
        surfaceResults: Map<String, SurfaceScanResult>
    ): String {
        if (devices.isEmpty()) return "Ağda kayıtlı cihaz yok. Önce 'Cihazları Tara' butonuna bas."
        val others = devices.filter { !it.isSelf && !it.isGateway }
        val risky = surfaceResults.values.filter { it.riskLevel.equals("Yüksek", ignoreCase = true) }

        return buildString {
            appendLine("ℹ Ağda ${devices.size} cihaz var (${others.size} yönetilebilir).")
            others.take(6).forEach { d ->
                val name = customNames[d.mac.uppercase(Locale.ROOT)]
                    ?: d.hostName
                    ?: d.vendor
                    ?: "Bilinmeyen Cihaz"
                appendLine("• $name (${d.ip})")
            }
            if (risky.isNotEmpty()) {
                append("⚠ Yüksek riskli port bulunan cihazlar: ")
                append(risky.joinToString { "${it.ip} (${it.findings.size} port)" })
            } else {
                append("✓ Taranan cihazlarda kritik port tespit edilmedi.")
            }
        }.trim()
    }

    private fun containsAny(text: String, vararg keywords: String): Boolean {
        return keywords.any { text.contains(it) }
    }

    private fun normalizeTurkish(input: String): String {
        return input.lowercase(Locale("tr", "TR"))
            .replace('ç', 'c')
            .replace('ğ', 'g')
            .replace('ı', 'i')
            .replace('ö', 'o')
            .replace('ş', 's')
            .replace('ü', 'u')
            .trim()
    }
}
