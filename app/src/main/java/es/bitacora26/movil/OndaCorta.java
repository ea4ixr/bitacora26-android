package es.bitacora26.movil;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 0.55: quién emite en onda corta y media, a qué hora, en qué idioma y hacia dónde. La misma lista y las mismas cuentas que el PC (OndaCorta), sin lo
 * que no hay en los Android antiguos. La lista es EiBi, de Eike Bierwirth (eibispace.de), que se puede usar y repartir libremente; cambia dos veces al
 * año, con la hora de verano y la de invierno.
 */
final class OndaCorta {
    private OndaCorta() { }

    /** «de» y «a», en minutos del día (UTC). «desde» y «hasta», en días desde 1970; NUNCA = no lo dice. «persiste»: lo que pone la lista. */
    record Emision(double khz, int de, int a, String dias, String itu, String nombre, String idioma, String hacia, int persiste, int desde, int hasta) {
        String pais() { return codigo("P", itu); }
        String iso() { String i = ISO.get(itu); return i == null ? "" : i; }
        String enQue() {
            StringJoiner j = new StringJoiner(", ");
            for (String i : idioma.split(",")) if (!i.trim().isEmpty()) j.add(codigo("I", i.trim()));
            return j.toString();
        }
        String aDonde() { String z = CODIGOS.get("Z;" + hacia); return z != null ? z : hacia.isEmpty() ? "" : codigo("P", hacia); }
    }
    static final int NUNCA = Integer.MIN_VALUE;

