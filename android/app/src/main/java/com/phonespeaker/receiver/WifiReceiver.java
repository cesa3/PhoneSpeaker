package com.phonespeaker.receiver;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.os.Build;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Locale;

final class WifiReceiver implements Closeable {
    private static final int AUDIO_PORT = 45879;
    private static final int DISCOVERY_PORT = 45880;
    private static final String DISCOVERY = "PHONE_SPEAKER_DISCOVER_1";
    private static final String RESPONSE = "PHONE_SPEAKER_HERE_1 ";
    private static final int MAGIC = 0x50535032;
    final String code = String.format(Locale.US, "%06d", new SecureRandom().nextInt(1000000));
    private final ServerSocket server;
    private DatagramSocket discovery;
    private WifiManager.MulticastLock multicastLock;
    private Socket client;
    private volatile boolean closed;

    WifiReceiver(Context context) throws IOException {
        server = new ServerSocket();
        try {
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress(AUDIO_PORT));
        } catch (IOException error) {
            server.close();
            throw error;
        }
        try {
            WifiManager manager = context.getApplicationContext().getSystemService(WifiManager.class);
            if (manager != null) {
                multicastLock = manager.createMulticastLock("phone-speaker-discovery");
                multicastLock.acquire();
            }
            discovery = new DatagramSocket(DISCOVERY_PORT);
            new Thread(this::announce, "wifi-discovery").start();
        } catch (IOException | RuntimeException ignored) {
            // Manual IP connection is still available.
        }
    }

    private void announce() {
        byte[] buffer = new byte[128];
        byte[] answer = (RESPONSE + Build.MODEL).getBytes(StandardCharsets.UTF_8);
        try {
            while (!closed) {
                DatagramPacket request = new DatagramPacket(buffer, buffer.length);
                discovery.receive(request);
                String message = new String(request.getData(), 0, request.getLength(), StandardCharsets.US_ASCII);
                if (DISCOVERY.equals(message)) {
                    discovery.send(new DatagramPacket(answer, answer.length, request.getAddress(), request.getPort()));
                }
            }
        } catch (IOException ignored) {
            // Discovery is optional; the TCP listener is independent.
        }
    }

    static String addresses(Context context) {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        ArrayList<String> addresses = new ArrayList<>();
        for (Network network : manager.getAllNetworks()) {
            NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
            if (capabilities == null || !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue;
            LinkProperties properties = manager.getLinkProperties(network);
            if (properties == null) continue;
            for (LinkAddress address : properties.getLinkAddresses()) {
                if (address.getAddress() instanceof Inet4Address) addresses.add(address.getAddress().getHostAddress());
            }
        }
        return addresses.isEmpty() ? "Connect to Wi-Fi" : String.join(", ", addresses);
    }

    DataInputStream accept() throws IOException {
        Socket connection = server.accept();
        synchronized (this) {
            if (closed) {
                connection.close();
                throw new IOException("Receiver stopped");
            }
            client = connection;
        }
        try {
            connection.setTcpNoDelay(true);
            connection.setSoTimeout(5000);
            DataInputStream input = new DataInputStream(connection.getInputStream());
            byte[] suppliedCode = new byte[6];
            if (input.readInt() != MAGIC) throw new IOException("Invalid protocol");
            input.readFully(suppliedCode);
            if (!code.equals(new String(suppliedCode, StandardCharsets.US_ASCII))) {
                connection.getOutputStream().write(0);
                throw new IOException("Incorrect pairing code");
            }
            connection.getOutputStream().write(1);
            connection.setSoTimeout(0);
            return input;
        } catch (IOException error) {
            closeClient();
            throw error;
        }
    }

    synchronized void closeClient() {
        if (client != null) {
            try { client.close(); } catch (IOException ignored) {}
            client = null;
        }
    }

    @Override public synchronized void close() {
        closed = true;
        closeClient();
        try { server.close(); } catch (IOException ignored) {}
        if (discovery != null) discovery.close();
        if (multicastLock != null && multicastLock.isHeld()) multicastLock.release();
    }
}
