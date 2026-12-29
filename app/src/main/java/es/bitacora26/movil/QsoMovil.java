package es.bitacora26.movil;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import digitales.DescodificadorFt8;
import digitales.EmisorDigitales;
import digitales.Ft8Mensaje;
import digitales.GeneradorFtx;

/**
 * 0.37: transmitir FT8 / FT4 desde el móvil, con las mismas reglas que la ventana DIGITALES del PC
 * (mensajes Tx1–Tx6, secuencia automática, responder al primero que conteste, protecciones y guardar al terminar).
 * Vive fuera de la pantalla («static»): sigue funcionando con la app en segundo plano.
 * El sonido sale SOLO por la tarjeta de sonido USB (hacia la emisora) y el PTT va por el CAT.
 */
final class QsoMovil {
    private QsoMovil() { }

    // ------------------------------------------------------------------ lo que pone la app
    static volatile Context app;                     // contexto de la aplicación (para el sonido)
    static volatile String miIndicativo = "", miGrid4 = "";
    static volatile Runnable alCambiar = () -> { };  // la pantalla se vuelve a pintar
    /** 0.47: avisar en pantalla (la emisora transmite con sonido pero sin potencia). */
    static volatile java.util.function.Consumer<String> alAvisar = t -> { };
    static final String AVISO_SIN_POTENCIA = "La emisora está transmitiendo pero no le llega el sonido de la tarjeta USB "
            + "(la potencia se queda a cero). Suele pasar si se conectó el cargador antes que la tarjeta.\n\n"
            + "1. Desconecta el HUB USB del teléfono.\n"
            + "2. Desconecta el cargador.\n"
            + "3. Desconecta y vuelve a conectar la tarjeta USB.\n"
            + "4. Conecta el HUB USB al teléfono.\n"
            + "5. Conecta el cargador al HUB USB.";
    /** Guarda un contacto terminado en Mi LOG (lo pone MainActivity). */
    interface Guardador { void guardar(String call, String grid, String rstS, String rstR, long cuando, long dialHz, GeneradorFtx.Modo modo); }
    static volatile Guardador guardador;
    static volatile java.util.function.Supplier<GeneradorFtx.Modo> modo = () -> GeneradorFtx.Modo.FT8;

    // ------------------------------------------------------------------ protecciones (como el PC)
    static final int MAX_CQ = 5;
    static final long VIGILANTE_MS = 6 * 60_000;
    static final long[][] BANDAS_TX = {{1810000, 2000000}, {3500000, 3800000}, {5351500, 5366500}, {7000000, 7200000},
            {10100000, 10150000}, {14000000, 14350000}, {18068000, 18168000}, {21000000, 21450000}, {24890000, 24990000},
            {28000000, 29700000}, {50000000, 52000000}, {144000000, 146000000}, {430000000, 440000000}};

    // ------------------------------------------------------------------ el contacto en curso
    static volatile String dx = "", dxGrid = "";
    static volatile int dxSnr = -99, dxHz = 0;
    static volatile int txHz = 1500;
    static volatile boolean primerTurno = true;
    static final String[] txMsg = {"", "", "", "", "", ""};
    static volatile int sel = 5;
    static volatile boolean txActivo = false, auto = true, primero = true;
    static volatile long qsoInicio = 0, ultimaAccion = 0;
    static volatile String rstEnviado = "", rstRecibido = "";
    static volatile boolean qsoGuardado = false;
    static volatile int cqSeguidos = 0;
    static volatile boolean confirmadoEnEstaSesion = false;
    static volatile String estado = "";
    static volatile int nivel = 60;   // nivel del sonido que sale hacia la emisora (0-100), como «Nivel TX» del PC
    /** Lo que se ha transmitido (para enseñarlo en la lista): {inicio, texto}. */
    static final java.util.List<Object[]> enviados = new java.util.ArrayList<>();

    /**
     * 0.38 (Javier): registro de la sesión, agrupado por estación. Solo lo que yo transmito (TX) y lo que esa estación
     * me manda a mí (RX). No se borra hasta cerrar la app. Clave "CQ" = mis llamadas CQ.
     * Cada grupo: {lineas (List de {inicio, texto, "TX"/"RX"}), última actividad (long[1]), guardado (boolean[1])}.
     */
    static final java.util.LinkedHashMap<String, Object[]> registro = new java.util.LinkedHashMap<>();

    @SuppressWarnings("unchecked")
    static void anotar(String quien, long inicio, String texto, String tipo) { anotar(quien, inicio, texto, tipo, -99, 0, null); }

