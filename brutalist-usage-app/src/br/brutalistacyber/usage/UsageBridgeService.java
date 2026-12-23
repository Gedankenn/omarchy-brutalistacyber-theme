package br.brutalistacyber.usage;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

public class UsageBridgeService extends Service {
    public static final int PORT = 18765;
    private static final String CHANNEL_ID = "brutalist_usage_bridge";
    private static final int NOTIF_ID = 18765;

    private static volatile boolean running = false;
    private volatile ServerSocket serverSocket;
    private Thread serverThread;

    private volatile byte[] cachedBody = null;
    private volatile long cachedAtMs = 0L;

    public static boolean isRunning() {
        return running;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForegroundNotification();
        startServerIfNeeded();
        return START_STICKY;
    }

    private void startForegroundNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID,
                    "Ponte local de tempo de uso",
                    NotificationManager.IMPORTANCE_MIN);
            ch.setShowBadge(false);
            ch.setSound(null, null);
            ch.enableVibration(false);
            nm.createNotificationChannel(ch);
        }

        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder nb = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        Notification notif = nb
                .setContentTitle("BrutalistUsage ativo")
                .setContentText("Telemetria local 127.0.0.1:" + PORT + " para o omalauncher")
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, notif);
        }
    }

    private synchronized void startServerIfNeeded() {
        if (running && serverThread != null && serverThread.isAlive()) {
            return;
        }
        running = true;
        serverThread = new Thread(new Runnable() {
            @Override
            public void run() {
                runServerLoop();
            }
        }, "UsageBridgeHTTP");
        serverThread.setDaemon(true);
        serverThread.start();
    }

    private void runServerLoop() {
        try {
            ServerSocket ss = new ServerSocket(PORT, 8, InetAddress.getByName("127.0.0.1"));
            ss.setReuseAddress(true);
            serverSocket = ss;
            while (running && !ss.isClosed()) {
                try {
                    Socket sock = ss.accept();
                    handleClient(sock);
                } catch (Exception ignored) {
                    if (!running) break;
                }
            }
        } catch (Exception ignored) {
        } finally {
            running = false;
        }
    }

    private void handleClient(Socket sock) {
        try {
            sock.setSoTimeout(3000);
            BufferedReader br = new BufferedReader(
                    new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
            String reqLine = br.readLine();
            String path = "/usage.json";
            if (reqLine != null) {
                String[] parts = reqLine.split(" ");
                if (parts.length >= 2) {
                    path = parts[1];
                }
            }
            byte[] body;
            if (path.startsWith("/health")) {
                String ok = "{\"ok\":true,\"granted\":" + UsageCollector.hasUsagePermission(this) + "}";
                body = ok.getBytes(StandardCharsets.UTF_8);
            } else {
                boolean force = path.contains("fresh=1");
                long now = System.currentTimeMillis();
                if (force || cachedBody == null || (now - cachedAtMs) > 10000L) {
                    cachedBody = UsageCollector.collect(this).toString().getBytes(StandardCharsets.UTF_8);
                    cachedAtMs = now;
                }
                body = cachedBody;
            }

            OutputStream out = sock.getOutputStream();
            String headers = "HTTP/1.1 200 OK\r\n"
                    + "Content-Type: application/json; charset=utf-8\r\n"
                    + "Cache-Control: no-store\r\n"
                    + "Content-Length: " + body.length + "\r\n"
                    + "Connection: close\r\n\r\n";
            out.write(headers.getBytes(StandardCharsets.US_ASCII));
            out.write(body);
            out.flush();
        } catch (Exception ignored) {
        } finally {
            try {
                sock.close();
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        ServerSocket ss = serverSocket;
        if (ss != null) {
            try {
                ss.close();
            } catch (Exception ignored) {
            }
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
