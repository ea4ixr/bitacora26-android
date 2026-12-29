package es.bitacora26.movil;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Clústeres de DX de internet (URE, DXFun, RBN) por telnet, copiado de ClustersDX del programa del PC.
 * Solo se leen los avisos: se entra con el indicativo y no se manda nada más (salvo «sh/dx 100» para ver los últimos).
 * Sin nada de Android: así se puede probar en el ordenador.
 */
final class ClusterDx {

    /** Un clúster: id (el del PC), nombre de la pestaña y dirección. */
    static final class Fuente {
        final String id, nombre, host;
        final int puerto;
        Fuente(String id, String nombre, String host, int puerto) { this.id = id; this.nombre = nombre; this.host = host; this.puerto = puerto; }
    }

    static final Fuente[] FUENTES = {
            new Fuente("URE", "URE", "ea4ure.com", 7300),
            new Fuente("DXFUN", "DXFun", "dxfun.com", 8000),
            new Fuente("RBN", "RBN", "telnet.reversebeacon.net", 7000)};

    static Fuente fuente(String id) {
        for (Fuente f : FUENTES) if (f.id.equals(id)) return f;
        return null;
    }

    /** Un aviso. ms = hora UTC del aviso; hz = frecuencia; fuente = nombre del clúster («URE», «Bitácora 26», «Cluster CB»...). */
    static final class Aviso {
        final long ms, hz;
        final String dx, modo, comentario, avisa, fuente, iso, pais, continente, banda;
        // Solo para los operadores de Bitácora 26 en el aire: lo que dice su ficha
        String nombre = "", qth = "", grid = "";
        String ref = "", lugar = "";      // 0.52: POTA y SOTA: la referencia y el nombre del parque o la cima (y en «grid», su locator, si se sabe)
        Aviso(long ms, long hz, String dx, String modo, String comentario, String avisa, String fuente,
              String iso, String pais, String continente, String banda) {
            this.ms = ms; this.hz = hz; this.dx = dx; this.modo = modo; this.comentario = comentario; this.avisa = avisa;
            this.fuente = fuente; this.iso = iso; this.pais = pais; this.continente = continente; this.banda = banda;
        }
    }

    /** País de un indicativo ({ISO, entidad} o null) y continente de una entidad. Lo pone la app (Paises). */
    interface Paises {
        String[] de(String indicativo, String banda);
        String continente(String entidad);
    }

    interface Oyente {
        void aviso(Aviso a);
        void estado(String fuenteId, boolean conectado, String texto);
    }

    private final Oyente oyente;
    private final Paises paises;
    private final Map<String, Conexion> conexiones = new ConcurrentHashMap<>();

    ClusterDx(Oyente oyente, Paises paises) { this.oyente = oyente; this.paises = paises; }

    /** Entra en el clúster con el indicativo (y la contraseña, si la pide y la hay). Si ya estaba, no hace nada. */
    void conectar(Fuente f, String indicativo, String clave) {
        if (conexiones.containsKey(f.id)) return;
        if (indicativo == null || indicativo.trim().isEmpty()) {
            oyente.estado(f.id, false, "falta tu indicativo (Más → Mi indicativo)");
            return;
        }
        Conexion c = new Conexion(f, indicativo.trim().toUpperCase(Locale.ROOT), clave);
        conexiones.put(f.id, c);
        c.start();
    }

    void parar(String id) {
        Conexion c = conexiones.remove(id);
        if (c != null) c.cerrar();
    }

    void pararTodo() { for (String id : new ArrayList<>(conexiones.keySet())) parar(id); }

    boolean tiene(String id) { return conexiones.containsKey(id); }

    // ---------------------------------------------------------------------------------------------------------
    /** Una conexión telnet: entra con el indicativo, lee los avisos y, si se corta, vuelve a probar al rato. */
    private final class Conexion extends Thread {
        private final Fuente f;
        private final String indicativo, clave;
        private volatile boolean seguir = true;
        private volatile Socket so;
        private boolean historial;

        Conexion(Fuente f, String indicativo, String clave) {
            super("ClusterDx-" + f.id);
            setDaemon(true);
            this.f = f;
            this.indicativo = indicativo;
            this.clave = clave;
        }

        void cerrar() {
            seguir = false;
            try { if (so != null) so.close(); } catch (Exception ignored) { }
            interrupt();
        }