    /** Con la señal (dB), los Hz y el modo, para poder seguir el contacto tocándolo en el registro (0.39). */
    @SuppressWarnings("unchecked")
    static void anotar(String quien, long inicio, String texto, String tipo, int snr, double hz, GeneradorFtx.Modo modo) {
        if (quien == null || quien.isEmpty()) return;
        synchronized (registro) {
            Object[] g = registro.get(quien);
            if (g == null) { g = new Object[]{new java.util.ArrayList<Object[]>(), new long[1], new boolean[1]}; registro.put(quien, g); }
            java.util.List<Object[]> l = (java.util.List<Object[]>) g[0];
            for (Object[] e : l) if (((Long) e[0]) == inicio && texto.equals(e[1])) return;   // ya está
            l.add(new Object[]{inicio, texto, tipo, snr, hz, modo});
            ((long[]) g[1])[0] = System.currentTimeMillis();
        }
    }

    /** ¿Ya le he transmitido algo a esta estación en esta sesión? */
    @SuppressWarnings("unchecked")
    static boolean leHeTransmitido(String quien) {
        synchronized (registro) {
            Object[] g = registro.get(quien);
            if (g == null) return false;
            for (Object[] e : (java.util.List<Object[]>) g[0]) if ("TX".equals(e[2])) return true;
            return false;
        }
    }

    /** ¿El contacto con esta estación ya está terminado y guardado en Mi LOG (en esta sesión)? */
    static boolean guardadoEnSesion(String quien) {
        synchronized (registro) { Object[] g = registro.get(quien); return g != null && ((boolean[]) g[2])[0]; }
    }

    /** 0.52: ya estaba en Mi LOG y me llama otra vez (en otra banda, por ejemplo): vuelve a salir en «Me llaman». */
    static void vuelveALlamar(String quien) {
        synchronized (registro) { Object[] g = registro.get(quien); if (g != null) ((boolean[]) g[2])[0] = false; }
    }

    private static final Ft8Mensaje codificador = new Ft8Mensaje();
    private static EmisorDigitales emisor;
    private static String cacheTexto;
    private static GeneradorFtx.Modo cacheModo;
    private static int[] cacheTonos;
    private static String cacheSale;

    static synchronized EmisorDigitales emisor() {
        if (emisor == null) {
            emisor = new EmisorDigitales(QsoMovil::ponerPtt, new EmisorDigitales.Avisos() {
                @Override public void empieza(long inicio, EmisorDigitales.Plan p) { estado = "TRANSMITIENDO: " + p.texto(); alCambiar.run(); }
                @Override public void termina(long inicio, EmisorDigitales.Plan p, boolean completo) { transmitido(inicio, p, completo); alCambiar.run(); }
                @Override public void error(String t) { estado = t; CatMovil.registro("FT8: " + t); txActivo = false; alCambiar.run(); }
            }, nombre -> abrirAltavozUsb());
            emisor.ponerNivelDb((nivel - 100) * 0.4);
            Thread t = new Thread(QsoMovil::vigilar, "QsoMovil");
            t.setDaemon(true);
            t.start();
        }
        return emisor;
    }

    static void ponerNivel(int n) { nivel = Math.max(0, Math.min(100, n)); emisor().ponerNivelDb((nivel - 100) * 0.4); }

    private static void ponerPtt(boolean tx) throws Exception {
        String e = CatMovil.ptt(tx);
        if (e != null) throw new Exception(e);
    }

