package es.bitacora26.movil;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Build;

/**
 * 0.48 (Javier): el pitido de CW por el altavoz del móvil (o sus auriculares), para aprender.
 *  - tecla(true/false): suena mientras la llave de la pantalla está apretada (con subida y bajada suaves, sin clics).
 *  - tocar(audio): suena un texto ya convertido a CW (método Koch, copiar…); si se aprieta la tecla, se corta.
 * Un hilo escribe trozos de 5 ms; el sonido va con el menor retraso que deja el móvil.
 */
final class TonoCw {
    static final int FS = 48000;
    private static final int TROZO = FS / 200;   // 5 ms

    private final AudioTrack pista;
    private final Thread hilo;
    private volatile boolean vivo = true;
    private volatile boolean apretada = false;
    private volatile double hz = 650, volumen = 0.7;
    private volatile float[] texto = null;
    private volatile int posTexto = 0;
    private volatile Runnable alAcabarTexto = null;
    private double fase = 0, env = 0;

    TonoCw() {
        int min = AudioTrack.getMinBufferSize(FS, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioTrack.Builder b = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(FS).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(Math.max(min, TROZO * 2 * 4))
                .setTransferMode(AudioTrack.MODE_STREAM);
        if (Build.VERSION.SDK_INT >= 26) b.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY);
        pista = b.build();
        pista.play();
        hilo = new Thread(this::bucle, "TonoCw");
        hilo.setPriority(Thread.MAX_PRIORITY);
        hilo.setDaemon(true);
        hilo.start();
    }

    void ponerTono(double h) { hz = Math.max(300, Math.min(1200, h)); }
    void ponerVolumen(double v) { volumen = Math.max(0, Math.min(1, v)); }

    /** La llave de la pantalla (o el manipulador electrónico) aprieta o suelta. */
    void tecla(boolean si) {
        if (si) { texto = null; }
        apretada = si;
    }

    /** Hace sonar un texto ya pasado a audio (entre -1 y 1, a FS). */
    void tocar(float[] audio, Runnable alAcabar) {
        apretada = false;
        posTexto = 0;
        alAcabarTexto = alAcabar;
        texto = audio;
    }

    void pararTexto() { texto = null; }

    boolean tocando() { return texto != null; }

    private void bucle() {
        short[] s = new short[TROZO];
        double sube = 1.0 / (0.005 * FS);   // flanco de 5 ms
        while (vivo) {
            float[] t = texto;
            double w = 2 * Math.PI * hz / FS, vol = volumen;
            if (t != null) {
                int p = posTexto;
                for (int i = 0; i < TROZO; i++, p++) s[i] = (short) (p < t.length ? t[p] * vol * 30000 : 0);
                posTexto = p;
                if (p >= t.length && texto == t) {
                    texto = null;
                    Runnable r = alAcabarTexto;
                    if (r != null) try { r.run(); } catch (Throwable ignored) { }
                }
            } else {
                boolean on = apretada;
                for (int i = 0; i < TROZO; i++) {
                    env = on ? Math.min(1, env + sube) : Math.max(0, env - sube);
                    double e = 0.5 - 0.5 * Math.cos(Math.PI * env);
                    s[i] = (short) (Math.sin(fase) * e * vol * 30000);
                    fase += w;
                    if (fase > 2 * Math.PI) fase -= 2 * Math.PI;
                }
            }
            try { pista.write(s, 0, s.length); } catch (Throwable e) { break; }
        }
    }

    void cerrar() {
        vivo = false;
        try { hilo.join(300); } catch (InterruptedException ignored) { }
        try { pista.stop(); } catch (Exception ignored) { }
        pista.release();
    }
}
