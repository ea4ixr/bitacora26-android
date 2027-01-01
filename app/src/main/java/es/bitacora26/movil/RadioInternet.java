package es.bitacora26.movil;

import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * 0.55: las emisoras de radio por internet, de cualquier país. El directorio es radio-browser.info, que hacen los propios oyentes y es de dominio
 * público, como en el PC. El reproductor es el de Android; entre él y la emisora va este «puente», dentro del propio móvil: entiende las emisoras
 * antiguas y las listas, y quita del sonido el título de lo que suena.
 */
final class RadioInternet {
    private RadioInternet() { }

    record Estacion(String nombre, String url, String iso, String estilo, String codec, int kbps, boolean hls, String web) {
        String calidad() { return (codec.isEmpty() || codec.equals("UNKNOWN") ? "" : codec) + (kbps > 0 ? " " + kbps + " k" : ""); }
    }

    // ------------------------------------------------------------------ el directorio
    private static final String PRUEBAS = System.getProperty("b26.radiobrowser", "");
    private static final String[] SITIOS = {"https://all.api.radio-browser.info", "https://de1.api.radio-browser.info", "https://nl1.api.radio-browser.info", "https://at1.api.radio-browser.info"};
    static final String AGENTE = "Bitacora26-movil/" + MainActivity.VERSION;