    /** El sonido hacia la emisora: SOLO por la tarjeta de sonido USB (nunca por el altavoz del móvil). */
    private static EmisorDigitales.Altavoz abrirAltavozUsb() throws Exception {
        Context c = app;
        if (c == null) throw new Exception("la app no está preparada");
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        AudioDeviceInfo usb = null;
        StringBuilder vistos = new StringBuilder();
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            int ty = d.getType();
            if (ty == AudioDeviceInfo.TYPE_USB_DEVICE || ty == AudioDeviceInfo.TYPE_USB_HEADSET) {
                usb = d;
                vistos.append(vistos.length() > 0 ? " | " : "").append(d.getProductName()).append(" (tipo ").append(ty).append(", id ").append(d.getId()).append(")");
            }
        }
        // Para revisar: por qué salida USB va el sonido hacia la emisora y el volumen multimedia
        int vm = am.getStreamVolume(AudioManager.STREAM_MUSIC), vmax = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        CatMovil.registro("TX: salidas USB vistas: " + (vistos.length() == 0 ? "ninguna" : vistos)
                + (usb != null ? " · se usa: " + usb.getProductName() + " (id " + usb.getId() + ")" : "")
                + " · volumen multimedia " + vm + "/" + vmax + " · nivel TX " + nivel);
        if (usb == null) throw new Exception("no encuentro la salida de la tarjeta de sonido USB (el sonido no puede ir a la emisora)");
        int fs = 48000;
        int min = AudioTrack.getMinBufferSize(fs, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioTrack t = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(fs).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(Math.max(min, fs / 5 * 2))   // 0,2 s
                .setTransferMode(AudioTrack.MODE_STREAM).build();
        if (!t.setPreferredDevice(usb)) { t.release(); throw new Exception("Android no deja sacar el sonido por la tarjeta USB"); }
        t.play();
        final long[] escritas = {0};
        // 0.44 (Javier: «en digital no sale la potencia»): diagnóstico cada segundo mientras suena hacia la emisora.
        // Sonido: muestras/s, pico y nivel medio (dB respecto al máximo), cortes de Android (underruns), salida real.
        // Emisora: menús de datos y potencia al empezar; medidores (RM4 ALC, RM5 PO, RM6 SWR) y TX cada segundo.
        final double[] med = {0, 0, 0};   // pico, suma de cuadrados, muestras
        final boolean[] fin = {false};
        CatMovil.diagnostico = true;
        CatMovil.medidorPo = -1;
        final int[] sinPotencia = {0};
        for (String q : new String[]{"MD0;", "PC;", "EX0809;", "EX0810;", "EX0811;", "EX1603;", "EX1614;"}) CatMovil.preguntar(q);
        AudioDeviceInfo usbFinal = usb;
        Thread vigila = new Thread(() -> {
            long t0 = System.currentTimeMillis();
            while (!fin[0] && System.currentTimeMillis() - t0 < 200_000) {
                try { Thread.sleep(1000); } catch (InterruptedException e) { break; }
                double pico, sc, nm;
                synchronized (med) { pico = med[0]; sc = med[1]; nm = med[2]; med[0] = 0; med[1] = 0; med[2] = 0; }
                double rms = nm > 0 ? Math.sqrt(sc / nm) : 0;
                String ruta;
                try { AudioDeviceInfo r = t.getRoutedDevice(); ruta = r == null ? "ninguna" : r.getProductName() + " (tipo " + r.getType() + ", id " + r.getId() + ")"; } catch (Exception e) { ruta = "?"; }
                int under = -1;
                try { under = t.getUnderrunCount(); } catch (Exception ignored) { }
                CatMovil.registro(String.format(java.util.Locale.ROOT,
                        "TX sonido: %.0f muestras/s · pico %.1f dB · medio %.1f dB · cortes Android %d · estado %d · sale por %s (elegida id %d) · nivel TX %d",
                        nm, pico > 0 ? 20 * Math.log10(pico / 32767.0) : -99, rms > 0 ? 20 * Math.log10(rms / 32767.0) : -99,
                        under, t.getPlayState(), ruta, usbFinal.getId(), nivel));
                for (String q : new String[]{"TX;", "RM4;", "RM5;", "RM6;"}) CatMovil.preguntar(q);
                // 0.47 (Javier): se manda sonido de verdad (más de −40 dB) y la emisora dice potencia casi cero
                // 3 segundos seguidos → la tarjeta USB no le llega (orden de conexión cargador / tarjeta). Un aviso por transmisión.
                boolean conSonido = rms > 0 && 20 * Math.log10(rms / 32767.0) > -40;
                boolean poCero = CatMovil.medidorPo >= 0 && CatMovil.medidorPo <= 5 && System.currentTimeMillis() - CatMovil.medidorPoMs < 2500;
                boolean txSi = CatMovil.txCat && System.currentTimeMillis() - CatMovil.txCatMs < 2500;
                sinPotencia[0] = conSonido && poCero && txSi ? sinPotencia[0] + 1 : 0;
                if (sinPotencia[0] == 3) {
                    CatMovil.registro("AVISO: transmite con sonido pero la potencia está a cero (medidor " + CatMovil.medidorPo + "): orden de conexión de la tarjeta USB");
                    alAvisar.accept(AVISO_SIN_POTENCIA);
                }
            }
        }, "DiagnosticoTx");
        vigila.setDaemon(true);
        vigila.start();
        return new EmisorDigitales.Altavoz() {
            @Override public int tasa() { return fs; }
            @Override public int canales() { return 1; }
            @Override public void escribir(byte[] b, int n) {
                short[] s = new short[n / 2];
                double pico = 0, sc = 0;
                for (int i = 0; i < s.length; i++) {
                    s[i] = (short) ((b[2 * i] & 0xFF) | (b[2 * i + 1] << 8));
                    double a = Math.abs(s[i]);
                    if (a > pico) pico = a;
                    sc += a * a;
                }
                synchronized (med) { med[0] = Math.max(med[0], pico); med[1] += sc; med[2] += s.length; }
                t.write(s, 0, s.length);   // espera si hace falta: así el sonido sale a su ritmo
                escritas[0] += s.length;
            }
            @Override public void terminar(boolean esperar) {
                fin[0] = true;
                new Thread(() -> { try { Thread.sleep(1500); } catch (InterruptedException ignored) { } CatMovil.diagnostico = false; }).start();
                try {
                    if (esperar) {
                        t.stop();   // en modo «stream», suena lo que quede y luego para
                        long fin = System.currentTimeMillis() + 1500;
                        while (System.currentTimeMillis() < fin && (t.getPlaybackHeadPosition() & 0xFFFFFFFFL) < escritas[0]) Thread.sleep(20);
                    } else { t.pause(); t.flush(); }
                } catch (Exception ignored) { }
                try { t.release(); } catch (Exception ignored) { }
            }
        };
    }

