package com.example.networkmanager.core

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

data class DiscoveredMdnsDevice(
    val ip: String,
    val hostName: String,
    val serviceHint: String,
    val mac: String? = null,
    val confidence: Float = 0.85f
)

object OuiVendorLookup {
    private val ouiMap = mapOf(
        "00:1A:2B" to "Cisco",
        "3C:5A:B4" to "Google",
        "F0:18:98" to "Apple",
        "A4:83:E7" to "Apple",
        "D8:96:95" to "Apple",
        "28:6F:B9" to "Huawei",
        "50:EC:50" to "Xiaomi",
        "8C:F5:A3" to "Samsung",
        "E4:5F:01" to "Raspberry Pi",
        "B8:27:EB" to "Raspberry Pi"
    )

    fun lookupVendor(mac: String): String? {
        val clean = mac.trim().uppercase().replace('-', ':')
        val prefix = clean.split(':').take(3).joinToString(":")
        return ouiMap[prefix]
    }
}

class Mdns5353Scanner(
    private val identityResolver: DeviceIdentityResolver
) {
    private val mdnsGroup = InetAddress.getByName("224.0.0.251")
    private val mdnsPort = 5353

    // Ağ üzerinde bekler: ana iş parçacığında değil, Dispatchers.IO'da çağırın
    fun queryOnce(timeoutMs: Int = 1200): List<DiscoveredMdnsDevice> {
        val hostsByIp = linkedMapOf<String, String>()
        val servicesByIp = linkedMapOf<String, LinkedHashSet<String>>()
        try {
            DatagramSocket().use { socket ->
                val query = buildMdnsPtrQuery("_services._dns-sd._udp.local")
                socket.send(DatagramPacket(query, query.size, mdnsGroup, mdnsPort))

                val buffer = ByteArray(9000)
                val deadline = System.nanoTime() + timeoutMs * 1_000_000L
                while (true) {
                    val remainingMs = ((deadline - System.nanoTime()) / 1_000_000L).toInt()
                    if (remainingMs <= 0) break
                    socket.soTimeout = remainingMs

                    val response = DatagramPacket(buffer, buffer.size)
                    socket.receive(response)
                    val senderIp = response.address?.hostAddress ?: continue
                    val hints = parseMdnsResponse(response.data, response.length)
                    hints.hostName?.let { hostsByIp.putIfAbsent(senderIp, it) }
                    if (hints.names.isNotEmpty()) {
                        servicesByIp.getOrPut(senderIp) { linkedSetOf() }.addAll(hints.names)
                    }
                }
            }
        } catch (_: SocketTimeoutException) {
            // Süre doldu: normal bitiş
        } catch (_: Exception) {
            // Ağ veya izin kısıtında güvenli dönüş
        }

        // Cihaz başına tek kayıt
        return servicesByIp.map { (ip, names) ->
            DiscoveredMdnsDevice(
                ip = ip,
                hostName = hostsByIp[ip] ?: names.first(),
                serviceHint = names.take(3).joinToString(", ")
            )
        }
    }

    fun applyDiscoveredToIdentity(mac: String, discovered: DiscoveredMdnsDevice?) {
        val key = mac.trim().uppercase()
        // Yalnızca servis adı (_http._tcp gibi) cihaz adı olarak kullanılmaz
        val named = discovered?.takeUnless { it.hostName.isBlank() || it.hostName.startsWith("_") }
        val vendor = OuiVendorLookup.lookupVendor(key)
        when {
            named != null -> {
                val label = if (vendor != null) "${named.hostName} ($vendor)" else named.hostName
                identityResolver.setMdnsOrOui(key, label, named.confidence)
            }
            vendor != null -> {
                identityResolver.setMdnsOrOui(key, vendor, 0.72f)
            }
        }
    }

    private fun buildMdnsPtrQuery(fqdn: String): ByteArray {
        val labels = fqdn.split('.').filter { it.isNotBlank() }
        val out = ArrayList<Byte>(128)
        // Transaction ID + Flags (standard query) + QDCOUNT=1
        out.addAll(listOf(0x00, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00))
        for (label in labels) {
            val bytes = label.toByteArray(Charsets.UTF_8)
            out.add(bytes.size.toByte())
            for (b in bytes) out.add(b)
        }
        out.add(0x00)
        // QTYPE = PTR (12), QCLASS = IN (1)
        out.addAll(listOf(0x00, 0x0C, 0x00, 0x01))
        return out.toByteArray()
    }

    internal data class MdnsHints(val hostName: String?, val names: List<String>)

    // DNS paketini kayıt kayıt okur; bozuk veya kesik pakette okunabileni döndürür
    internal fun parseMdnsResponse(data: ByteArray, length: Int): MdnsHints {
        val names = linkedSetOf<String>()
        var hostName: String? = null
        fun u8(i: Int) = data[i].toInt() and 0xFF
        fun u16(i: Int) = (u8(i) shl 8) or u8(i + 1)

        // Adı ve adın bittiği konumu döndürür (sıkıştırma işaretçileri dahil)
        fun readName(start: Int): Pair<String, Int> {
            val labels = mutableListOf<String>()
            var pos = start
            var end = -1
            var jumps = 0
            while (true) {
                require(pos < length)
                val len = u8(pos)
                if (len == 0) {
                    if (end < 0) end = pos + 1
                    break
                }
                if (len and 0xC0 == 0xC0) {
                    require(pos + 1 < length && ++jumps <= 16)
                    if (end < 0) end = pos + 2
                    pos = ((len and 0x3F) shl 8) or u8(pos + 1)
                } else {
                    require(len <= 63 && pos + 1 + len <= length && labels.size < 32)
                    labels.add(String(data, pos + 1, len, Charsets.UTF_8).filterNot { it.isISOControl() })
                    pos += 1 + len
                }
            }
            return labels.joinToString(".") to end
        }

        try {
            // Yalnızca yanıt paketleri (QR biti) işlenir
            if (length < 12 || u8(2) and 0x80 == 0) return MdnsHints(null, emptyList())
            val questions = u16(4)
            val records = u16(6) + u16(8) + u16(10)
            var pos = 12
            repeat(questions) { pos = readName(pos).second + 4 }
            repeat(records) {
                val (name, afterName) = readName(pos)
                require(afterName + 10 <= length)
                val type = u16(afterName)
                val rdLength = u16(afterName + 8)
                val rdata = afterName + 10
                require(rdata + rdLength <= length)
                when (type) {
                    1, 28 -> { // A, AAAA
                        if (hostName == null) hostName = name.removeSuffix(".local")
                    }
                    12 -> names.add(readName(rdata).first) // PTR
                    33 -> { // SRV
                        names.add(name)
                        if (hostName == null) hostName = readName(rdata + 6).first.removeSuffix(".local")
                    }
                }
                pos = rdata + rdLength
            }
        } catch (_: IllegalArgumentException) {
        } catch (_: IndexOutOfBoundsException) {
        }
        hostName?.let { if (names.isEmpty()) names.add(it) }
        return MdnsHints(hostName?.takeIf { it.isNotBlank() }, names.filter { it.isNotBlank() })
    }
}