    /** Las más oídas primero. «iso» y «estilo», «» = todos. Tarda: no llamarlo desde la pantalla. */
    static List<Estacion> buscar(String nombre, String iso, String estilo) throws Exception {
        String q = "/json/stations/search?limit=400&hidebroken=true&order=clickcount&reverse=true" + campo("name", nombre) + campo("countrycode", iso) + campo("tag", estilo);
        Exception mal = null;
        for (String s : PRUEBAS.isEmpty() ? SITIOS : new String[]{PRUEBAS}) {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(s + q).openConnection();
                c.setConnectTimeout(8_000);
                c.setReadTimeout(20_000);
                c.setRequestProperty("User-Agent", AGENTE);
                if (c.getResponseCode() != 200) throw new IOException("contesta " + c.getResponseCode());
                return leer(new String(OndaCorta.todo(c.getInputStream()), StandardCharsets.UTF_8));
            } catch (Exception e) { mal = e; }
            finally { if (c != null) c.disconnect(); }
        }
        throw mal;
    }
    private static String campo(String n, String v) throws IOException { return v == null || v.trim().isEmpty() ? "" : "&" + n + "=" + URLEncoder.encode(v.trim(), "UTF-8"); }
    static List<Estacion> leer(String json) {
        List<Estacion> l = new ArrayList<>();
        Set<String> hay = new HashSet<>();
        if (!(Satelites.leeJson(json) instanceof List<?> x)) return l;
        for (Object o : x) {
            if (!(o instanceof Map<?, ?> m)) continue;
            String u = txt(m, "url_resolved").isEmpty() ? txt(m, "url") : txt(m, "url_resolved"), n = txt(m, "name").replaceAll("\\s+", " ").trim();
            if (n.isEmpty() || !u.matches("(?i)https?://.+") || !hay.add(n.toLowerCase(Locale.ROOT) + "|" + u)) continue;
            StringJoiner e = new StringJoiner(", ");
            int van = 0;
            for (String t : txt(m, "tags").split(",")) if (!t.trim().isEmpty() && van++ < 3) e.add(t.trim());
            l.add(new Estacion(n, u, txt(m, "countrycode").toUpperCase(Locale.ROOT), e.toString(), txt(m, "codec").toUpperCase(Locale.ROOT), num(m, "bitrate"), num(m, "hls") == 1, txt(m, "homepage")));
        }
        return l;
    }
    private static String txt(Map<?, ?> m, String k) { return m.get(k) instanceof String s ? s.trim() : ""; }
    private static int num(Map<?, ?> m, String k) { return m.get(k) instanceof Number n ? n.intValue() : 0; }

    // ------------------------------------------------------------------ el puente
    /** Lo que se le da al reproductor: una dirección del propio móvil, por la que sale la emisora ya limpia. */
    static final class Puente {
        private final String url;
        private final ServerSocket puerta;
        private final Runnable alCambiar;
        private final Set<Socket> abiertos = Collections.synchronizedSet(new HashSet<>());
        private volatile boolean viva = true;
        private volatile String suena = "", fallo = "", tipo = "", directa = "";
        private volatile long bytes = 0;

        Puente(String url, Runnable alCambiar) throws IOException {
            this.url = url;
            this.alCambiar = alCambiar;
            puerta = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));      // solo se ve desde el propio móvil
            hilo(() -> {
                while (viva) {
                    Socket s;
                    try { s = puerta.accept(); } catch (IOException e) { return; }
                    hilo(() -> atender(s));
                }
            });
        }
        private static void hilo(Runnable r) { Thread t = new Thread(r, "Radio"); t.setDaemon(true); t.start(); }
        String direccion() { return "http://127.0.0.1:" + puerta.getLocalPort() + "/radio"; }
        /** La canción o el programa, si lo dice. */
        String suena() { return suena; }
        /** Por qué no se ha podido abrir; «» = se ha podido. */
        String fallo() { return fallo; }
        /** Si es de las que van a trozos (HLS), su dirección: esa se le da tal cual al reproductor. */
        String directa() { return directa; }
        /** Lo que ha llegado de la emisora hasta ahora. */
        long bytes() { return bytes; }
        /** 0.56: se cierra aparte. Android no deja usar la red desde el hilo de la pantalla, y cerrar una emisora https la usa: la app se cerraba. */
        void cerrar() {
            viva = false;
            hilo(() -> {
                cerrar(puerta);
                synchronized (abiertos) { for (Socket s : abiertos) cerrar(s); abiertos.clear(); }
            });
        }
        private static void cerrar(Closeable c) { if (c != null) try { c.close(); } catch (IOException ignored) { } }

        /** El reproductor pide: se abre la emisora y se le va pasando. */
        private void atender(Socket s) {
            abiertos.add(s);
            Socket[] de = {null};
            try {
                s.setTcpNoDelay(true);
                InputStream pide = new BufferedInputStream(s.getInputStream());
                long desde = 0;
                for (String l = linea(pide); !l.isEmpty(); l = linea(pide)) { Matcher m = Pattern.compile("(?i)range:\\s*bytes=(\\d+)-.*").matcher(l); if (m.matches()) desde = Long.parseLong(m.group(1)); }
                InputStream in;
                try { in = abrir(url, 0, de); fallo = ""; }
                catch (IOException e) { if (viva) { if (e instanceof ATrozosDeLista h) directa = h.url; else fallo = porque(e); alCambiar.run(); } s.getOutputStream().write("HTTP/1.1 502 No\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1)); return; }
                OutputStream o = s.getOutputStream();
                o.write(((desde > 0 ? "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes " + desde + "-/*" : "HTTP/1.1 200 OK") + "\r\nContent-Type: " + (tipo.isEmpty() ? "audio/mpeg" : tipo) + "\r\nCache-Control: no-cache\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
                byte[] b = new byte[4096];
                for (int n; viva && (n = in.read(b)) > 0; ) { o.write(b, 0, n); bytes += n; }
            } catch (IOException ignored) { }      // se ha cortado, o el reproductor ya no quiere más
            finally { cerrar(de[0]); cerrar(s); abiertos.remove(s); if (de[0] != null) abiertos.remove(de[0]); }
        }
        private static String porque(IOException e) {
            if (e instanceof UnknownHostException || e instanceof ConnectException) return "no contesta";
            if (e instanceof SocketTimeoutException) return "no manda nada";
            return e.getMessage() == null ? "se ha cortado" : e.getMessage();
        }

        /** Abre la emisión: sigue las direcciones que mandan a otra y las listas (.m3u, .pls), y quita del sonido el título de lo que suena. */
        private InputStream abrir(String u, int saltos, Socket[] queda) throws IOException {
            if (saltos > 8) throw new IOException("da vueltas sin llegar a la emisora");
            URI d;
            try { d = URI.create(u.trim().replace(" ", "%20")); } catch (IllegalArgumentException e) { throw new IOException("la dirección está mal"); }
            if (d.getHost() == null) throw new IOException("la dirección está mal");
            boolean segura = "https".equalsIgnoreCase(d.getScheme());
            int puerto = d.getPort() > 0 ? d.getPort() : segura ? 443 : 80;
            cerrar(queda[0]);
            Socket s = queda[0] = new Socket();
            abiertos.add(s);
            s.connect(new InetSocketAddress(d.getHost(), puerto), 10_000);
            s.setSoTimeout(15_000);
            if (segura) {
                SSLSocket x = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(s, d.getHost(), puerto, true);
                SSLParameters p = x.getSSLParameters();
                p.setEndpointIdentificationAlgorithm("HTTPS");
                x.setSSLParameters(p);
                x.startHandshake();
                queda[0] = s = x;
                abiertos.add(x);
            }
            if (!viva) { s.close(); throw new IOException("parada"); }
            String camino = (d.getRawPath() == null || d.getRawPath().isEmpty() ? "/" : d.getRawPath()) + (d.getRawQuery() == null ? "" : "?" + d.getRawQuery());
            s.getOutputStream().write(("GET " + camino + " HTTP/1.1\r\nHost: " + d.getHost() + (d.getPort() > 0 ? ":" + d.getPort() : "") + "\r\nUser-Agent: " + AGENTE + "\r\nAccept: */*\r\nIcy-MetaData: 1\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
            InputStream in = new BufferedInputStream(s.getInputStream(), 1 << 15);
            Matcher m = Pattern.compile("(?:HTTP/1\\.\\d|ICY) (\\d{3}).*").matcher(linea(in));      // las antiguas contestan «ICY 200 OK», y Android solo no las entiende
            if (!m.matches()) throw new IOException("contesta otra cosa");
            int codigo = Integer.parseInt(m.group(1));
            Map<String, String> cab = new HashMap<>();
            for (String l = linea(in); !l.isEmpty(); l = linea(in)) { int k = l.indexOf(':'); if (k > 0) cab.put(l.substring(0, k).trim().toLowerCase(Locale.ROOT), l.substring(k + 1).trim()); }
            if (codigo >= 300 && codigo < 400 && cab.containsKey("location")) {
                try { return abrir(d.resolve(cab.get("location").replace(" ", "%20")).toString(), saltos + 1, queda); } catch (IllegalArgumentException e) { throw new IOException("la dirección está mal"); }
            }
            if (codigo != 200) throw new IOException("contesta " + codigo);
            if ("chunked".equalsIgnoreCase(cab.get("transfer-encoding"))) in = new ATrozos(in);
            String t = cab.containsKey("content-type") ? cab.get("content-type") : "", tl = t.toLowerCase(Locale.ROOT), cola = d.getPath() == null ? "" : d.getPath().toLowerCase(Locale.ROOT);
            if (tl.contains("mpegurl") || tl.contains("scpls") || cola.endsWith(".m3u") || cola.endsWith(".pls") || cola.endsWith(".m3u8")) {
                String x = new String(hasta(in, 60_000), StandardCharsets.UTF_8);
                if (x.contains("#EXT-X-")) throw new ATrozosDeLista(d.toString());
                Matcher y = Pattern.compile("(?im)(?:^|=)\\s*(https?://\\S+)").matcher(x);
                if (!y.find()) throw new IOException("la lista está vacía");
                return abrir(y.group(1), saltos + 1, queda);
            }
            if (tl.contains("text/html")) throw new IOException("contesta con una página, no con sonido");
            tipo = t;
            String cada = cab.containsKey("icy-metaint") ? cab.get("icy-metaint") : "0";
            return cada.matches("[1-9]\\d{0,7}") ? new ConTitulo(in, Integer.parseInt(cada)) : in;
        }

        /** Cada tantos bytes de sonido va metido el título de lo que suena. */
        private final class ConTitulo extends InputStream {
            private final InputStream in;
            private final int cada;
            private int queda;
            ConTitulo(InputStream in, int cada) { this.in = in; this.cada = queda = cada; }
            private boolean hay() throws IOException {
                if (queda > 0) return true;
                int n = in.read();
                if (n < 0) return false;
                byte[] b = hasta(in, n * 16);
                queda = cada;
                if (n > 0) titulo(b);
                return true;
            }
            @Override public int read() throws IOException { if (!hay()) return -1; queda--; return in.read(); }
            @Override public int read(byte[] b, int d, int n) throws IOException { if (n == 0) return 0; if (!hay()) return -1; int l = in.read(b, d, Math.min(n, queda)); if (l > 0) queda -= l; return l; }
            @Override public void close() throws IOException { in.close(); }
        }
        private void titulo(byte[] b) {
            String t;
            try { t = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString(); } catch (CharacterCodingException e) { t = new String(b, StandardCharsets.ISO_8859_1); }
            Matcher m = Pattern.compile("StreamTitle='(.*?)';", Pattern.DOTALL).matcher(t);
            if (!m.find()) return;
            String n = m.group(1).replaceAll("[\\p{Cntrl}]", " ").replaceAll("\\s+", " ").trim();
            if (n.equals("-")) n = "";
            if (n.equals(suena)) return;
            suena = n.length() > 200 ? n.substring(0, 200) : n;
            alCambiar.run();
        }
    }

    /** La lista es de las que van partidas en trozos (HLS): esa la lleva entera el reproductor de Android. */
    static final class ATrozosDeLista extends IOException { final String url; ATrozosDeLista(String url) { super("HLS"); this.url = url; } }

    private static byte[] hasta(InputStream in, int n) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[Math.max(1, Math.min(n, 8192))];
        while (o.size() < n) { int l = in.read(b, 0, Math.min(b.length, n - o.size())); if (l <= 0) break; o.write(b, 0, l); }
        return o.toByteArray();
    }
    private static String linea(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        for (int c = in.read(); c != '\n'; c = in.read()) { if (c < 0 || b.length() > 8000) throw new IOException("contesta a medias"); if (c != '\r') b.append((char) c); }
        return b.toString();
    }

    /** Lo que llega partido en trozos, cada uno con su medida delante. */
    private static final class ATrozos extends InputStream {
        private final InputStream in;
        private int queda = 0;
        private boolean fin = false, primero = true;
        ATrozos(InputStream in) { this.in = in; }
        private boolean hay() throws IOException {
            if (queda > 0) return true;
            if (fin) return false;
            if (!primero) linea(in);
            primero = false;
            try { queda = Integer.parseInt(linea(in).split(";")[0].trim(), 16); } catch (NumberFormatException e) { throw new IOException("contesta a medias"); }
            if (queda == 0) fin = true;
            return queda > 0;
        }
        @Override public int read() throws IOException { if (!hay()) return -1; queda--; return in.read(); }
        @Override public int read(byte[] b, int d, int n) throws IOException { if (n == 0) return 0; if (!hay()) return -1; int l = in.read(b, d, Math.min(n, queda)); if (l > 0) queda -= l; return l; }
        @Override public void close() throws IOException { in.close(); }
    }

    // ------------------------------------------------------------------ mis emisoras
    static final String OC = "OC", NET = "NET";
    /** «donde»: los hercios, o la dirección si es por internet. Se guardan escritas como en el PC (mis-emisoras.txt). */
    record Mia(String tipo, String donde, String nombre, String iso) {
        long hz() { try { return Long.parseLong(donde); } catch (NumberFormatException e) { return 0; } }
        boolean misma(Mia r) { return tipo.equals(r.tipo) && donde.equals(r.donde); }
    }
    private static String limpio(String s) { return s == null ? "" : s.replaceAll("[\\t\\r\\n]", " ").trim(); }
    static List<Mia> mias(String t) {
        List<Mia> l = new ArrayList<>();
        for (String s : t.split("\n")) { String[] c = s.split("\t", -1); if (c.length >= 4 && (c[0].equals(OC) || c[0].equals(NET))) l.add(new Mia(c[0], c[1], c[2], c[3])); }
        return l;
    }
    static String mias(List<Mia> l) { StringBuilder b = new StringBuilder(); for (Mia r : l) b.append(r.tipo()).append('\t').append(limpio(r.donde())).append('\t').append(limpio(r.nombre())).append('\t').append(limpio(r.iso())).append('\n'); return b.toString(); }
}
