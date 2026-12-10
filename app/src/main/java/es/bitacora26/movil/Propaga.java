package es.bitacora26.movil;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.SSLSocketFactory;

/**
 * Propagación, copiada de la del programa del PC (versión 2.01): qué bandas están abiertas AHORA desde (y hacia) el país
 * del operador. Digital y CW: PSK Reporter en directo por MQTT (una conexión, solo mientras se ve la pantalla, filtrada al
 * país; nombre «Bitacora26-INDICATIVO-xxxx»; keepalive 60 s). Fonía: los anuncios en SSB del clúster y la fuerza de las
 * señales de FT8. Previsión: N0NBH (hamqsl.com), como mucho una vez por hora. Sin nada de Android: se puede probar en el PC.
 */
final class Propaga {
    private Propaga() { }

    static final String[] BANDAS = {"160m", "80m", "60m", "40m", "30m", "20m", "17m", "15m", "12m", "10m", "6m", "4m", "2m"};
    static final int[] COLORES = {0xff9575cd, 0xffb39ddb, 0xff90a4ae, 0xff64b5f6, 0xff4dd0e1, 0xff5fd38a, 0xffc5e1a5,
            0xffffd54f, 0xffffb74d, 0xffff8a65, 0xfff06292, 0xffce93d8, 0xffe0e0e0};

    /** Una recepción: quién transmite, quién oye, banda, modo y la señal (dB). salen = la transmite alguien de mi país. */
    static final class Senal {
        final long ms;
        final String banda, modo, tx, txLoc, rx, rxLoc;
        final int snr;
        final boolean salen, oyen;
        Senal(long ms, String banda, String modo, int snr, String tx, String txLoc, String rx, String rxLoc, boolean salen, boolean oyen) {
            this.ms = ms; this.banda = banda; this.modo = modo; this.snr = snr; this.tx = tx; this.txLoc = txLoc;
            this.rx = rx; this.rxLoc = rxLoc; this.salen = salen; this.oyen = oyen;
        }
    }

    /** Estado de una banda en la tabla. */
    static final class Fila {
        final String banda, estadoDigital, estadoCw, fonia, notaFonia, prevision, masLejos;
        final int digital, cw;
        Fila(String banda, int digital, String estadoDigital, int cw, String estadoCw, String fonia, String notaFonia, String prevision, String masLejos) {
            this.banda = banda; this.digital = digital; this.estadoDigital = estadoDigital; this.cw = cw; this.estadoCw = estadoCw;
            this.fonia = fonia; this.notaFonia = notaFonia; this.prevision = prevision; this.masLejos = masLejos;
        }
    }

    /** Lo que pone la app: locator → {lat, lon}, distancia y país de un indicativo. */
    interface Ayuda {
        double[] grid(String locator);
        int km(double[] a, double[] b);
        String pais(String indicativo, String banda);   // nombre del país para «Más lejos» (o null)
    }

    static String estado(int n, int minutos) {
        double f = Math.max(0.34, minutos / 15.0);   // los umbrales son para 15 minutos
        if (n <= 0) return "Cerrada";
        if (n <= Math.round(5 * f)) return "Floja";
        if (n <= Math.round(20 * f)) return "Abierta";
        return "Muy abierta";
    }

    /** Fonía estimada con la mejor señal de FT8/FT4 en la banda: SSB necesita unos +10 dB y FT8 se descifra a −21 dB. */
    static String foniaPorSnr(Integer mejorSnr) {
        if (mejorSnr == null) return null;
        if (mejorSnr >= 0) return "Posible";
        if (mejorSnr >= -12) return "Difícil";
        return "Solo digitales";
    }

