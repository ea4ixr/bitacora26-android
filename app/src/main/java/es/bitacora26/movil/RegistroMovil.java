package es.bitacora26.movil;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Registro de lo que hace la app (0.41, 17-dic-2026, pedido por Javier), igual que el del PC (2.22).
 *  - Un archivo por día (registros/registro-AAAA-MM-DD.txt, dentro de la app); se guardan 7 días; como mucho 2 MB por día.
 *  - Apunta los fallos (con dónde fallaron), lo que la app escribe como error y lo que pasa con la emisora.
 *  - Nunca apunta contraseñas ni claves (se tapan).
 *  - Si hay un fallo y está activado (por defecto sí; Más → Ajustes), manda lo último a Bitácora 26.
 *    Si la app se cierra por el fallo, se manda al abrirla la próxima vez. Como mucho 1 vez por hora y 5 al día.
 * Nada de esto puede romper la app.
 */
final class RegistroMovil {
    private RegistroMovil() { }

    static final String URL_INFORME = "https://bitacora26.es/api/cuentas/informe_fallos";
    private static final long MAX_DIA = 2L * 1024 * 1024;
    private static final int MAX_ENVIO = 400 * 1024;
    private static File carpeta;
    private static SharedPreferences prefs;
    private static final Object CANDADO = new Object();
    private static final ThreadLocal<Boolean> DENTRO = new ThreadLocal<>();
    private static String diaLleno = "";
    private static volatile long ultimoEnvio = 0;
    private static volatile int enviosHoy = 0;
    private static volatile String diaEnvios = "";
    private static volatile boolean pendiente = false;

    private static final Pattern SECRETO = Pattern.compile(
            "(?i)((?:pass(?:word)?|passwd|clave|contrase(?:ñ|n)a|pin|token|secret|api[_-]?key|session|cookie|authorization|priv(?:ada)?)\"?\\s*[:=]\\s*\"?)[^\\s\",;&]+");