    // ------------------------------------------------------------------ mensajes (como generarMensajes del PC)
    static synchronized void generarMensajes() {
        String mio = miIndicativo, grid = miGrid4;
        String inf = dxSnr <= -99 ? "-10" : String.format(Locale.ROOT, "%+03d", Math.max(-30, Math.min(49, dxSnr)));
        rstEnviado = dx.isEmpty() ? "" : inf;
        if (dx.isEmpty()) for (int i = 0; i < 5; i++) txMsg[i] = "";
        else {
            // 0.52, como el PC (2.58): los indicativos con barra o especiales van en claro o entre < >, según lo que lleve el mensaje
            boolean normal = Ft8Mensaje.esNormal(mio) && (Ft8Mensaje.esNormal(dx) || !mio.contains("/"));      // si el raro es el mío, la primera llamada va sin locator: si no, no sabrían quién llama
            String con = Ft8Mensaje.pareja(dx, mio, true), sin = Ft8Mensaje.pareja(dx, mio, false);
            txMsg[0] = normal ? con + (grid.isEmpty() ? "" : " " + grid) : sin;
            txMsg[1] = con + " " + inf;
            txMsg[2] = con + " R" + inf;
            txMsg[3] = sin + " RR73";
            txMsg[4] = sin + " 73";
        }
        txMsg[5] = "CQ " + mio + (grid.isEmpty() || !Ft8Mensaje.esNormal(mio) ? "" : " " + grid);
        sel = dx.isEmpty() ? 5 : 0;
    }

    static boolean esPrimerTurno(long inicio, GeneradorFtx.Modo m) {
        long per = m == GeneradorFtx.Modo.FT8 ? 15000 : 7500;
        return Math.floorMod(inicio / per, 2) == 0;
    }

    private static String limpio(String w) { return w.replace("<", "").replace(">", ""); }

    static boolean pareceIndicativo(String x) {
        return x.length() >= 3 && x.matches("[A-Z0-9/]+") && x.matches(".*[0-9].*") && x.matches(".*[A-Z].*") && !x.matches("[A-R]{2}[0-9]{2}");
    }

    /** Quién manda el mensaje (como emisor() del PC). */
    static String emisorDe(String msg) {
        String[] w = msg.split(" ");
        if (w.length == 0) return "";
        if (w[0].equals("CQ") || w[0].equals("QRZ")) {
            for (int i = 1; i < w.length; i++) { String x = limpio(w[i]); if (pareceIndicativo(x)) return x; }
            return "";
        }
        if (w.length == 5 && w[1].equals("RR73;")) { String x = limpio(w[3]); return pareceIndicativo(x) ? x : ""; }
        if (w.length >= 2) {
            String x = limpio(w[1]);
            if (w[0].endsWith(";") && w.length >= 3) x = w[2];
            return pareceIndicativo(x) ? x : "";
        }
        return "";
    }

    static String gridDe(String msg) {
        String[] w = msg.split(" ");
        String u = w[w.length - 1];
        return w.length >= 3 && u.matches("[A-R]{2}[0-9]{2}") && !u.equals("RR73") ? u : "";
    }

    static boolean mencionaMiIndicativo(String msg) {
        if (miIndicativo.length() < 3) return false;
        for (String w : msg.split(" ")) if (limpio(w).equals(miIndicativo)) return true;
        return false;
    }

    private static boolean dirigidoAMi(String msg) {
        String[] w = msg.split(" ");
        return miIndicativo.length() >= 3 && w.length >= 2 && limpio(w[0]).equals(miIndicativo);
    }

    /** Qué mensaje toca después de lo que me ha mandado (como pasoSiguiente del PC; sin concursos). */
    private static int pasoSiguiente(String msg) {
        String[] w = msg.split(" ");
        String c = w.length >= 3 ? w[w.length - 1] : "";
        if (c.matches("[+-][0-9]{2}")) { rstRecibido = c; return 2; }
        if (c.matches("R[+-][0-9]{2}")) { rstRecibido = c.substring(1); return 3; }
        if (c.equals("RRR") || c.equals("RR73")) return 4;
        if (c.equals("73")) return -1;
        return 1;
    }

    /**
     * 0.52 (Javier, 29-dic-2026; como el PC 2.64): ¿con ese mensaje empieza un contacto? Un CQ, su locator o su informe, sí.
     * Su R-informe, RR73 o 73 son del que ya se estaba haciendo.
     */
    static boolean empiezaContacto(String msg) {
        if (!mencionaMiIndicativo(msg)) return true;
        String[] w = msg.trim().split("\\s+");
        for (int i = 2; i < w.length; i++) if (w[i].matches("R|RRR|RR73|73|R[+-][0-9]{2}")) return false;
        return true;
    }

