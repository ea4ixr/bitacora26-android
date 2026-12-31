package es.bitacora26.movil;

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
import android.os.PowerManager;

/**
 * 0.36: mantiene la emisora (CAT) y la escucha de FT8/FT4 funcionando con la app en segundo plano
 * o con la pantalla apagada. Android obliga a enseñar un aviso fijo mientras tanto («Bitácora 26 en el aire»).
 * Se para solo cuando ya no hay ni emisora conectada ni escucha.
 */
public class ServicioEnElAire extends Service {

    private static final String CANAL = "en_el_aire";
    private static final int AVISO = 2626;
    private PowerManager.WakeLock despierto;

    /** Pone en marcha (o actualiza, o para) el servicio según lo que haya en marcha. Llamar con la app delante. */
    static void actualizar(Context c, boolean escuchando) {
        boolean cat = CatMovil.abierta();
        escuchando |= ImagenesMovil.escuchando();      // 0.54
        Intent i = new Intent(c, ServicioEnElAire.class).putExtra("escuchando", escuchando);
        try {
            if (!cat && !escuchando) { c.stopService(i); return; }
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
        } catch (Exception e) {
            CatMovil.registro("No se puede seguir en segundo plano: " + e.getMessage());
        }
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && "CERRAR".equals(i.getAction())) {   // botón «Cerrar todo» del aviso
            MainActivity.cerrarTodo(this);
            stopSelf();
            return START_NOT_STICKY;
        }
        boolean escuchando = i != null && i.getBooleanExtra("escuchando", false);
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CANAL) == null)
            nm.createNotificationChannel(new NotificationChannel(CANAL, "En el aire (emisora y FT8)", NotificationManager.IMPORTANCE_LOW));
        Intent abrir = getPackageManager().getLaunchIntentForPackage(getPackageName());
        PendingIntent pi = PendingIntent.getActivity(this, 0, abrir, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String texto = (CatMovil.abierta() ? CatMovil.modeloCorto(CatMovil.modelo) + " conectada" : "")
                + (escuchando ? (CatMovil.abierta() ? " · " : "") + (ImagenesMovil.escuchando() ? "esperando imágenes (SSTV)" : "escuchando FT8/FT4") : "");
        Notification.Builder nb = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CANAL) : new Notification.Builder(this);
        Notification n = nb.setSmallIcon(R.mipmap.ic_launcher).setContentTitle("Bitácora 26 en el aire").setContentText(texto)
                .setContentIntent(pi).setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Cerrar todo",
                        PendingIntent.getService(this, 1, new Intent(this, ServicioEnElAire.class).setAction("CERRAR"),
                                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build())
                .build();
        int tipos = 0;
        if (Build.VERSION.SDK_INT >= 29) {
            tipos = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE;
            if (escuchando) tipos |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        }
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(AVISO, n, tipos); else startForeground(AVISO, n);
        } catch (Exception e) {
            CatMovil.registro("Android no deja seguir en segundo plano: " + e.getMessage());
            stopSelf();
            return START_NOT_STICKY;
        }
        if (despierto == null) {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            despierto = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bitacora26:enelaire");
            despierto.setReferenceCounted(false);
        }
        despierto.acquire(6 * 60 * 60 * 1000L);   // como mucho 6 horas seguidas
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        if (despierto != null && despierto.isHeld()) despierto.release();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
