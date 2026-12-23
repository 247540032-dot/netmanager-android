package com.example.networkmanager

import java.io.BufferedReader
import java.io.InputStreamReader

class NetworkManager {
    fun getConnectedDevices(): List<Pair<String, String>> {
        val process = Runtime.getRuntime().exec(arrayOf("su", "-c", "ip neigh show dev wlan0"))
        val devices = mutableListOf<Pair<String, String>>()

        BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
            reader.forEachLine { line ->
                if (line.isBlank() || line.contains("FAILED") || line.contains("INCOMPLETE")) {
                    return@forEachLine
                }
                val parts = line.trim().split("\\s+".toRegex())
                if (parts.size >= 3 && parts[1] == "lladdr") {
                    devices.add(parts[0] to parts[2])
                }
            }
        }
        process.waitFor()
        return devices
    }

    fun blockDevice(ip: String): Boolean {
        val cmd = "iptables -I FORWARD 1 -s $ip -j DROP && iptables -I FORWARD 1 -d $ip -j DROP"
        return runRootCommand(cmd)
    }

    fun unblockDevice(ip: String): Boolean {
        val cmd = "iptables -D FORWARD -s $ip -j DROP && iptables -D FORWARD -d $ip -j DROP"
        return runRootCommand(cmd)
    }

    private fun runRootCommand(command: String): Boolean {
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("su", "-c", command))
            process.waitFor() == 0
        } catch (e: Exception) {
            false
        }
    }
}
