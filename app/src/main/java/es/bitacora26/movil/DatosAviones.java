package es.bitacora26.movil;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * 0.55: lo que no mandan los aviones y va dentro de la app, como en el PC (DatosAviones): de qué país es cada número, las compañías, los tipos de avión y los aeropuertos con
 * sus frecuencias. Datos libres: Virtual Radar Server (CC0) y OurAirports (dominio público).
 */
final class DatosAviones {
    /** «quien»: TWR, APP…; «nota»: lo que dice la lista. */
    record Frecuencia(String quien, String nota, long hz, String canal) {
        String nombre() {
            String n = switch (quien.toUpperCase(Locale.ROOT)) {
                case "TWR" -> "Torre"; case "APP", "ARR", "A/D" -> "Aproximación"; case "DEP" -> "Salidas"; case "GND" -> "Rodadura (tierra)"; case "ATIS", "ATIS DEP" -> "ATIS (el tiempo y la pista, grabado)"; case "CLD", "PTD", "DEL" -> "Autorizaciones";
                case "CNTR", "ACC", "CTR" -> "Control de ruta"; case "AFIS", "FIS", "INFO", "FIA" -> "Información"; case "EMR" -> "Emergencias (bomberos)"; case "GCA", "RDR", "DIR" -> "Radar"; case "OPS" -> "Operaciones"; case "A/A", "CTAF", "UNIC", "UNICOM", "A/G", "RDO", "RADIO" -> "Radio del aeródromo";
                default -> quien;
            };
            return nota.isEmpty() || nota.equalsIgnoreCase(quien) ? n : n + " · " + nota;
        }
    }
    record Aeropuerto(String oaci, String iata, String nombre, String ciudad, String iso, double lat, double lon, int grande, List<Frecuencia> frecuencias) {
        String corto() { return nombre.replaceAll("(?i)\\s*(international)?\\s*(airport|air base|airfield|aerodrome|aeropuerto)\\b.*$", "").trim(); }
    }
    private record Bloque(int de, int a, int mascara, String iso, boolean militar) { }

    private static Map<String, String[]> companias = Collections.emptyMap(), tipos = Collections.emptyMap();
    private static List<Bloque> bloques = Collections.emptyList();
    private static Map<String, Aeropuerto> aeropuertos = Collections.emptyMap();
    private static boolean cargado = false;

