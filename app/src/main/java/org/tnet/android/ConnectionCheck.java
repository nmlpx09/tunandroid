// SPDX-License-Identifier: GPL-2.0
package org.tnet.android;

import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.SystemClock;
import java.io.IOException;
import java.io.InputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Set;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/** Checks real traffic through the newly established VPN, never the default route. */
final class ConnectionCheck implements AutoCloseable {
    private boolean closed;
    private Socket tcp;
    private DatagramSocket dns;

    private synchronized boolean cancelled() { return closed; }
    private synchronized void track(Socket socket) throws IOException {
        if (closed) { socket.close(); throw new IOException("Cancelled"); }
        tcp = socket;
    }
    private synchronized void track(DatagramSocket socket) throws IOException {
        if (closed) { socket.close(); throw new IOException("Cancelled"); }
        dns = socket;
    }
    @Override public synchronized void close() {
        closed = true;
        if (dns != null) dns.close();
        if (tcp != null) try { tcp.close(); } catch (IOException ignored) { }
    }

    @SuppressWarnings("deprecation")
    boolean check(ConnectivityManager manager, TunnelConfig config, Set<Network> previous)
            throws InterruptedException {
        long deadline = SystemClock.elapsedRealtime() + 3500;
        Network network = null;
        while (!cancelled() && SystemClock.elapsedRealtime() < deadline) {
            for (Network candidate : manager.getAllNetworks()) {
                if (previous.contains(candidate)) continue;
                if (matches(manager, candidate, config.address)) { network = candidate; break; }
            }
            if (network != null) break;
            Thread.sleep(100);
        }
        if (network == null || cancelled()) return false;
        try {
            if (!checkDns(network, config)) return false;
            if (!checkHttps(network, config)) return false;
            return !cancelled() && matches(manager, network, config.address);
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static boolean matches(ConnectivityManager manager, Network network, String address) {
        NetworkCapabilities caps = manager.getNetworkCapabilities(network);
        LinkProperties links = manager.getLinkProperties(network);
        if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) || links == null) return false;
        for (LinkAddress link : links.getLinkAddresses())
            if (address.equals(link.getAddress().getHostAddress())) return true;
        return false;
    }

    private boolean checkDns(Network network, TunnelConfig config) throws IOException {
        byte[] query = {0, 0, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0,
                7, 'e', 'x', 'a', 'm', 'p', 'l', 'e', 3, 'c', 'o', 'm', 0, 0, 1, 0, 1};
        int id = new SecureRandom().nextInt(65536);
        query[0] = (byte) (id >>> 8); query[1] = (byte) id;
        try (DatagramSocket socket = new DatagramSocket()) {
            track(socket);
            network.bindSocket(socket);
            socket.connect(InetAddress.getByName(config.dns), 53);
            if (!config.address.equals(socket.getLocalAddress().getHostAddress())) return false;
            socket.send(new DatagramPacket(query, query.length));
            long deadline = SystemClock.elapsedRealtime() + 2500;
            while (!cancelled()) {
                long left = deadline - SystemClock.elapsedRealtime();
                if (left <= 0) return false;
                socket.setSoTimeout((int) left);
                DatagramPacket reply = new DatagramPacket(new byte[512], 512);
                socket.receive(reply);
                byte[] data = reply.getData();
                if (reply.getLength() >= 12 && data[0] == query[0] && data[1] == query[1]
                        && (data[2] & 0x80) != 0 && (data[3] & 0x0f) == 0) return true;
            }
            return false;
        }
    }

    private boolean checkHttps(Network network, TunnelConfig config) throws IOException {
        try (Socket socket = new Socket()) {
            track(socket);
            network.bindSocket(socket);
            socket.connect(new InetSocketAddress("1.1.1.1", 443), 3000);
            if (!config.address.equals(socket.getLocalAddress().getHostAddress())) return false;
            try (SSLSocket tls = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                    .createSocket(socket, "one.one.one.one", 443, true)) {
                tls.setSoTimeout(4000);
                SSLParameters parameters = tls.getSSLParameters();
                parameters.setEndpointIdentificationAlgorithm("HTTPS");
                tls.setSSLParameters(parameters);
                tls.startHandshake();
                tls.getOutputStream().write(("GET /cdn-cgi/trace HTTP/1.1\r\n"
                        + "Host: one.one.one.one\r\nConnection: close\r\n\r\n")
                        .getBytes(StandardCharsets.US_ASCII));
                InputStream input = tls.getInputStream();
                StringBuilder status = new StringBuilder();
                for (int i = 0; i < 128; i++) {
                    int next = input.read();
                    if (next < 0) return false;
                    if (next == '\n') return status.toString().startsWith("HTTP/1.1 200 ");
                    if (next != '\r') status.append((char) next);
                }
                return false;
            }
        }
    }
}