    static List<Fila> calcular(List<Senal> todas, long ahoraMs, int minutos, boolean verSalen, String modo, double[] casa,
                               Map<String, Integer> ssbCluster, Map<String, Integer> cwCluster, Map<String, String> prevision, Ayuda ay) {
        long desde = ahoraMs - minutos * 60_000L;
        List<Fila> r = new ArrayList<>();
        for (String b : BANDAS) {
            Set<String> parDig = new HashSet<>(), parCw = new HashSet<>();
            Integer mejor = null;
            double kmMax = -1;
            String lejos = "—";
            for (Senal s : todas) {
                if (s.ms < desde || !b.equals(s.banda) || !(verSalen ? s.salen : s.oyen)) continue;
                boolean cw = "CW".equals(s.modo);
                if (!modo.equals("TODOS") && !modo.equals(s.modo)) continue;
                (cw ? parCw : parDig).add(s.tx + ">" + s.rx);
                if (!cw && ("FT8".equals(s.modo) || "FT4".equals(s.modo)) && (mejor == null || s.snr > mejor)) mejor = s.snr;
                double[] otro = ay.grid(verSalen ? s.rxLoc : s.txLoc);
                if (casa != null && otro != null) {
                    double km = ay.km(casa, otro);
                    if (km > kmMax) {
                        kmMax = km;
                        String p = ay.pais(verSalen ? s.rx : s.tx, b);
                        lejos = String.format(Locale.GERMANY, "%,d km", Math.round(km)) + (p == null || p.isEmpty() ? "" : " · " + p);
                    }
                }
            }
            int nCwCluster = cwCluster == null || !cwCluster.containsKey(b) ? 0 : cwCluster.get(b);
            int ssb = ssbCluster == null || !ssbCluster.containsKey(b) ? 0 : ssbCluster.get(b);
            int nDig = parDig.size(), nCw = parCw.size() + nCwCluster;
            String fonia, nota;
            if (b.equals("30m")) { fonia = "—"; nota = "sin fonía en 30 m"; }
            else {
                String est = foniaPorSnr(mejor);
                if (ssb > 0) { fonia = "Posible"; nota = ssb + (ssb == 1 ? " anuncio" : " anuncios") + " en el clúster"; }
                else if (est != null) { fonia = est; nota = "por la señal de FT8 (" + (mejor > 0 ? "+" : "") + mejor + " dB)"; }
                else if (nDig + nCw > 0) { fonia = "Difícil"; nota = "solo hay señales de CW"; }
                else { fonia = "Cerrada"; nota = ""; }
            }
            String prev = prevision == null || !prevision.containsKey(b) ? "—" : prevision.get(b);
            r.add(new Fila(b, nDig, estado(nDig, minutos), nCw, estado(nCw, minutos), fonia, nota, prev, lejos));
        }
        return r;
    }

    // ================================================================== PSK Reporter por MQTT

