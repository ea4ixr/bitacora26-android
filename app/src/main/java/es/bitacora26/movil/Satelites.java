package es.bitacora26.movil;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * 0.54, copiada del PC (2.67 y 2.68), con lo que tienen los Android antiguos: los satélites de radioaficionado: por dónde van, en qué frecuencias trabajan y quién los está oyendo.
 * Los datos son públicos y cada móvil los baja de quien los hace, sin pasar por ningún servidor nuestro:
 * - Órbitas (dos veces al día) y quién se oye: AMSAT.
 * - Frecuencias: SatNOGS DB, con licencia CC BY-SA 4.0: hay que nombrarla donde se enseñen.
 * 2.68: también los que solo se escuchan (los que mandan imágenes, los del tiempo y las balizas en CW), con las órbitas que faltan en la lista de AMSAT.
 * Lo último que se ha bajado se guarda en la carpeta de la app, para cuando no hay internet (en el campo).
 */
final class Satelites {
    /** Lo que mandan los que solo se escuchan: imágenes, fotos del tiempo, balizas en Morse o voz. */
    static final String SSTV = "SSTV", TIEMPO = "TIEMPO", CW = "CW", VOZ = "VOZ";
    static final int ISS = 25544;

    /** Una pareja de frecuencias de un satélite, en Hz. Los de una sola frecuencia tienen «hasta» igual que «desde». Sin subida (0): solo se escucha, y «que» dice qué. */
    record Canal(int norad, long subeDe, long subeA, long bajaDe, long bajaA, boolean alReves, boolean fm, double tono, String nota, String que) {
        Canal(int norad, long subeDe, long subeA, long bajaDe, long bajaA, boolean alReves, boolean fm, double tono, String nota) {
            this(norad, subeDe, subeA, bajaDe, bajaA, alReves, fm, tono, nota, subeDe <= 0 ? VOZ : "");
        }
        /** Las balizas en CW se escuchan en USB y un poco más abajo, para que suenen a 700 Hz. */
        int corre() { return que.equals(CW) ? -700 : 0; }
        boolean soloEscuchar() { return subeDe <= 0; }
        /** Un trozo de banda, para banda lateral y CW: cada uno se pone donde haya hueco. */
        boolean ancho() { return bajaA - bajaDe >= 3000; }
        long centro() { return (bajaDe + bajaA) / 2; }
        /** Por dónde hay que subir para bajar en «baja» (las dos, como las ve el satélite). */
        long subidaDe(long baja) {
            if (soloEscuchar()) return 0;
            if (!ancho()) return (subeDe + subeA) / 2;
            return alReves ? subeA - (baja - bajaDe) : subeDe + (baja - bajaDe);
        }
        String modoBaja() { return fm ? "FM" : "USB"; }
        String modoSube() { return fm ? "FM" : alReves ? "LSB" : "USB"; }      // si da la vuelta a la banda, también al modo
    }

    /** «otros»: con qué otros nombres sale; el primero, el que se enseña junto al suyo. */
    record Satelite(int norad, String nombre, List<String> otros, Orbita orbita, List<Canal> canales) {
        boolean habla() { return canales.stream().anyMatch(c -> !c.soloEscuchar()); }
        boolean fm() { return canales.stream().anyMatch(c -> !c.soloEscuchar() && c.fm()); }
        boolean lateral() { return canales.stream().anyMatch(c -> !c.soloEscuchar() && !c.fm()); }
        boolean tiene(String que) { return canales.stream().anyMatch(c -> c.que().equals(que)); }
        String enTitulo() { return otros.isEmpty() ? nombre : nombre + " (" + otros.get(0) + ")"; }
    }

    private static final String ORBITAS = "https://orbdata.amsat.org/gpdata/AMSAT-GeneralPerturbations.json",
            FRECUENCIAS = "https://db.satnogs.org/api/transmitters/?format=json&status=active&type=", OIDOS = "https://status.amsat.org/api/v1/summary.php?hours=24",
            ESCUCHAR = "https://db.satnogs.org/api/transmitters/?format=json&status=active&mode=", TLE = "https://db.satnogs.org/api/tle/?format=json&norad_cat_id=";
    /** Solo para las pruebas: otra dirección en vez de las de verdad. */
    private static final String PRUEBAS = System.getProperty("b26.satelites", "");
    private static final long HORA = 3600_000L, CADA_ORBITAS = 12 * HORA, CADA_FRECUENCIAS = 7 * 24 * HORA, CADA_IMAGENES = 24 * HORA, CADA_OIDOS = 15 * 60_000L;
    /** Con datos de hace más de un mes no se sabe bien por dónde va: no se enseña. */
    private static final long VIEJA = 30 * 24 * HORA;

