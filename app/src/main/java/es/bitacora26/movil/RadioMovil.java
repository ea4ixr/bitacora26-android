package es.bitacora26.movil;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 0.55: la radio por internet, sonando en el móvil, también con la pantalla apagada (ServicioRadio). Suena por el móvil o por sus auriculares, NUNCA por
 * la tarjeta de sonido USB: eso iría a la emisora. Todo, en el hilo de la pantalla.
 */
final class RadioMovil {
    private RadioMovil() { }

    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static Context app;
    private static MediaPlayer toca;
    private static RadioInternet.Puente puente;
    private static WifiManager.WifiLock wifi;
    private static String url = "", nombre = "", iso = "", estado = "", fallo = "";
    private static boolean activa = false, sono = false, directa = false, callada = false, cambiando = false, preparada = false;
    private static int fallos = 0, vez = 0;
    private static long empezo = 0;
    /** Los que quieren enterarse de los cambios: la pantalla y el aviso. */
    static final CopyOnWriteArrayList<Runnable> alCambiar = new CopyOnWriteArrayList<>();

    static boolean activa() { return activa; }
    static boolean sonando() { return activa && estado.isEmpty(); }
    static String url() { return url; }
    static String nombre() { return nombre; }
    static String iso() { return iso; }
    /** «Conectando…»; «» = sonando. */
    static String estado() { return estado; }
    /** Por qué se ha parado; «» = no se ha parado sola. */
    static String fallo() { return fallo; }
    /** La canción o el programa, si lo dice. */
    static String suena() { RadioInternet.Puente p = puente; return p == null || !activa ? "" : p.suena(); }

    private static void cambia() { for (Runnable r : alCambiar) r.run(); }
    private static void decir(String t) { if (!t.equals(estado)) { estado = t; cambia(); } }

    /** Por dónde puede sonar: los auriculares del móvil o su altavoz; null = no hay más que la tarjeta USB. */
    private static AudioDeviceInfo salida(Context c, boolean[] hayUsb) {
        AudioDeviceInfo altavoz = null, cascos = null;
        for (AudioDeviceInfo d : ((AudioManager) c.getSystemService(Context.AUDIO_SERVICE)).getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            int t = d.getType();
            if (t == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) altavoz = d;
            if (t == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || t == AudioDeviceInfo.TYPE_WIRED_HEADSET || t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) cascos = d;
            if (t == AudioDeviceInfo.TYPE_USB_DEVICE || t == AudioDeviceInfo.TYPE_USB_ACCESSORY || t == AudioDeviceInfo.TYPE_USB_HEADSET) hayUsb[0] = true;
        }
        return cascos != null ? cascos : altavoz;
    }
    /** Por qué no puede sonar ahora; «» = puede. */
    private static String pega(Context c) {
        boolean[] usb = {false};
        AudioDeviceInfo d = salida(c, usb);
        if (usb[0] && (d == null || Build.VERSION.SDK_INT < 28)) return "Desenchufa la tarjeta de sonido USB: en este móvil, la radio saldría por ella hacia la emisora.";
        return "";
    }

    static void tocar(Context c, String u, String n, String i) {
        cambiando = true;      // de una emisora a otra, el aviso fijo se queda
        parar();
        cambiando = false;
        app = c.getApplicationContext();
        url = u;
        nombre = n;
        iso = i;
        fallo = pega(app);
        if (!fallo.isEmpty()) { ServicioRadio.actualizar(app); cambia(); return; }
        if (!pideSonido()) { fallo = "Otra app está usando el sonido del móvil."; ServicioRadio.actualizar(app); cambia(); return; }
        activa = true;
        sono = callada = false;
        fallos = 0;
        directa = u.matches("(?i).+\\.m3u8(\\?.*)?");
        try {
            wifi = ((WifiManager) app.getSystemService(Context.WIFI_SERVICE)).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "bitacora26:radio");
            wifi.setReferenceCounted(false);
            wifi.acquire();
        } catch (Exception ignored) { }
        app.registerReceiver(cascosFuera, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        ((AudioManager) app.getSystemService(Context.AUDIO_SERVICE)).registerAudioDeviceCallback(enchufes, ui);
        estado = "Conectando…";
        abrir();
        ServicioRadio.actualizar(app);
        cambia();
    }

