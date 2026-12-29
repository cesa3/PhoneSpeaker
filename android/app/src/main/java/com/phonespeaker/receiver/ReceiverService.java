package com.phonespeaker.receiver;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.IBinder;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.UUID;

public class ReceiverService extends Service {
    private static final UUID SERVICE_ID = UUID.fromString("fd0a6b80-5b3e-45bd-a2c7-8cb856a5c1f0");
    private static final int RATE = 24000;
    private static final int MAGIC = 0x50535031;
    static volatile boolean running = false;
    static volatile String status = "Receiver stopped";
    private final Object socketLock = new Object();
    private volatile boolean active;
    private BluetoothServerSocket server;
    private BluetoothSocket client;
    private WifiReceiver wifi;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "STOP".equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (active) return START_NOT_STICKY;
        active = true;
        running = true;
        status = "Starting receiver…";
        boolean wifiMode = intent != null && intent.getBooleanExtra("wifi", false);
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("receiver", "Audio receiver", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, ReceiverService.class).setAction("STOP"), PendingIntent.FLAG_IMMUTABLE);
        startForeground(1, new Notification.Builder(this, "receiver")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("Phone Speaker")
                .setContentText(wifiMode ? "Wi-Fi audio receiver is active" : "Bluetooth audio receiver is active")
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "Stop", stop).build())
                .setOngoing(true).build());
        new Thread(wifiMode ? this::receiveWifi : this::receive, "audio-receiver").start();
        return START_NOT_STICKY;
    }

    private void receive() {
        try {
            BluetoothAdapter adapter = getSystemService(BluetoothManager.class).getAdapter();
            synchronized (socketLock) {
                if (!active) return;
                server = adapter.listenUsingRfcommWithServiceRecord("Phone Speaker", SERVICE_ID);
            }
            while (active) {
                status = "Waiting for Windows…";
                BluetoothServerSocket listener;
                synchronized (socketLock) { listener = server; }
                if (listener == null) break;
                BluetoothSocket connection = listener.accept();
                synchronized (socketLock) {
                    if (!active) { connection.close(); break; }
                    client = connection;
                }
                try {
                    status = "Connected · receiving audio";
                    DataInputStream input = new DataInputStream(connection.getInputStream());
                    if (input.readInt() != MAGIC) throw new IOException("Unsupported stream");
                    play(input);
                } catch (IOException | RuntimeException error) {
                    if (active) status = "Connection ended";
                } finally {
                    synchronized (socketLock) {
                        closeClient();
                    }
                }
            }
        } catch (IOException | RuntimeException error) {
            if (active) {
                status = "Receiver error: " + error.getMessage();
                stopSelf();
            }
        }
    }

    private void receiveWifi() {
        try {
            WifiReceiver receiver;
            synchronized (socketLock) {
                if (!active) return;
                wifi = new WifiReceiver(this);
                receiver = wifi;
            }
            while (active) {
                status = "Waiting over Wi-Fi…\nIP: " + WifiReceiver.addresses(this) + "\nPairing code: " + receiver.code;
                try {
                    DataInputStream input = receiver.accept();
                    status = "Connected over Wi-Fi · receiving audio";
                    play(input);
                } catch (IOException | RuntimeException error) {
                    if (active) {
                        try { Thread.sleep(500); } catch (InterruptedException interrupted) { break; }
                    }
                } finally {
                    receiver.closeClient();
                }
            }
        } catch (IOException | RuntimeException error) {
            if (active) {
                status = "Receiver error: " + error.getMessage();
                stopSelf();
            }
        }
    }

    private void play(DataInputStream input) throws IOException {
        int min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioTrack track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(Math.max(min, RATE * 2 / 10))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
        byte[] frame = new byte[960];
        try {
            track.play();
            while (active) {
                input.readFully(frame);
                int offset = 0;
                while (offset < frame.length && active) {
                    int count = track.write(frame, offset, frame.length - offset, AudioTrack.WRITE_BLOCKING);
                    if (count <= 0) throw new IOException("Audio playback failed");
                    offset += count;
                }
            }
        } finally {
            track.release();
        }
    }

    private void closeClient() {
        if (client != null) {
            try { client.close(); } catch (IOException ignored) {}
            client = null;
        }
    }

    @Override public void onDestroy() {
        active = false;
        synchronized (socketLock) {
            closeClient();
            if (wifi != null) {
                wifi.close();
                wifi = null;
            }
            if (server != null) {
                try { server.close(); } catch (IOException ignored) {}
                server = null;
            }
        }
        running = false;
        if (!status.startsWith("Receiver error:")) status = "Receiver stopped";
        super.onDestroy();
    }
}