    /** Las frecuencias que van con el programa, por si no hay internet la primera vez (SatNOGS DB, diciembre de 2026). */
    private static final Canal[] DE_CASA = {
            fm(27607, 145_850_000, 436_795_000, 67), fm(25544, 145_990_000, 437_800_000, 67), fm(61781, 145_850_000, 435_400_000, 67),
            banda(44909, 145_935_000, 145_995_000, 435_610_000, 435_670_000, true), banda(7530, 432_125_000, 432_175_000, 145_925_000, 145_975_000, true),
            banda(7530, 145_850_000, 145_950_000, 29_400_000, 29_500_000, false), banda(43803, 435_100_000, 435_120_000, 145_855_000, 145_875_000, true),
            banda(39444, 435_130_000, 435_150_000, 145_950_000, 145_970_000, true), banda(24278, 145_900_000, 146_000_000, 435_800_000, 435_900_000, true),
            banda(44881, 435_270_000, 435_290_000, 145_915_000, 145_935_000, true), fm(43017, 435_250_000, 145_960_000, 67), fm(43678, 437_500_000, 145_900_000, 0),
            fm(40931, 145_880_000, 435_880_000, 88.5), fm(22825, 145_850_000, 436_795_000, 0), fm(101101, 145_925_000, 436_888_000, 0), fm(67291, 145_920_000, 436_950_000, 67)};
    /** La Estación Espacial también habla y manda imágenes aquí, y eso no sale en las listas de repetidores. */
    private static final Canal ISS_ESCUCHAR = new Canal(25544, 0, 0, 145_800_000, 145_800_000, false, true, 0, "voz de los astronautas e imágenes (SSTV)");
    /** 2.68: los que mandan imágenes y los del tiempo, por si no hay internet la primera vez (SatNOGS DB, diciembre de 2026). Los del tiempo son siempre estos. */
    private static final Canal[] IMAGENES_DE_CASA = {imagen(ISS, 437_550_000), imagen(57172, 437_625_000), imagen(67290, 437_350_000), imagen(67291, 436_950_000), imagen(67287, 437_180_000),
            imagen(57189, 437_825_000), imagen(57182, 436_080_000), imagen(57180, 435_290_000), imagen(57203, 436_125_000), imagen(100470, 435_175_000)};
    private static final Canal[] DEL_TIEMPO = {tiempo(57166, 137_900_000), tiempo(57166, 137_100_000), tiempo(59051, 137_100_000), tiempo(59051, 137_900_000)};
    private static Canal imagen(int n, long hz) { return new Canal(n, 0, 0, hz, hz, false, true, 0, "imágenes (SSTV)", SSTV); }
    private static Canal tiempo(int n, long hz) { return new Canal(n, 0, 0, hz, hz, false, false, 0, "fotos del tiempo", TIEMPO); }
    /** Cómo los llama todo el mundo y con qué indicativo salen en los avisos de AMSAT: en las listas de órbitas vienen de cualquier manera («OBJECT AV»). */
    private static final Map<Integer, List<String>> CONOCIDOS = mapa(new AbstractMap.SimpleEntry<>(57172, de("UMKA-1", "RS40S")), new AbstractMap.SimpleEntry<>(57189, de("VIZARD-METEO", "RS38S")),
            new AbstractMap.SimpleEntry<>(67290, de("CHOLBON", "RS18S")), new AbstractMap.SimpleEntry<>(67291, de("RS95S", "QMR-KWT-2")), new AbstractMap.SimpleEntry<>(67287, de("LUCA-1", "RS90S")), new AbstractMap.SimpleEntry<>(57180, de("MONITOR-3", "RS58S")),
            new AbstractMap.SimpleEntry<>(57182, de("MONITOR-4", "RS57S")), new AbstractMap.SimpleEntry<>(57203, de("UTMN2", "RS27S")), new AbstractMap.SimpleEntry<>(67279, de("GALAPAGOS-UTE", "HC1PX")),
            new AbstractMap.SimpleEntry<>(57166, de("METEOR-M2 3")), new AbstractMap.SimpleEntry<>(59051, de("METEOR-M2 4")));
    private static Canal fm(int n, long sube, long baja, double tono) { return new Canal(n, sube, sube, baja, baja, false, true, tono, ""); }
    private static Canal banda(int n, long s1, long s2, long b1, long b2, boolean alReves) { return new Canal(n, s1, s2, b1, b2, alReves, false, 0, ""); }

