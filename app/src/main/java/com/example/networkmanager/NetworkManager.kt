package com.example.networkmanager

import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader

class NetworkManager {

    private var activeSpoofProcesses = mutableMapOf<String, Process>()

    private fun runRootCommand(command: String): Pair<Boolean, String> {
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("su", "-c", command))
            val output = StringBuilder()
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    output.append(line).append("\n")
                }
            }
            val exitCode = process.waitFor()
            Pair(exitCode == 0, output.toString().trim())
        } catch (e: Exception) {
            Pair(false, e.message ?: "Bilinmeyen hata")
        }
    }

    fun getConnectedDevices(
        interfaceName: String = "wlan0",
        hideIpv6: Boolean = true
    ): List<Pair<String, String>> {
        val devices = mutableListOf<Pair<String, String>>()
        val (success, output) = runRootCommand("ip neigh show dev $interfaceName")
        if (!success || output.isBlank()) return devices

        for (line in output.lines()) {
            val parts = line.trim().split("\\s+".toRegex())
            if (parts.size < 5) continue

            val ip = parts[0]
            if (hideIpv6 && ip.contains(":")) continue

            val lladdrIndex = parts.indexOf("lladdr")
            if (lladdrIndex != -1 && lladdrIndex + 1 < parts.size) {
                val mac = parts[lladdrIndex + 1]
                val pair = Pair(ip, mac)
                if (!devices.contains(pair)) {
                    devices.add(pair)
                }
            }
        }
        return devices
    }

    fun blockDevice(ip: String): Boolean {
        val cmd = "iptables -I FORWARD -s $ip -j DROP && iptables -I FORWARD -d $ip -j DROP"
        return runRootCommand(cmd).first
    }

    fun unblockDevice(ip: String): Boolean {
        val cmd = "iptables -D FORWARD -s $ip -j DROP && iptables -D FORWARD -d $ip -j DROP"
        return runRootCommand(cmd).first
    }

    fun findGatewayIpAddress(interfaceName: String = "wlan0"): String? {
        val (success, output) = runRootCommand("ip route show dev $interfaceName")
        if (!success || output.isBlank()) return null

        for (line in output.lines()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("default via ")) {
                val parts = trimmed.split("\\s+".toRegex())
                if (parts.size >= 3) {
                    return parts[2]
                }
            }
        }
        return null
    }

    fun enableIpForwarding(): Boolean {
        return runRootCommand("echo 1 > /proc/sys/net/ipv4/ip_forward").first
    }

    fun disableIpForwarding(): Boolean {
        return runRootCommand("echo 0 > /proc/sys/net/ipv4/ip_forward").first
    }

    fun startArpSpoof(
        targetIp: String,
        interfaceName: String = "wlan0"
    ): Pair<Boolean, String> {
        val gatewayIp = findGatewayIpAddress(interfaceName)
            ?: return Pair(false, "Gateway (modem) IP adresi bulunamadı.")

        val arpspoofPaths = listOf(
            "/system/bin/arpspoof",
            "/system/xbin/arpspoof",
            "/data/data/com.termux/files/usr/bin/arpspoof"
        )
        val arpspoofBin = arpspoofPaths.firstOrNull { File(it).exists() }

        return try {
            enableIpForwarding()
            if (arpspoofBin != null) {
                val cmd = "$arpspoofBin -i $interfaceName -t $targetIp $gatewayIp"
                val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
                activeSpoofProcesses[targetIp] = proc
                Pair(true, "ARP spoofing başlatıldı ($targetIp ↔ $gatewayIp)")
            } else {
                Pair(false, "Cihazda 'arpspoof' aracı kurulu değil.")
            }
        } catch (e: Exception) {
            Pair(false, "Başlatılamadı: ${e.message}")
        }
    }

    fun stopArpSpoof(targetIp: String? = null): Boolean {
        return try {
            if (targetIp != null) {
                activeSpoofProcesses.remove(targetIp)?.destroy()
                runRootCommand("pkill -f \"arpspoof.*$targetIp\"")
            } else {
                activeSpoofProcesses.values.forEach { it.destroy() }
                activeSpoofProcesses.clear()
                runRootCommand("pkill -f arpspoof")
                disableIpForwarding()
            }
            true
        } catch (e: Exception) {
            false
        }
    }
}
