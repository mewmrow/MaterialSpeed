package dev.materialspeed.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

public final class SpeedService extends Service {
    public static final String ACTION_START = "dev.materialspeed.START";
    public static final String ACTION_STOP  = "dev.materialspeed.STOP";
    public static final String EXTRA_BIND   = "bind";
    public static final String EXTRA_PORT   = "port";
    private static final String CHANNEL_ID  = "materialspeed_server";
    private static final int NOTIF_ID       = 8989;

    private static volatile SpeedHttpServer sharedServer;
    private static volatile String lastError = null;

    public static synchronized SpeedHttpServer getServer(Context ctx) {
        if (sharedServer == null) {
            sharedServer = new SpeedHttpServer(ctx.getApplicationContext().getAssets());
        }
        return sharedServer;
    }

    public static String getLastError() { return lastError; }

    private void promoteForeground(Notification n) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIF_ID, n);
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        SpeedHttpServer srv = getServer(this);

        if (ACTION_STOP.equals(action)) {
            try { srv.stop(); } catch (Throwable ignored) {}
            lastError = null;
            try { stopForeground(STOP_FOREGROUND_REMOVE); } catch (Throwable ignored) {}
            stopSelf();
            return START_NOT_STICKY;
        }

        String bind = (intent != null && intent.hasExtra(EXTRA_BIND)) ? intent.getStringExtra(EXTRA_BIND) : "0.0.0.0";
        if (bind == null || bind.trim().isEmpty()) bind = "0.0.0.0";
        int port = intent != null ? intent.getIntExtra(EXTRA_PORT, 8989) : 8989;
        if (port < 1 || port > 65535) port = 8989;

        // Always call startForeground() FIRST so Android never throws ForegroundServiceDidNotStartInTimeException
        promoteForeground(buildNotification("Starting on " + bind + ":" + port));

        try {
            try {
                srv.start(bind, port);
            } catch (Exception firstErr) {
                // If a previously saved specific IP is no longer valid on this network, fall back to 0.0.0.0
                if (!"0.0.0.0".equals(bind)) {
                    srv.start("0.0.0.0", port);
                } else {
                    throw firstErr;
                }
            }
            lastError = null;
            promoteForeground(buildNotification("Listening on " + srv.getBindIp() + ":" + srv.getPort()));
        } catch (Throwable e) {
            lastError = e.getMessage() != null ? e.getMessage() : "Failed to start server";
            try { stopForeground(STOP_FOREGROUND_REMOVE); } catch (Throwable ignored) {}
            stopSelf();
        }
        return START_STICKY;
    }

    private Notification buildNotification(String text) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "MaterialSpeed Server", NotificationManager.IMPORTANCE_LOW);
                ch.setSound(null, null);
                nm.createNotificationChannel(ch);
            }
        } catch (Throwable ignored) {}

        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int piFlags = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT : PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent pi = PendingIntent.getActivity(this, 0, openIntent, piFlags);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(this, CHANNEL_ID)
            : new Notification.Builder(this);
        return b.setContentTitle("MaterialSpeed")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentIntent(pi)
            .setOngoing(true)
            .build();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
