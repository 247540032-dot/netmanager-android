package com.example.networkmanager.core

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

data class DiscoveredMdnsDevice(
    val mac: String,
    val hostName: String,
    val serviceHint: String,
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

    fun queryOnce(timeoutMs: Int = 1200): List<DiscoveredMdnsDevice> {
        val results = mutableListOf<DiscoveredMdnsDevice>()
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket().apply { soTimeout = timeoutMs }
            val queryPacket = buildMdnsPtrQuery("_services._dns-sd._udp.local")
            val packet = DatagramPacket(queryPacket, queryPacket.size, mdnsGroup, mdnsPort)
            socket.send(packet)

            val buffer = ByteArray(2048)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                try {
                    val response = DatagramPacket(buffer, buffer.size)
                    socket.receive(response)
                    val parsed = parsePrintableHints(response.data, response.length)
                    if (parsed.isNotEmpty()) {
                        results.add(
                            DiscoveredMdnsDevice(
                                mac = response.address?.hostAddress ?: "UNKNOWN",
                                hostName = parsed.first(),
                                serviceHint = parsed.joinToString(", "),
                                confidence = 0.85f
                            )
                        )
                    }
                } catch (_: SocketTimeoutException) {
                    break
                }
            }
        } catch (_: Exception) {
            // Ağ veya izin kısıtında güvenli dönüş
        } finally {
            socket?.close()
        }
        return results
    }

    fun applyDiscoveredToIdentity(mac: String, discovered: DiscoveredMdnsDevice?) {
        val key = mac.trim().uppercase()
        val vendor = OuiVendorLookup.lookupVendor(key)
        when {
            discovered != null -> {
                val label = if (vendor != null) "${discovered.hostName} ($vendor)" else discovered.hostName
                identityResolver.setMdnsOrOui(key, label, discovered.confidence)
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

    private fun parsePrintableHints(data: ByteArray, length: Int): List<String> {
        if (length <= 12) return emptyList()
        val sb = StringBuilder()
        val hints = linkedSetOf<String>()
        for (i in 12 until length) {
            val ch = data[i].toInt() and 0xFF
            if (ch in 32..126) {
                sb.append(ch.toChar())
            } else {
                val token = sb.toString().trim()
                if (token.length >= 4 && (token.contains("local") || token.contains("_"))) {
                    hints.add(token)
                }
                sb.clear()
            }
        }
        val tail = sb.toString().trim()
        if (tail.length >= 4 && (tail.contains("local") || tail.contains("_"))) {
            hints.add(tail)
        }
        return hints.take(3)
    }
}

class NetworkManagerBridge(
    private val identityResolver: DeviceIdentityResolver,
    private val burstEngine: BurstAndSeismographEngine,
    private val rollbackRegistry: RollbackRegistry,
    private var settings: MonitorSettings = MonitorSettings()
) {
    private val mdnsScanner = Mdns5353Scanner(identityResolver)

    fun currentSettings(): MonitorSettings = settings

    fun updateSettings(newSettings: MonitorSettings) {
        val interfaceChanged = newSettings.interfaceMode != settings.interfaceMode
        settings = newSettings
        burstEngine.updateWindowSeconds(newSettings.seismographWindowSeconds)

        if (interfaceChanged && newSettings.interfaceSwitchPolicy == InterfaceSwitchPolicy.RESET_COUNTERS) {
            burstEngine.updateWindowSeconds(newSettings.seismographWindowSeconds)
        }
    }

    fun resolveDeviceIdentity(mac: String, discoveredMdns: DiscoveredMdnsDevice? = null): DeviceLabelRecord {
        if (settings.enableMdns5353) {
            mdnsScanner.applyDiscoveredToIdentity(mac, discoveredMdns)
        }
        return identityResolver.resolve(mac)
    }

    fun ingestTrafficSample(mac: String, sample: TrafficSample): BurstEvent? {
        val effectiveSample = sample.copy(
            dnsEvents = if (settings.captureDns) sample.dnsEvents else 0,
            sniOrConnEvents = if (settings.captureSni) sample.sniOrConnEvents else 0
        )
        return burstEngine.recordSample(mac, effectiveSample)
    }

    fun buildSeismograph(mac: String): SeismographFrame =
        burstEngine.buildFrame(mac, settings.seismographWindowSeconds)

    fun executeBlockDeviceForward(ip: String, mac: String): CommandResult {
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
        val cmd = "iptables -D FORWARD -s $ip -j DROP"
        return rollbackRegistry.recordAndExecute(command = cmd)
    }

    fun rollbackAllSafe(): List<CommandResult> = rollbackRegistry.rollbackAll()

    fun recentAuditLogs(limit: Int = 50): List<CommandResult> = rollbackRegistry.recentLogs(limit)
}
