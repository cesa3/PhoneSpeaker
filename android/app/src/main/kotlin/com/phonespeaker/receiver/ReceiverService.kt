package com.phonespeaker.receiver

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.IBinder
import java.io.DataInputStream
import java.io.IOException
import java.util.UUID
import kotlin.concurrent.thread

class ReceiverService : Service() {
    companion object {
        private val SERVICE_ID = UUID.fromString("fd0a6b80-5b3e-45bd-a2c7-8cb856a5c1f0")
        private const val RATE = 24000
        private const val MAGIC = 0x50535031

        @Volatile
        var running = false
            private set

        @Volatile
        var status = "Receiver stopped"
    }

    private val socketLock = Any()
    @Volatile
    private var active = false
    private var server: BluetoothServerSocket? = null
    private var client: BluetoothSocket? = null
    private var wifi: WifiReceiver? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") {
            stopSelf()
            return START_NOT_STICKY
        }
        if (active) return START_NOT_STICKY

        active = true
        running = true
        status = "Starting receiver…"
        val wifiMode = intent?.getBooleanExtra("wifi", false) == true
        val manager = checkNotNull(getSystemService(NotificationManager::class.java))
        manager.createNotificationChannel(
            NotificationChannel("receiver", "Audio receiver", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ReceiverService::class.java).setAction("STOP"), PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, "receiver")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Phone Speaker")
            .setContentText(if (wifiMode) "Wi-Fi audio receiver is active" else "Bluetooth audio receiver is active")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .setOngoing(true)
            .build()
        startForeground(1, notification)
        thread(name = "audio-receiver") {
            if (wifiMode) receiveWifi() else receiveBluetooth()
        }
        return START_NOT_STICKY
    }

    private fun receiveBluetooth() {
        try {
            val adapter = getSystemService(BluetoothManager::class.java)?.adapter
                ?: throw IOException("Bluetooth unavailable")
            if (Build.VERSION.SDK_INT >= 31 &&
                checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
            ) {
                throw IOException("Bluetooth permission is required")
            }
            val listener = synchronized(socketLock) {
                if (!active) return
                adapter.listenUsingRfcommWithServiceRecord("Phone Speaker", SERVICE_ID)
                    .also { server = it }
            }
            while (active) {
                status = "Waiting for Windows…"
                val connection = listener.accept()
                synchronized(socketLock) {
                    if (!active) {
                        connection.close()
                        return
                    }
                    client = connection
                }
                try {
                    status = "Connected · receiving audio"
                    val input = DataInputStream(connection.inputStream)
                    if (input.readInt() != MAGIC) throw IOException("Unsupported stream")
                    play(input)
                } catch (_: IOException) {
                    if (active) status = "Connection ended"
                } catch (_: RuntimeException) {
                    if (active) status = "Connection ended"
                } finally {
                    synchronized(socketLock) { closeClient() }
                }
            }
        } catch (error: IOException) {
            receiverError(error)
        } catch (error: RuntimeException) {
            receiverError(error)
        }
    }

    private fun receiveWifi() {
        try {
            val receiver = synchronized(socketLock) {
                if (!active) return
                WifiReceiver(this).also { wifi = it }
            }
            while (active) {
                status = "Waiting over Wi-Fi…\nIP: ${WifiReceiver.addresses(this)}\nPairing code: ${receiver.code}"
                try {
                    val input = receiver.accept()
                    status = "Connected over Wi-Fi · receiving audio"
                    play(input)
                } catch (_: IOException) {
                    if (active) Thread.sleep(500)
                } catch (_: RuntimeException) {
                    if (active) Thread.sleep(500)
                } finally {
                    receiver.closeClient()
                }
            }
        } catch (error: IOException) {
            receiverError(error)
        } catch (error: RuntimeException) {
            receiverError(error)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun receiverError(error: Exception) {
        if (active) {
            status = "Receiver error: ${error.message}"
            stopSelf()
        }
    }

    private fun play(input: DataInputStream) {
        val minBuffer = AudioTrack.getMinBufferSize(
            RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
            )
            .setAudioFormat(
                AudioFormat.Builder().setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
            )
            .setBufferSizeInBytes(maxOf(minBuffer, RATE * 2 / 10))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        val frame = ByteArray(960)
        try {
            track.play()
            while (active) {
                input.readFully(frame)
                var offset = 0
                while (offset < frame.size && active) {
                    val count = track.write(frame, offset, frame.size - offset, AudioTrack.WRITE_BLOCKING)
                    if (count <= 0) throw IOException("Audio playback failed")
                    offset += count
                }
            }
        } finally {
            track.release()
        }
    }

    private fun closeClient() {
        try {
            client?.close()
        } catch (_: IOException) {
        } finally {
            client = null
        }
    }

    override fun onDestroy() {
        active = false
        synchronized(socketLock) {
            closeClient()
            wifi?.close()
            wifi = null
            try {
                server?.close()
            } catch (_: IOException) {
            } finally {
                server = null
            }
        }
        running = false
        if (!status.startsWith("Receiver error:")) status = "Receiver stopped"
        super.onDestroy()
    }
}
