package es.bitacora26.movil;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeSet;

/**
 * Qué contactos van al archivo ADI: por días y marcándolos (0.50, pedido por Javier el 25-dic-2026).
 * Son las reglas de la ventana «Exportar contactos» del PC (2.49):
 *  - Al abrirse está todo marcado: exportar sin tocar nada saca lo mismo que antes.
 *  - Al elegir unos días, sus contactos salen marcados; luego se le quita la marca al que no se quiera.
 *  - Buscar solo cambia lo que se ve: las marcas se quedan como estén.
 *  - Los días se ven como en la app (UTC o LOCAL). Al archivo va cada contacto tal como está guardado, siempre en UTC.
 * Aquí no hay nada de pantallas ni de Android, para poder probarlo aparte. No se cambia ningún contacto.
 */
final class SeleccionExportar<T> {

    static final String[] CUALES = {"Todos los días", "Hoy", "Ayer", "Últimos 7 días", "Este mes", "Este año", "Entre dos fechas", "Los que yo marque"};
    static final int TODOS = 0, HOY = 1, AYER = 2, SIETE = 3, MES = 4, ANIO = 5, ENTRE = 6, A_MANO = 7;
    static final int SIN_FECHA = Integer.MIN_VALUE;

    private static final long DIA_MS = 86_400_000L;
    private static final String[] SEMANA = {"lun", "mar", "mié", "jue", "vie", "sáb", "dom"};
    private static final List<String> ORDEN_BANDAS = Arrays.asList("160M", "80M", "60M", "40M", "30M", "20M", "17M", "15M", "12M", "10M", "CB", "6M", "2M", "70CM");

    static final class Contacto<T> {
        final T dato;
        final int dia;                 // tal como se ve (UTC o LOCAL), en días desde el 1-1-1970; SIN_FECHA si no se entiende
        final String hora, indicativo, banda, modo, nombre, qth, operador;
        private final String buscar, orden;
        boolean va = true;

        Contacto(T dato, int dia, String hora, String orden, String indicativo, String banda, String modo, String nombre, String qth, String operador) {
            this.dato = dato;
            this.dia = dia;
            this.hora = hora;
            this.orden = orden;
            this.indicativo = indicativo;
            this.banda = banda;
            this.modo = modo;
            this.nombre = nombre;
            this.qth = qth;
            this.operador = operador;
            buscar = limpio(indicativo + " " + nombre + " " + qth + " " + modo);
        }
    }

    /** Un día de la lista con los contactos que se ven, el último arriba. */
    static final class Dia<T> {
        final int dia;
        final List<Contacto<T>> contactos = new ArrayList<>();
        Dia(int dia) { this.dia = dia; }
        int marcados() { int n = 0; for (Contacto<T> c : contactos) if (c.va) n++; return n; }
    }

    private final TimeZone zona;                       // null = los días y las horas se ven en UTC
    private final List<Contacto<T>> todos = new ArrayList<>();       // como llegan: en ese mismo orden van al archivo
    private List<Contacto<T>> porFecha;                              // del más antiguo al último, para la lista
    private int periodo = TODOS, desde, hasta;
    private String operador = "", texto = "";
    private final Set<String> bandasQuitadas = new HashSet<>();
    private final Map<Integer, Boolean> abiertos = new HashMap<>();  // los días que el usuario ha abierto o cerrado

    SeleccionExportar(TimeZone zona) { this.zona = zona; }

    boolean local() { return zona != null; }

    void anadir(T dato, String fecha, String hora, String indicativo, String banda, String modo, String nombre, String qth, String operador) {
        fecha = txt(fecha).trim();
        hora = txt(hora).trim();
        int dia = dia(fecha);
        String orden = dia == SIN_FECHA ? "" : fecha.substring(6) + fecha.substring(3, 5) + fecha.substring(0, 2) + hora;
        if (zona != null && dia != SIN_FECHA && hora.matches("[0-2][0-9]:[0-5][0-9].*")) {
            long ms = dia * DIA_MS + ((hora.charAt(0) - '0') * 10 + hora.charAt(1) - '0') * 3_600_000L + ((hora.charAt(3) - '0') * 10 + hora.charAt(4) - '0') * 60_000L;
            ms += zona.getOffset(ms);
            dia = (int) Math.floorDiv(ms, DIA_MS);
            int min = (int) (Math.floorMod(ms, DIA_MS) / 60_000);
            hora = String.valueOf(new char[]{(char) ('0' + min / 600), (char) ('0' + min / 60 % 10), ':', (char) ('0' + min % 60 / 10), (char) ('0' + min % 10)});
        }
        todos.add(new Contacto<>(dato, dia, hora, orden, txt(indicativo), txt(banda), txt(modo), txt(nombre), txt(qth), txt(operador)));
        porFecha = null;
    }

