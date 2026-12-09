package app.warelay;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Foreground service that keeps the relay program running. If the program exits for any
 * reason it is started again after 3 seconds, until the user presses Stop.
 */
public class RelayService extends Service {
    static final String ACTION_STOP = "app.warelay.STOP";
    private static final String CHANNEL = "relay";
    private static final long RETRY_MS = 3000;
    private static final long MAX_LOG = 512 * 1024;

    private static final Object lock = new Object();
    private static int generation;       // bumped on every start/stop; old loops see it and exit
    private static boolean wanted;       // guarded by lock
    private static Process proc;         // guarded by lock
    private static long procStartedAt;   // guarded by lock

    /** True while the user wants the relay on (it may be between restarts). */
    static boolean isWanted() {
        synchronized (lock) { return wanted; }
    }

    /** True while the relay program itself is alive. */
    static boolean isProgramRunning() {
        synchronized (lock) { return proc != null && proc.isAlive(); }
    }

    /** When the current relay program was started, in ms (0 if not running). */
    static long programStartedAt() {
        synchronized (lock) { return proc != null && proc.isAlive() ? procStartedAt : 0; }
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            Relay.stop(this);
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        startForeground(1, buildNotification());
        startRelay();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        stopRelay();
        super.onDestroy();
    }

    private void startRelay() {
        final int myGeneration;
        synchronized (lock) {
            if (wanted) return;
            wanted = true;
            myGeneration = ++generation;
        }
        final File bin = new File(getApplicationInfo().nativeLibraryDir, "libwarelay.so");
        final File log = Relay.logFile(this);
        final File stats = Relay.statsFile(this);
        new Thread(() -> runLoop(myGeneration, bin, log, stats), "relay-loop").start();
    }

    static void stopRelay() {
        synchronized (lock) {
            wanted = false;
            generation++;
            if (proc != null) proc.destroy();
        }
    }

    private static void runLoop(int myGeneration, File bin, File log, File stats) {
        while (true) {
            Process p = null;
            try {
                if (log.length() > MAX_LOG) log.delete();
                stats.delete();
                ProcessBuilder pb = new ProcessBuilder(bin.getAbsolutePath());
                pb.redirectErrorStream(true);
                pb.redirectOutput(ProcessBuilder.Redirect.appendTo(log));
                pb.environment().put("WARELAY_STATS", stats.getAbsolutePath());
                pb.environment().put("WARELAY_TZ_OFFSET", String.valueOf(
                        TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000));
                synchronized (lock) {
                    if (generation != myGeneration) return;
                    p = pb.start();
                    proc = p;
                    procStartedAt = System.currentTimeMillis();
                }
                int code = p.waitFor();
                synchronized (lock) {
                    if (generation != myGeneration) return; // stopped by the user
                }
                appendLog(log, "relay exited (code " + code + "), restarting in 3 s");
            } catch (Throwable t) {
                appendLog(log, "relay could not start: " + t);
            } finally {
                synchronized (lock) {
                    if (proc == p) proc = null;
                }
            }
            try {
                Thread.sleep(RETRY_MS);
            } catch (InterruptedException ignored) {
                // keep going; the generation check decides whether to stop
            }
            synchronized (lock) {
                if (generation != myGeneration) return;
            }
        }
    }

    private static void appendLog(File log, String line) {
        String ts = new SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.US).format(new Date());
        try (FileWriter w = new FileWriter(log, true)) {
            w.write(ts + " " + line + "\n");
        } catch (Exception ignored) {
        }
    }

    private Notification buildNotification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(
                CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, RelayService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("WA Relay is on")
                .setContentText("Twin WhatsApp goes through the VPN")
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "Stop", stop).build())
                .setOngoing(true)
                .setShowWhen(false)
                .build();
    }
}
