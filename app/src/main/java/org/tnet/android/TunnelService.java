// SPDX-License-Identifier: GPL-2.0
package org.tnet.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.VpnService;
import android.net.ConnectivityManager;
import android.net.Network;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.util.concurrent.atomic.AtomicReference;

public final class TunnelService extends VpnService {
    public static final String CONNECT = "org.tnet.android.CONNECT";
    public static final String DISCONNECT = "org.tnet.android.DISCONNECT";
    public static volatile boolean active, stopping, searching, verified;
    public static volatile int attempt;
    public static volatile String status = "Disconnected";
    public static volatile long sent, received, lastReceived;
    private final Handler main = new Handler(Looper.getMainLooper());
    private ConnectionRun connection;
    private Session session;
    private static volatile long lifecycle;
    private long generation;
    private boolean destroyed;

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && DISCONNECT.equals(intent.getAction())) {
            disconnect();
            return START_NOT_STICKY;
        }
        if (intent == null || !CONNECT.equals(intent.getAction())) {
            if (connection == null) stopSelf();
            return START_NOT_STICKY;
        }
        if (connection != null) return START_NOT_STICKY;
        TunnelConfig config;
        try {
            config = new TunnelConfig(intent.getStringExtra("server"), intent.getStringExtra("port"),
                    intent.getStringExtra("address"), intent.getStringExtra("dns"), intent.getStringExtra("mtu"),
                    intent.getStringExtra("key"));
        } catch (RuntimeException e) {
            status = "Invalid settings: " + e.getMessage();
            if (connection == null) stopSelf();
            return START_NOT_STICKY;
        }
        begin(config);
        return START_NOT_STICKY;
    }

    private void begin(TunnelConfig config) {
        generation = ++lifecycle;
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("tunnel", "VPN connection", NotificationManager.IMPORTANCE_LOW));
        Notification notification = new Notification.Builder(this, "tunnel")
                .setSmallIcon(org.tnet.android.R.drawable.ic_tunnel)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(getString(R.string.vpn_notification_text))
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Disconnect",
                        PendingIntent.getService(this, 1, new Intent(this, TunnelService.class).setAction(DISCONNECT), PendingIntent.FLAG_IMMUTABLE)).build())
                .build();
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(1, notification);
        active = true;
        stopping = false;
        searching = true;
        verified = false;
        attempt = 0;
        sent = received = lastReceived = 0;
        status = "Preparing connection…";
        connection = new ConnectionRun(config);
        new Thread(connection::run, "tnet-connection").start();
    }

    private void disconnect() {
        if (connection != null) {
            stopping = true;
            status = "Stopping tunnel…";
            connection.cancel();
        } else finishDisconnected("Disconnected");
    }

    private void finishDisconnected(String message) {
        active = stopping = searching = verified = false;
        status = message;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public void onRevoke() { main.post(this::disconnect); }
    @Override public void onDestroy() {
        destroyed = true;
        if (connection != null) connection.cancel();
        if (session != null) {
            stopping = true;
            session.cancel();
            status = "Stopping tunnel…";
        }
        super.onDestroy();
    }

    private final class ConnectionRun {
        final TunnelConfig config;
        volatile boolean running = true;
        private Session current;
        private Thread worker;
        private ConnectionCheck check;
        ConnectionRun(TunnelConfig config) { this.config = config; }

        synchronized void cancel() {
            running = false;
            if (check != null) check.close();
            if (current != null) current.cancel();
        }

        private synchronized boolean startSession() {
            if (!running) return false;
            current = new Session(config);
            session = current;
            worker = new Thread(current::run, "tnet-session");
            worker.start();
            return true;
        }

        @SuppressWarnings("deprecation")
        private boolean tryAttempt(int number) throws InterruptedException {
            if (!running) return false;
            attempt = number;
            sent = received = lastReceived = 0;
            status = "Finding connection · attempt " + number + "/" + ConnectionSearch.MAX_ATTEMPTS;
            ConnectivityManager manager = getSystemService(ConnectivityManager.class);
            Set<Network> previous = new HashSet<>(Arrays.asList(manager.getAllNetworks()));
            if (!startSession()) return false;
            boolean success = false;
            try {
                if (!current.ready.await(4, TimeUnit.SECONDS) || !current.running || !running) return false;
                synchronized (this) {
                    if (!running) return false;
                    check = new ConnectionCheck();
                }
                success = check.check(manager, config, previous) && current.running && running;
                return success;
            } finally {
                synchronized (this) {
                    if (check != null) check.close();
                    check = null;
                    if (!success) current.cancel();
                }
                if (!success) worker.join();
            }
        }

        void run() {
            String result = "Disconnected";
            try {
                ConnectionSearch.Result found = ConnectionSearch.run(this::tryAttempt, () -> !running);
                if (found == ConnectionSearch.Result.EXHAUSTED) {
                    result = "No connection after " + ConnectionSearch.MAX_ATTEMPTS + " attempts. Tap Connect to try again.";
                    return;
                }
                if (found != ConnectionSearch.Result.CONNECTED || !running) return;
                synchronized (this) {
                    if (!running) return;
                    verified = true;
                    searching = false;
                    status = "Connected · Internet verified";
                }
                worker.join();
                Exception error = current.failure.get();
                if (running && error != null) result = "Tunnel failed: " + error.getMessage();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException e) {
                result = "Connection search failed";
            } finally {
                cancel();
                if (worker != null) {
                    boolean interrupted = Thread.interrupted();
                    while (worker.isAlive()) {
                        try { worker.join(); } catch (InterruptedException e) { interrupted = true; }
                    }
                    if (interrupted) Thread.currentThread().interrupt();
                }
                final String message = result;
                main.post(() -> {
                    if (connection != this) return;
                    connection = null;
                    session = null;
                    if (generation != lifecycle) return;
                    if (destroyed) {
                        active = stopping = searching = verified = false;
                        status = "Disconnected";
                    } else finishDisconnected(message);
                });
            }
        }
    }

    private final class Session {
        final TunnelConfig config;
        final AtomicReference<Exception> failure = new AtomicReference<>();
        volatile boolean running = true;
        final CountDownLatch ready = new CountDownLatch(1);
        DatagramSocket socket;
        ParcelFileDescriptor tun;
        Session(TunnelConfig config) { this.config = config; }
        synchronized void cancel() {
            running = false;
            if (socket != null) socket.close();
        }
        void fail(Exception e) {
            if (running) failure.compareAndSet(null, e);
            cancel();
        }
        void run() {
            Thread tx = null, rx = null;
            try {
                synchronized (this) {
                    if (!running) return;
                    socket = new DatagramSocket(null);
                    if (!protect(socket)) throw new IOException("Cannot protect tunnel socket");
                    socket.bind(new InetSocketAddress(0));
                    socket.connect(InetAddress.getByName(config.server), config.port);
                    socket.setSoTimeout(500);
                }
                synchronized (this) {
                    if (!running) return;
                    tun = new Builder().setSession(getString(R.string.app_name))
                            .setMtu(config.mtu).addAddress(config.address, 32)
                            .addRoute("0.0.0.0", 0).addDnsServer(config.dns)
                            // IPv6 is blocked by VpnService when no IPv6 family is configured.
                            .setBlocking(false)
                            .setConfigureIntent(PendingIntent.getActivity(TunnelService.this, 0,
                                    new Intent(TunnelService.this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
                            .establish();
                    if (tun == null) throw new IOException("VPN permission was revoked");
                }
                if (!searching) status = "Tunnel active · waiting for server traffic";
                tx = new Thread(this::sendPackets, "tnet-send");
                rx = new Thread(this::receivePackets, "tnet-receive");
                tx.start();
                rx.start();
                ready.countDown();
                tx.join();
                rx.join();
            } catch (Exception e) {
                fail(e);
            } finally {
                cancel();
                // Poll/receive timeouts let both workers exit before the descriptor is closed.
                join(tx);
                join(rx);
                if (tun != null) try { tun.close(); } catch (IOException ignored) {}
                ready.countDown();
            }
        }
        void join(Thread thread) {
            if (thread == null) return;
            boolean interrupted = false;
            while (thread.isAlive()) {
                try { thread.join(); } catch (InterruptedException e) { interrupted = true; }
            }
            if (interrupted) Thread.currentThread().interrupt();
        }
        void sendPackets() {
            try {
                byte[] data = new byte[65535];
                PacketCodec codec = new PacketCodec(config.key, config.mtu);
                StructPollfd poll = new StructPollfd();
                poll.fd = tun.getFileDescriptor();
                poll.events = (short) OsConstants.POLLIN;
                while (running) {
                    if (Os.poll(new StructPollfd[]{poll}, 250) == 0) continue;
                    if (!running) break;
                    if ((poll.revents & (OsConstants.POLLERR | OsConstants.POLLHUP | OsConstants.POLLNVAL)) != 0)
                        throw new IOException("VPN interface closed");
                    int length;
                    try { length = Os.read(poll.fd, data, 0, data.length); }
                    catch (ErrnoException e) { if (e.errno == OsConstants.EAGAIN) continue; throw e; }
                    if (length <= 0) throw new IOException("VPN interface ended");
                    if (!PacketCodec.isIpv4(data, length) || length > config.mtu) continue;
                    int encryptedLength = codec.encode(data, length);
                    socket.send(new DatagramPacket(data, encryptedLength));
                    sent += length;
                }
            } catch (Exception e) { fail(e); }
        }
        void receivePackets() {
            try {
                byte[] data = new byte[65535];
                PacketCodec codec = new PacketCodec(config.key, config.mtu);
                DatagramPacket packet = new DatagramPacket(data, data.length);
                while (running) {
                    packet.setLength(data.length);
                    try { socket.receive(packet); } catch (SocketTimeoutException ignored) { continue; }
                    int length;
                    try { length = codec.decode(data, packet.getLength()); }
                    catch (IllegalArgumentException ignored) { continue; }
                    if (length > config.mtu || !PacketCodec.isIpv4(data, length) || !PacketCodec.addressedTo(data, config.address)) continue;
                    try {
                        int written = Os.write(tun.getFileDescriptor(), data, 0, length);
                        if (written != length) throw new IOException("Incomplete TUN packet write");
                    } catch (ErrnoException e) {
                        if (e.errno == OsConstants.EAGAIN) continue;
                        throw e;
                    }
                    received += length;
                    lastReceived = android.os.SystemClock.elapsedRealtime();
                    if (running && !destroyed && !stopping && !searching && !verified)
                        status = "Tunnel active · receiving server traffic";
                }
            } catch (Exception e) { fail(e); }
        }
    }
}