    private static final Map<String, String> CODIGOS = new HashMap<>(), ISO = new HashMap<>();
    /** Los códigos de la lista en español (radio_codigos.txt, el mismo archivo que el PC). */
    static synchronized void cargar(InputStream de) throws IOException {
        if (!CODIGOS.isEmpty()) { de.close(); return; }
        for (String l : new String(todo(de), StandardCharsets.UTF_8).split("\r?\n")) {
            String[] c = l.split(";", -1);
            if (l.startsWith("#") || c.length < 3) continue;
            CODIGOS.put(c[0] + ";" + c[1], c[c.length - 1]);
            if (c[0].equals("P")) ISO.put(c[1], c[2]);
        }
    }
    static byte[] todo(InputStream de) throws IOException {
        try (InputStream in = de) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            return o.toByteArray();
        }
    }
    private static String codigo(String tipo, String c) { if (c.isEmpty()) return ""; String n = CODIGOS.get(tipo + ";" + c); return n == null ? c : n; }
    /** El nombre en español de un país por su código de dos letras. */
    static String pais(String iso) { if (iso == null || iso.isEmpty()) return ""; String n = CODIGOS.get("N;" + iso.toUpperCase(Locale.ROOT)); return n == null ? iso : n; }
    /** Los países, por su nombre: {código, nombre}. */
    static List<String[]> paises() {
        List<String[]> l = new ArrayList<>();
        for (Map.Entry<String, String> e : CODIGOS.entrySet()) if (e.getKey().startsWith("N;")) l.add(new String[]{e.getKey().substring(2), e.getValue()});
        java.text.Collator c = java.text.Collator.getInstance(new Locale("es"));
        Collections.sort(l, (a, b) -> c.compare(a[1], b[1]));
        return l;
    }

    /** Las bandas de radiodifusión, en kHz. */
    record Banda(String nombre, int de, int a) { }
    static final List<Banda> BANDAS = Collections.unmodifiableList(Arrays.asList(new Banda("Onda media", 520, 1620), new Banda("120 y 90 m", 2300, 3400), new Banda("75 y 60 m", 3900, 5060), new Banda("49 m", 5800, 6300),
            new Banda("41 m", 7200, 7600), new Banda("31 m", 9250, 9990), new Banda("25 m", 11500, 12160), new Banda("22 m", 13570, 13870), new Banda("19 m", 15030, 15830), new Banda("16 m", 17480, 17900),
            new Banda("15 y 13 m", 18900, 21950), new Banda("11 m", 25600, 26100)));
    /** ¿Es una emisora de radio? En la lista hay también barcos, aviones, señales horarias y Morse. */
    static boolean deRadio(Emision e) {
        if (e.idioma().startsWith("-") && !e.idioma().equals("-MX")) return false;
        for (Banda b : BANDAS) if (e.khz() >= b.de() && e.khz() <= b.a()) return !NO_ES_RADIO.matcher(e.nombre()).find();
        return false;
    }
    /** Marinas, partes del tiempo por fax, balizas…: están en la lista, pero no hay nada que oír. */
    private static final Pattern NO_ES_RADIO = Pattern.compile("STANAG|RTTY|\\bFax\\b|\\bNavy\\b|Marker|[Jj]ammer|Propag\\.|MRCC|MRSC|V[Oo][Ll][Mm][Ee][Tt]|\\bAero\\b|Coast ?[Gg]uard|\\bUSCG\\b");

    // ------------------------------------------------------------------ días del calendario, contados desde 1970 (los Android antiguos no traen java.time)
    static int dia(int a, int m, int d) {
        int y = m <= 2 ? a - 1 : a, era = Math.floorDiv(y, 400), yoe = y - era * 400, doy = (153 * (m + (m > 2 ? -3 : 9)) + 2) / 5 + d - 1, doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
        return era * 146097 + doe - 719468;
    }
    /** {año, mes, día}. */
    static int[] fecha(int dia) {
        int z = dia + 719468, era = Math.floorDiv(z, 146097), doe = z - era * 146097, yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365, doy = doe - (365 * yoe + yoe / 4 - yoe / 100), mp = (5 * doy + 2) / 153, d = doy - (153 * mp + 2) / 5 + 1, m = mp + (mp < 10 ? 3 : -9);
        return new int[]{yoe + era * 400 + (m <= 2 ? 1 : 0), m, d};
    }
    /** 0 = lunes … 6 = domingo. */
    static int semana(int dia) { return Math.floorMod(dia + 3, 7); }
    /** El primero que cae en ese día de la semana, contando el propio. */
    private static int siguiente(int dia, int semana) { return dia + Math.floorMod(semana - semana(dia), 7); }
    private static int hoy(long ms) { return (int) Math.floorDiv(ms, 86_400_000L); }
    private static boolean existe(int a, int m, int d) { if (m < 1 || m > 12 || d < 1 || d > 31) return false; int[] f = fecha(dia(a, m, d)); return f[1] == m && f[2] == d; }

    // ------------------------------------------------------------------ la lista
    private static volatile List<Emision> lista = Collections.emptyList();
    private static volatile String estado = "";
    private static volatile long de = 0;
    private static volatile boolean bajando = false;
    static List<Emision> lista() { return lista; }
    /** «Bajando la lista…», «sin conexión…»; «» = todo bien. */
    static String estado() { return estado; }
    /** De qué día es la lista guardada; 0 = no hay. */
    static long deCuando() { return de; }

    /** «b26»: el invierno de 2026 a 2027. */
    static String temporada(int dia) {
        int a = fecha(dia)[0], marzo = dia(a, 3, 31) - Math.floorMod(semana(dia(a, 3, 31)) - 6, 7), octubre = dia(a, 10, 31) - Math.floorMod(semana(dia(a, 10, 31)) - 6, 7);      // el último domingo
        return dia < marzo ? String.format(Locale.ROOT, "b%02d", (a - 1) % 100) : dia < octubre ? String.format(Locale.ROOT, "a%02d", a % 100) : String.format(Locale.ROOT, "b%02d", a % 100);
    }
    /** La pone la app: su carpeta privada. */
    static File carpeta = new File("radio");
    private static final String PRUEBAS = System.getProperty("b26.radio", "");
    private static File fichero(String temporada) { return new File(carpeta, "onda-corta-" + temporada + ".csv"); }

    /** Lee la guardada y, si es vieja o no hay, la baja. «alCambiar», en otro hilo. */
    static void ponerAlDia(boolean aLaFuerza, Runnable alCambiar) {
        if (bajando) return;
        bajando = true;
        Thread t = new Thread(() -> {
            try {
                int hoy = hoy(System.currentTimeMillis());
                String ahora = temporada(hoy), antes = temporada(hoy - 182);
                File f = fichero(ahora);
                if (lista.isEmpty()) { if (f.isFile()) leerFichero(f, ahora); else if (fichero(antes).isFile()) leerFichero(fichero(antes), antes); alCambiar.run(); }
                if (!aLaFuerza && f.isFile() && System.currentTimeMillis() - f.lastModified() < 10 * 24 * 3600_000L) { estado = ""; return; }
                estado = "Bajando la lista de emisoras…";
                alCambiar.run();
                Exception mal = null;
                for (String cual : new String[]{ahora, antes}) try {      // al cambiar la hora, la nueva tarda unos días en salir: mientras, la de antes
                    if (cual.equals(antes) && !lista.isEmpty()) break;
                    bajar(cual);
                    leerFichero(fichero(cual), cual);
                    mal = null;
                    break;
                } catch (Exception e) { if (mal == null) mal = e; }
                if (mal != null) throw mal;
                estado = "";
            } catch (Exception e) {
                estado = lista.isEmpty() ? "No se ha podido bajar la lista de emisoras (" + porque(e) + ")" : "";
            } finally { bajando = false; alCambiar.run(); }
        }, "OndaCorta");
        t.setDaemon(true);
        t.start();
    }
    static String porque(Exception e) { return e instanceof java.net.ConnectException || e instanceof java.net.UnknownHostException || e instanceof java.net.SocketTimeoutException || e.getMessage() == null ? "sin conexión" : e.getMessage(); }
    private static void bajar(String temporada) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL((PRUEBAS.isEmpty() ? "http://www.eibispace.de/dx" : PRUEBAS) + "/sked-" + temporada + ".csv").openConnection();
        c.setConnectTimeout(12_000);
        c.setReadTimeout(40_000);
        c.setRequestProperty("User-Agent", "Bitacora26-movil/" + MainActivity.VERSION + " (+https://bitacora26.es)");
        byte[] b;
        try {
            if (c.getResponseCode() != 200) throw new IOException("contesta " + c.getResponseCode());
            b = todo(c.getInputStream());
        } finally { c.disconnect(); }
        if (leer(texto(b), temporada).size() < 500) throw new IOException("ha llegado otra cosa");      // no se guarda encima de la buena
        carpeta.mkdirs();
        File d = fichero(temporada), tmp = new File(d.getPath() + ".bajando");
        try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(b); }
        if (!tmp.renameTo(d)) { d.delete(); if (!tmp.renameTo(d)) throw new IOException("no se puede guardar"); }
    }
    private static void leerFichero(File f, String temporada) throws IOException {
        List<Emision> l = leer(texto(todo(new FileInputStream(f))), temporada);
        if (l.isEmpty()) return;
        lista = l;
        de = f.lastModified();
    }
    /** Unos años viene en UTF-8 y otros no. */
    static String texto(byte[] b) {
        try { return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString(); }
        catch (CharacterCodingException e) { return new String(b, StandardCharsets.ISO_8859_1); }
    }

    static List<Emision> leer(String csv, String temporada) {
        List<Emision> l = new ArrayList<>();
        boolean invierno = temporada.startsWith("b");
        int ano = 2000 + Integer.parseInt(temporada.substring(1));
        for (String s : csv.split("\r?\n")) {
            String[] c = s.split(";", -1);
            if (c.length < 11 || !c[0].matches("\\d+(\\.\\d+)?") || !c[1].matches("\\d{4}-\\d{4}")) continue;
            int p = c[8].matches("\\d+") ? Integer.parseInt(c[8]) % 10 : 1;
            if (p == 8 || p == 4 && !invierno || p == 5 && invierno) continue;      // las que están paradas, y las de la otra mitad del año
            int d = Integer.parseInt(c[1].substring(0, 4)), a = Integer.parseInt(c[1].substring(5));
            l.add(new Emision(Double.parseDouble(c[0]), d / 100 * 60 + d % 100, a / 100 * 60 + a % 100, c[2].trim(), c[3].trim(), c[4].trim(), c[5].trim(), c[6].trim(), p, dada(c[9], ano, invierno), dada(c[10], ano, invierno)));
        }
        return Collections.unmodifiableList(l);
    }
    /** «0401» es el 4 de enero; entre corchetes no es una fecha de emisión. */
    private static int dada(String t, int ano, boolean invierno) {
        if (!t.trim().matches("\\d{4}")) return NUNCA;
        int d = Integer.parseInt(t.trim().substring(0, 2)), m = Integer.parseInt(t.trim().substring(2)), a = invierno && m < 7 ? ano + 1 : ano;
        return existe(a, m, d) ? dia(a, m, d) : NUNCA;
    }

    // ------------------------------------------------------------------ quién emite ahora
    static final int NO = 0, SI = 1, A_RATOS = 2;
    /** ¿Emite en ese momento? A_RATOS: no hay un horario fijo. */
    static int emite(Emision e, long ms) {
        int m = (int) (Math.floorMod(ms, 86_400_000L) / 60_000), dia = hoy(ms);
        if (e.a() > e.de()) { if (m < e.de() || m >= e.a()) return NO; }
        else if (m >= e.a() && m < e.de()) return NO;
        else if (m < e.a()) dia--;      // empezó ayer
        if (e.persiste() == 6 && (e.desde() != NUNCA && dia < e.desde() || e.hasta() != NUNCA && dia > e.hasta())) return NO;
        return toca(e.dias(), dia);
    }
    private static final List<String> DIAS = Arrays.asList("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su"), MESES = Arrays.asList("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec");
    private static final Pattern NUMERADO = Pattern.compile("(\\d)\\.?((?:Mo|Tu|We|Th|Fr|Sa|Su)+)"), FECHA = Pattern.compile("(\\d{1,2})([A-Z][a-z]{2})");
    static int toca(String t, int dia) {
        int hoy = semana(dia);
        if (t.isEmpty() || t.equals("LSB") || t.equals("USB")) return SI;
        if (t.matches("[1-7]+")) return t.indexOf('1' + hoy) >= 0 ? SI : NO;
        Matcher n = NUMERADO.matcher(t), f = FECHA.matcher(t);
        int[] h = fecha(dia);
        if (n.matches()) {      // «1.Sa»: el primer sábado del mes; «1WeFr»: el primer miércoles y el viernes siguiente
            int d = siguiente(dia(h[0], h[1], 1), DIAS.indexOf(n.group(2).substring(0, 2))) + 7 * (Integer.parseInt(n.group(1)) - 1);
            for (int k = 0; k < n.group(2).length(); k += 2) if (siguiente(d, DIAS.indexOf(n.group(2).substring(k, k + 2))) == dia) return SI;
            return NO;
        }
        if (f.matches() && MESES.contains(f.group(2))) return h[1] == MESES.indexOf(f.group(2)) + 1 && h[2] == Integer.parseInt(f.group(1)) ? SI : NO;
        int si = 0;
        String s = t;
        while (!s.isEmpty()) {
            if (s.startsWith(",")) { s = s.substring(1); continue; }
            if (s.length() < 2 || !DIAS.contains(s.substring(0, 2))) return A_RATOS;      // irr, alt, Ram, test…
            int a = DIAS.indexOf(s.substring(0, 2)), b = a;
            s = s.substring(2);
            if (s.startsWith("-") && s.length() >= 3 && DIAS.contains(s.substring(1, 3))) { b = DIAS.indexOf(s.substring(1, 3)); s = s.substring(3); }
            for (int k = a; ; k = (k + 1) % 7) { si |= 1 << k; if (k == b) break; }
        }
        return (si >> hoy & 1) != 0 ? SI : NO;
    }

    /** Lo que tiene de probable oírla desde España, por la zona a la que dirige la antena: de 0 a 3. */
    static int cerca(Emision e) {
        return switch (e.hacia()) {
            case "Eu", "WEu", "SEu", "E", "POR", "NAf", "F" -> 3;
            case "CEu", "NEu", "EEu", "SEE", "I", "G", "D", "MRC", "ALG", "Glo", "Af", "ME", "WAf", "RUS" -> 2;
            case "NAO", "ENA", "NAm", "LAm", "Am", "SAm", "Car", "CAf", "As", "" -> 1;
            default -> 0;
        };
    }

    // ------------------------------------------------------------------ filtrar, como la ventana RADIO del PC
    /** Para buscar igual con tildes que sin ellas. */
    static String llano(String s) { return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT); }
    /** «ahora»: solo las que emiten en ese momento; «idioma», «» = todos; «banda», null = todas; «busca»: por el nombre, el país o la frecuencia. */
    static List<Emision> filtrar(long ms, boolean ahora, boolean haciaAqui, String idioma, Banda banda, String busca) {
        String b = llano(busca.trim()), num = b.replaceAll("[.,]", "");
        List<Emision> l = new ArrayList<>();
        for (Emision e : lista) {
            if (!deRadio(e) || ahora && emite(e, ms) != SI || haciaAqui && cerca(e) < 2) continue;
            if (!idioma.isEmpty() && !Arrays.asList(e.enQue().split(", ")).contains(idioma) || banda != null && (e.khz() < banda.de() || e.khz() > banda.a())) continue;
            if (!b.isEmpty() && !llano(e.nombre()).contains(b) && !llano(e.pais()).contains(b) && !(num.matches("\\d{2,5}") && String.valueOf((long) e.khz()).startsWith(num))) continue;
            l.add(e);
        }
        Collections.sort(l, (x, y) -> x.khz() != y.khz() ? Double.compare(x.khz(), y.khz()) : Integer.compare(x.de(), y.de()));
        return l;
    }
    /** Los idiomas de la lista: primero los de aquí al lado. */
    static List<String> idiomas() {
        Set<String> s = new TreeSet<>(java.text.Collator.getInstance(new Locale("es")));
        for (Emision e : lista) if (deRadio(e)) for (String i : e.enQue().split(", ")) if (!i.trim().isEmpty()) s.add(i);
        List<String> l = new ArrayList<>();
        for (String i : new String[]{"Español", "Inglés", "Francés", "Portugués", "Italiano", "Alemán"}) if (s.remove(i)) l.add(i);
        l.addAll(s);
        return l;
    }
    /** «14:00 a 15:30», en UTC o en hora local. */
    static String horario(Emision e, boolean local, long ms) {
        int corre = local ? TimeZone.getDefault().getOffset(ms) / 60_000 : 0;
        if (e.de() == 0 && e.a() == 1440) return "todo el día";
        int d = Math.floorMod(e.de() + corre, 1440), a = Math.floorMod(e.a() + corre, 1440);
        return String.format(Locale.ROOT, "%02d:%02d a %02d:%02d", d / 60, d % 60, a / 60, a % 60);
    }
    /** «9.690». */
    static String khz(double k) { long n = Math.round(k * 10); String s = n / 10 >= 1000 ? n / 10 / 1000 + "." + String.format(Locale.ROOT, "%03d", n / 10 % 1000) : String.valueOf(n / 10); return n % 10 == 0 ? s : s + "," + n % 10; }
}