    /** Los subtonos de las emisoras, en décimas de hercio. */
    private static final int[] CTCSS = {670, 693, 719, 744, 770, 797, 825, 854, 885, 915, 948, 974, 1000, 1035, 1072, 1109, 1148, 1188, 1230, 1273, 1318, 1365, 1413, 1462, 1514,
            1567, 1598, 1622, 1655, 1679, 1713, 1738, 1773, 1799, 1835, 1862, 1899, 1928, 1966, 1995, 2035, 2065, 2107, 2181, 2257, 2291, 2336, 2418, 2503, 2541};

    private volatile List<Satelite> lista = de();
    private volatile Map<String, Integer> oidos = Collections.emptyMap(), oidosImagenes = Collections.emptyMap();
    private volatile long oidosMs = 0;
    private volatile String fallo = "";
    private volatile boolean bajando = false;
    private long intento = 0;

    List<Satelite> lista() { return lista; }
    boolean bajando() { return bajando; }
    /** «» = todo bien. */
    String fallo() { return fallo; }
    /** Cuántos avisos de que se oye hay en las últimas 24 horas; -1 = no se sabe. */
    int oidos(Satelite s) { return oidosMs == 0 ? -1 : cuantos(oidos, s); }
    /** Lo mismo, pero mandando imágenes. */
    int oidosImagenes(Satelite s) { return oidosMs == 0 ? -1 : cuantos(oidosImagenes, s); }
    private static int cuantos(Map<String, Integer> m, Satelite s) {
        Set<String> k = new LinkedHashSet<>(de(clave(s.nombre())));
        for (String o : s.otros()) k.add(clave(o));
        return k.stream().mapToInt(x -> m.getOrDefault(x, 0)).sum();
    }
    /** De cuándo son las órbitas que se están usando: cuándo se bajaron. 0 = no hay. */
    long orbitasDe() { File f = fichero("orbitas.json"); return f.isFile() ? f.lastModified() : 0; }

    /** Dónde se guardan: la pone la app al abrir la pantalla. */
    static volatile File carpeta = new File("satelites");
    static File carpeta() { if (!carpeta.exists()) carpeta.mkdirs(); return carpeta; }
    private static File fichero(String n) { return new File(carpeta(), n); }

    // ------------------------------------------------------------------ bajar
    /** Lee lo guardado y, si le toca, baja lo nuevo. En un hilo aparte: «alCambiar» se llama desde ese hilo cada vez que hay algo que enseñar. */
    void ponerAlDia(boolean yaMismo, Runnable alCambiar) {
        synchronized (this) {
            if (bajando) return;
            if (!yaMismo && System.currentTimeMillis() - intento < 60_000) return;      // si algo falla, no se insiste
            intento = System.currentTimeMillis();
            bajando = true;
        }
        Thread t = new Thread(() -> {
            try {
                if (lista.isEmpty()) { leerGuardado(); alCambiar.run(); }
                List<String> mal = new ArrayList<>();
                boolean nuevas = false;
                if (vieja("orbitas.json", CADA_ORBITAS)) try { bajar(ORBITAS, "orbitas", "orbitas.json", "[");  nuevas = true; } catch (Exception e) { mal.add("las órbitas (" + porque(e) + ")"); }
                if (vieja("frecuencias.json", CADA_FRECUENCIAS)) try {
                    bajar(FRECUENCIAS + "Transponder", "transponder", "frecuencias.json", "[");
                    bajar(FRECUENCIAS + "Transceiver", "transceiver", "frecuencias2.json", "[");
                    nuevas = true;
                } catch (Exception e) { mal.add("las frecuencias (" + porque(e) + ")"); }
                if (vieja("imagenes.json", CADA_IMAGENES)) try { bajar(ESCUCHAR + 5, "sstv", "imagenes.json", "["); nuevas = true; } catch (Exception e) { mal.add("los que mandan imágenes (" + porque(e) + ")"); }
                if (vieja("cw.json", CADA_FRECUENCIAS)) try { bajar(ESCUCHAR + 6, "cw", "cw.json", "["); nuevas = true; } catch (Exception e) { mal.add("las balizas en CW (" + porque(e) + ")"); }
                if (nuevas) { leerGuardado(); alCambiar.run(); }
                if (fichero("orbitas.json").isFile() && (vieja("orbitas2.json", 2 * CADA_ORBITAS) || !faltan.isEmpty() && nuevas)) try {
                    bajarLasQueFaltan();
                    leerGuardado();
                    alCambiar.run();
                } catch (Exception e) { mal.add("las órbitas de los que solo se escuchan (" + porque(e) + ")"); }
                if (System.currentTimeMillis() - oidosMs > CADA_OIDOS) try { bajar(OIDOS, "oidos", "oidos.json", "{"); leerOidos(); } catch (Exception e) { mal.add("quién se oye (" + porque(e) + ")"); }
                fallo = mal.isEmpty() ? "" : mal.stream().allMatch(x -> x.endsWith("(sin conexión)")) ? "Sin internet: no se han podido bajar los datos" : "No se han podido bajar " + junta(" ni ", mal);
            } catch (RuntimeException e) {
                fallo = "Los datos de los satélites no se entienden: " + e.getMessage();
            } finally {
                bajando = false;
                alCambiar.run();
            }
        }, "Satelites");
        t.setDaemon(true);
        t.start();
    }