        @Override public void run() {
            int espera = 15;
            String motivo = "";
            while (seguir) {
                try {
                    oyente.estado(f.id, false, "conectando…");
                    so = new Socket();
                    so.connect(new InetSocketAddress(f.host, f.puerto), 10000);
                    so.setSoTimeout(1500);
                    leer(so.getInputStream(), so.getOutputStream());
                    espera = 15;
                    motivo = "el clúster ha cortado";
                } catch (Exception e) {
                    if (!seguir) break;
                    motivo = "sin conexión";
                    oyente.estado(f.id, false, motivo);
                } finally {
                    try { if (so != null) so.close(); } catch (Exception ignored) { }
                }
                if (!seguir) break;
                oyente.estado(f.id, false, motivo + " · se reintenta en " + espera + " s");
                try { Thread.sleep(espera * 1000L); } catch (InterruptedException e) { break; }
                espera = Math.min(espera * 2, 300);
            }
            oyente.estado(f.id, false, "desconectado");
        }

        private void leer(InputStream in, OutputStream out) throws IOException {
            StringBuilder linea = new StringBuilder();
            boolean entrado = false;
            long inicio = System.currentTimeMillis(), ultimoDato = inicio;
            while (seguir) {
                int b;
                try { b = in.read(); ultimoDato = System.currentTimeMillis(); }
                catch (SocketTimeoutException t) {
                    if (System.currentTimeMillis() - ultimoDato > 10 * 60_000L) throw new IOException("10 minutos sin recibir nada");
                    if (!entrado && pidePorIndicativo(linea.toString())) { mandar(out); entrado = true; linea.setLength(0); }
                    else if (entrado && pideContrasena(linea.toString())) { mandarContrasena(out); linea.setLength(0); }
                    else if (entrado && !historial && esPrompt(linea.toString())) pedirHistorial(out);
                    else if (!entrado && System.currentTimeMillis() - inicio > 5000) { mandar(out); entrado = true; }
                    continue;
                }
                if (b < 0) throw new EOFException("el clúster ha cerrado la conexión");
                if (b == 255) {   // órdenes de telnet (IAC): se ignoran
                    int cmd = in.read();
                    if (cmd >= 251 && cmd <= 254) in.read();
                    continue;
                }
                if (b == '\n' || b == '\r') {
                    String l = linea.toString();
                    linea.setLength(0);
                    if (l.trim().isEmpty()) continue;
                    if (!entrado && pidePorIndicativo(l)) { mandar(out); entrado = true; continue; }
                    if (entrado && pideContrasena(l)) { mandarContrasena(out); continue; }
                    if (entrado && !historial && esPrompt(l)) { pedirHistorial(out); continue; }
                    Aviso a = interpretar(l, f.nombre, paises);
                    if (a == null) a = interpretarHistorial(l, f.nombre, paises);
                    if (a != null) {
                        if (!entrado) entrado = true;
                        oyente.aviso(a);
                    } else if (entrado) {
                        oyente.estado(f.id, true, "conectado como " + indicativo);
                    }
                    continue;
                }
                if (linea.length() < 400) linea.append((char) b);
            }
        }

