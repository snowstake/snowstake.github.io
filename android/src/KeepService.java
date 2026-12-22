package io.github.surmofficial.snowstake;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Keeps a download that the reader waits for going while the screen is off or another app is in front, with a notification that shows how far it is */
public class KeepService extends Service {
    static final int NOTE = 1;
    private final ExecutorService one = Executors.newSingleThreadExecutor();
    private final Handler clock = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock awake;

    /** False when Android does not allow it now */
    static boolean start(Context app, boolean now) {
        try { app.startForegroundService(new Intent(app, KeepService.class).putExtra("now", now)); return true; }
        catch (RuntimeException no) { return false; }
    }

    @Override public IBinder onBind(Intent none) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("downloads", "Downloads", NotificationManager.IMPORTANCE_LOW));
        awake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SnowStake:download");
        awake.setReferenceCounted(false);
    }

    @Override public int onStartCommand(Intent what, int flags, int id) {
        Keep keep = Keep.in(this);
        boolean now = what != null && what.getBooleanExtra("now", false);
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE, note(keep), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC); else startForeground(NOTE, note(keep));
            awake.acquire(6 * Keep.HOUR);
        } catch (RuntimeException no) { }   // it goes on for as long as Android lets it, and the job does the rest
        one.execute(() -> { keep.finish(now); stopSelf(id); });
        clock.removeCallbacksAndMessages(null);
        clock.postDelayed(new Runnable() {
            @Override public void run() { getSystemService(NotificationManager.class).notify(NOTE, note(keep)); clock.postDelayed(this, 2000); }
        }, 2000);
        return START_NOT_STICKY;
    }

    /** Android 15 allows a few hours a day */
    @Override public void onTimeout(int id, int type) { Keep.in(this).end(); stopSelf(); }

    @Override public void onDestroy() {
        clock.removeCallbacksAndMessages(null);
        one.shutdown();
        if (awake.isHeld()) awake.release();
        super.onDestroy();
    }

    private Notification note(Keep keep) {
        Object[] at = keep.progress();
        int done = (Integer) at[1], total = (Integer) at[2];
        Notification.Builder b = new Notification.Builder(this, "downloads").setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle((String) at[0])
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).setProgress(total, done, total == 0)
            .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, Main.class), PendingIntent.FLAG_IMMUTABLE));
        if (total > 0) b.setContentText(done + " of " + total + " files");
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return b.build();
    }
}
