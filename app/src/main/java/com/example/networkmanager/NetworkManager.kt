package com.example.networkmanager

import android.content.Context
import android.net.wifi.WifiManager
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class NetworkDevice(
    val ip: String,
    val mac: String,
    val state: String = "",
    val hostName: String? = null,
    val vendor: String? = null,
    val osGuess: String? = null,
    val ttl: Int? = null,
    val isSelf: Boolean = false,
    val isGateway: Boolean = false
)

data class GatewayInfo(
    val gatewayIp: String? = null,
    val localIp: String? = null,
    val ssid: String? = null,
    val rssiDbm: Int? = null,
    val linkSpeedMbps: Int? = null,
    val gatewayPingMs: Int? = null,
    val internetPingMs: Int? = null,
    val dnsServers: String? = null
)

data class TrafficEntry(
    val time: String,
    val type: String, // "DNS" veya "SNI"
    val domain: String,
    val targetIp: String,
    val count: Int = 1,
    val timestampMs: Long = System.currentTimeMillis()
)

data class PortFinding(
    val port: Int,
    val service: String,
    val banner: String = "",
    val isCameraStream: Boolean = false
)

data class SurfaceScanResult(
    val ip: String,
    val deviceClass: String,
    val riskLevel: String, // "Düşük", "Orta", "Yüksek"
    val findings: List<PortFinding>,
    val scannedAt: String
)

enum class AppBlockProfile(val displayName: String, val domains: List<String>) {
    YOUTUBE("YouTube", listOf("youtube.com", "googlevideo.com", "ytimg.com", "youtu.be")),
    INSTAGRAM("Instagram", listOf("instagram.com", "cdninstagram.com", "ig.me")),
    FACEBOOK("Facebook", listOf("facebook.com", "fbcdn.net", "fbsbx.com")),
    WHATSAPP("WhatsApp", listOf("whatsapp.com", "whatsapp.net")),
    TIKTOK("TikTok", listOf("tiktok.com", "tiktokcdn.com", "musical.ly"))
}

class NetworkManager {

    private val activeSpoofProcesses = mutableMapOf<String, MutableList<Process>>()
    private val activeMonitorProcesses = mutableMapOf<String, Process>()
    private val activeAppBlocks = mutableMapOf<String, MutableSet<AppBlockProfile>>()
    private val activeBandwidthLimitsKbps = mutableMapOf<String, Int>()
    private val _trafficEntries = mutableListOf<TrafficEntry>()
    private val _logs = mutableListOf<String>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    val logs: List<String>
        get() = synchronized(_logs) { _logs.toList() }

    private fun addLog(message: String) {
        val entry = "[${timeFormat.format(Date())}] $message"
        synchronized(_logs) {
            _logs.add(0, entry)
            if (_logs.size > 160) {
                _logs.removeAt(_logs.lastIndex)
            }
        }
    }

    fun clearLogs() {
        synchronized(_logs) { _logs.clear() }
    }

    fun translateNeighborState(rawState: String): String {
        return when (rawState.uppercase(Locale.ROOT)) {
            "REACHABLE" -> "Ulaşılabilir"
            "DELAY" -> "Gecikme"
            "STALE" -> "Beklemede"
            "PROBE" -> "Yoklanıyor"
            "PERMANENT" -> "Sabit"
            "NOARP" -> "ARP Yok"
            "FAILED" -> "Başarısız"
            "INCOMPLETE" -> "Eksik"
            else -> if (rawState.isBlank()) "Bilinmiyor" else rawState
        }
    }

    fun guessVendorFromMac(mac: String): String? {
        val clean = mac.lowercase(Locale.ROOT).replace("-", ":").trim()
        val parts = clean.split(":")
        if (parts.size < 3) return null
        val oui = "${parts[0]}:${parts[1]}:${parts[2]}"
        return when (oui) {
            "00:17:f2", "00:25:00", "28:cf:e9", "3c:15:c2", "a4:5e:60", "f0:18:98", "dc:a9:04", "bc:92:6b", "f4:0f:24" -> "Apple"
            "00:16:32", "00:21:19", "30:96:fb", "5c:f6:dc", "84:25:db", "d8:90:a9", "b4:3a:28", "c0:bd:d1", "e4:58:b8" -> "Samsung"
            "04:cf:8c", "18:d2:76", "34:ce:00", "50:64:2b", "64:09:80", "7c:1d:d9", "28:6c:07", "78:11:dc", "f8:a4:5f" -> "Xiaomi"
            "00:e0:fc", "20:0b:c7", "48:46:fb", "70:72:3c", "88:28:b3", "c8:d1:5e", "e0:24:7f", "f4:63:1f" -> "Huawei"
            "94:65:2d", "c0:ee:fb", "d4:61:9d", "64:a2:f9", "a8:7e:ea" -> "OnePlus"
            "00:1b:21", "3c:97:0e", "68:5d:43", "8c:8d:28", "a4:34:d9", "e8:6a:64" -> "Intel"
            "00:e0:4c", "48:5d:36", "52:54:00", "10:7b:44" -> "Realtek"
            "14:cc:20", "50:c7:bf", "98:da:c4", "c0:25:e9", "b0:4e:26", "ec:08:6b", "f4:f2:6d" -> "TP-Link"
            "04:d4:c4", "2c:56:dc", "74:d0:2b", "ac:22:0b", "b0:6e:bf" -> "ASUS"
            "00:50:56", "00:0c:29", "08:00:27" -> "Sanal Makine"
            "b8:27:eb", "dc:a6:32", "e4:5f:01" -> "Raspberry Pi"
            "18:b4:30", "f4:f5:d8", "44:07:0b" -> "Google"
            "44:65:0d", "fc:65:de", "74:c2:46" -> "Amazon"
            "00:1a:2b", "00:24:a5", "40:16:7e" -> "Ağ Cihazı"
            else -> null
        }
    }

