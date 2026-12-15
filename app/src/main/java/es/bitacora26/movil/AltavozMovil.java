package es.bitacora26.movil;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;

import digitales.MotorDigitales;

/**
 * 0.36: «Oír por el móvil»: lo que llega de la emisora suena también por el altavoz del móvil (o por los auriculares
 * del móvil, si hay). NUNCA sale por la tarjeta de sonido USB, porque eso iría a la emisora.
 * El volumen se cambia con los botones de volumen del móvil (volumen multimedia).
 */
final class AltavozMovil {
    private AltavozMovil() { }

    private static AudioTrack pista;

    static synchronized boolean encendido() { return pista != null; }

    static synchronized void encender(Context c) throws Exception {
        apagar();
        int fs = MotorDigitales.FS;
        int min = AudioTrack.getMinBufferSize(fs, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioTrack t = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(fs).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(Math.max(min, fs))   // medio segundo
                .setTransferMode(AudioTrack.MODE_STREAM).build();
        // Que salga por el móvil, no por la tarjeta USB: auriculares del móvil si hay, si no el altavoz
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        AudioDeviceInfo altavoz = null, cascos = null;
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            int ty = d.getType();
            if (ty == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) altavoz = d;
            if (ty == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || ty == AudioDeviceInfo.TYPE_WIRED_HEADSET
                    || ty == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) cascos = d;
        }
        AudioDeviceInfo elegido = cascos != null ? cascos : altavoz;
        if (elegido == null) { t.release(); throw new Exception("no encuentro el altavoz del móvil"); }
        t.setPreferredDevice(elegido);
        t.play();
        pista = t;
        short[] s = new short[MotorDigitales.FS];
        MotorDigitales.DERIVACION = (buf, n) -> {
            AudioTrack p = pista;
            if (p == null) return;
            int k = Math.min(n, s.length);
            for (int i = 0; i < k; i++) s[i] = (short) Math.max(-32768, Math.min(32767, Math.round(buf[i])));
            p.write(s, 0, k, AudioTrack.WRITE_NON_BLOCKING);   // nunca hace esperar a la escucha de FT8
        };
    }

    static synchronized void apagar() {
        MotorDigitales.DERIVACION = null;
        AudioTrack t = pista;
        pista = null;
        if (t != null) {
            try { t.stop(); } catch (Exception ignored) { }
            try { t.release(); } catch (Exception ignored) { }
        }
    }
}