    /** 0.52: banda y modo en los que va el contacto elegido, y los que tenía al empezarlo. */
    private static String dondeVa() {
        long hz = CatMovil.frecuencia();
        return (hz > 0 ? Frecuencia.banda(hz / 1_000_000.0) : "") + " " + modo.get();
    }
    private static String dxDonde = "";
    /** 0.52: se llama otra vez a la del contacto de antes, en la misma banda, y aún no ha contestado: si llega un RR73 o un 73 suyo, todavía es el final del de antes. */
    private static boolean trasOtroIgual;

    private static void nuevoContacto() { trasOtroIgual = false; qsoInicio = 0; rstRecibido = ""; qsoGuardado = false; cqSeguidos = 0; envie73 = false; finRepes = 0; finHasta = 0; }

    /*
     * 0.52, como el PC (2.63; Javier, 29-dic-2026: «lo tiene que mandar automático, no quiero tener que pulsar activar tx para enviar el 73»): si el
     * contacto ya ha terminado y la otra estación repite, es que no me ha oído. Se le repite solo, tres veces como mucho, y solo si no se ha tocado
     * nada y la emisora sigue en la misma frecuencia.
     */
    static final int FIN_REPETIR = 3;
    private static int finRepes;
    private static long finHasta, finAccion, finDial;

    private static boolean repetirElFinal() {
        if (System.currentTimeMillis() > finHasta || finRepes >= FIN_REPETIR || ultimaAccion != finAccion || CatMovil.frecuencia() != finDial || motivoNoTransmitir() != null) return false;
        finRepes++;
        txActivo = true;
        return true;
    }
    /** 0.40: ya he enviado mi 73 en este contacto. */
    static volatile boolean envie73 = false;

    static void accionUsuario() { ultimaAccion = System.currentTimeMillis(); }

    // ------------------------------------------------------------------ lo que hace el usuario
    /** Elegir una estación de la lista (tocar una línea). */
    static synchronized String elegir(long inicio, String msg, int snr, double hz, GeneradorFtx.Modo m) {
        String quien = emisorDe(msg);
        if (quien.isEmpty()) return "En ese mensaje no hay un indicativo al que llamar.";
        if (quien.equals(miIndicativo)) return "Ese mensaje es tuyo.";
        accionUsuario();
        boolean otro = !quien.equals(dx);
        // 0.52: la misma estación otra vez (en otra banda, o más tarde) es otro contacto. Si no se empezaba de cero, el segundo no se guardaba
        boolean aqui = dondeVa().equals(dxDonde);
        if (otro || (qsoGuardado || !aqui) && empiezaContacto(msg)) {
            boolean detras = !otro && qsoGuardado && aqui && !mencionaMiIndicativo(msg);
            nuevoContacto();
            trasOtroIgual = detras;
        }
        dxDonde = dondeVa();
        dx = quien;
        String g = gridDe(msg);
        if (!g.isEmpty() || otro) dxGrid = g;
        dxSnr = snr;
        dxHz = (int) Math.round(hz);
        txHz = Math.max(100, Math.min(2950, dxHz));   // como el PC sin «Mantener mi frecuencia»
        primerTurno = !esPrimerTurno(inicio, m);       // se transmite en el turno contrario al suyo
        generarMensajes();
        int paso = mencionaMiIndicativo(msg) ? pasoSiguiente(msg) : 0;
        if (paso >= 0) sel = paso;
        actualizarPlan();
        return "Elegido " + quien + ". Pulsa ACTIVAR TX para llamarle (" + (primerTurno ? "1er" : "2º") + " turno).";
    }

    /** Llamar CQ. Devuelve un motivo si no se puede, o null. La confirmación la pide la pantalla antes. */
    static synchronized String llamarCq() {
        accionUsuario();
        dx = ""; dxGrid = ""; dxSnr = -99;
        nuevoContacto();
        generarMensajes();
        sel = 5;
        return activarTx(true);
    }

    /** Por qué no se puede transmitir ahora (null = se puede). */
    static String motivoNoTransmitir() {
        if (!CatMovil.abierta()) return "Para transmitir hay que conectar la emisora (Contacto → Emisora).";
        if (miIndicativo.length() < 3) return "Configura tu indicativo de operador antes de transmitir.";
        long dial = CatMovil.frecuencia();
        if (dial <= 0) return "No sé en qué frecuencia está la emisora: no se transmite.";
        String banda = Frecuencia.banda(dial / 1_000_000.0);
        if ("CB".equals(banda) || (dial >= 26_000_000 && dial < 28_000_000)) return "En CB no se transmite FT8 desde la app.";
        long desde = dial + Math.max(0, txHz - 10), hasta = dial + txHz + 100;
        for (long[] b : BANDAS_TX) if (desde >= b[0] && hasta <= b[1]) return null;
        return "La frecuencia " + MainActivity.frecCat(dial) + " está fuera de las bandas de radioaficionado: no se transmite.";
    }

