package cl.local.synapse;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.os.PowerManager;

public final class TurnService extends Service {
    private static final String CHANNEL = "active-turn";
    private static final String STOP = "cl.local.synapse.STOP_TURN";
    static SavedMonitors running;
    private PowerManager.WakeLock wakeLock;

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || running == null || STOP.equals(intent.getAction())) {
            if (running != null) running.endTurn();
            stopSelf();
            return START_NOT_STICKY;
        }
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Turno activo",
            NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, TurnService.class).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_synapse).setContentTitle("Turno de Synapse activo")
            .setContentText("Monitoreo con la pantalla apagada").setContentIntent(open)
            .setOngoing(true).setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(new Notification.Action.Builder(null, "Finalizar turno", stop).build()).build();
        startForeground(1701, notification);
        if (wakeLock == null) {
            PowerManager power = getSystemService(PowerManager.class);
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SynapseInspector:activeTurn");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire();
        }
        running.setBackground(true);
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        SavedMonitors monitor = running;
        running = null;
        if (monitor != null) monitor.setBackground(false);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