    private static String porque(Exception e) { return e instanceof java.net.ConnectException || e instanceof java.net.UnknownHostException || e.getMessage() == null ? "sin conexión" : e.getMessage(); }
    private static boolean vieja(String n, long cada) { File f = fichero(n); return !f.isFile() || System.currentTimeMillis() - f.lastModified() > cada; }

    /** Los que solo se escuchan y no están en la lista de AMSAT (los del tiempo y alguno de los que mandan imágenes). */
    private volatile Set<Integer> faltan = Collections.emptySet();
    /** Sus órbitas se piden una a una a SatNOGS DB: son muy pocas. */
    private void bajarLasQueFaltan() throws Exception {
        List<String> l = new ArrayList<>();
        Exception mal = null;
        int van = 0;
        for (int n : faltan) {
            if (++van > 20) break;
            try {
                String t = pedir(TLE + n, "tle-" + n, "[");
                if (leeJson(t) instanceof List<?> x && !x.isEmpty()) l.add(t.substring(1, t.length() - 1));
            } catch (Exception e) {
                mal = e;
                if (l.isEmpty() && van >= 2) break;      // no contesta: no se insiste
            }
        }
        if (l.isEmpty() && mal != null) throw mal;
        guardar("orbitas2.json", "[" + junta(",", l) + "]");
    }