    /** Activar (true) o desactivar (false) TX. Devuelve un motivo si no se puede, o null. */
    static synchronized String activarTx(boolean si) {
        accionUsuario();
        if (!si) {
            txActivo = false;
            emisor().ponerPlan(null);
            estado = "TX desactivado" + (emisor().transmitiendo() ? ": termina la transmisión en curso (PARAR la corta ya)." : ".");
            return null;
        }
        String motivo = motivoNoTransmitir();
        if (motivo != null) { txActivo = false; estado = motivo; return motivo; }
        // 0.52: el anterior con esta estación ya está en Mi LOG (o se empezó en otra banda), y se le llama o se le contesta de nuevo sin volver a tocarla: es otro contacto
        if (!txActivo && !dx.isEmpty() && sel < 3 && (qsoGuardado || !dondeVa().equals(dxDonde))) {
            String suyo = sel == 2 ? rstRecibido : "";      // Tx3: su informe acaba de llegar
            boolean detras = sel == 0 && qsoGuardado && dondeVa().equals(dxDonde);
            nuevoContacto();
            trasOtroIgual = detras;
            rstRecibido = suyo;
            dxDonde = dondeVa();
        }
        txActivo = true;
        cqSeguidos = 0;
        CatMovil.aDatosSinMoverse();   // FT8 en DATA (Javier: «tiene que estar en data»)
        actualizarPlan();
        if (txActivo) estado = "TX activo: se transmitirá Tx" + (sel + 1) + " en el " + (primerTurno ? "1er" : "2º") + " turno · PARAR para cortar";
        return txActivo ? null : estado;
    }

    /** PARAR: corta ya. */
    static synchronized void parar(String motivo) {
        txActivo = false;
        finHasta = 0;      // 0.52: parado a propósito: ya no se le repite nada a nadie
        emisor().parar();
        if (motivo != null) estado = motivo;
    }

    static synchronized String afinar(boolean si) {
        accionUsuario();
        if (!si) { emisor().parar(); estado = "Afinar terminado."; return null; }
        if (emisor().transmitiendo()) return "Se está transmitiendo: espera a que termine o pulsa PARAR.";
        String motivo = motivoNoTransmitir();
        if (motivo != null) return motivo;
        txActivo = false;
        emisor().ponerPlan(null);
        CatMovil.aDatosSinMoverse();
        emisor().afinar(txHz);
        estado = "AFINANDO: tono fijo a " + txHz + " Hz (máximo 30 s). PARAR para terminar.";
        // 0.43 (Javier: «afinar no llega a la potencia»): se apunta lo que hay para poder ver la causa
        int pApp = CatMovil.potencia;
        new Thread(() -> {
            try {
                Thread.sleep(1500);
                int pRadio = CatMovil.leerPotencia();
                CatMovil.registro("AFINAR: potencia puesta en la app " + pApp + " W · la emisora dice " + pRadio + " W · nivel TX " + nivel
                        + " (" + String.format(java.util.Locale.ROOT, "%.0f", (nivel - 100) * 0.4) + " dB) · tono " + txHz + " Hz · transmitiendo " + emisor().afinando());
            } catch (Exception ignored) { }
        }, "AfinarRegistro").start();
        return null;
    }

    static synchronized void elegirMensaje(int i) { accionUsuario(); sel = i; actualizarPlan(); }

    static synchronized void ponerTurno(boolean primero) { accionUsuario(); primerTurno = primero; actualizarPlan(); }

    static synchronized void ponerTxHz(int hz) { accionUsuario(); txHz = Math.max(100, Math.min(2950, hz)); actualizarPlan(); }

    // ------------------------------------------------------------------ plan (como actualizarPlan del PC)
    static synchronized void actualizarPlan() {
        EmisorDigitales e = emisor();
        if (!txActivo) { e.ponerPlan(null); return; }
        String motivo = motivoNoTransmitir();
        if (motivo != null) { parar(motivo); return; }
        String texto = txMsg[sel].trim().toUpperCase(Locale.ROOT).replaceAll(" +", " ");
        if (texto.isEmpty()) { parar("El mensaje Tx" + (sel + 1) + " está vacío: no se transmite."); return; }
        GeneradorFtx.Modo m = modo.get();
        if (!texto.equals(cacheTexto) || m != cacheModo) {
            cacheTonos = GeneradorFtx.tonos(codificador, texto, m);
            cacheTexto = texto;
            cacheModo = m;
            cacheSale = null;
            int[] bits = cacheTonos == null ? null : codificador.aBits(texto);
            if (bits != null) {
                String vuelta = codificador.aTexto(bits).mensaje();
                if (vuelta != null && !vuelta.contains("...") && !limpio(vuelta).trim().equals(limpio(texto))) cacheSale = vuelta.trim();
            }
        }
        if (cacheTonos == null) { parar("El mensaje «" + texto + "» no se puede enviar en " + m + "."); return; }
        if (cacheSale != null) { parar("El mensaje «" + texto + "» no se puede enviar entero: solo saldría «" + cacheSale + "»."); return; }
        EmisorDigitales.Plan a = e.plan();
        if (a == null || !a.texto().equals(texto) || a.hz() != txHz || a.modo() != m || a.primerTurno() != primerTurno)
            e.ponerPlan(new EmisorDigitales.Plan(texto, cacheTonos, txHz, m, primerTurno));
    }

