package es.bitacora26.movil;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;

import java.util.ArrayList;
import java.util.List;

import digitales.MotorDigitales;

/**
 * El sonido de la emisora en el móvil (0.36): la tarjeta de sonido USB (o la toma de auriculares, o el micrófono),
 * pasado a 12000 muestras/s como lo quiere el motor de FT8/FT4 (el mismo que el del PC).
 * El filtro y el paso a 12000/s son los mismos que en el PC (MotorDigitales.FuenteTarjeta).
 */
final class FuenteAndroid implements MotorDigitales.Fuente {

    /** Una entrada de sonido que se puede elegir. */
    static final class Entrada {
        final int id; final String nombre; final boolean usb;
        Entrada(int id, String nombre, boolean usb) { this.id = id; this.nombre = nombre; this.usb = usb; }
    }

    /** Las entradas de sonido del móvil: las USB (la de la emisora) primero. */
    static List<Entrada> entradas(Context c) {
        List<Entrada> usb = new ArrayList<>(), otras = new ArrayList<>();
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return usb;
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
            int t = d.getType();
            String p = d.getProductName() == null ? "" : d.getProductName().toString();
            if (t == AudioDeviceInfo.TYPE_USB_DEVICE || t == AudioDeviceInfo.TYPE_USB_HEADSET || t == AudioDeviceInfo.TYPE_USB_ACCESSORY)
                usb.add(new Entrada(d.getId(), "Tarjeta de sonido USB" + (p.isEmpty() ? "" : " (" + p + ")"), true));
            else if (t == AudioDeviceInfo.TYPE_WIRED_HEADSET)
                otras.add(new Entrada(d.getId(), "Toma de auriculares", false));
            else if (t == AudioDeviceInfo.TYPE_BUILTIN_MIC && otras.stream().noneMatch(x -> x.nombre.startsWith("Micrófono")))
                otras.add(new Entrada(d.getId(), "Micrófono del móvil (solo para probar)", false));
        }
        usb.addAll(otras);
        return usb;
    }

    private final AudioRecord rec;
    private final int tasa;
    private final short[] bloque;
    private final double[] fir, historia;
    private int posHist = 0;
    private double fase = 0;
    private final double paso;

    /** Cómo se ha abierto (para revisar): fuente de Android y muestras por segundo. */
    String como = "";

    private FuenteAndroid(AudioRecord rec, int tasa) {
        this.rec = rec;
        this.tasa = tasa;
        this.bloque = new short[tasa / 20];   // 50 ms
        this.paso = tasa / (double) MotorDigitales.FS;
        int nt = tasa > MotorDigitales.FS ? 4 * (int) Math.ceil(paso * 8) + 1 : 1;
        fir = new double[nt];
        if (nt == 1) fir[0] = 1;
        else {
            double fc = 5000.0 / tasa, s = 0;
            for (int i = 0; i < nt; i++) {
                int m = i - nt / 2;
                double h = m == 0 ? 2 * fc : Math.sin(2 * Math.PI * fc * m) / (Math.PI * m);
                double w = 0.42 - 0.5 * Math.cos(2 * Math.PI * i / (nt - 1)) + 0.08 * Math.cos(4 * Math.PI * i / (nt - 1));
                fir[i] = h * w;
                s += fir[i];
            }
            for (int i = 0; i < nt; i++) fir[i] /= s;
        }
        historia = new double[nt];
    }

    /** Abre la entrada elegida (id del dispositivo; 0 = la de por defecto). Lanza una excepción con el motivo si no se puede. */
    @SuppressLint("MissingPermission")
    static FuenteAndroid abrir(Context c, int idDispositivo) throws Exception {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        AudioDeviceInfo dev = null;
        if (am != null && idDispositivo != 0)
            for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_INPUTS)) if (d.getId() == idDispositivo) dev = d;
        // Sin procesar (sin control automático de volumen ni quitar ruido): lo que mejor va para FT8
        boolean sinProcesar = am != null && "true".equals(am.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED));
        int[] fuentes = sinProcesar ? new int[]{MediaRecorder.AudioSource.UNPROCESSED, MediaRecorder.AudioSource.VOICE_RECOGNITION}
                : new int[]{MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC};
        Exception ultimo = null;
        for (int fuente : fuentes) {
            for (int tasa : new int[]{48000, 44100, 12000, 16000, 24000, 8000}) {
                int min = AudioRecord.getMinBufferSize(tasa, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                if (min <= 0) continue;
                AudioRecord r = null;
                try {
                    r = new AudioRecord(fuente, tasa, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, tasa));   // 0,5 s
                    if (r.getState() != AudioRecord.STATE_INITIALIZED) { r.release(); continue; }
                    if (dev != null) r.setPreferredDevice(dev);
                    r.startRecording();
                    if (r.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) { r.release(); continue; }
                    FuenteAndroid fa = new FuenteAndroid(r, tasa);
                    fa.como = (fuente == MediaRecorder.AudioSource.UNPROCESSED ? "sin procesar" : fuente == MediaRecorder.AudioSource.VOICE_RECOGNITION ? "voz" : "micro")
                            + ", " + tasa + "/s" + (r.getRoutedDevice() != null ? ", " + r.getRoutedDevice().getProductName() : "");
                    return fa;
                } catch (Exception e) {
                    ultimo = e;
                    if (r != null) try { r.release(); } catch (Exception ignored) { }
                }
            }
        }
        throw new Exception("no se puede abrir la entrada de sonido" + (ultimo != null ? ": " + ultimo.getMessage() : ""));
    }

    int tasa() { return tasa; }

    // 0.36: medida al momento del sonido tal como llega de la tarjeta (antes de filtrar), para el volumen AUTO
    private static double sumaCuadrados = 0;
    private static long muestrasMedidas = 0, muestrasCortadas = 0;

    /** {nivel (rms, 0-32768), muestras cortadas} desde la última vez que se preguntó; null si no ha llegado nada. */
    static synchronized double[] medidaYEmpezar() {
        if (muestrasMedidas == 0) return null;
        double[] r = {Math.sqrt(sumaCuadrados / muestrasMedidas), muestrasCortadas};
        sumaCuadrados = 0; muestrasMedidas = 0; muestrasCortadas = 0;
        return r;
    }

    private static synchronized void medir(short[] b, int n) {
        for (int i = 0; i < n; i++) {
            int x = b[i];
            sumaCuadrados += (double) x * x;
            if (x >= 32700 || x <= -32700) muestrasCortadas++;
        }
        muestrasMedidas += n;
    }

    @Override public int leer(float[] buf) {
        int muestras = rec.read(bloque, 0, bloque.length);
        if (muestras <= 0) return 0;
        medir(bloque, muestras);
        int k = 0;
        double ultima = 0, actual = 0;
        for (int i = 0; i < muestras; i++) {
            double x = bloque[i];
            historia[posHist] = x;
            posHist = (posHist + 1) % historia.length;
            if (tasa == MotorDigitales.FS) { if (k < buf.length) buf[k++] = (float) x; continue; }
            double y = 0;
            int idx = posHist;
            for (int t = 0; t < fir.length; t++) { y += fir[t] * historia[idx]; idx = (idx + 1) % historia.length; }
            ultima = actual;
            actual = y;
            while (fase <= 1.0) {
                if (k < buf.length) buf[k++] = (float) (ultima + (actual - ultima) * fase);
                fase += paso;
            }
            fase -= 1.0;
        }
        return k;
    }

    @Override public void close() {
        try { rec.stop(); } catch (Exception ignored) { }
        try { rec.release(); } catch (Exception ignored) { }
    }
}