    private List<Contacto<T>> porFecha() {
        if (porFecha == null) { porFecha = new ArrayList<>(todos); Collections.sort(porFecha, Comparator.comparing((Contacto<T> c) -> c.orden)); }
        return porFecha;
    }

    int cuantosHay() { return todos.size(); }

    // ------------------------------------------------------------------ los días

    int periodo() { return periodo; }

    /** Elegir en la lista de arriba: todos, hoy, este mes, entre dos fechas… Los contactos de esos días salen marcados. */
    void elegir(int cual, long ahora) {
        periodo = cual;
        int hoy = (int) Math.floorDiv(ahora + (zona == null ? 0 : zona.getOffset(ahora)), DIA_MS);
        switch (cual) {
            case HOY: desde = hasta = hoy; break;
            case AYER: desde = hasta = hoy - 1; break;
            case SIETE: desde = hoy - 6; hasta = hoy; break;
            case MES: desde = dia(amd(hoy)[0], amd(hoy)[1], 1); hasta = hoy; break;
            case ANIO: desde = dia(amd(hoy)[0], 1, 1); hasta = hoy; break;
            case ENTRE:      // de entrada, el primero y el último que haya
                int primero = Integer.MAX_VALUE, ultimo = SIN_FECHA;
                for (Contacto<T> c : todos) if (c.dia != SIN_FECHA) { primero = Math.min(primero, c.dia); ultimo = Math.max(ultimo, c.dia); }
                desde = ultimo == SIN_FECHA ? hoy : primero;
                hasta = ultimo == SIN_FECHA ? hoy : ultimo;
                break;
            default:
        }
        abiertos.clear();
        marcarLosDelPeriodo();
    }

    int desde() { return Math.min(desde, hasta); }
    int hasta() { return Math.max(desde, hasta); }

    /** «Entre dos fechas»: da igual cuál se ponga antes. */
    void entre(int a, int b) {
        periodo = ENTRE;
        desde = a;
        hasta = b;
        abiertos.clear();
        marcarLosDelPeriodo();
    }

    private void marcarLosDelPeriodo() {
        for (Contacto<T> c : todos) if (periodo == A_MANO) c.va = false; else if (enPeriodo(c)) c.va = true;
    }

    private boolean enPeriodo(Contacto<T> c) {
        return periodo == TODOS || periodo == A_MANO || c.dia != SIN_FECHA && c.dia >= desde() && c.dia <= hasta();
    }

    // ------------------------------------------------------------------ operador, bandas y buscar

    /** Los operadores que hay. */
    List<String> operadores() {
        Set<String> s = new TreeSet<>();
        for (Contacto<T> c : todos) if (!c.operador.isEmpty()) s.add(c.operador);
        return new ArrayList<>(s);
    }

    String operador() { return operador; }

    /** "" = todos los operadores. */
    void ponerOperador(String op) { operador = txt(op); }

    /** Las bandas que hay, en el orden de siempre. */
    List<String> bandas() {
        Map<String, String> hay = new HashMap<>();
        for (Contacto<T> c : todos) if (!c.banda.isEmpty()) hay.put(mayus(c.banda), c.banda);
        List<String> l = new ArrayList<>();
        for (String b : ORDEN_BANDAS) if (hay.containsKey(b)) l.add(hay.remove(b));
        for (String b : new TreeSet<>(hay.keySet())) l.add(hay.get(b));
        return l;
    }

    boolean lleva(String banda) { return !bandasQuitadas.contains(mayus(banda)); }

    void ponerBanda(String banda, boolean si) { if (si) bandasQuitadas.remove(mayus(banda)); else bandasQuitadas.add(mayus(banda)); }

    /** Lo que dice el botón de las bandas. */
    String nombreBandas() {
        List<String> hay = bandas(), si = new ArrayList<>();
        for (String b : hay) if (lleva(b)) si.add(b);
        return si.size() == hay.size() ? "Todas las bandas" : si.isEmpty() ? "Ninguna banda" : si.size() <= 3 ? juntar(", ", si) : si.size() + " bandas";
    }