    // ------------------------------------------------------------------ lo que llega (como secuencia del PC)
    private static long secuenciaInicio = Long.MIN_VALUE;
    private static final Set<String> secuenciaVistos = new HashSet<>();

    static synchronized void recibido(long inicio, GeneradorFtx.Modo m, List<DescodificadorFt8.Resultado> r) {
        emisor().descodificado(inicio);
        if (inicio != secuenciaInicio) { secuenciaInicio = inicio; secuenciaVistos.clear(); }
        // 0.37 (Javier): lo que manda la estación con la que hablo, junto a lo que envío yo
        if (!dx.isEmpty()) {
            boolean hay = false;
            for (DescodificadorFt8.Resultado x : r) {
                String msg = x.mensaje();
                if (!dx.equals(emisorDe(msg))) continue;
                synchronized (enviados) {
                    boolean ya = false;
                    for (Object[] e : enviados) if (((Long) e[0]) == inicio && msg.equals(e[1])) { ya = true; break; }
                    if (!ya) { enviados.add(0, new Object[]{inicio, msg, m, "RX"}); hay = true; }
                    while (enviados.size() > 40) enviados.remove(enviados.size() - 1);
                }
            }
            if (hay) alCambiar.run();
        }
        if (miIndicativo.length() < 3) return;
        for (DescodificadorFt8.Resultado x : r) {
            String msg = x.mensaje();
            if (!dirigidoAMi(msg)) continue;
            if (!secuenciaVistos.add(msg)) continue;
            String de = limpio(msg.split(" ")[1]);
            if (!pareceIndicativo(de)) continue;
            if (dx.isEmpty()) {
                // llamando CQ: alguien contesta
                if (txActivo && sel == 5 && primero) {
                    long antes = ultimaAccion;
                    elegir(inicio, msg, x.snr(), x.frecuencia(), m);
                    anotar(de, inicio, msg, "RX", x.snr(), x.frecuencia(), m);   // 0.38: registro de la sesión
                    ultimaAccion = antes;   // no cuenta como si lo hubiera hecho el operador
                    qsoInicio = inicio;
                    estado = "Contesto a " + de;
                    actualizarPlan();
                    return;
                }
                continue;
            }
            if (!de.equals(dx)) continue;
            anotar(de, inicio, msg, "RX", x.snr(), x.frecuencia(), m);   // 0.38: registro de la sesión (solo lo que me manda a mí)
            alCambiar.run();
            if (trasOtroIgual) {      // 0.52: lo primero que dice desde que se le llama otra vez. Si es el final del de antes, ese ya está en Mi LOG: no se guarda dos veces
                trasOtroIgual = false;
                if (!empiezaContacto(msg) && (qsoInicio == 0 || msg.endsWith(" RR73") || msg.endsWith(" RRR") || msg.endsWith(" 73"))) qsoGuardado = true;
            }
            if (qsoInicio == 0) qsoInicio = inicio;
            if (!auto) continue;
            int paso = pasoSiguiente(msg);
            primerTurno = !esPrimerTurno(inicio, m);
            // 0.52: ya está en Mi LOG y me repite su final: no me ha oído
            if (qsoGuardado && paso == 3 && txActivo && ++finRepes > FIN_REPETIR) paso = 4;      // sigue sin oírme: el 73 y se termina
            boolean repito = qsoGuardado && paso >= 3 && !txActivo && repetirElFinal();
            if (repito) estado = de + " no te ha oído: se le repite el " + (paso == 3 ? "RR73" : "73");
            if (paso >= 0) {
                // 0.40: si me manda RR73 (o RRR), el contacto ya va a Mi LOG; después envío mi 73
                String ult = msg.trim().endsWith(" RR73") || msg.trim().endsWith(" RRR") ? "si" : "";
                if (!ult.isEmpty() && !qsoGuardado) guardarContacto(m);
                sel = paso;
                if (!txActivo) estado = de + " te ha contestado: pulsa ACTIVAR TX para enviarle Tx" + (paso + 1);
            } else if (txActivo && !envie73) {
                // 0.39/0.40 (Javier): me manda 73: va a Mi LOG y le contesto con mi 73; se para al enviarlo
                if (!qsoGuardado) guardarContacto(m);
                sel = 4;
                estado = de + " ha enviado 73: envío mi 73 para terminar.";
            } else {
                if (!qsoGuardado) guardarContacto(m);
                if (txActivo) parar("Contacto con " + de + " terminado y guardado en Mi LOG.");
                else estado = "Contacto con " + de + " terminado.";
            }
            actualizarPlan();
        }
    }