        private void mandarContrasena(OutputStream out) throws IOException {
            if (clave == null || clave.isEmpty()) { oyente.estado(f.id, true, "el clúster pide contraseña (ponla en el PC: Servicios online)"); return; }
            out.write((clave + "\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
        }

        /** Al entrar, se piden los últimos avisos (sh/dx) para no empezar con la lista vacía. RBN no lo admite. */
        private void pedirHistorial(OutputStream out) throws IOException {
            historial = true;
            if ("RBN".equals(f.id)) return;
            out.write("sh/dx 100\r\n".getBytes(StandardCharsets.US_ASCII));
            out.flush();
        }

        private void mandar(OutputStream out) throws IOException {
            historial = false;
            out.write((indicativo + "\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            oyente.estado(f.id, true, "conectado como " + indicativo);
        }
    }

    /** Línea de espera de órdenes del clúster, p. ej. «EA4IXR de EA4URE-2 18-Nov-2026 1904Z dxspider >». */
    static boolean esPrompt(String l) {
        String s = l.trim();
        return s.endsWith(">") && s.toLowerCase(Locale.ROOT).contains(" de ") && !s.startsWith("DX de");
    }

    static boolean pideContrasena(String l) {
        String s = l.trim().toLowerCase(Locale.ROOT);
        return s.endsWith("password:") || s.endsWith("password :") || s.endsWith("contraseña:") || s.matches(".*password\\s*[:>]\\s*$");
    }

    static boolean pidePorIndicativo(String l) {
        String s = l.trim().toLowerCase(Locale.ROOT);
        return s.endsWith("login:") || s.endsWith("call:") || s.endsWith("callsign:") || s.contains("enter your call")
                || s.endsWith("indicativo:") || s.matches(".*(login|call|callsign)\\s*[:>]\\s*$");
    }

    // Avisos antiguos que contesta «sh/dx»:  "  7155.0  3X4U        18-Nov-2026 2144Z  up 201 loud     <KN9P>"
    private static final Pattern HIST = Pattern.compile(
            "^\\s*(\\d+(?:\\.\\d+)?)\\s+([A-Za-z0-9/]+)\\s+(\\d{1,2})-([A-Za-z]{3})-(\\d{4})\\s+(\\d{4})Z\\s*(.*?)\\s*<([A-Za-z0-9/#\\-]+)>\\s*$");

    static Aviso interpretarHistorial(String linea, String fuente, Paises paises) {
        Matcher m = HIST.matcher(linea);
        if (!m.matches()) return null;
        try {
            long hz = Math.round(Double.parseDouble(m.group(1)) * 1000);
            if (hz < 100_000) return null;
            SimpleDateFormat f = new SimpleDateFormat("d-MMM-yyyy HHmm", Locale.ENGLISH);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            long cuando = f.parse(m.group(3) + "-" + m.group(4) + "-" + m.group(5) + " " + m.group(6)).getTime();
            String dx = m.group(2).toUpperCase(Locale.ROOT), comentario = m.group(7).trim();
            return nuevo(cuando, hz, dx, comentario, m.group(8).toUpperCase(Locale.ROOT).replace("-#", ""), fuente, paises);
        } catch (Exception e) {
            return null;
        }
    }

    // "DX de EA4ZZB:     14025.0  3Y9ZZA       UP 2 fuerte en EA          1842Z"
    private static final Pattern SPOT = Pattern.compile(
            "^DX de\\s+([A-Za-z0-9/#\\-]+):?\\s+(\\d+(?:\\.\\d+)?)\\s+([A-Za-z0-9/]+)\\s+(.*?)\\s*(\\d{4})Z.*$", Pattern.CASE_INSENSITIVE);

    static Aviso interpretar(String linea, String fuente, Paises paises) {
        Matcher m = SPOT.matcher(linea.trim());
        if (!m.matches()) return null;
        double khz;
        try { khz = Double.parseDouble(m.group(2)); } catch (NumberFormatException e) { return null; }
        long hz = Math.round(khz * 1000);
        if (hz < 100_000) return null;
        String dx = m.group(3).toUpperCase(Locale.ROOT);
        String comentario = m.group(4).trim();
        String avisa = m.group(1).toUpperCase(Locale.ROOT).replace("-#", "");
        // Hora del aviso (HHMM UTC) en el día de hoy; si queda en el futuro, era de ayer
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        long ahora = c.getTimeInMillis();
        int hh = Integer.parseInt(m.group(5).substring(0, 2)), mm = Integer.parseInt(m.group(5).substring(2));
        c.set(Calendar.HOUR_OF_DAY, Math.min(hh, 23));
        c.set(Calendar.MINUTE, Math.min(mm, 59));
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        if (c.getTimeInMillis() > ahora + 5 * 60_000L) c.add(Calendar.DAY_OF_MONTH, -1);
        return nuevo(c.getTimeInMillis(), hz, dx, comentario, avisa, fuente, paises);
    }

    private static Aviso nuevo(long ms, long hz, String dx, String comentario, String avisa, String fuente, Paises paises) {
        String banda = banda(hz);
        String[] p = paises == null ? null : paises.de(dx, banda);
        String iso = p == null ? "" : p[0], entidad = p == null ? "" : p[1];
        return new Aviso(ms, hz, dx, modo(hz, comentario), comentario, avisa, fuente, iso, entidad,
                paises == null ? "" : paises.continente(entidad), banda);
    }

    // ---------------------------------------------------------------------------------------------------------
    private static final long[][] BANDAS = {
            {1_800_000, 2_000_000}, {3_500_000, 4_000_000}, {5_250_000, 5_450_000}, {7_000_000, 7_300_000},
            {10_100_000, 10_150_000}, {14_000_000, 14_350_000}, {18_068_000, 18_168_000}, {21_000_000, 21_450_000},
            {24_890_000, 24_990_000}, {26_000_000, 27_999_999}, {28_000_000, 29_700_000}, {50_000_000, 54_000_000},
            {144_000_000, 148_000_000}, {430_000_000, 440_000_000}};
    private static final String[] NOMBRES = {"160m", "80m", "60m", "40m", "30m", "20m", "17m", "15m", "12m", "CB", "10m", "6m", "2m", "70cm"};

    static String banda(long hz) {
        for (int i = 0; i < BANDAS.length; i++) if (hz >= BANDAS[i][0] && hz <= BANDAS[i][1]) return NOMBRES[i];
        return "";
    }

    private static final long[] FT8 = {1_840_000, 3_573_000, 5_357_000, 7_074_000, 10_136_000, 14_074_000, 18_100_000, 21_074_000, 24_915_000, 28_074_000, 50_313_000, 144_174_000};
    private static final long[] FT4 = {3_575_000, 7_047_500, 10_140_000, 14_080_000, 18_104_000, 21_140_000, 24_919_000, 28_180_000, 50_318_000};
    private static final long[][] CW = {{1_800_000, 1_838_000}, {3_500_000, 3_570_000}, {7_000_000, 7_040_000}, {10_100_000, 10_130_000},
            {14_000_000, 14_070_000}, {18_068_000, 18_095_000}, {21_000_000, 21_070_000}, {24_890_000, 24_915_000},
            {28_000_000, 28_070_000}, {50_000_000, 50_100_000}, {144_000_000, 144_150_000}};

    /** Modo: el que diga el comentario y, si no dice nada, el que toca por la frecuencia. */
    static String modo(long hz, String comentario) {
        String c = " " + comentario.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", " ") + " ";
        String[][] palabras = {{" FT8 ", "FT8"}, {" FT4 ", "FT4"}, {" CW ", "CW"}, {" WPM ", "CW"}, {" RTTY ", "RTTY"},
                {" PSK", "Otros digitales"}, {" JT65", "Otros digitales"}, {" JT9 ", "Otros digitales"}, {" MSK144 ", "Otros digitales"},
                {" SSTV ", "Otros digitales"}, {" Q65 ", "Otros digitales"}, {" OLIVIA ", "Otros digitales"}, {" FM ", "FM"},
                {" AM ", "AM"}, {" SSB ", "SSB"}, {" USB ", "SSB"}, {" LSB ", "SSB"}};
        for (String[] p : palabras) if (c.contains(p[0])) return p[1];
        for (long f : FT8) if (Math.abs(hz - f) <= 3000) return "FT8";
        for (long f : FT4) if (Math.abs(hz - f) <= 3000) return "FT4";
        for (long[] r : CW) if (hz >= r[0] && hz < r[1]) return "CW";
        if (hz >= 26_965_000 && hz <= 27_405_000) return "SSB";
        if (hz >= 145_000_000 && hz <= 146_000_000 || hz >= 430_000_000) return "FM";
        return "SSB";
    }

    static boolean esFonia(String modo) { return "SSB".equals(modo) || "USB".equals(modo) || "LSB".equals(modo) || "AM".equals(modo) || "FM".equals(modo); }

    /** Frecuencia en kHz con puntos de miles (14.205,0), como en la ventana del PC. */
    static String frecuencia(long hz) {
        if (hz <= 0) return "—";
        java.text.DecimalFormatSymbols sim = new java.text.DecimalFormatSymbols(Locale.ROOT);
        sim.setGroupingSeparator('.');
        sim.setDecimalSeparator(',');
        return new java.text.DecimalFormat("#,##0.0", sim).format(hz / 1000.0);
    }

    // ---------------------------------------------------------------------------------------------------------
    /** Lo que devuelve el servidor de Bitácora 26 en «anuncios» (Cluster CB y anuncios DX): cada objeto entre llaves. */
    static List<String> objetos(String cuerpo, String lista) {
        List<String> r = new ArrayList<>();
        int ini = cuerpo == null ? -1 : cuerpo.indexOf("\"" + lista + "\"");
        if (ini < 0) return r;
        Matcher m = Pattern.compile("\\{[^{}]*\\}").matcher(cuerpo.substring(ini));
        while (m.find()) r.add(m.group());
        return r;
    }
}
