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

/** 0.55: mientras suena la radio por internet, un aviso fijo con su nombre y el botón «Parar»: así sigue con la pantalla apagada o con otra app. */
public class ServicioRadio extends Service {
    private static final String CANAL = "radio";
    private static final int AVISO = 2627;
    private final Runnable cambia = this::aviso;
    private static ServicioRadio vivo;
    private int ultimo = 0;

    /** Lo pone en marcha o lo para. Si acaba de arrancar y ya no hace falta, se para él solo: pararlo a medias cerraría la app. */
    static void actualizar(Context c) {
        Intent i = new Intent(c, ServicioRadio.class);
        try {
            if (!RadioMovil.activa()) { if (vivo != null) vivo.stopSelf(vivo.ultimo); return; }
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
        } catch (Exception e) { RegistroMovil.info("Radio: no puede seguir en segundo plano: " + e.getMessage()); }
    }

    /** El permiso para enseñar el aviso, si aún no se ha dado (es el mismo que el de «Bitácora 26 en el aire»). */
    static void pedirAviso(android.app.Activity a) {
        if (Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) a.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 78);
    }

    @Override public void onCreate() { super.onCreate(); RadioMovil.alCambiar.addIfAbsent(cambia); }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        ultimo = id;
        if (i != null && "PARAR".equals(i.getAction())) { RadioMovil.parar(); stopSelf(id); return START_NOT_STICKY; }
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CANAL) == null) nm.createNotificationChannel(new NotificationChannel(CANAL, "Radio por internet", NotificationManager.IMPORTANCE_LOW));
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(AVISO, hacer(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK); else startForeground(AVISO, hacer());
        } catch (Exception e) { RegistroMovil.info("Radio: Android no deja seguir en segundo plano: " + e.getMessage()); stopSelf(id); return START_NOT_STICKY; }
        vivo = this;
        if (!RadioMovil.activa()) stopSelf(id);
        return START_NOT_STICKY;
    }

    private Notification hacer() {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CANAL) : new Notification.Builder(this);
        String t = !RadioMovil.estado().isEmpty() ? RadioMovil.estado() : RadioMovil.suena().isEmpty() ? "Radio por internet" : RadioMovil.suena();
        return b.setSmallIcon(R.mipmap.ic_launcher).setContentTitle(RadioMovil.nombre()).setContentText(t).setOngoing(true).setOnlyAlertOnce(true)
                .setContentIntent(PendingIntent.getActivity(this, 2, getPackageManager().getLaunchIntentForPackage(getPackageName()), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
                .addAction(new Notification.Action.Builder(null, "Parar", PendingIntent.getService(this, 3, new Intent(this, ServicioRadio.class).setAction("PARAR"), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build())
                .build();
    }
    private void aviso() { if (RadioMovil.activa()) ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(AVISO, hacer()); }

    @Override public void onDestroy() { if (vivo == this) vivo = null; RadioMovil.alCambiar.remove(cambia); super.onDestroy(); }
    @Override public IBinder onBind(Intent i) { return null; }
}