    /** El emisor ha terminado (como transmitido del PC). */
    private static synchronized void transmitido(long inicio, EmisorDigitales.Plan p, boolean completo) {
        if (p == null) { estado = "Afinar terminado."; return; }
        synchronized (enviados) {
            enviados.add(0, new Object[]{inicio, p.texto(), p.modo(), "TX"});
            while (enviados.size() > 40) enviados.remove(enviados.size() - 1);
        }
        {   // 0.38: registro de la sesión, en el grupo de la estación a la que va (o en «CQ»)
            String[] w = p.texto().trim().split(" ");
            anotar(w.length > 0 && (w[0].equals("CQ") || w[0].equals("QRZ")) ? "CQ" : w.length > 0 ? limpio(w[0]) : "", inicio, p.texto(), "TX", -99, txHz, p.modo());
        }
        if (!completo) { estado = "Transmisión cortada."; return; }
        String t = p.texto();
        if (t.startsWith("CQ ")) {
            cqSeguidos++;
            if (cqSeguidos >= MAX_CQ && txActivo) { parar("Nadie ha contestado a " + MAX_CQ + " CQ seguidos: transmisión parada (protección)."); return; }
        } else cqSeguidos = 0;
        if (!dx.isEmpty() && limpio(t).startsWith(dx + " " + miIndicativo + " ")) {
            if (qsoInicio == 0) qsoInicio = inicio;
            // 0.40 (Javier): con el RR73 el contacto ya va a Mi LOG, pero no se para: siempre se envía después el 73
            if ((t.endsWith(" RR73") || t.endsWith(" RRR")) && txActivo && auto) {
                if (!qsoGuardado) guardarContacto(p.modo());
                sel = 4;
                estado = "Contacto con " + dx + " guardado en Mi LOG: envío 73 para terminar.";
                actualizarPlan();
            } else if (t.endsWith(" 73") || ((t.endsWith(" RR73") || t.endsWith(" RRR")) && !txActivo)) {
                if (t.endsWith(" 73") && txActivo && auto && qsoGuardado && sel == 3) return;      // 0.52: mientras salía el 73 se ha visto que repite: no ha oído el RR73
                if (t.endsWith(" 73")) envie73 = true;
                if (!qsoGuardado) guardarContacto(p.modo());
                if (!t.endsWith(" RRR") && txActivo) {
                    if (auto) { finHasta = System.currentTimeMillis() + 5 * (p.modo() == GeneradorFtx.Modo.FT4 ? 7500 : 15000); finAccion = ultimaAccion; finDial = CatMovil.frecuencia(); }      // 0.52
                    txActivo = false;
                    emisor().ponerPlan(null);
                    estado = "Contacto con " + dx + " terminado y guardado en Mi LOG.";
                }
            }
        }
    }

    private static void guardarContacto(GeneradorFtx.Modo m) {
        if (dx.isEmpty()) return;
        qsoGuardado = true;
        synchronized (registro) {   // 0.38: en el registro de la sesión, «Terminado · en Mi LOG»
            Object[] gr = registro.get(dx);
            if (gr == null) { gr = new Object[]{new java.util.ArrayList<Object[]>(), new long[]{System.currentTimeMillis()}, new boolean[1]}; registro.put(dx, gr); }
            ((boolean[]) gr[2])[0] = true;
        }
        Guardador g = guardador;
        long dial = CatMovil.frecuencia();
        long cuando = qsoInicio > 0 ? qsoInicio : System.currentTimeMillis();
        if (g != null) g.guardar(dx, dxGrid, rstEnviado, rstRecibido, cuando, dial > 0 ? dial + txHz : 0, m);
        CatMovil.registro("FT8: contacto guardado con " + dx + " (enviado " + rstEnviado + ", recibido " + rstRecibido + ")");
    }

    // ------------------------------------------------------------------ vigilante (como cadaRato del PC)
    private static void vigilar() {
        while (true) {
            try { Thread.sleep(500); } catch (InterruptedException e) { return; }
            try {
                EmisorDigitales e = emisor;
                if (e == null) continue;
                if (e.transmitiendo() && !CatMovil.abierta()) { parar("Se ha perdido la emisora (CAT): transmisión cortada."); alCambiar.run(); }
                if (txActivo && System.currentTimeMillis() - ultimaAccion > VIGILANTE_MS) {
                    parar("Transmisión parada: 6 minutos sin tocar nada (protección). Pulsa ACTIVAR TX para seguir.");
                    alCambiar.run();
                }
                if (txActivo) actualizarPlan();
            } catch (Throwable ignored) { }
        }
    }
}