    private fun guessOsFromTtl(ttl: Int?): String? {
        if (ttl == null || ttl <= 0) return null
        return when {
            ttl <= 64 -> "Linux / Android"
            ttl <= 128 -> "Windows"
            ttl <= 255 -> "Router / Ağ Cihazı"
            else -> null
        }
    }

    private fun isValidIp(ip: String): Boolean {
        val ipv4Regex = Regex("""^((25[0-5]|2[0-4]\d|[01]?\d\d?)\.){3}(25[0-5]|2[0-4]\d|[01]?\d\d?)$""")
        return ipv4Regex.matches(ip)
    }

    private fun isValidInterface(iface: String): Boolean {
        return Regex("^[a-zA-Z0-9_.-]{1,15}$").matches(iface)
    }

    private fun isValidMac(mac: String): Boolean {
        return Regex("^([0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}$").matches(mac.trim())
    }

    private fun runRootCommand(command: String): Pair<Boolean, String> {
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("su", "-c", command))
            val stdout = StringBuilder()
            val stderr = StringBuilder()

            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    stdout.append(line).append("\n")
                }
            }
            BufferedReader(InputStreamReader(process.errorStream)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    stderr.append(line).append("\n")
                }
            }

            val exitCode = process.waitFor()
            val outText = stdout.toString().trim()
            val errText = stderr.toString().trim()
            val combined = when {
                outText.isNotEmpty() && errText.isNotEmpty() -> "$outText\n$errText"
                outText.isNotEmpty() -> outText
                else -> errText
            }
            if (exitCode != 0 && errText.isNotEmpty()) {
                addLog("HATA ($command): $errText")
            }
            Pair(exitCode == 0, combined)
        } catch (e: Exception) {
            val msg = e.message ?: "Bilinmeyen hata"
            addLog("İSTİSNA ($command): $msg")
            Pair(false, msg)
        }
    }

    fun checkRoot(): Boolean {
        val (ok, out) = runRootCommand("id")
        val isRoot = ok && out.contains("uid=0")
        addLog("Root kontrolü: ${if (isRoot) "Tamam ($out)" else "Başarısız ($out)"}")
        return isRoot
    }

    fun pingHostMs(ip: String): Int? {
        if (!isValidIp(ip)) return null
        val (ok, out) = runRootCommand("ping -c 1 -W 1 $ip 2>/dev/null")
        if (!ok || out.isBlank()) return null
        val match = Regex("""time[=<]\s*([\d.]+)\s*ms""").find(out)
        return match?.groupValues?.get(1)?.toFloatOrNull()?.toInt()?.coerceAtLeast(1)
    }

    private fun getTtlForIp(ip: String): Int? {
        if (!isValidIp(ip)) return null
        val (ok, out) = runRootCommand("ping -c 1 -W 1 $ip 2>/dev/null")
        if (!ok || out.isBlank()) return null
        val match = Regex("""ttl=(\d+)""", RegexOption.IGNORE_CASE).find(out)
        return match?.groupValues?.get(1)?.toIntOrNull()
    }

    fun getGatewayInfo(
        context: Context,
        interfaceName: String = "wlan0"
    ): GatewayInfo {
        val localIp = getLocalIpAddress(interfaceName)
        val gatewayIp = findGatewayIpAddress(interfaceName)
        val gwPing = gatewayIp?.let { pingHostMs(it) }
        val netPing = pingHostMs("1.1.1.1")

        var ssid: String? = null
        var rssi: Int? = null
        var speed: Int? = null
        try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            @Suppress("DEPRECATION")
            val info = wm?.connectionInfo
            if (info != null) {
                val rawSsid = info.ssid?.trim('"')
                if (!rawSsid.isNullOrBlank() && rawSsid != "<unknown ssid>") {
                    ssid = rawSsid
                }
                if (info.rssi in -120..-1) rssi = info.rssi
                if (info.linkSpeed > 0) speed = info.linkSpeed
            }
        } catch (_: Exception) {
        }

        val (_, dnsOut) = runRootCommand("getprop net.dns1 2>/dev/null")
        val (_, dnsOut2) = runRootCommand("getprop net.dns2 2>/dev/null")
        val dnsList = listOf(dnsOut.trim(), dnsOut2.trim())
            .filter { it.isNotBlank() && isValidIp(it) }
            .distinct()
            .joinToString(", ")
            .ifBlank { null }

        return GatewayInfo(
            gatewayIp = gatewayIp,
            localIp = localIp,
            ssid = ssid,
            rssiDbm = rssi,
            linkSpeedMbps = speed,
            gatewayPingMs = gwPing,
            internetPingMs = netPing,
            dnsServers = dnsList
        )
    }

    fun sendWakeOnLan(mac: String): Pair<Boolean, String> {
        if (!isValidMac(mac)) {
            return Pair(false, "Geçersiz MAC adresi: $mac")
        }
        return try {
            val clean = mac.trim().split(":").map { it.toInt(16).toByte() }.toByteArray()
            val packetBytes = ByteArray(6 + 16 * clean.size)
            for (i in 0 until 6) packetBytes[i] = 0xFF.toByte()
            for (i in 6 until packetBytes.size step clean.size) {
                System.arraycopy(clean, 0, packetBytes, i, clean.size)
            }
            DatagramSocket().use { socket ->
                socket.broadcast = true
                val address = InetAddress.getByName("255.255.255.255")
                val packet = DatagramPacket(packetBytes, packetBytes.size, address, 9)
                socket.send(packet)
            }
            val msg = "Wake-on-LAN paketi gönderildi: $mac"
            addLog(msg)
            Pair(true, msg)
        } catch (e: Exception) {
            val msg = "WoL hatası: ${e.message}"
            addLog("HATA: $msg")
            Pair(false, msg)
        }
    }

    fun getLocalIpAddress(interfaceName: String = "wlan0"): String? {
        if (!isValidInterface(interfaceName)) return null
        val (ok, out) = runRootCommand("ip -4 addr show dev $interfaceName")
        if (!ok || out.isBlank()) return null
        val match = Regex("""inet\s+(\d+\.\d+\.\d+\.\d+)/""").find(out)
        return match?.groupValues?.get(1)
    }

    fun findGatewayIpAddress(interfaceName: String = "wlan0"): String? {
        val queries = mutableListOf<String>()
        if (isValidInterface(interfaceName)) {
            queries.add("ip route show dev $interfaceName")
            queries.add("ip route show table all dev $interfaceName")
        }
        queries.add("ip route show")
        queries.add("ip route show table all")
        queries.add("ip route get 8.8.8.8")

        for (q in queries) {
            val (success, output) = runRootCommand(q)
            if (!success || output.isBlank()) continue
            for (line in output.lines()) {
                val trimmed = line.trim()
                val match = Regex("""\bvia\s+(\d+\.\d+\.\d+\.\d+)\b""").find(trimmed)
                if (match != null) {
                    val ip = match.groupValues[1]
                    if (isValidIp(ip)) {
                        addLog("Ağ geçidi bulundu ($q): $ip")
                        return ip
                    }
                }
            }
        }
        addLog("Ağ geçidi bulunamadı.")
        return null
    }

    private fun resolveHostNamesMap(): Map<String, String> {
        val map = mutableMapOf<String, String>()

        val leasePaths = listOf(
            "/data/misc/dhcp/dnsmasq.leases",
            "/var/lib/misc/dnsmasq.leases",
            "/tmp/dhcp.leases"
        )
        for (path in leasePaths) {
            val (ok, out) = runRootCommand("cat $path 2>/dev/null")
            if (ok && out.isNotBlank()) {
                for (line in out.lines()) {
                    val parts = line.trim().split(Regex("""\s+"""))
                    if (parts.size >= 4) {
                        val ip = parts[2]
                        val name = parts[3]
                        if (isValidIp(ip) && name != "*" && name.isNotBlank()) {
                            map[ip] = name
                        }
                    }
                }
            }
        }

        val (hostsOk, hostsOut) = runRootCommand("cat /etc/hosts 2>/dev/null")
        if (hostsOk && hostsOut.isNotBlank()) {
            for (line in hostsOut.lines()) {
                val clean = line.substringBefore("#").trim()
                if (clean.isBlank()) continue
                val parts = clean.split(Regex("""\s+"""))
                if (parts.size >= 2 && isValidIp(parts[0]) && parts[1] != "localhost") {
                    map.putIfAbsent(parts[0], parts[1])
                }
            }
        }

        return map
    }

    fun getMacForIp(ip: String, interfaceName: String = "wlan0"): String? {
        if (!isValidIp(ip)) return null
        val devClause = if (isValidInterface(interfaceName)) "dev $interfaceName" else ""
        val (ok, output) = runRootCommand("ip neigh show $ip $devClause".trim())
        if (ok && output.isNotBlank()) {
            val parts = output.trim().split(Regex("""\s+"""))
            val lladdrIdx = parts.indexOf("lladdr")
            if (lladdrIdx != -1 && lladdrIdx + 1 < parts.size) {
                return parts[lladdrIdx + 1].lowercase(Locale.ROOT)
            }
        }
        runRootCommand("ping -c 1 -W 1 $ip > /dev/null 2>&1")
        val (ok2, output2) = runRootCommand("ip neigh show $ip")
        if (ok2 && output2.isNotBlank()) {
            val parts = output2.trim().split(Regex("""\s+"""))
            val lladdrIdx = parts.indexOf("lladdr")
            if (lladdrIdx != -1 && lladdrIdx + 1 < parts.size) {
                return parts[lladdrIdx + 1].lowercase(Locale.ROOT)
            }
        }
        return null
    }

    private fun performPingSweep(localIp: String?, gatewayIp: String?) {
        val refIp = localIp ?: gatewayIp ?: return
        val parts = refIp.split(".")
        if (parts.size != 4) return
        val prefix = "${parts[0]}.${parts[1]}.${parts[2]}"
        val sweepCmd = "for i in $(seq 1 254); do ping -c 1 -W 1 $prefix.\$i >/dev/null 2>&1 & done; wait"
        addLog("Aktif tarama başlatıldı: $prefix.1-254")
        runRootCommand(sweepCmd)
    }

    fun getConnectedDevices(
        interfaceName: String = "wlan0",
        hideIpv6: Boolean = true
    ): List<NetworkDevice> {
        val localIp = getLocalIpAddress(interfaceName)
        val gatewayIp = findGatewayIpAddress(interfaceName)

        performPingSweep(localIp, gatewayIp)
        val hostNames = resolveHostNamesMap()

        val cmd = if (isValidInterface(interfaceName)) {
            "ip neigh show dev $interfaceName"
        } else {
            "ip neigh show"
        }

        val (success, output) = runRootCommand(cmd)
        val finalOutput = if (success && output.isNotBlank()) {
            output
        } else {
            val (_, fallback) = runRootCommand("ip neigh show")
            fallback
        }

        if (finalOutput.isBlank()) return emptyList()

        val devices = mutableListOf<NetworkDevice>()
        val seenIps = mutableSetOf<String>()

        for (line in finalOutput.lines()) {
            val parts = line.trim().split(Regex("""\s+"""))
            if (parts.size < 4) continue

            val ip = parts[0]
            if (hideIpv6 && ip.contains(":")) continue
            if (seenIps.contains(ip)) continue

            val rawState = parts.lastOrNull()?.uppercase(Locale.ROOT) ?: ""
            if (rawState == "FAILED" || rawState == "INCOMPLETE") continue

            val lladdrIndex = parts.indexOf("lladdr")
            if (lladdrIndex != -1 && lladdrIndex + 1 < parts.size) {
                val mac = parts[lladdrIndex + 1].lowercase(Locale.ROOT)
                seenIps.add(ip)
                val isGw = (ip == gatewayIp)
                val isSelfDev = (ip == localIp)
                val resolvedName = when {
                    isGw -> "Modem (Ağ Geçidi)"
                    isSelfDev -> "Bu Cihaz"
                    else -> hostNames[ip]
                }
                val ttl = if (!isSelfDev) getTtlForIp(ip) else null
                val osGuess = when {
                    isGw -> "Router / Ağ Cihazı"
                    else -> guessOsFromTtl(ttl)
                }
                devices.add(
                    NetworkDevice(
                        ip = ip,
                        mac = mac,
                        state = translateNeighborState(rawState),
                        hostName = resolvedName,
                        vendor = guessVendorFromMac(mac),
                        osGuess = osGuess,
                        ttl = ttl,
                        isSelf = isSelfDev,
                        isGateway = isGw
                    )
                )
            }
        }
        addLog("Tarama tamamlandı ($interfaceName): ${devices.size} cihaz.")
        return devices
    }

    fun enableIpForwarding(): Boolean {
        val (ok, out) = runRootCommand("echo 1 > /proc/sys/net/ipv4/ip_forward && cat /proc/sys/net/ipv4/ip_forward")
        val enabled = ok && out.trim().endsWith("1")
        if (!enabled) {
            addLog("HATA: IP forwarding açılamadı (çıktı: ${out.trim()})")
        }
        return enabled
    }

    fun disableIpForwarding(): Boolean {
        val (ok, _) = runRootCommand("echo 0 > /proc/sys/net/ipv4/ip_forward")
        return ok
    }

    fun checkOrphanedNetworkState(): String {
        val (_, fwdOut) = runRootCommand("cat /proc/sys/net/ipv4/ip_forward 2>/dev/null")
        val (_, dropOut) = runRootCommand("iptables -S FORWARD 2>/dev/null | grep -c 'DROP'")
        val fwdEnabled = fwdOut.trim() == "1"
        val dropCount = dropOut.trim().toIntOrNull() ?: 0
        val summary = "ip_forward=${if (fwdEnabled) "1" else "0"}, FORWARD_DROP=$dropCount"
        if (fwdEnabled || dropCount > 0) {
            addLog("Yetim ağ durumu tespit edildi: $summary")
        }
        return summary
    }

    fun isMitmActive(targetIp: String): Boolean {
        val procs = activeSpoofProcesses[targetIp] ?: return false
        return procs.any { it.isAlive }
    }

    fun isMonitorActive(targetIp: String): Boolean {
        return activeMonitorProcesses[targetIp]?.isAlive == true
    }

    fun startArpSpoof(
        context: Context,
        targetIp: String,
        interfaceName: String = "wlan0"
    ): Pair<Boolean, String> {
        if (!isValidInterface(interfaceName)) {
            return Pair(false, "Geçersiz ağ arayüzü: $interfaceName")
        }
        if (!isValidIp(targetIp)) {
            return Pair(false, "Geçersiz hedef IP: $targetIp")
        }

        val localIp = getLocalIpAddress(interfaceName)
        if (targetIp == localIp) {
            return Pair(false, "Kendi cihazına ARP/MITM uygulanamaz.")
        }

        val gatewayIp = findGatewayIpAddress(interfaceName)
            ?: return Pair(false, "Ağ geçidi (modem) IP adresi bulunamadı.")

        if (targetIp == gatewayIp) {
            return Pair(false, "Modem doğrudan hedef seçilemez.")
        }

        val targetMac = getMacForIp(targetIp, interfaceName)
            ?: return Pair(false, "Hedef MAC adresi bulunamadı: $targetIp")
        if (!isValidMac(targetMac)) {
            return Pair(false, "Geçersiz hedef MAC biçimi: $targetMac")
        }

        val gatewayMac = getMacForIp(gatewayIp, interfaceName)
            ?: return Pair(false, "Modem MAC adresi bulunamadı: $gatewayIp")
        if (!isValidMac(gatewayMac)) {
            return Pair(false, "Geçersiz ağ geçidi MAC biçimi: $gatewayMac")
        }

        val nativeLibPath = "${context.applicationInfo.nativeLibraryDir}/libarpspoof.so"
        if (!File(nativeLibPath).exists()) {
            val msg = "Dahili motor bulunamadı: $nativeLibPath"
            addLog("HATA: $msg")
            return Pair(false, msg)
        }

        stopArpSpoof(targetIp)

        return try {
            enableIpForwarding()
            val cmdToTarget = "$nativeLibPath $interfaceName $targetIp $targetMac $gatewayIp $gatewayMac"
            val cmdToGateway = "$nativeLibPath $interfaceName $gatewayIp $gatewayMac $targetIp $targetMac"

            val proc1 = Runtime.getRuntime().exec(arrayOf("su", "-c", cmdToTarget))
            val proc2 = Runtime.getRuntime().exec(arrayOf("su", "-c", cmdToGateway))

            Thread.sleep(300)
            if (!proc1.isAlive || !proc2.isAlive) {
                val err1 = readStreamSafe(proc1.errorStream)
                val err2 = readStreamSafe(proc2.errorStream)
                proc1.destroy()
                proc2.destroy()
                val errMsg = listOf(err1, err2).filter { it.isNotBlank() }.joinToString(" | ")
                    .ifBlank { "Süreç beklenmedik şekilde sonlandı (Root/SELinux kontrol edin)." }
                addLog("ARP başlatma hatası ($targetIp): $errMsg")
                return Pair(false, errMsg)
            }

            activeSpoofProcesses[targetIp] = mutableListOf(proc1, proc2)
            val okMsg = "Çift yönlü ARP aktif: $targetIp ↔ $gatewayIp"
            addLog(okMsg)
            Pair(true, okMsg)
        } catch (e: Exception) {
            val msg = "Başlatılamadı: ${e.message}"
            addLog("İSTİSNA: $msg")
            Pair(false, msg)
        }
    }

    private fun readStreamSafe(stream: java.io.InputStream): String {
        return try {
            if (stream.available() > 0) {
                stream.bufferedReader().readText().trim()
            } else {
                ""
            }
        } catch (_: Exception) {
            ""
        }
    }

    fun stopArpSpoof(targetIp: String? = null): Boolean {
        return try {
            if (targetIp != null) {
                activeSpoofProcesses.remove(targetIp)?.forEach { it.destroy() }
                stopTrafficMonitor(targetIp)
                addLog("ARP durduruldu: $targetIp")
                if (activeSpoofProcesses.isEmpty()) {
                    disableIpForwarding()
                }
            } else {
                stopTrafficMonitor(null)
                activeSpoofProcesses.values.flatten().forEach { it.destroy() }
                activeSpoofProcesses.clear()
                runRootCommand("pkill -TERM -f libarpspoof.so")
                disableIpForwarding()
                addLog("Tüm ARP oturumları durduruldu.")
            }
            true
        } catch (e: Exception) {
            addLog("stopArpSpoof hatası: ${e.message}")
            false
        }
    }

    fun blockDevice(
        context: Context,
        ip: String,
        interfaceName: String = "wlan0"
    ): Pair<Boolean, String> {
        if (!isValidIp(ip)) return Pair(false, "Geçersiz IP: $ip")

        if (!isMitmActive(ip)) {
            val (ok, msg) = startArpSpoof(context, ip, interfaceName)
            if (!ok) {
                return Pair(false, "Engelleme için ARP başlatılamadı: $msg")
            }
        }

        val cmd = "iptables -I FORWARD -s $ip -j DROP && iptables -I FORWARD -d $ip -j DROP"
        val (ok, out) = runRootCommand(cmd)
        if (ok) {
            addLog("Cihaz kesildi: $ip")
            return Pair(true, "Cihaz kesildi: $ip")
        }
        return Pair(false, "iptables hatası: $out")
    }

    fun unblockDevice(ip: String): Boolean {
        if (!isValidIp(ip)) return false
        val cmd = "iptables -D FORWARD -s $ip -j DROP; iptables -D FORWARD -d $ip -j DROP"
        val (ok, _) = runRootCommand(cmd)
        addLog("Engel kaldırıldı: $ip")
        return ok
    }

    fun getBlockedApps(targetIp: String): Set<AppBlockProfile> {
        return synchronized(activeAppBlocks) {
            activeAppBlocks[targetIp]?.toSet() ?: emptySet()
        }
    }

    fun blockAppForDevice(
        context: Context,
        targetIp: String,
        profile: AppBlockProfile,
        interfaceName: String = "wlan0"
    ): Pair<Boolean, String> {
        if (!isValidIp(targetIp)) return Pair(false, "Geçersiz IP: $targetIp")
        if (!isMitmActive(targetIp)) {
            val (ok, msg) = startArpSpoof(context, targetIp, interfaceName)
            if (!ok) return Pair(false, "Uygulama engeli için MITM başlatılamadı: $msg")
        }

        var successCount = 0
        for (domain in profile.domains) {
            val cmd = "iptables -I FORWARD -s $targetIp -m string --string \"$domain\" --algo bm -j DROP"
            val (ok, _) = runRootCommand(cmd)
            if (ok) successCount++
        }

        return if (successCount > 0) {
            synchronized(activeAppBlocks) {
                activeAppBlocks.getOrPut(targetIp) { mutableSetOf() }.add(profile)
            }
            val msg = "${profile.displayName} engellendi: $targetIp"
            addLog(msg)
            Pair(true, msg)
        } else {
            val msg = "${profile.displayName} kuralı eklenemedi (çekirdek xt_string modülünü desteklemiyor olabilir)."
            addLog("HATA: $msg")
            Pair(false, msg)
        }
    }

    fun unblockAppForDevice(
        targetIp: String,
        profile: AppBlockProfile
    ): Pair<Boolean, String> {
        if (!isValidIp(targetIp)) return Pair(false, "Geçersiz IP: $targetIp")

        for (domain in profile.domains) {
            runRootCommand("iptables -D FORWARD -s $targetIp -m string --string \"$domain\" --algo bm -j DROP")
        }

        synchronized(activeAppBlocks) {
            activeAppBlocks[targetIp]?.remove(profile)
            if (activeAppBlocks[targetIp].isNullOrEmpty()) {
                activeAppBlocks.remove(targetIp)
            }
        }
        val msg = "${profile.displayName} açıldı: $targetIp"
        addLog(msg)
        return Pair(true, msg)
    }

    fun getBandwidthLimitKbps(targetIp: String): Int? {
        return synchronized(activeBandwidthLimitsKbps) {
            activeBandwidthLimitsKbps[targetIp]
        }
    }

    fun setBandwidthLimit(
        context: Context,
        targetIp: String,
        limitKbps: Int,
        interfaceName: String = "wlan0"
    ): Pair<Boolean, String> {
        if (!isValidIp(targetIp)) return Pair(false, "Geçersiz IP: $targetIp")
        if (!isValidInterface(interfaceName)) return Pair(false, "Geçersiz arayüz: $interfaceName")
        if (limitKbps <= 0) return clearBandwidthLimit(targetIp, interfaceName)

        if (!isMitmActive(targetIp)) {
            val (ok, msg) = startArpSpoof(context, targetIp, interfaceName)
            if (!ok) return Pair(false, "Hız sınırı için MITM başlatılamadı: $msg")
        }

        val lastOctet = targetIp.substringAfterLast('.').toIntOrNull()?.coerceIn(2, 254) ?: 10
        val classId = "1:$lastOctet"
        val rateKbit = (limitKbps * 8).coerceAtLeast(64)

        val setupCmd = buildString {
            append("tc qdisc add dev $interfaceName root handle 1: htb default 1 2>/dev/null || true; ")
            append("tc class replace dev $interfaceName parent 1: classid $classId htb rate ${rateKbit}kbit ceil ${rateKbit}kbit; ")
            append("tc filter replace dev $interfaceName protocol ip parent 1:0 prio 1 u32 match ip dst $targetIp flowid $classId")
        }
        val (ok, out) = runRootCommand(setupCmd)
        return if (ok) {
            synchronized(activeBandwidthLimitsKbps) {
                activeBandwidthLimitsKbps[targetIp] = limitKbps
            }
            val msg = "Hız sınırı ayarlandı: $targetIp → ${limitKbps} KB/s"
            addLog(msg)
            Pair(true, msg)
        } else {
            val msg = "tc hız sınırı hatası: $out"
            addLog("HATA: $msg")
            Pair(false, msg)
        }
    }

    fun clearBandwidthLimit(
        targetIp: String,
        interfaceName: String = "wlan0"
    ): Pair<Boolean, String> {
        if (!isValidIp(targetIp)) return Pair(false, "Geçersiz IP: $targetIp")
        if (!isValidInterface(interfaceName)) return Pair(false, "Geçersiz arayüz: $interfaceName")

        runRootCommand("tc qdisc del dev $interfaceName root 2>/dev/null || true")
        synchronized(activeBandwidthLimitsKbps) {
            activeBandwidthLimitsKbps.remove(targetIp)
        }
        val msg = "Hız sınırı kaldırıldı: $targetIp"
        addLog(msg)
        return Pair(true, msg)
    }

    fun getTrafficEntries(targetIp: String? = null): List<TrafficEntry> {
        return synchronized(_trafficEntries) {
            if (targetIp == null) _trafficEntries.toList()
            else _trafficEntries.filter { it.targetIp == targetIp }
        }
    }

    fun clearTrafficEntries(targetIp: String? = null) {
        synchronized(_trafficEntries) {
            if (targetIp == null) _trafficEntries.clear()
            else _trafficEntries.removeAll { it.targetIp == targetIp }
        }
    }

    fun exportSessionReport(targetIp: String): String {
        val entries = getTrafficEntries(targetIp)
        val totalReq = entries.sumOf { it.count }
        val top = entries.groupBy { it.domain }
            .mapValues { (_, list) -> list.sumOf { it.count } }
            .entries.sortedByDescending { it.value }.take(10)

        return buildString {
            appendLine("# NetManager Oturum Raporu")
            appendLine("Hedef IP: $targetIp")
            appendLine("Tarih/Saat: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())}")
            appendLine("MITM Aktif: ${if (isMitmActive(targetIp)) "Evet" else "Hayır"}")
            appendLine("Monitör Aktif: ${if (isMonitorActive(targetIp)) "Evet" else "Hayır"}")
            appendLine("Hız Sınırı: ${getBandwidthLimitKbps(targetIp)?.let { "$it KB/s" } ?: "Limitsiz"}")
            appendLine("Engelli Uygulamalar: ${getBlockedApps(targetIp).joinToString { it.displayName }.ifBlank { "Yok" }}")
            appendLine("Toplam İstek: $totalReq (Tekil Kayıt: ${entries.size})")
            appendLine()
            appendLine("## En Aktif Alan Adları")
            top.forEach { (domain, count) ->
                appendLine("- $domain (×$count)")
            }
            appendLine()
            appendLine("## Son Kayıtlar")
            entries.take(30).forEach { e ->
                appendLine("[${e.time}] ${e.type} ${e.domain} (×${e.count})")
            }
        }
    }

    fun exportFullNetworkReport(
        devices: List<NetworkDevice>,
        surfaceResults: Map<String, SurfaceScanResult>,
        gatewayInfo: GatewayInfo?
    ): String {
        return buildString {
            appendLine("# NetManager Tüm Ağ Raporu")
            appendLine("Tarih/Saat: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())}")
            gatewayInfo?.let { gw ->
                appendLine("Ağ Adı (SSID): ${gw.ssid ?: "Bilinmiyor"}")
                appendLine("Ağ Geçidi: ${gw.gatewayIp ?: "-"} (Ping: ${gw.gatewayPingMs?.let { "${it}ms" } ?: "-"})")
                appendLine("Dış Ping (1.1.1.1): ${gw.internetPingMs?.let { "${it}ms" } ?: "-"}")
                appendLine("DNS: ${gw.dnsServers ?: "-"}")
            }
            appendLine("Toplam Cihaz: ${devices.size}")
            appendLine()
            devices.forEach { d ->
                val res = surfaceResults[d.ip]
                appendLine("## ${d.hostName ?: d.vendor ?: "Bilinmeyen Cihaz"} (${d.ip})")
                appendLine("- MAC: ${d.mac}")
                d.osGuess?.let { appendLine("- Tahmini OS: $it (TTL: ${d.ttl ?: "-"})") }
                if (res != null) {
                    appendLine("- Risk: ${res.riskLevel} • Sınıf: ${res.deviceClass} • Açık Port: ${res.findings.size}")
                    res.findings.forEach { f ->
                        appendLine("  • ${f.port} (${f.service})${if (f.banner.isNotBlank()) " — ${f.banner}" else ""}")
                    }
                }
                appendLine()
            }
        }
    }

    fun startTrafficMonitor(
        context: Context,
        targetIp: String,
        interfaceName: String = "wlan0"
    ): Pair<Boolean, String> {
        if (!isValidInterface(interfaceName)) {
            return Pair(false, "Geçersiz ağ arayüzü: $interfaceName")
        }
        if (!isValidIp(targetIp)) {
            return Pair(false, "Geçersiz hedef IP: $targetIp")
        }

        val monitorLibPath = "${context.applicationInfo.nativeLibraryDir}/libtrafficmon.so"
        if (!File(monitorLibPath).exists()) {
            val msg = "Monitör motoru bulunamadı: $monitorLibPath"
            addLog("HATA: $msg")
            return Pair(false, msg)
        }

        stopTrafficMonitor(targetIp)

        return try {
            val cmd = "$monitorLibPath $interfaceName $targetIp"
            val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))

            Thread.sleep(200)
            if (!proc.isAlive) {
                val err = readStreamSafe(proc.errorStream)
                    .ifBlank { "Monitör başlatılamadı (Root/SELinux kontrol edin)." }
                addLog("Monitör hatası ($targetIp): $err")
                return Pair(false, err)
            }

            activeMonitorProcesses[targetIp] = proc
            Thread {
                try {
                    BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            val raw = line?.trim() ?: continue
                            val sep = raw.indexOf('|')
                            if (sep <= 0 || sep >= raw.length - 1) continue
                            val type = raw.substring(0, sep)
                            val domain = raw.substring(sep + 1)
                            val now = System.currentTimeMillis()
                            val nowStr = timeFormat.format(Date(now))
                            synchronized(_trafficEntries) {
                                val existingIdx = _trafficEntries.indexOfFirst {
                                    it.targetIp == targetIp && it.domain == domain && it.type == type
                                }
                                if (existingIdx != -1) {
                                    val old = _trafficEntries.removeAt(existingIdx)
                                    _trafficEntries.add(
                                        0,
                                        old.copy(
                                            time = nowStr,
                                            count = old.count + 1,
                                            timestampMs = now
                                        )
                                    )
                                } else {
                                    _trafficEntries.add(
                                        0,
                                        TrafficEntry(
                                            time = nowStr,
                                            type = type,
                                            domain = domain,
                                            targetIp = targetIp,
                                            count = 1,
                                            timestampMs = now
                                        )
                                    )
                                }
                                if (_trafficEntries.size > 400) {
                                    _trafficEntries.removeAt(_trafficEntries.lastIndex)
                                }
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }.apply {
                isDaemon = true
                start()
            }

            addLog("Canlı monitör başlatıldı: $targetIp")
            Pair(true, "Monitör aktif: $targetIp")
        } catch (e: Exception) {
            val msg = "Monitör başlatılamadı: ${e.message}"
            addLog("İSTİSNA: $msg")
            Pair(false, msg)
        }
    }

    fun stopTrafficMonitor(targetIp: String? = null) {
        try {
            if (targetIp != null) {
                activeMonitorProcesses.remove(targetIp)?.destroy()
                if (isValidIp(targetIp)) {
                    runRootCommand("pkill -TERM -f \"libtrafficmon.so.*$targetIp\"")
                }
            } else {
                activeMonitorProcesses.values.forEach { it.destroy() }
                activeMonitorProcesses.clear()
                runRootCommand("pkill -TERM -f libtrafficmon.so")
            }
        } catch (e: Exception) {
            addLog("stopTrafficMonitor hatası: ${e.message}")
        }
    }

    fun scanDeviceSurface(
        ip: String,
        timeoutSec: Int = 1
    ): SurfaceScanResult {
        val now = timeFormat.format(Date())
        if (!isValidIp(ip)) {
            return SurfaceScanResult(
                ip = ip,
                deviceClass = "Geçersiz Hedef",
                riskLevel = "Düşük",
                findings = emptyList(),
                scannedAt = now
            )
        }

        val probePorts = listOf(
            21 to "FTP",
            22 to "SSH",
            23 to "Telnet",
            53 to "DNS",
            80 to "HTTP Panel",
            443 to "HTTPS Panel",
            445 to "SMB",
            554 to "RTSP Kamera",
            1900 to "UPnP/SSDP",
            5555 to "ADB Debug",
            8000 to "HTTP Alt",
            8080 to "HTTP Proxy/Panel",
            8554 to "RTSP Alt"
        )

        val findings = mutableListOf<PortFinding>()
        val timeoutMs = timeoutSec.coerceIn(1, 3) * 1000

        for ((port, label) in probePorts) {
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(ip, port), timeoutMs)
                    socket.soTimeout = timeoutMs

                    var banner = ""
                    try {
                        if (port == 21 || port == 22) {
                            val reader = socket.getInputStream().bufferedReader()
                            banner = reader.readLine()?.trim()?.take(64).orEmpty()
                        } else if (port == 80 || port == 8000 || port == 8080) {
                            val req = "HEAD / HTTP/1.0\r\nHost: $ip\r\nConnection: close\r\n\r\n"
                            socket.getOutputStream().write(req.toByteArray(Charsets.US_ASCII))
                            socket.getOutputStream().flush()
                            val reader = socket.getInputStream().bufferedReader()
                            for (i in 0 until 8) {
                                val line = reader.readLine() ?: break
                                if (line.isBlank()) break
                                if (line.startsWith("Server:", ignoreCase = true)) {
                                    banner = line.substringAfter(":").trim().take(64)
                                    break
                                }
                            }
                        } else if (port == 554 || port == 8554) {
                            val req = "OPTIONS rtsp://$ip:$port/ RTSP/1.0\r\nCSeq: 1\r\n\r\n"
                            socket.getOutputStream().write(req.toByteArray(Charsets.US_ASCII))
                            socket.getOutputStream().flush()
                            val reader = socket.getInputStream().bufferedReader()
                            for (i in 0 until 5) {
                                val line = reader.readLine() ?: break
                                if (line.isBlank()) break
                                if (line.startsWith("Server:", ignoreCase = true) ||
                                    line.startsWith("Public:", ignoreCase = true)
                                ) {
                                    banner = line.trim().take(64)
                                    break
                                }
                            }
                            if (banner.isBlank()) banner = "RTSP yanıtı"
                        }
                    } catch (_: Exception) {
                        // Banner okunamasa da port açık olduğu için findings listesine eklenecek
                    }

                    findings.add(
                        PortFinding(
                            port = port,
                            service = label,
                            banner = banner,
                            isCameraStream = (port == 554 || port == 8554)
                        )
                    )
                }
            } catch (_: Exception) {
                // Port kapalı veya bağlantı zaman aşımı
            }
        }

        val hasCamera = findings.any { it.isCameraStream }
        val hasHighRisk = findings.any { it.port in listOf(23, 5555) }
        val hasMediumRisk = hasCamera || findings.any { it.port in listOf(21, 80, 445, 8000, 8080) }

        val deviceClass = when {
            hasCamera -> "IP Kamera / NVR"
            findings.any { it.port == 5555 } -> "Android / Debug Cihaz"
            findings.any { it.port == 445 } -> "NAS / Paylaşım Sunucusu"
            findings.any { it.port == 1900 } -> "Medya / Akıllı Cihaz"
            findings.any { it.port in listOf(80, 443, 8080) } -> "Ağ Cihazı / Yönetim Paneli"
            else -> "Standart İstemci"
        }

        val riskLevel = when {
            hasHighRisk -> "Yüksek"
            hasMediumRisk -> "Orta"
            else -> "Düşük"
        }

        addLog("Yüzey taraması ($ip): $deviceClass • Risk=$riskLevel • ${findings.size} açık port")
        return SurfaceScanResult(
            ip = ip,
            deviceClass = deviceClass,
            riskLevel = riskLevel,
            findings = findings,
            scannedAt = now
        )
    }
}