    void buscar(String t) {
        String n = limpio(txt(t).trim());
        if (n.equals(texto)) return;
        texto = n;
        abiertos.clear();
    }

    boolean buscando() { return !texto.isEmpty(); }

    /** El de esos días, ese operador y esas bandas (sin mirar lo que se busca). */
    private boolean cuenta(Contacto<T> c) {
        return enPeriodo(c) && (operador.isEmpty() || operador.equals(c.operador))
                && (bandasQuitadas.isEmpty() || !c.banda.isEmpty() && !bandasQuitadas.contains(mayus(c.banda)));
    }

    private boolean seVe(Contacto<T> c) { return cuenta(c) && (texto.isEmpty() || c.buscar.contains(texto)); }

    // ------------------------------------------------------------------ la lista y las marcas

    /** Los días que se ven, el último arriba; los que no tengan fecha, al final. */
    List<Dia<T>> dias() {
        List<Dia<T>> l = new ArrayList<>();
        Map<Integer, Dia<T>> por = new HashMap<>();
        List<Contacto<T>> t = porFecha();
        for (int i = t.size() - 1; i >= 0; i--) {
            Contacto<T> c = t.get(i);
            if (!seVe(c)) continue;
            Dia<T> d = por.get(c.dia);
            if (d == null) { d = new Dia<>(c.dia); por.put(c.dia, d); l.add(d); }
            d.contactos.add(c);
        }
        Collections.sort(l, (a, b) -> Integer.compare(b.dia, a.dia));
        return l;
    }

    /** ¿Se ven los contactos de ese día? Si solo hay un día, o si se está buscando, sí; y siempre manda lo que toque el usuario. */
    boolean abierto(int dia, int cuantosDias) {
        Boolean b = abiertos.get(dia);
        return b != null ? b : cuantosDias == 1 || buscando();
    }

    void abrir(int dia, boolean si) { abiertos.put(dia, si); }

    /** Tocar la casilla de un día: si están todos marcados se les quita la marca; si no, se marcan todos. */
    void tocarDia(Dia<T> d) {
        boolean si = d.marcados() < d.contactos.size();
        for (Contacto<T> c : d.contactos) c.va = si;
    }

    /** Todos o ninguno de los que se ven. */
    void marcarLosQueSeVen(boolean si) { for (Contacto<T> c : todos) if (seVe(c)) c.va = si; }

    /** Buscando: solo los que se ven, y los demás sin marca. */
    void soloLosQueSeVen() { for (Contacto<T> c : todos) c.va = seVe(c); }

    /** Los que van al archivo, en el orden en que llegaron (si van todos, el archivo es el mismo de siempre). */
    List<T> losQueVan() {
        List<T> l = new ArrayList<>();
        for (Contacto<T> c : todos) if (c.va && cuenta(c)) l.add(c.dato);
        return l;
    }

    int cuantosVan() { int n = 0; for (Contacto<T> c : todos) if (c.va && cuenta(c)) n++; return n; }

    private int cuantosDias() {
        Set<Integer> s = new HashSet<>();
        for (Contacto<T> c : todos) if (c.va && cuenta(c)) s.add(c.dia);
        return s.size();
    }

    /** «16 contactos de 3 días». */
    String resumen() {
        int n = cuantosVan(), d = cuantosDias();
        return n == 0 ? "No hay ninguno marcado" : contactos(n) + (d == 1 ? " de 1 día" : " de " + miles(d) + " días");
    }

    // ------------------------------------------------------------------ el archivo

    /** ¿Van todos los que hay (o todos los del operador elegido)? */
    boolean vanTodos() {
        int suyos = 0;
        for (Contacto<T> c : todos) if (operador.isEmpty() || operador.equals(c.operador)) suyos++;
        return cuantosVan() == suyos;
    }

    /** El primer día y el último de los que van; null si ninguno tiene fecha. */
    private int[] primeroYUltimo() {
        int a = Integer.MAX_VALUE, b = SIN_FECHA;
        for (Contacto<T> c : todos) if (c.va && cuenta(c) && c.dia != SIN_FECHA) { a = Math.min(a, c.dia); b = Math.max(b, c.dia); }
        return b == SIN_FECHA ? null : new int[]{a, b};
    }