    static synchronized void iniciar(Context c, SharedPreferences p) {
        if (carpeta != null) return;
        try {
            prefs = p;
            carpeta = new File(c.getFilesDir(), "registros");
            carpeta.mkdirs();
            limpiarViejos();
            System.setErr(new PrintStream(new Copia(System.err), true, "UTF-8"));
            Thread.UncaughtExceptionHandler antes = Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
                error("La app se ha cerrado por un fallo en «" + t.getName() + "»", e, false);
                try { prefs.edit().putString("falloPendiente", "La app se cerró: " + e).commit(); } catch (Throwable ignored) { }
                if (antes != null) antes.uncaughtException(t, e);
            });
            info("=== Se abre Bitácora 26 móvil " + MainActivity.VERSION + " · Android " + Build.VERSION.RELEASE + " · " + Build.MANUFACTURER + " " + Build.MODEL + " ===");
            // Si la última vez se cerró por un fallo, se manda ahora
            String f = prefs.getString("falloPendiente", "");
            if (!f.isEmpty()) {
                prefs.edit().remove("falloPendiente").apply();
                if (autoActivado()) new Thread(() -> enviar("Automático: " + f), "EnvioRegistro").start();
            }
        } catch (Throwable ignored) { }
    }

    static File carpeta() { return carpeta; }

    static boolean autoActivado() { return prefs == null || prefs.getBoolean("fallosAuto", true); }

    static void ponerAuto(boolean si) { if (prefs != null) prefs.edit().putBoolean("fallosAuto", si).apply(); }

    static void info(String t) { linea("INFO", t); }

    static void error(String t, Throwable e) { error(t, e, true); }

    private static void error(String t, Throwable e, boolean avisar) {
        StringWriter sw = new StringWriter();
        if (e != null) e.printStackTrace(new PrintWriter(sw));
        linea("ERROR", t + (e == null ? "" : "\n" + sw.toString().trim()));
        if (avisar) hayFallo(t + (e == null ? "" : ": " + e));
    }

    static String tapar(String t) { return SECRETO.matcher(t).replaceAll("$1***"); }

    private static String hoy() { return new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date()); }

    private static File archivoDe(String dia) { return new File(carpeta, "registro-" + dia + ".txt"); }

    private static void limpiarViejos() {
        File[] fs = carpeta.listFiles();
        if (fs == null) return;
        long limite = System.currentTimeMillis() - 7 * 86400_000L;
        for (File f : fs) if (f.getName().startsWith("registro-") && f.lastModified() < limite) f.delete();
    }

    private static void linea(String nivel, String texto) {
        if (carpeta == null || texto == null || Boolean.TRUE.equals(DENTRO.get())) return;
        DENTRO.set(true);
        try {
            synchronized (CANDADO) {
                String dia = hoy();
                if (dia.equals(diaLleno)) return;
                File f = archivoDe(dia);
                boolean nuevo = !f.exists();
                String h = new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(new Date());
                try (Writer w = new OutputStreamWriter(new FileOutputStream(f, true), StandardCharsets.UTF_8)) {
                    if (f.length() > MAX_DIA) {
                        diaLleno = dia;
                        w.write(h + " AVISO Registro lleno (2 MB): no se apunta nada más hasta mañana.\n");
                    } else w.write(h + " " + nivel + " " + tapar(texto) + "\n");
                }
                if (nuevo) limpiarViejos();
            }
        } catch (Throwable ignored) {
        } finally {
            DENTRO.set(false);
        }
    }

    /** Lo que la app escribe como error (System.err): al registro, y si es un fallo, se avisa. */
    private static final class Copia extends OutputStream {
        private final PrintStream original;
        private final ByteArrayOutputStream buf = new ByteArrayOutputStream();

        Copia(PrintStream o) { original = o; }

        @Override public synchronized void write(int b) {
            try { original.write(b); } catch (Throwable ignored) { }
            if (b == '\n') soltar(); else if (b != '\r') buf.write(b);
            if (buf.size() > 16_000) soltar();
        }

        private void soltar() {
            String t;
            try { t = buf.toString("UTF-8"); } catch (Exception e) { t = ""; }
            buf.reset();
            if (t.trim().isEmpty()) return;
            linea("ERR", t);
            if (t.contains("Exception") || t.startsWith("\tat ") || t.contains("Error:")) hayFallo(t.length() > 200 ? t.substring(0, 200) : t);
        }
    }

    private static void hayFallo(String motivo) {
        if (pendiente || Boolean.TRUE.equals(DENTRO.get()) || !autoActivado()) return;
        long ahora = System.currentTimeMillis();
        String d = hoy();
        if (!d.equals(diaEnvios)) { diaEnvios = d; enviosHoy = 0; }
        if (ahora - ultimoEnvio < 3600_000L || enviosHoy >= 5) return;
        pendiente = true;
        Thread t = new Thread(() -> {
            try { Thread.sleep(60_000); } catch (InterruptedException ignored) { }
            ultimoEnvio = System.currentTimeMillis();
            enviosHoy++;
            enviar("Automático: " + motivo);
            pendiente = false;
        }, "EnvioRegistro");
        t.setDaemon(true);
        t.start();
    }

    static String idEquipo() {
        if (prefs == null) return "00000000";
        String id = prefs.getString("fallosId", "");
        if (!id.matches("[0-9a-f]{8}")) {
            id = String.format(Locale.ROOT, "%08x", new java.security.SecureRandom().nextInt());
            prefs.edit().putString("fallosId", id).apply();
        }
        return id;
    }

    static String ultimo() {
        StringBuilder sb = new StringBuilder();
        try {
            synchronized (CANDADO) {
                String d = hoy();
                File h = archivoDe(d);
                if (h.length() < MAX_ENVIO / 2) {
                    String ayer = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date(System.currentTimeMillis() - 86400_000L));
                    File a = archivoDe(ayer);
                    if (a.isFile()) sb.append("---- ").append(ayer).append(" ----\n").append(leerFinal(a, MAX_ENVIO / 2));
                }
                if (h.isFile()) sb.append("---- ").append(d).append(" ----\n").append(leerFinal(h, MAX_ENVIO));
            }
        } catch (Throwable ignored) { }
        String t = sb.toString();
        return t.length() > MAX_ENVIO ? t.substring(t.length() - MAX_ENVIO) : t;
    }

    private static String leerFinal(File f, int max) throws java.io.IOException {
        byte[] b = new byte[(int) Math.min(f.length(), Integer.MAX_VALUE)];
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            int n = 0, r;
            while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) n += r;
        }
        int desde = Math.max(0, b.length - max);
        return new String(b, desde, b.length - desde, StandardCharsets.UTF_8);
    }

    private static String json(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : (s == null ? "" : s).toCharArray()) {
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default: if (c < 0x20) b.append(String.format(Locale.ROOT, "\\u%04x", (int) c)); else b.append(c);
            }
        }
        return b.toString();
    }

    /** Manda el registro (en un hilo aparte). Devuelve el código HTTP (200 = bien) o -1 sin conexión. */
    static int enviar(String motivo) {
        try {
            String texto = ultimo();
            if (texto.trim().isEmpty()) return 0;
            String op = prefs == null ? "" : prefs.getString("operador", "");
            String cuerpo = "{\"i\":\"" + idEquipo() + "\",\"p\":\"MOVIL\",\"v\":\"" + json(MainActivity.VERSION)
                    + "\",\"s\":\"" + json("Android " + Build.VERSION.RELEASE) + "\",\"o\":\"" + json(op)
                    + "\",\"e\":\"" + json(Build.MANUFACTURER + " " + Build.MODEL) + "\",\"n\":\"" + json(motivo)
                    + "\",\"t\":\"" + json(texto) + "\"}";
            HttpURLConnection c = (HttpURLConnection) new URL(URL_INFORME).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(40000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            try (OutputStream o = c.getOutputStream()) { o.write(cuerpo.getBytes(StandardCharsets.UTF_8)); }
            int r = c.getResponseCode();
            c.disconnect();
            info("Registro enviado a Bitácora 26 (" + r + "): " + motivo);
            return r;
        } catch (Throwable e) {
            info("No se ha podido enviar el registro: " + e.getMessage());
            return -1;
        }
    }
}