    /** Número ADIF de la entidad DXCC (España = 281) en la lista dxcc_adif.txt (la del PC), o 0. */
    static int numeroDxcc(InputStream lista, String entidad) {
        if (lista == null || entidad == null || entidad.trim().isEmpty()) return 0;
        try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(lista, StandardCharsets.UTF_8))) {
            for (String l; (l = br.readLine()) != null; ) {
                if (l.startsWith("#")) continue;
                int k = l.lastIndexOf('|');
                if (k > 0 && l.substring(0, k).equalsIgnoreCase(entidad.trim())) return Integer.parseInt(l.substring(k + 1).trim());
            }
        } catch (Exception ignored) { }
        return 0;
    }

    /** Lee un campo de un mensaje JSON sencillo de PSK Reporter: texto ("sl":"IN80") o número ("rp":-12). */
    static String campo(String json, String nombre) {
        Matcher m = Pattern.compile("\"" + nombre + "\"\\s*:\\s*(\"([^\"]*)\"|(-?[0-9.]+))").matcher(json);
        if (!m.find()) return "";
        return m.group(2) != null ? m.group(2) : m.group(3);
    }

    /** Una recepción a partir del tema y el mensaje de PSK Reporter (null si no sirve). miPais = número DXCC. */
    static Senal senalDe(String tema, String json, int miPais) {
        String[] t = tema.split("/");   // pskr/filter/v2/banda/modo/emisor/receptor/gridE/gridR/paisE/paisR
        if (t.length < 11) return null;
        String banda = t[3], modo = t[4];
        boolean salen = t[9].equals(String.valueOf(miPais)), oyen = t[10].equals(String.valueOf(miPais));
        if (!salen && !oyen) return null;
        int snr;
        try { snr = (int) Math.round(Double.parseDouble(campo(json, "rp"))); } catch (Exception e) { snr = -99; }
        long seg;
        try {
            String tt = campo(json, "t_tx");
            seg = (long) Double.parseDouble(tt.isEmpty() ? campo(json, "t") : tt);
        } catch (Exception e) { seg = System.currentTimeMillis() / 1000; }
        String sc = campo(json, "sc"), rc = campo(json, "rc");
        return new Senal(seg * 1000, banda, modo.toUpperCase(Locale.ROOT), snr, sc.isEmpty() ? t[5] : sc, campo(json, "sl"),
                rc.isEmpty() ? t[6] : rc, campo(json, "rl"), salen, oyen);
    }

    interface AlMensaje { void mensaje(String tema, String json); }
    interface AlEstado { void estado(String texto); }

    /** Cliente MQTT 3.1.1 mínimo, solo para escuchar: CONNECT, SUBSCRIBE, PUBLISH (QoS 0) y PINGREQ. */
    static final class Mqtt extends Thread {
        private final String clientId, host;
        private final List<String> temas;
        private final AlMensaje alMensaje;
        private final AlEstado alEstado;
        private final int puertoPlano, puertoTls;
        private volatile boolean seguir = true;
        private volatile Socket socket;
        volatile boolean conectado;

        Mqtt(String host, int puertoPlano, int puertoTls, String clientId, List<String> temas, AlMensaje alMensaje, AlEstado alEstado) {
            super("PropagacionMqtt");
            setDaemon(true);
            this.host = host; this.puertoPlano = puertoPlano; this.puertoTls = puertoTls;
            this.clientId = clientId; this.temas = temas; this.alMensaje = alMensaje; this.alEstado = alEstado;
        }

        void parar() {
            seguir = false;
            Socket s = socket;
            if (s != null) {
                new Thread(() -> {   // en Android no se puede usar la red desde la pantalla
                    try { if (conectado) { OutputStream o = s.getOutputStream(); o.write(new byte[]{(byte) 0xE0, 0}); o.flush(); } } catch (Exception ignored) { }
                    try { s.close(); } catch (Exception ignored) { }
                }).start();
            }
            interrupt();
        }

        @Override public void run() {
            long espera = 5000;
            boolean tls = false;
            while (seguir) {
                try {
                    alEstado.estado("conectando…");
                    Socket s;
                    if (!tls) { s = new Socket(); s.connect(new InetSocketAddress(host, puertoPlano), 10000); }
                    else {
                        Socket base = new Socket();
                        base.connect(new InetSocketAddress(host, puertoTls), 10000);
                        s = ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(base, host, puertoTls, true);
                    }
                    socket = s;
                    s.setSoTimeout(30_000);
                    escuchar(s);
                    espera = 5000;
                } catch (Exception e) {
                    conectado = false;
                    if (!seguir) break;
                    alEstado.estado("sin conexión; se vuelve a probar");
                    tls = !tls;   // se prueba la otra puerta (sin cifrar / cifrada)
                    try { Thread.sleep(espera); } catch (InterruptedException ie) { break; }
                    espera = Math.min(120_000, espera * 2);
                } finally {
                    conectado = false;
                    Socket s = socket;
                    if (s != null) try { s.close(); } catch (Exception ignored) { }
                }
            }
            alEstado.estado("desconectado");
        }

        private static void longitud(ByteArrayOutputStream o, int n) {
            do {
                int b = n % 128;
                n /= 128;
                if (n > 0) b |= 0x80;
                o.write(b);
            } while (n > 0);
        }

        private static void texto(ByteArrayOutputStream o, String s) throws IOException {
            byte[] b = s.getBytes(StandardCharsets.UTF_8);
            o.write(b.length >> 8);
            o.write(b.length & 0xFF);
            o.write(b);
        }

        static byte[] paquete(int tipo, byte[] cuerpo) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            o.write(tipo);
            longitud(o, cuerpo.length);
            o.write(cuerpo, 0, cuerpo.length);
            return o.toByteArray();
        }

        private void escuchar(Socket s) throws IOException {
            DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
            OutputStream out = s.getOutputStream();
            ByteArrayOutputStream c = new ByteArrayOutputStream();
            texto(c, "MQTT");
            c.write(4);          // MQTT 3.1.1
            c.write(0x02);       // sesión limpia
            c.write(0); c.write(60);   // keepalive 60 s
            texto(c, clientId);
            out.write(paquete(0x10, c.toByteArray()));
            out.flush();
            int[] cab = leerCabecera(in);
            byte[] r = new byte[cab[1]];
            in.readFully(r);
            if (cab[0] >> 4 != 2 || r.length < 2 || r[1] != 0) throw new IOException("el servidor no ha aceptado la conexión");
            ByteArrayOutputStream sub = new ByteArrayOutputStream();
            sub.write(0); sub.write(1);   // número de paquete
            for (String t : temas) { texto(sub, t); sub.write(0); }
            out.write(paquete(0x82, sub.toByteArray()));
            out.flush();
            conectado = true;
            alEstado.estado("conectado");
            long ultimoPing = System.currentTimeMillis();
            while (seguir) {
                if (System.currentTimeMillis() - ultimoPing > 45_000) {
                    synchronized (this) { out.write(new byte[]{(byte) 0xC0, 0}); out.flush(); }
                    ultimoPing = System.currentTimeMillis();
                }
                int[] h;
                try { h = leerCabecera(in); } catch (java.net.SocketTimeoutException te) { continue; }
                byte[] cuerpo = new byte[h[1]];
                in.readFully(cuerpo);
                if (h[0] >> 4 == 3) {   // PUBLISH
                    int qos = (h[0] >> 1) & 3;
                    int lt = ((cuerpo[0] & 0xFF) << 8) | (cuerpo[1] & 0xFF);
                    String tema = new String(cuerpo, 2, lt, StandardCharsets.UTF_8);
                    int ini = 2 + lt + (qos > 0 ? 2 : 0);
                    String msg = new String(cuerpo, ini, cuerpo.length - ini, StandardCharsets.UTF_8);
                    try { alMensaje.mensaje(tema, msg); } catch (Exception ignored) { }
                }
            }
        }

        static int[] leerCabecera(DataInputStream in) throws IOException {
            int tipo = in.readUnsignedByte();
            int mult = 1, valor = 0, b;
            do {
                b = in.readUnsignedByte();
                valor += (b & 0x7F) * mult;
                mult *= 128;
                if (mult > 128 * 128 * 128 * 128) throw new IOException("paquete MQTT mal formado");
            } while ((b & 0x80) != 0);
            return new int[]{tipo, valor};
        }
    }

    // ================================================================== previsión N0NBH (hamqsl.com)

    static volatile Map<String, String> previsionCache;
    static volatile long previsionMs;
    static volatile String previsionResumen = "";

    private static String traducir(String c) {
        String x = c == null ? "" : c.trim();
        switch (x.toLowerCase(Locale.ROOT)) {
            case "good": return "Buena";
            case "fair": return "Regular";
            case "poor": return "Mala";
            case "band closed": return "Cerrada";
            default: return x.isEmpty() ? "—" : x;
        }
    }

    /** Lee la previsión de N0NBH (como mucho una vez por hora, como pide su autor). día = si ahora es de día aquí. No desde la pantalla. */
    static void leerPrevision(boolean dia, String version) {
        if (previsionCache != null && System.currentTimeMillis() - previsionMs < 60 * 60_000L) return;
        try {
            HttpURLConnection c = (HttpURLConnection) new URL("https://www.hamqsl.com/solarxml.php").openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", "Bitacora26-movil/" + version);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) { byte[] b = new byte[8192]; int n; while ((n = in.read(b)) > 0) bo.write(b, 0, n); }
            String xml = new String(bo.toByteArray(), StandardCharsets.UTF_8);
            previsionCache = interpretarPrevision(xml, dia);
            previsionMs = System.currentTimeMillis();
            previsionResumen = "Flujo solar " + etiqueta(xml, "solarflux") + " · índice K " + etiqueta(xml, "kindex") + " · índice A " + etiqueta(xml, "aindex")
                    + " · " + etiqueta(xml, "updated").trim();
        } catch (Exception e) {
            previsionMs = System.currentTimeMillis() - 50 * 60_000L;   // se vuelve a probar en 10 minutos
        }
    }

    static String etiqueta(String xml, String nombre) {
        Matcher m = Pattern.compile("<" + nombre + ">\\s*([^<]*)</" + nombre + ">").matcher(xml);
        return m.find() ? m.group(1).trim() : "";
    }

    /** Previsión por banda: los grupos de N0NBH (80m-40m, 30m-20m, 17m-15m, 12m-10m) y la apertura esporádica en 6 y 4 m. */
    static Map<String, String> interpretarPrevision(String xml, boolean dia) {
        Map<String, String> grupos = new HashMap<>();
        Matcher m = Pattern.compile("<band name=\"([^\"]+)\" time=\"(day|night)\">([^<]*)</band>").matcher(xml);
        while (m.find()) if (m.group(2).equals(dia ? "day" : "night")) grupos.put(m.group(1), traducir(m.group(3)));
        Map<String, String> r = new HashMap<>();
        for (String b : new String[]{"80m", "60m", "40m"}) r.put(b, grupos.containsKey("80m-40m") ? grupos.get("80m-40m") : "—");
        for (String b : new String[]{"30m", "20m"}) r.put(b, grupos.containsKey("30m-20m") ? grupos.get("30m-20m") : "—");
        for (String b : new String[]{"17m", "15m"}) r.put(b, grupos.containsKey("17m-15m") ? grupos.get("17m-15m") : "—");
        for (String b : new String[]{"12m", "10m"}) r.put(b, grupos.containsKey("12m-10m") ? grupos.get("12m-10m") : "—");
        Matcher v = Pattern.compile("<phenomenon name=\"E-Skip\" location=\"europe_(6m|4m)\">([^<]*)</phenomenon>").matcher(xml);
        while (v.find()) r.put(v.group(1), traducir(v.group(2)).equals("Cerrada") ? "Cerrada" : "Esporádica abierta");
        return r;
    }

    /** ¿Es de día en ese sitio? (hora solar aproximada: de 7 a 19). */
    static boolean esDeDia(double[] casa) {
        double lon = casa == null ? 0 : casa[1];
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        double h = c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60.0 + lon / 15.0;
        h = ((h % 24) + 24) % 24;
        return h >= 7 && h < 19;
    }

    /** Nombre del país para «Más lejos» (igual que el PC). */
    static String nombrePais(String entidad) {
        if (entidad == null) return "";
        switch (entidad) {
            case "Spain": return "España";
            case "Canary Islands": return "Canarias";
            case "Balearic Islands": return "Baleares";
            case "Ceuta & Melilla": case "Ceuta and Melilla": return "Ceuta y Melilla";
            default: return entidad;
        }
    }
}
