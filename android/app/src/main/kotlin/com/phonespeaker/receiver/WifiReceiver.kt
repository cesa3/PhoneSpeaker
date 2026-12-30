package com.phonespeaker.receiver

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.Locale
import kotlin.concurrent.thread

internal class WifiReceiver(context: Context) : Closeable {
    companion object {
        private const val AUDIO_PORT = 45879
        private const val DISCOVERY_PORT = 45880
        private const val DISCOVERY = "PHONE_SPEAKER_DISCOVER_1"
        private const val RESPONSE = "PHONE_SPEAKER_HERE_1 "
        private const val MAGIC = 0x50535032

        @Suppress("DEPRECATION")
        fun addresses(context: Context): String {
            val manager = context.getSystemService(ConnectivityManager::class.java)
                ?: return "Connect to Wi-Fi"
            val addresses = manager.allNetworks
                .filter { manager.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
                .flatMap { manager.getLinkProperties(it)?.linkAddresses.orEmpty() }
                .mapNotNull { (it.address as? Inet4Address)?.hostAddress }

            return addresses.joinToString(", ").ifEmpty { "Connect to Wi-Fi" }
        }
    }

    val code: String = String.format(Locale.US, "%06d", SecureRandom().nextInt(1000000))
    private val server = ServerSocket()
    private var discovery: DatagramSocket? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var client: Socket? = null

    @Volatile
    private var closed = false

    init {
        try {
            server.reuseAddress = true
            server.bind(InetSocketAddress(AUDIO_PORT))
        } catch (error: IOException) {
            server.close()
            throw error
        }

        try {
            multicastLock = context.applicationContext.getSystemService(WifiManager::class.java)
                ?.createMulticastLock("phone-speaker-discovery")
                ?.apply { acquire() }
            val socket = DatagramSocket(DISCOVERY_PORT)
            discovery = socket
            thread(name = "wifi-discovery") { announce(socket) }
        } catch (_: IOException) {
            // Manual IP connection is still available.
        } catch (_: RuntimeException) {
            // Manual IP connection is still available.
        }
    }

    private fun announce(socket: DatagramSocket) {
        val buffer = ByteArray(128)
        val answer = (RESPONSE + Build.MODEL).toByteArray(Charsets.UTF_8)
        try {
            while (!closed) {
                val request = DatagramPacket(buffer, buffer.size)
                socket.receive(request)
                val message = String(request.data, 0, request.length, Charsets.US_ASCII)
                if (message == DISCOVERY) {
                    socket.send(DatagramPacket(answer, answer.size, request.address, request.port))
                }
            }
        } catch (_: IOException) {
            // Discovery is optional; the TCP listener is independent.
        }
    }

    fun accept(): DataInputStream {
        val connection = server.accept()
        synchronized(this) {
            if (closed) {
                connection.close()
                throw IOException("Receiver stopped")
            }
            client = connection
        }

        try {
            connection.tcpNoDelay = true
            connection.soTimeout = 5000
            val input = DataInputStream(connection.inputStream)
            val suppliedCode = ByteArray(6)
            if (input.readInt() != MAGIC) throw IOException("Invalid protocol")
            input.readFully(suppliedCode)
            if (code != suppliedCode.toString(Charsets.US_ASCII)) {
                connection.outputStream.write(0)
                throw IOException("Incorrect pairing code")
            }
            connection.outputStream.write(1)
            connection.soTimeout = 0
            return input
        } catch (error: IOException) {
            closeClient()
            throw error
        }
    }

    @Synchronized
    fun closeClient() {
        try {
            client?.close()
        } catch (_: IOException) {
        } finally {
            client = null
        }
    }

    @Synchronized
    override fun close() {
        closed = true
        closeClient()
        try {
            server.close()
        } catch (_: IOException) {
        }
        discovery?.close()
        multicastLock?.let { if (it.isHeld) it.release() }
    }
}