    /** La app le dice de dónde leerlos (aviones.dat, sin comprimir). */
    interface Origen { InputStream abre() throws IOException; }
    static volatile Origen origen;
    static synchronized void cargar() {
        if (cargado || origen == null) return;
        cargado = true;
        Map<String, String[]> c = new HashMap<>(), t = new HashMap<>();
        List<Bloque> b = new ArrayList<>();
        Map<String, Aeropuerto> a = new LinkedHashMap<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(origen.abre(), StandardCharsets.UTF_8))) {
            for (String l = r.readLine(); l != null; l = r.readLine()) {
                String[] x = l.split("\\|", -1);
                switch (x[0]) {
                    case "C" -> c.put(x[1], new String[]{x[2], x[3]});
                    case "T" -> t.put(x[1], new String[]{x[2], x[3], x[4], x[5]});
                    case "B" -> b.add(new Bloque(Integer.parseInt(x[1], 16), Integer.parseInt(x[2], 16), Integer.parseInt(x[3], 16), x[4], x[5].equals("1")));
                    case "A" -> {
                        List<Frecuencia> f = new ArrayList<>();
                        for (String s : x[9].split(";")) { String[] y = s.split("~", -1); if (y.length == 3) f.add(new Frecuencia(y[0], y[1], canalAHz(y[2]), y[2])); }
                        f.sort(Comparator.comparingInt((Frecuencia q) -> orden(q.quien())).thenComparingLong(Frecuencia::hz));
                        a.put(x[1], new Aeropuerto(x[1], x[2], x[3], x[4], x[5], Double.parseDouble(x[6]), Double.parseDouble(x[7]), Integer.parseInt(x[8]), f));
                    }
                    default -> { }
                }
            }
        } catch (Exception e) { RegistroMovil.info("Aviones: " + e); }
        b.sort(Comparator.comparingInt((Bloque q) -> -Integer.bitCount(q.mascara())));      // los más concretos, primero
        companias = c;
        tipos = t;
        bloques = b;
        aeropuertos = a;
    }
    private static int orden(String q) { return switch (q.toUpperCase(Locale.ROOT)) { case "TWR" -> 0; case "APP", "ARR", "A/D" -> 1; case "DEP" -> 2; case "GND" -> 3; case "ATIS", "ATIS DEP" -> 4; case "CLD", "DEL", "PTD" -> 5; case "CNTR", "ACC" -> 6; default -> 7; }; }

    /** {país (ISO), «1» si es militar}. */
    static String[] pais(int hex) { cargar(); for (Bloque b : bloques) if ((hex & b.mascara()) == (b.de() & b.mascara()) && hex >= b.de() && hex <= b.a() && !b.iso().equals("ZZ")) return new String[]{b.iso(), b.militar() ? "1" : ""}; return new String[]{"", ""}; }
    /** La compañía, por las tres primeras letras del vuelo; «» = no es de ninguna (una avioneta con su matrícula). */
    static String compania(String vuelo) { cargar(); return vuelo.matches("[A-Z]{3}\\d.*") && companias.containsKey(vuelo.substring(0, 3)) ? companias.get(vuelo.substring(0, 3))[1].replaceAll("(?i)\\s+(airlines?|airways|air lines)$", "") : ""; }
    /** «IBE3456» es, en el billete, el «IB3456»; «» = no se puede saber. */
    static String deBillete(String vuelo) { cargar(); return vuelo.matches("[A-Z]{3}\\d{1,4}") && companias.containsKey(vuelo.substring(0, 3)) && !companias.get(vuelo.substring(0, 3))[0].isEmpty() ? companias.get(vuelo.substring(0, 3))[0] + vuelo.substring(3).replaceFirst("^0+(?=\\d)", "") : ""; }
    static String modelo(String tipo) { cargar(); String[] t = tipos.get(tipo); return t == null ? "" : t[0]; }
    static String especie(String tipo) { cargar(); String[] t = tipos.get(tipo); return t == null ? "" : t[1]; }
    /** Lo grande que es: L, M, H o J. */
    static String estela(String tipo) { cargar(); String[] t = tipos.get(tipo); return t == null ? "" : t[2]; }
    static Aeropuerto aeropuerto(String oaci) { cargar(); return aeropuertos.get(oaci); }
    static Collection<Aeropuerto> aeropuertos() { cargar(); return aeropuertos.values(); }
    /** Los que tienen frecuencias, del más cercano al más lejano. */
    static List<Aeropuerto> cercanos(double lat, double lon, int cuantos) {
        List<Aeropuerto> l = new ArrayList<>();
        for (Aeropuerto a : aeropuertos()) if (!a.frecuencias().isEmpty() && Avion.distancia(lat, lon, a.lat(), a.lon()) < 1200) l.add(a);
        l.sort(Comparator.comparingDouble(a -> Avion.distancia(lat, lon, a.lat(), a.lon()) / (a.grande() == 3 ? 2 : 1)));
        return l.size() > cuantos ? l.subList(0, cuantos) : l;
    }

    /**
     * Las frecuencias de la banda aérea se dicen por su canal. Desde que se partieron en tres (8,33 kHz), «118,105» es 118,1000 MHz y «118,110» es
     * 118,1083 MHz; los de siempre (de 25 en 25 kHz) son lo que dicen.
     */
    static long canalAHz(String canal) {
        long k = Math.round(Double.parseDouble(canal.replace(',', '.')) * 1000), base = k / 25 * 25, r = k - base;      // en kHz
        return switch ((int) r) { case 5 -> base * 1000; case 10 -> base * 1000 + 8_333; case 15 -> base * 1000 + 16_667; default -> r == 0 ? k * 1000 : Math.round(k / 25.0) * 25_000; };
    }
    /** El canal que corresponde a esa frecuencia, el más cercano. */
    static String hzACanal(long hz) {
        long tercio = Math.round(hz * 3 / 25_000.0), base = Math.floorDiv(tercio, 3) * 25, r = Math.floorMod(tercio, 3), k = base + (r == 0 ? 0 : r == 1 ? 10 : 15);
        return String.format(Locale.ROOT, "%.3f", k / 1000.0);
    }
}