class NetworkManagerBridge(
    private val identityResolver: DeviceIdentityResolver,
    private val burstEngine: BurstAndSeismographEngine,
    private val rollbackRegistry: RollbackRegistry,
    @Volatile private var settings: MonitorSettings = MonitorSettings()
) {
    private val mdnsScanner = Mdns5353Scanner(identityResolver)

    init {
        burstEngine.updateWindowSeconds(settings.seismographWindowSeconds)
    }

    fun currentSettings(): MonitorSettings = settings

    @Synchronized
    fun updateSettings(newSettings: MonitorSettings) {
        val interfaceChanged = newSettings.interfaceMode != settings.interfaceMode
        val windowChanged = newSettings.seismographWindowSeconds != settings.seismographWindowSeconds
        settings = newSettings

        // İlgisiz bir ayar değişince tepe değerleri silinmesin
        if (windowChanged) {
            burstEngine.updateWindowSeconds(newSettings.seismographWindowSeconds)
        }
        if (interfaceChanged && newSettings.interfaceSwitchPolicy == InterfaceSwitchPolicy.RESET_COUNTERS) {
            burstEngine.resetCounters()
        }
    }

    fun scanMdnsOnce(timeoutMs: Int = 1200): List<DiscoveredMdnsDevice> =
        if (settings.enableMdns5353) mdnsScanner.queryOnce(timeoutMs) else emptyList()

    fun resolveDeviceIdentity(mac: String, discoveredMdns: DiscoveredMdnsDevice? = null): DeviceLabelRecord {
        if (settings.enableMdns5353) {
            mdnsScanner.applyDiscoveredToIdentity(mac, discoveredMdns)
        }
        return identityResolver.resolve(mac)
    }

    fun ingestTrafficSample(mac: String, sample: TrafficSample): BurstEvent? {
        val effectiveSample = sample.copy(
            dnsEvents = if (settings.captureDns) sample.dnsEvents else 0,
            sniOrConnEvents = if (settings.captureSni) sample.sniOrConnEvents else 0,
            hasUnknownDns = settings.captureDns && sample.hasUnknownDns
        )
        return burstEngine.recordSample(mac, effectiveSample)
    }

    fun buildSeismograph(mac: String, nowMs: Long? = null): SeismographFrame =
        burstEngine.buildFrame(mac, settings.seismographWindowSeconds, nowMs)

    fun executeBlockDeviceForward(ip: String, mac: String): CommandResult {
        requireSafeTarget(ip, mac)
        val cmd = "iptables -I FORWARD -s $ip -j DROP"
        val revert = "iptables -D FORWARD -s $ip -j DROP"
        val verify = "iptables -C FORWARD -s $ip -j DROP"
        return rollbackRegistry.recordAndExecute(
            command = cmd,
            rollbackEntry = RollbackEntry(
                id = "fwd_drop_${mac.uppercase()}",
                actionType = "IPTABLES_REMOVE",
                revertCommand = revert
            ),
            verifyCommand = verify
        )
    }

    fun unblockDeviceForward(ip: String, mac: String): CommandResult {
        requireIpv4(ip)
        val cmd = "iptables -D FORWARD -s $ip -j DROP"
        return rollbackRegistry.recordAndExecute(command = cmd)
    }

    // ip ve mac kabuk komutuna/kayda girdiği için biçimleri doğrulanır
    private fun requireIpv4(ip: String) {
        require(IPV4.matches(ip)) { "Geçersiz IPv4 adresi" }
    }

    private fun requireSafeTarget(ip: String, mac: String) {
        requireIpv4(ip)
        require(MAC.matches(mac)) { "Geçersiz MAC adresi" }
    }

    private companion object {
        val IPV4 = Regex("""((25[0-5]|2[0-4]\d|1?\d?\d)\.){3}(25[0-5]|2[0-4]\d|1?\d?\d)""")
        val MAC = Regex("""([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}""")
    }

    fun rollbackAllSafe(): List<CommandResult> = rollbackRegistry.rollbackAll()

    fun recentAuditLogs(limit: Int = 50): List<CommandResult> = rollbackRegistry.recentLogs(limit)
}