    private static void abrir() {
        int v = ++vez;
        soltar();
        empezo = System.currentTimeMillis();
        preparada = false;
        try {
            if (!directa) puente = new RadioInternet.Puente(url, () -> ui.post(() -> { if (v == vez) delPuente(); }));
            MediaPlayer m = toca = new MediaPlayer();
            m.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            m.setWakeMode(app, PowerManager.PARTIAL_WAKE_LOCK);
            m.setOnPreparedListener(x -> { if (v == vez) { preparada = true; porElMovil(x); x.start(); sono = true; decir(""); } });
            m.setOnInfoListener((x, que, y) -> {
                if (v != vez) return true;
                if (que == MediaPlayer.MEDIA_INFO_BUFFERING_START) decir("Esperando a que llegue…");
                if (que == MediaPlayer.MEDIA_INFO_BUFFERING_END) decir("");
                return true;
            });
            m.setOnCompletionListener(x -> { if (v == vez) otraVez("se ha acabado"); });
            m.setOnErrorListener((x, que, y) -> { if (v == vez) otraVez(puente != null && !puente.fallo().isEmpty() ? puente.fallo() : y == MediaPlayer.MEDIA_ERROR_UNSUPPORTED || y == MediaPlayer.MEDIA_ERROR_MALFORMED ? "emite en un formato que el móvil no sabe tocar" : "se ha cortado"); return true; });
            m.setDataSource(directa ? url : puente.direccion());
            m.prepareAsync();
            ui.postDelayed(() -> { if (v == vez && activa && !preparada) otraVez("no contesta"); }, 25_000);      // hay emisoras que cogen la llamada y no mandan nada
        } catch (Exception e) { otraVez(e.getMessage() == null ? "no se puede abrir" : e.getMessage()); }
    }
    /** Con la tarjeta USB puesta, Android manda el sonido a ella: aquí se le dice que no. */
    private static void porElMovil(MediaPlayer m) {
        boolean[] usb = {false};
        AudioDeviceInfo d = salida(app, usb);
        if (Build.VERSION.SDK_INT >= 28) m.setPreferredDevice(usb[0] ? d : null);
    }

    private static void delPuente() {
        if (!activa) return;
        if (puente != null && !puente.directa().isEmpty() && !directa) { directa = true; url = puente.directa(); abrir(); return; }
        String f = puente == null || preparada ? "" : puente.fallo();
        if (f.matches("contesta 4.*|contesta con una página.*|la dirección.*|la lista.*|da vueltas.*")) { parar(); fallo = "No se puede oír: " + (f.startsWith("contesta 4") ? "la emisora ya no está en esa dirección (" + f + ")" : f) + "."; cambia(); }      // probar otra vez no lo arregla
        else if (!f.isEmpty()) otraVez(f);
        else cambia();      // ha cambiado el título de lo que suena
    }

    private static void otraVez(String porque) {
        if (!activa) return;
        int v = ++vez;
        soltar();
        fallos = System.currentTimeMillis() - empezo > 60_000 ? 1 : fallos + 1;
        if (fallos >= 5 || !pega(app).isEmpty()) { String p = pega(app); parar(); fallo = !p.isEmpty() ? p : "No se puede oír: " + porque + "."; cambia(); return; }
        decir(sono ? "Se ha cortado. Volviendo a conectar…" : "No contesta. Probando otra vez…");
        ui.postDelayed(() -> { if (v == vez && activa) abrir(); }, 1500);
    }

    private static void soltar() {
        MediaPlayer m = toca;
        RadioInternet.Puente p = puente;
        toca = null;
        puente = null;
        if (p != null) p.cerrar();
        if (m != null) { try { m.reset(); } catch (Exception ignored) { } m.release(); }
    }

    static void parar() {
        vez++;
        boolean estaba = activa;
        activa = false;
        soltar();
        estado = "";
        fallo = "";
        if (!estaba) return;
        try { app.unregisterReceiver(cascosFuera); } catch (Exception ignored) { }
        AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
        am.unregisterAudioDeviceCallback(enchufes);
        am.abandonAudioFocus(foco);
        try { if (wifi != null && wifi.isHeld()) wifi.release(); } catch (Exception ignored) { }
        wifi = null;
        if (cambiando) return;
        ServicioRadio.actualizar(app);
        cambia();
    }

    // ------------------------------------------------------------------ llevarse bien con el resto del móvil
    @SuppressWarnings("deprecation")
    private static boolean pideSonido() { return ((AudioManager) app.getSystemService(Context.AUDIO_SERVICE)).requestAudioFocus(foco, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED; }
    /** Una llamada, o otra app que se pone a sonar. */
    private static final AudioManager.OnAudioFocusChangeListener foco = que -> ui.post(() -> {
        MediaPlayer m = toca;
        if (!activa) return;
        if (que == AudioManager.AUDIOFOCUS_LOSS) { parar(); return; }
        try {
            if (m == null) return;
            if (que == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) { callada = true; m.setVolume(0, 0); }
            else if (que == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) { callada = true; m.setVolume(0.2f, 0.2f); }
            else if (que == AudioManager.AUDIOFOCUS_GAIN && callada) { callada = false; m.setVolume(1, 1); }
        } catch (IllegalStateException ignored) { }
    });
    /** Se han soltado los auriculares: se calla, como hacen todas. */
    private static final BroadcastReceiver cascosFuera = new BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) { parar(); } };
    /** Se enchufa o se suelta algo con sonido: que siga saliendo por el móvil. */
    private static final AudioDeviceCallback enchufes = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] d) { mira(); }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] d) { mira(); }
        private void mira() {
            if (!activa) return;
            String p = pega(app);
            if (!p.isEmpty()) { parar(); fallo = p; cambia(); return; }
            MediaPlayer m = toca;
            try { if (m != null) porElMovil(m); } catch (IllegalStateException ignored) { }
        }
    };
}
