
package com.example.fpsboost

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.provider.Settings
import java.net.InetAddress

data class WirelessDebugDetails(
    val ipAddress: String,
    val pairingPort: Int,
    val connectionPort: Int,
    val pairingCode: String
)

enum class WirelessDebugState {
    UNSUPPORTED,
    DISCONNECTED,
    WAITING_FOR_PAIRING,
    PAIRING_DETAILS_READY,
    CONNECTED,
    ERROR
}

class WirelessDebugManager(
    private val activity: Activity
) {

    private var currentState = WirelessDebugState.DISCONNECTED
    private var lastError: String? = null
    private var savedDetails: WirelessDebugDetails? = null

    fun isSupported(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    }

    fun getState(): WirelessDebugState {
        if (!isSupported()) {
            currentState = WirelessDebugState.UNSUPPORTED
        }
        return currentState
    }

    fun getStatusMessage(): String {
        return when (getState()) {
            WirelessDebugState.UNSUPPORTED ->
                "Wireless debugging requires Android 11 or newer."

            WirelessDebugState.DISCONNECTED ->
                "Not connected. Enable Wireless Debugging in Developer Options."

            WirelessDebugState.WAITING_FOR_PAIRING ->
                "Waiting for pairing details."

            WirelessDebugState.PAIRING_DETAILS_READY ->
                "Pairing details validated. Android authorization is still required."

            WirelessDebugState.CONNECTED ->
                "Connected."

            WirelessDebugState.ERROR ->
                lastError ?: "An unknown error occurred."
        }
    }

    fun openWirelessDebuggingSettings(): Boolean {
        if (!isSupported()) {
            setError("Wireless debugging requires Android 11 or newer.")
            return false
        }

        val intents = listOf(
            Intent("android.settings.WIRELESS_DEBUGGING_SETTINGS"),
            Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        )

        for (intent in intents) {
            try {
                activity.startActivity(intent)
                currentState = WirelessDebugState.WAITING_FOR_PAIRING
                lastError = null
                return true
            } catch (_: ActivityNotFoundException) {
                // Try the next settings screen.
            } catch (_: SecurityException) {
                // Try the next settings screen.
            }
        }

        setError("Could not open Developer Options.")
        return false
    }

    fun validateDetails(
        details: WirelessDebugDetails
    ): String? {

        if (!isSupported()) {
            return "Android 11 or newer is required."
        }

        val address = details.ipAddress.trim()

        if (address.isEmpty()) {
            return "Enter the device IP address."
        }

        if (!isValidIpAddress(address)) {
            return "Enter a valid IPv4 or IPv6 address."
        }

        if (details.pairingPort !in 1..65535) {
            return "Invalid pairing port."
        }

        if (details.connectionPort !in 1..65535) {
            return "Invalid connection port."
        }

        if (details.pairingCode.length != 6 ||
            !details.pairingCode.all { it.isDigit() }
        ) {
            return "Enter the six-digit pairing code."
        }

        if (details.pairingPort == details.connectionPort) {
            return "Pairing and connection ports must be different."
        }

        return null
    }

    fun savePairingDetails(
        details: WirelessDebugDetails
    ): String? {

        val error = validateDetails(details)

        if (error != null) {
            setError(error)
            return error
        }

        savedDetails = details.copy(
            ipAddress = details.ipAddress.trim()
        )

        currentState = WirelessDebugState.PAIRING_DETAILS_READY
        lastError = null

        return null
    }

    fun getSavedDetails(): WirelessDebugDetails? {
        return savedDetails
    }

    fun markConnected() {
        currentState = WirelessDebugState.CONNECTED
        lastError = null
    }

    fun disconnect() {
        savedDetails = null
        currentState = WirelessDebugState.DISCONNECTED
        lastError = null
    }

    fun clearError() {
        lastError = null

        if (currentState == WirelessDebugState.ERROR) {
            currentState = WirelessDebugState.DISCONNECTED
        }
    }

    private fun setError(message: String) {
        lastError = message
        currentState = WirelessDebugState.ERROR
    }

    private fun isValidIpAddress(address: String): Boolean {
        return try {
            val parsed = InetAddress.getByName(address)
            parsed.hostAddress != null
        } catch (_: Exception) {
            false
        }
    }
}