    private static void bajar(String url, String prueba, String nombre, String empieza) throws Exception {
        String t = pedir(url, prueba, empieza);
        if (t.length() < 60) throw new java.io.IOException("ha llegado otra cosa");
        guardar(nombre, t);
    }
    /** Lo que contesta esa dirección, si se entiende entero. */
    private static String pedir(String url, String prueba, String empieza) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(PRUEBAS.isEmpty() ? url : PRUEBAS + "/" + prueba).openConnection();
        c.setConnectTimeout(12_000);
        c.setReadTimeout(40_000);
        c.setRequestProperty("Accept", "application/json");
        c.setRequestProperty("User-Agent", "Bitacora26-movil/" + MainActivity.VERSION + " (+https://bitacora26.es)");
        try {
            int k = c.getResponseCode();
            if (k != 200) throw new IOException("contesta " + k);
            String t;
            try (InputStream in = c.getInputStream()) { t = leer(in).trim(); }
            if (!t.startsWith(empieza)) throw new IOException("ha llegado otra cosa");
            leeJson(t);      // si está a medias o estropeado, no se guarda encima del bueno
            return t;
        } finally { c.disconnect(); }
    }
    private static String leer(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
        return new String(o.toByteArray(), StandardCharsets.UTF_8);
    }
    private static String leer(File f) throws IOException { try (InputStream in = new FileInputStream(f)) { return leer(in); } }
    private static void guardar(String nombre, String t) throws IOException {
        File d = fichero(nombre), tmp = fichero(nombre + ".bajando");
        try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(t.getBytes(StandardCharsets.UTF_8)); }
        if (!tmp.renameTo(d)) throw new IOException("no se ha podido guardar");
    }

    private static <T> List<T> copia(Collection<T> l) { return Collections.unmodifiableList(new ArrayList<>(l)); }
    @SafeVarargs private static <T> List<T> de(T... x) { return copia(Arrays.asList(x)); }
    @SafeVarargs private static <K, V> Map<K, V> mapa(Map.Entry<K, V>... e) { Map<K, V> m = new HashMap<>(); for (Map.Entry<K, V> x : e) m.put(x.getKey(), x.getValue()); return m; }
    static String junta(String entre, Collection<String> l) { StringBuilder b = new StringBuilder(); for (String x : l) b.append(b.length() > 0 ? entre : "").append(x); return b.toString(); }

    // ------------------------------------------------------------------ entenderlo
    private void leerGuardado() {
        Map<Integer, List<Canal>> can = new LinkedHashMap<>();
        for (String n : new String[]{"frecuencias.json", "frecuencias2.json"}) try {
            if (fichero(n).isFile()) for (Canal c : canales(leer(fichero(n)))) can.computeIfAbsent(c.norad(), k -> new ArrayList<>()).add(c);
        } catch (Exception e) { System.err.println("[Satélites] " + n + ": " + e); }
        if (can.isEmpty()) for (Canal c : DE_CASA) can.computeIfAbsent(c.norad(), k -> new ArrayList<>()).add(c);
        // 2.68: detrás, los que solo se escuchan
        List<Canal> im = new ArrayList<>(), cw = new ArrayList<>();
        try { if (fichero("imagenes.json").isFile()) im.addAll(deEscuchar(leer(fichero("imagenes.json")), SSTV)); } catch (Exception e) { System.err.println("[Satélites] imagenes.json: " + e); }
        if (im.isEmpty()) im.addAll(de(IMAGENES_DE_CASA));
        try { if (fichero("cw.json").isFile()) cw.addAll(deEscuchar(leer(fichero("cw.json")), CW)); } catch (Exception e) { System.err.println("[Satélites] cw.json: " + e); }
        for (Canal c : im) if (c.norad() != ISS || c.bajaDe() != ISS_ESCUCHAR.bajaDe()) can.computeIfAbsent(c.norad(), k -> new ArrayList<>()).add(c);
        can.computeIfAbsent(ISS, k -> new ArrayList<>()).add(ISS_ESCUCHAR);
        for (Canal c : DEL_TIEMPO) can.computeIfAbsent(c.norad(), k -> new ArrayList<>()).add(c);
        for (Canal c : cw) can.computeIfAbsent(c.norad(), k -> new ArrayList<>()).add(c);
        long ahora = System.currentTimeMillis();
        List<Satelite> l = new ArrayList<>();
        try {
            if (fichero("orbitas.json").isFile()) l.addAll(satelites(leer(fichero("orbitas.json")), can, ahora));
        } catch (Exception e) { System.err.println("[Satélites] orbitas.json: " + e); }
        Set<Integer> hay = new HashSet<>(), no = new TreeSet<>();
        for (Satelite s : l) hay.add(s.norad());
        for (Canal[] x : new Canal[][]{im.toArray(new Canal[0]), DEL_TIEMPO}) for (Canal c : x) if (!hay.contains(c.norad())) no.add(c.norad());
        faltan = no;
        try {
            if (!l.isEmpty() && fichero("orbitas2.json").isFile()) for (Satelite s : deTle(leer(fichero("orbitas2.json")), can, ahora)) if (hay.add(s.norad())) l.add(s);
        } catch (Exception e) { System.err.println("[Satélites] orbitas2.json: " + e); }
        l.sort(Comparator.comparing(Satelite::nombre));
        if (!l.isEmpty()) lista = copia(l);
        if (oidosMs == 0 && fichero("oidos.json").isFile() && !vieja("oidos.json", 6 * HORA)) try { leerOidos(); oidosMs = fichero("oidos.json").lastModified(); } catch (Exception e) { oidosMs = 0; }
    }

    /** Los que tienen frecuencias que sirven para hablar y una órbita medida hace poco, por orden de nombre. */
    static List<Satelite> satelites(String json, Map<Integer, List<Canal>> canales, long ahora) {
        List<Satelite> l = new ArrayList<>();
        Set<Integer> ya = new HashSet<>();
        for (Object o : (List<?>) leeJson(json)) {
            if (!(o instanceof Map<?, ?> m) || numero(m, "NORAD_CAT_ID") <= 0) continue;
            int n = numero(m, "NORAD_CAT_ID");
            List<Canal> c = canales.get(n);
            String a = txt(m, "AMSAT_NAME"), ob = txt(m, "OBJECT_NAME"), nombre = a.isEmpty() || a.matches("(?i)OBJECT [A-Z]{1,3}") && !ob.isEmpty() ? ob : a;
            if (c == null || nombre.isEmpty() || !ya.add(n)) continue;
            try {
                double ms = hora(txt(m, "EPOCH"));
                if (Math.abs(ahora - ms) > VIEJA) continue;
                l.add(conNombre(n, nombre, new Orbita(ms, num(m, "MEAN_MOTION"), num(m, "ECCENTRICITY"), num(m, "INCLINATION"), num(m, "RA_OF_ASC_NODE"), num(m, "ARG_OF_PERICENTER"),
                        num(m, "MEAN_ANOMALY"), num(m, "BSTAR")), c));
            } catch (Exception sinDatos) { ya.remove(n); }      // los hay sin datos, y alguno de órbita alta
        }
        l.sort(Comparator.comparing(Satelite::nombre));
        return l;
    }

    /** «2026-12-30T04:12:33.123456», en UTC, a milisegundos desde 1970. */
    static double hora(String t) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{4})-(\\d\\d)-(\\d\\d)T(\\d\\d):(\\d\\d):(\\d\\d(?:\\.\\d+)?)Z?").matcher(t);
        if (!m.matches()) throw new IllegalArgumentException("no se entiende la hora «" + t + "»");
        int a = Integer.parseInt(m.group(1)), me = Integer.parseInt(m.group(2));
        long dias = Orbita.primeroDe(a) + Integer.parseInt(m.group(3)) - 1;
        int[] largo = {31, a % 4 == 0 && (a % 100 != 0 || a % 400 == 0) ? 29 : 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
        for (int k = 1; k < me; k++) dias += largo[k - 1];
        return ((dias * 24 + Integer.parseInt(m.group(4))) * 60 + Integer.parseInt(m.group(5))) * 60_000.0 + Double.parseDouble(m.group(6)) * 1000;
    }

    /** Con el nombre por el que lo conoce la gente; lo que va entre paréntesis es otro de sus nombres: «UmKA 1 (RS40S)». */
    private static Satelite conNombre(int n, String nombre, Orbita o, List<Canal> c) {
        List<String> k = CONOCIDOS.get(n);
        if (k != null) return new Satelite(n, k.get(0), k.subList(1, k.size()), o, copia(c));
        java.util.regex.Matcher p = java.util.regex.Pattern.compile("^(.+?)\\s*\\((.+)\\)$").matcher(nombre.trim());
        return p.matches() ? new Satelite(n, bonito(p.group(1)), de(bonito(p.group(2))), o, copia(c)) : new Satelite(n, bonito(nombre), de(), o, copia(c));
    }
    /** 2.68: las órbitas que vienen en dos líneas (las de SatNOGS DB). */
    static List<Satelite> deTle(String json, Map<Integer, List<Canal>> canales, long ahora) {
        List<Satelite> l = new ArrayList<>();
        for (Object o : (List<?>) leeJson(json)) {
            if (!(o instanceof Map<?, ?> m)) continue;
            int n = numero(m, "norad_cat_id");
            List<Canal> c = canales.get(n);
            if (c == null) continue;
            try {
                Orbita x = Orbita.deTle(txt(m, "tle1"), txt(m, "tle2"));
                if (Math.abs(ahora - x.epocaMs) <= VIEJA) l.add(conNombre(n, txt(m, "tle0").replaceFirst("^0 ", ""), x, c));
            } catch (RuntimeException sinDatos) { System.err.println("[Satélites] " + n + ": " + sinDatos); }
        }
        return l;
    }

    /** «AO-07» → «AO-7», que es como lo llama todo el mundo. */
    static String bonito(String n) { return n.trim().replaceFirst("^([A-Z]{2,})-0+(\\d)", "$1-$2"); }
    /** Para juntar los nombres de las dos listas: «AO-7_[V/a]», «AO-07»… */
    static String clave(String n) { return bonito(n.toUpperCase(Locale.ROOT).replaceFirst("[_ ]?\\[.*$", "")).replaceAll("[^A-Z0-9]", ""); }

    /** De la lista de frecuencias, las que sirven para hablar: FM y banda lateral, y en bandas de radioaficionado que se pueden usar con una emisora normal. */
    static List<Canal> canales(String json) {
        List<Canal> l = new ArrayList<>();
        for (Object o : (List<?>) leeJson(json)) {
            if (!(o instanceof Map<?, ?> m) || Boolean.FALSE.equals(m.get("alive")) ) continue;
            int n = numero(m, "norad_cat_id");
            long s1 = hz(m, "uplink_low"), s2 = hz(m, "uplink_high"), b1 = hz(m, "downlink_low"), b2 = hz(m, "downlink_high");
            if (n <= 0 || !sirve(s1) || !sirve(b1)) continue;
            if (s2 < s1) s2 = s1;
            if (b2 < b1) b2 = b1;
            String d = txt(m, "description"), modo = txt(m, "mode").toUpperCase(Locale.ROOT), junto = (d + " " + modo).toUpperCase(Locale.ROOT);
            if (num(m, "baud") > 0 || junto.matches("(?s).*(APRS|AFSK|PACKET|DIGIPEAT|TELEMETR|TELECOMMAND|LORA|GMSK|BPSK|GFSK|FSK|DSTAR|D-STAR|DMR|C4FM|M17|FREEDV|CODEC|SSTV|DATV|DVB|BBS).*")) continue;
            boolean fm = modo.matches("(N?FMN?|FM-N)"), ancho = b2 - b1 >= 3000 && s2 - s1 >= 3000;
            if (!fm && !(ancho && (modo.matches("USB|LSB|SSB|CW|LINEAR|") || junto.contains("LINEAR")))) continue;
            if (fm && ancho) continue;
            java.util.regex.Matcher t = java.util.regex.Pattern.compile("(?i)(?:CTCSS|PL|TONE|TONO)\\D{0,6}(\\d{2,3}(?:\\.\\d)?)|(\\d{2,3}\\.\\d)\\s*(?:HZ)?\\s*(?:CTCSS|PL|TONE)").matcher(d);
            double tono = t.find() ? Double.parseDouble(t.group(1) != null ? t.group(1) : t.group(2)) : 0;
            Canal c = new Canal(n, s1, s2, b1, b2, Boolean.TRUE.equals(m.get("invert")), fm, fm ? subtono(tono) : 0, "");
            if (l.stream().noneMatch(x -> x.norad() == n && x.bajaDe() == c.bajaDe() && x.subeDe() == c.subeDe())) l.add(c);
        }
        return l;
    }
    /** 2.68: los que solo se escuchan. De cada satélite, como mucho tres frecuencias, y primero la que se ha apuntado hace menos: es la que se está usando. */
    static List<Canal> deEscuchar(String json, String que) {
        Map<Integer, Map<Long, String>> d = new LinkedHashMap<>();
        for (Object o : (List<?>) leeJson(json)) {
            if (!(o instanceof Map<?, ?> m) || Boolean.FALSE.equals(m.get("alive")) || !txt(m, "type").isEmpty() && !txt(m, "type").equalsIgnoreCase("Transmitter")) continue;
            int n = numero(m, "norad_cat_id");
            long b = hz(m, "downlink_low");
            if (n > 0 && sirve(b) && b > 100_000_000) d.computeIfAbsent(n, k -> new HashMap<>()).merge(b, txt(m, "updated"), (x, y) -> x.compareTo(y) > 0 ? x : y);
        }
        List<Canal> l = new ArrayList<>();
        d.forEach((n, f) -> f.entrySet().stream().sorted((x, y) -> y.getValue().compareTo(x.getValue())).limit(3)
                .forEach(x -> l.add(que.equals(SSTV) ? imagen(n, x.getKey()) : new Canal(n, 0, 0, x.getKey(), x.getKey(), false, false, 0, "baliza en CW", CW))));
        return l;
    }
    private static boolean sirve(long hz) { return hz >= 28_000_000 && hz <= 29_700_000 || hz >= 50_000_000 && hz <= 54_000_000 || hz >= 144_000_000 && hz <= 148_000_000 || hz >= 420_000_000 && hz <= 450_000_000; }
    /** El de la lista de subtonos que más se le parece («67» → 67,0); 0 = ninguno. */
    static double subtono(double hz) { for (int c : CTCSS) if (Math.abs(c / 10.0 - hz) < 0.35) return c / 10.0; return 0; }

    private void leerOidos() throws Exception {
        String t = leer(fichero("oidos.json"));
        oidosImagenes = oidos(t, true);
        oidos = oidos(t, false);
        oidosMs = System.currentTimeMillis();
    }
    static Map<String, Integer> oidos(String json) { return oidos(json, false); }
    /** Cada aviso lleva detrás qué se ha oído: «RS95S_[FM]», «RS95S_[SSTV]», «AO-7_[V/a]»… La telemetría y los datos no cuentan. */
    static Map<String, Integer> oidos(String json, boolean imagenes) {
        Map<String, Integer> r = new HashMap<>();
        Object d = leeJson(json) instanceof Map<?, ?> m ? m.get("data") : null;
        if (!(d instanceof List<?> l)) throw new IllegalArgumentException("la lista de quién se oye ha cambiado");
        for (Object o : l) if (o instanceof Map<?, ?> m && txt(m, "report").equalsIgnoreCase("Heard")) {
            String n = txt(m, "name").isEmpty() ? txt(m, "satellite_display_name") : txt(m, "name"), que = n.replaceFirst("^[^\\[]*\\[?", "").toUpperCase(Locale.ROOT);
            if (imagenes ? que.contains("SSTV") : !que.matches(".*(SSTV|SSDV|TLM|DIGI|CODEC|MUSIC|CREW).*")) r.merge(clave(n), (int) num(m, "report_count"), Integer::sum);
        }
        return r;
    }

    private static String txt(Map<?, ?> m, String k) { Object o = m.get(k); return o == null ? "" : o.toString().trim(); }
    private static double num(Map<?, ?> m, String k) {
        Object o = m.get(k);
        if (o instanceof Double d) return d;
        if (o == null && !k.equals(k.toUpperCase(Locale.ROOT))) return 0;      // en las frecuencias y los avisos, lo que no viene es 0; en una órbita no puede faltar nada
        if (o == null) throw new IllegalArgumentException("falta " + k);
        return Double.parseDouble(o.toString().trim());
    }
    /** El número de catálogo, venga como número o como texto; 0 = no viene. */
    private static int numero(Map<?, ?> m, String k) { try { return (int) Double.parseDouble(txt(m, k)); } catch (NumberFormatException e) { return 0; } }
    private static long hz(Map<?, ?> m, String k) { return Math.round(num(m, k)); }

    /** Lector de JSON: objetos (Map), listas (List), textos, números (Double), true, false y null. */
    static Object leeJson(String s) {
        int[] i = {0};
        Object o = valor(s, i, 0);
        salta(s, i);
        if (i[0] < s.length()) throw new IllegalArgumentException("sobra algo en la posición " + i[0]);
        return o;
    }
    private static void salta(String s, int[] i) { while (i[0] < s.length() && Character.isWhitespace(s.charAt(i[0]))) i[0]++; }
    private static char ve(String s, int[] i) { salta(s, i); if (i[0] >= s.length()) throw new IllegalArgumentException("está cortado"); return s.charAt(i[0]); }
    private static Object valor(String s, int[] i, int hondo) {
        if (hondo > 60) throw new IllegalArgumentException("demasiado hondo");
        char c = ve(s, i);
        if (c == '{') {
            Map<String, Object> m = new LinkedHashMap<>();
            i[0]++;
            if (ve(s, i) == '}') { i[0]++; return m; }
            while (true) {
                if (ve(s, i) != '"') throw new IllegalArgumentException("se esperaba un nombre en la posición " + i[0]);
                String k = texto(s, i);
                if (ve(s, i) != ':') throw new IllegalArgumentException("faltan los dos puntos en la posición " + i[0]);
                i[0]++;
                m.put(k, valor(s, i, hondo + 1));
                char f = ve(s, i);
                i[0]++;
                if (f == '}') return m;
                if (f != ',') throw new IllegalArgumentException("falta una coma en la posición " + (i[0] - 1));
            }
        }
        if (c == '[') {
            List<Object> l = new ArrayList<>();
            i[0]++;
            if (ve(s, i) == ']') { i[0]++; return l; }
            while (true) {
                l.add(valor(s, i, hondo + 1));
                char f = ve(s, i);
                i[0]++;
                if (f == ']') return l;
                if (f != ',') throw new IllegalArgumentException("falta una coma en la posición " + (i[0] - 1));
            }
        }
        if (c == '"') return texto(s, i);
        int a = i[0];
        while (i[0] < s.length() && ",]} \t\r\n".indexOf(s.charAt(i[0])) < 0) i[0]++;
        String t = s.substring(a, i[0]);
        return switch (t) {
            case "true" -> Boolean.TRUE;
            case "false" -> Boolean.FALSE;
            case "null" -> null;
            default -> { try { yield Double.valueOf(t); } catch (NumberFormatException e) { throw new IllegalArgumentException("no se entiende «" + (t.length() > 20 ? t.substring(0, 20) : t) + "»"); } }
        };
    }
    private static String texto(String s, int[] i) {
        StringBuilder b = new StringBuilder();
        for (i[0]++; i[0] < s.length(); i[0]++) {
            char c = s.charAt(i[0]);
            if (c == '"') { i[0]++; return b.toString(); }
            if (c != '\\') { b.append(c); continue; }
            if (++i[0] >= s.length()) break;
            char e = s.charAt(i[0]);
            switch (e) {
                case 'n' -> b.append('\n');
                case 't' -> b.append('\t');
                case 'r' -> b.append('\r');
                case 'b', 'f' -> { }
                case 'u' -> {
                    if (i[0] + 4 >= s.length()) throw new IllegalArgumentException("está cortado");
                    b.append((char) Integer.parseInt(s.substring(i[0] + 1, i[0] + 5), 16));
                    i[0] += 4;
                }
                default -> b.append(e);
            }
        }
        throw new IllegalArgumentException("está cortado");
    }
}
