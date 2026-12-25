package dev.materialhost.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

public final class HostService extends Service {
    public static final String ACTION_START = "dev.materialhost.START";
    public static final String ACTION_STOP = "dev.materialhost.STOP";
    public static final String EXTRA_PORT = "port";
    private static final String CH_ID = "materialhost_ch";

    private static final HostServer SHARED = new HostServer();
    private PowerManager.WakeLock wakeLock;

    public static HostServer getServer() {
        return SHARED;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            SHARED.stop();
            releaseWakeLock();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        int port = intent != null ? intent.getIntExtra(EXTRA_PORT, 9000) : 9000;
        ensureChannel();
        try {
            Notification n = buildNotification(port);
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(11, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(11, n);
            }
        } catch (Throwable ignored) {}
        acquireWakeLock();
        if (!SHARED.start(port)) {
            releaseWakeLock();
            try { stopForeground(STOP_FOREGROUND_REMOVE); } catch (Throwable ignored) {}
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        SHARED.stop();
        releaseWakeLock();
    }

    private void acquireWakeLock() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                if (pm != null) wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MaterialHost::Serve");
            }
            if (wakeLock != null && !wakeLock.isHeld()) wakeLock.acquire();
        } catch (Throwable ignored) {}
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Throwable ignored) {}
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CH_ID) == null) {
                NotificationChannel ch = new NotificationChannel(CH_ID, "MaterialHost Server", NotificationManager.IMPORTANCE_LOW);
                ch.setSound(null, null);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private Notification buildNotification(int port) {
        Intent open = new Intent(this, MainActivity.class);
        int piFlags = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, piFlags);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(this, CH_ID)
            : new Notification.Builder(this);
        return b.setContentTitle("MaterialHost")
            .setContentText("Multi-NIC host active on port " + port)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentIntent(pi)
            .setOngoing(true)
            .build();
    }
}
