
package com.example.fpsboost

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.provider.Settings
import com.flyfishxu.kadb.Kadb
import com.flyfishxu.kadb.cert.KadbCert
import com.flyfishxu.kadb.cert.KadbPrivateKeyStore
import com.flyfishxu.kadb.mdns.KadbMdnsAndroid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import java.io.File

enum class WirelessDebugState {
    UNSUPPORTED,
    DISCONNECTED,
    WAITING_FOR_PAIRING,
    DISCOVERING,
    PAIRING,
    CONNECTING,
    CONNECTED,
    ERROR
}

class WirelessDebugManager(
    private val activity: Activity
) {

    private val scope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val mdns =
        KadbMdnsAndroid(activity.applicationContext)

    @Volatile
    private var adb: Kadb? = null

    @Volatile
    private var currentState =
        WirelessDebugState.DISCONNECTED

    @Volatile
    private var lastError: String? = null

    private val keyFile =
        File(activity.filesDir, "adb_host_private_key.pem")

    private val keyStore = object : KadbPrivateKeyStore {

        override fun readPrivateKeyPem(): ByteArray? {
            return if (keyFile.exists()) {
                keyFile.readBytes()
            } else {
                null
            }
        }

        override fun writePrivateKeyPemAtomic(
            privateKeyPem: ByteArray
        ) {
            val temporary =
                File(activity.filesDir, "adb_host_private_key.tmp")

            temporary.writeBytes(privateKeyPem)

            if (!temporary.renameTo(keyFile)) {
                temporary.delete()
                throw IllegalStateException(
                    "Could not save ADB identity."
                )
            }
        }

        override fun clear() {
            keyFile.delete()
        }
    }

    init {
        KadbCert.configure(store = keyStore)
    }

    fun isSupported(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    }

    fun getState(): WirelessDebugState {
        if (!isSupported()) {
            return WirelessDebugState.UNSUPPORTED
        }

        return currentState
    }

    fun getStatusMessage(): String {
        return when (getState()) {
            WirelessDebugState.UNSUPPORTED ->
                "Android 11 or newer is required."

            WirelessDebugState.DISCONNECTED ->
                "Not connected."

            WirelessDebugState.WAITING_FOR_PAIRING ->
                "Open the Android pairing dialog."

            WirelessDebugState.DISCOVERING ->
                "Searching for your device..."

            WirelessDebugState.PAIRING ->
                "Pairing with your device..."

            WirelessDebugState.CONNECTING ->
                "Establishing ADB connection..."

            WirelessDebugState.CONNECTED ->
                "ADB connected successfully."

            WirelessDebugState.ERROR ->
                lastError ?: "Unknown connection error."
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

                currentState =
                    WirelessDebugState.WAITING_FOR_PAIRING

                lastError = null
                return true

            } catch (_: ActivityNotFoundException) {
                // Try another settings screen.
            } catch (_: SecurityException) {
                // Try another settings screen.
            }
        }

        setError("Could not open Wireless Debugging settings.")
        return false
    }

    /**
     * Starts mDNS discovery and attempts authorized pairing.
     * The Android pairing dialog must be active.
     */
    fun pairWithCode(
        code: String,
        onStatus: (String) -> Unit,
        onComplete: (Boolean, String) -> Unit
    ) {

        val cleanCode = code.trim()

        if (cleanCode.length != 6 ||
            !cleanCode.all { it in '0'..'9' }
        ) {
            onComplete(false, "Enter a valid six-digit code.")
            return
        }

        if (!isSupported()) {
            onComplete(false, "Android 11 or newer is required.")
            return
        }

        scope.launch {

            try {
                updateStatus(
                    WirelessDebugState.DISCOVERING,
                    "Searching for the pairing service...",
                    onStatus
                )

                // Prepare a persistent ADB host identity.
                KadbCert.ensureReady()

                // Start local network service discovery.
                mdns.start()

                val pairingState =
                    withTimeoutOrNull(30_000L) {
                        mdns.state.first {
                            it.pairDevices.isNotEmpty()
                        }
                    } ?: throw Exception(
                        "Pairing service not found. Open Android's Pair device with pairing code dialog."
                    )

                val pairingDevices =
                    pairingState.pairDevices

                if (pairingDevices.size != 1) {
                    throw Exception(
                        "Multiple pairing devices found. " +
                        "Leave only your intended device's pairing dialog active."
                    )
                }

                val target = pairingDevices.first()

                updateStatus(
                    WirelessDebugState.PAIRING,
                    "Pairing with ${target.host}...",
                    onStatus
                )

                // Perform actual ADB pairing.
                Kadb.pair(
                    host = target.host,
                    port = target.port,
                    pairingCode = cleanCode
                )

                updateStatus(
                    WirelessDebugState.CONNECTING,
                    "Pairing succeeded. Finding the connection service...",
                    onStatus
                )

                // Pairing and connection use different mDNS services.
                val connectionState =
                    withTimeoutOrNull(30_000L) {
                        mdns.state.first { state ->
                            state.connectDevices.any {
                                it.host == target.host
                            }
                        }
                    } ?: throw Exception(
                        "Paired, but the ADB connection service was not found."
                    )

                val connectionDevice =
                    connectionState.connectDevices.firstOrNull {
                        it.host == target.host
                    } ?: throw Exception(
                        "Could not find the matching connection endpoint."
                    )

                val client = Kadb.create(
                    connectionDevice.host,
                    connectionDevice.port
                )

                try {
                    val response =
                        client.shell("echo NeBoostPlus")

                    if (!response.output.contains("NeBoostPlus")) {
                        throw Exception(
                            "ADB connection verification failed."
                        )
                    }

                    adb?.close()
                    adb = client

                } catch (error: Exception) {
                    client.close()
                    throw error
                }

                updateStatus(
                    WirelessDebugState.CONNECTED,
                    "ADB connected successfully.",
                    onStatus
                )

                complete(true, "NeBoostPlus is connected.", onComplete)

            } catch (error: Exception) {

                setError(
                    error.message ?: "ADB pairing failed."
                )

                complete(
                    false,
                    getStatusMessage(),
                    onComplete
                )
            }
        }
    }

    /**
     * Run a command through the established ADB connection.
     * Only use commands intended for your own device.
     */
    fun executeCommand(
        command: String,
        onComplete: (Boolean, String) -> Unit
    ) {
        scope.launch {
            try {
                val client = adb
                    ?: throw Exception("ADB is not connected.")

                val response = client.shell(command)

                withContext(Dispatchers.Main) {
                    onComplete(
                        response.exitCode == 0,
                        response.output
                    )
                }

            } catch (error: Exception) {
                withContext(Dispatchers.Main) {
                    onComplete(
                        false,
                        error.message ?: "Command failed."
                    )
                }
            }
        }
    }

    fun hasConnection(): Boolean {
        return adb?.connectionCheck() == true
    }

    fun disconnect() {
        adb?.close()
        adb = null

        mdns.stop()

        currentState = WirelessDebugState.DISCONNECTED
        lastError = null
    }

    fun close() {
        disconnect()
        mdns.close()
        scope.cancel()
    }

    private fun setError(message: String) {
        lastError = message
        currentState = WirelessDebugState.ERROR
    }

    private suspend fun updateStatus(
        state: WirelessDebugState,
        message: String,
        callback: (String) -> Unit
    ) {
        currentState = state
        lastError = null

        withContext(Dispatchers.Main) {
            callback(message)
        }
    }

    private suspend fun complete(
        success: Boolean,
        message: String,
        callback: (Boolean, String) -> Unit
    ) {
        withContext(Dispatchers.Main) {
            callback(success, message)
        }
    }
}
