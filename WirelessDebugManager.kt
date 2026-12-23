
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
                "Wireless Debugging requires Android 11 or newer."

            WirelessDebugState.DISCONNECTED ->
                "Not connected. Enable Wireless Debugging in Developer Options."

            WirelessDebugState.WAITING_FOR_PAIRING ->
                "Waiting for pairing information."

            WirelessDebugState.PAIRING_DETAILS_READY ->
                "Pairing information validated. Device authorization is still required."

            WirelessDebugState.CONNECTED ->
                "Connected."

            WirelessDebugState.ERROR ->
                lastError ?: "An unknown error occurred."
        }
    }

    fun openWirelessDebuggingSettings(): Boolean {
        if (!isSupported()) {
            setError("Android 11 or newer is required.")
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

        setError("Could not open Wireless Debugging settings.")
        return false
    }

    /**
     * Stores the connection information internally.
     * The UI does not need to display the IP or ports.
     */
    fun savePairingDetails(
        details: WirelessDebugDetails
    ): String? {

        val error = validateDetails(details)

        if (error != null) {
            setError(error)
            return error
        }

        savedDetails = details.copy(
            ipAddress = details.ipAddress.trim(),
            pairingCode = details.pairingCode.trim()
        )

        currentState = WirelessDebugState.PAIRING_DETAILS_READY
        lastError = null

        return null
    }

    /**
     * Accepts the six-digit code from the simplified UI.
     * Connection details must already have been obtained separately.
     */
    fun submitPairingCode(code: String): String? {
        val details = savedDetails
            ?: return "Connection details are not available yet."

        val cleanCode = code.trim()

        if (cleanCode.length != 6 ||
            !cleanCode.all { it in '0'..'9' }
        ) {
            return "Enter a valid six-digit pairing code."
        }

        savedDetails = details.copy(
            pairingCode = cleanCode
        )

        currentState = WirelessDebugState.PAIRING_DETAILS_READY

        return null
    }

    fun validateDetails(
        details: WirelessDebugDetails
    ): String? {

        if (!isSupported()) {
            return "Android 11 or newer is required."
        }

        val address = details.ipAddress.trim()

        if (address.isEmpty()) {
            return "Connection address is missing."
        }

        if (!isValidIpAddress(address)) {
            return "Connection address is invalid."
        }

        if (details.pairingPort !in 1..65535) {
            return "Pairing port is invalid."
        }

        if (details.connectionPort !in 1..65535) {
            return "Connection port is invalid."
        }

        if (details.pairingPort == details.connectionPort) {
            return "Pairing and connection ports must be different."
        }

        if (details.pairingCode.length != 6 ||
            !details.pairingCode.all { it in '0'..'9' }
        ) {
            return "Enter a valid six-digit pairing code."
        }

        return null
    }

    fun getSavedDetails(): WirelessDebugDetails? {
        return savedDetails
    }

    fun hasConnectionDetails(): Boolean {
        return savedDetails != null
    }

    /**
     * Call this only after a real ADB connection succeeds.
     */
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