    /** El nombre de siempre si van todos; si no, con el día (o el primero y el último), como en el PC. */
    String archivo(String nombre, String siVanTodos) {
        int[] d = vanTodos() ? null : primeroYUltimo();
        return nombre + (d == null ? siVanTodos : "_" + iso(d[0]) + (d[0] == d[1] ? "" : "_a_" + iso(d[1]))) + ".adi";
    }

    /** Para el asunto del correo: «», « · 25/12/2026» o « · del 20/12/2026 al 25/12/2026». */
    String diasParaElAsunto() {
        int[] d = vanTodos() ? null : primeroYUltimo();
        return d == null ? "" : d[0] == d[1] ? " · " + fecha(d[0]) : " · del " + fecha(d[0]) + " al " + fecha(d[1]);
    }

    // ------------------------------------------------------------------ textos, números y fechas

    private static String juntar(String con, List<String> l) {
        StringBuilder sb = new StringBuilder();
        for (String x : l) sb.append(sb.length() == 0 ? "" : con).append(x);
        return sb.toString();
    }

    static String miles(int n) { return String.format(Locale.GERMANY, "%,d", n); }
    static String contactos(int n) { return n == 1 ? "1 contacto" : miles(n) + " contactos"; }

    private static String txt(String t) { return t == null ? "" : t; }
    private static String mayus(String t) { return t.toUpperCase(Locale.ROOT); }

    /** En mayúsculas y sin acentos, como busca el PC (la Ñ se queda como está). */
    static String limpio(String t) {
        String con = "ÁÀÂÄÃÅÉÈÊËÍÌÎÏÓÒÔÖÕÚÙÛÜÝÇ", sin = "AAAAAAEEEEIIIIOOOOOUUUUYC";
        char[] l = mayus(t).toCharArray();
        for (int i = 0; i < l.length; i++) if (l[i] > 127) { int k = con.indexOf(l[i]); if (k >= 0) l[i] = sin.charAt(k); }
        return new String(l);
    }

    /** «25/12/2026» en días desde el 1-1-1970; SIN_FECHA si no es una fecha. */
    static int dia(String f) {
        if (f.length() != 10 || f.charAt(2) != '/' || f.charAt(5) != '/') return SIN_FECHA;
        for (int i = 0; i < 10; i++) if (i != 2 && i != 5 && (f.charAt(i) < '0' || f.charAt(i) > '9')) return SIN_FECHA;
        int d = Integer.parseInt(f.substring(0, 2)), m = Integer.parseInt(f.substring(3, 5)), a = Integer.parseInt(f.substring(6));
        if (m < 1 || m > 12 || d < 1 || d > 31) return SIN_FECHA;
        int n = dia(a, m, d);
        int[] v = amd(n);
        return v[2] == d && v[1] == m ? n : SIN_FECHA;      // el 31 de febrero no es ningún día
    }

    static int dia(int anio, int mes, int dia) {
        int a = mes <= 2 ? anio - 1 : anio, era = Math.floorDiv(a, 400), enEra = a - era * 400;
        int delAnio = (153 * (mes + (mes > 2 ? -3 : 9)) + 2) / 5 + dia - 1;
        return era * 146_097 + enEra * 365 + enEra / 4 - enEra / 100 + delAnio - 719_468;
    }

    /** {año, mes, día}. */
    static int[] amd(int n) {
        n += 719_468;
        int era = Math.floorDiv(n, 146_097), d = n - era * 146_097;
        int a = (d - d / 1460 + d / 36_524 - d / 146_096) / 365;
        int delAnio = d - (365 * a + a / 4 - a / 100), m = (5 * delAnio + 2) / 153;
        int mes = m < 10 ? m + 3 : m - 9;
        return new int[]{a + era * 400 + (mes <= 2 ? 1 : 0), mes, delAnio - (153 * m + 2) / 5 + 1};
    }

    static String fecha(int n) { int[] v = amd(n); return dos(v[2]) + "/" + dos(v[1]) + "/" + v[0]; }
    private static String iso(int n) { int[] v = amd(n); return v[0] + "-" + dos(v[1]) + "-" + dos(v[2]); }
    private static String dos(int n) { return n < 10 ? "0" + n : String.valueOf(n); }

    /** «vie 25/12/2026». */
    static String nombreDia(int n) { return n == SIN_FECHA ? "Sin fecha" : SEMANA[Math.floorMod(n + 3, 7)] + " " + fecha(n); }
}
