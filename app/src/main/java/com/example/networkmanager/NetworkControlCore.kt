package com.example.networkmanager.core

enum class CaptureInterfaceMode {
    WLAN0,
    HOTSPOT_TETHERING
}

enum class InterfaceSwitchPolicy {
    RESET_COUNTERS,
    MARK_INTERFACE_SESSION
}

data class MonitorSettings(
    val interfaceMode: CaptureInterfaceMode = CaptureInterfaceMode.WLAN0,
    val interfaceSwitchPolicy: InterfaceSwitchPolicy = InterfaceSwitchPolicy.MARK_INTERFACE_SESSION,
    val nightMode: Boolean = true,
    val hideIpv6: Boolean = true,
    val hideEncryptedWithoutSni: Boolean = false,
    val enableMdns5353: Boolean = true,
    val captureDns: Boolean = true,
    val captureSni: Boolean = true,
    val captureArp: Boolean = true,
    val heuristicSensitivity: Float = 0.65f,
    val burstThreshold: Float = 12f,
    val burstCooldownMs: Long = 15_000L,
    val seismographWindowSeconds: Int = 20
)

data class RollbackEntry(
    val id: String,
    val actionType: String, // ARP_RESTORE, IP_FORWARD_RESTORE, IPTABLES_REMOVE
    val revertCommand: String,
    val applied: Boolean = true
)

class RollbackRegistry(
    private val runRootCommand: (String) -> CommandResult
) {
    private val entries = mutableListOf<RollbackEntry>()
    private val auditLog = mutableListOf<CommandResult>()

    fun recordAndExecute(
        command: String,
        rollbackEntry: RollbackEntry? = null,
        verifyCommand: String? = null
    ): CommandResult {
        val exec = runRootCommand(command)
        val verified = if (exec.exitCode == 0 && verifyCommand != null) {
            runRootCommand(verifyCommand).exitCode == 0
        } else {
            exec.exitCode == 0
        }
        val result = CommandResult(
            command = command,
            exitCode = exec.exitCode,
            verified = verified,
            detail = exec.detail.ifBlank { if (verified) "Doğrulandı" else "Başarısız" }
        )
        auditLog.add(result)

        if (verified && rollbackEntry != null) {
            entries.removeAll { it.id == rollbackEntry.id }
            entries.add(rollbackEntry.copy(applied = true))
        }
        return result
    }

    fun rollbackAll(): List<CommandResult> {
        val results = mutableListOf<CommandResult>()
        val iterator = entries.asReversed().toList()
        for (entry in iterator) {
            val res = runRootCommand(entry.revertCommand)
            val verified = res.exitCode == 0
            val checked = CommandResult(
                command = entry.revertCommand,
                exitCode = res.exitCode,
                verified = verified,
                detail = if (verified) "Geri alındı (${entry.actionType})" else "Geri alma hatası (${entry.actionType})"
            )
            auditLog.add(checked)
            results.add(checked)
            if (verified) {
                entries.removeAll { it.id == entry.id }
            }
        }
        return results
    }

    fun pendingCount(): Int = entries.size
    fun recentLogs(limit: Int = 50): List<CommandResult> = auditLog.takeLast(limit)
}

object PrivacyFormatter {
    fun formatIpv6(address: String, hideIpv6: Boolean): Pair<String, Boolean> {
        val trimmed = address.trim()
        val hasIpv6 = trimmed.contains(':')
        if (!hasIpv6) return trimmed to false
        return if (hideIpv6) {
            "IPv6 gizlendi" to true
        } else {
            trimmed to true
        }
    }
}
