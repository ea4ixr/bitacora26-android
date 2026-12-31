package es.bitacora26.movil;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 0.54, copiada del PC (2.66): por dónde fue un contacto que no fue directo: un repetidor, WiRES-X o un satélite, con su nombre si se ha puesto
 * («WIRES-X 21080», «REPETIDOR ED4ZAB», «SATÉLITE ISS»). Va en la columna «via» de cada contacto.
 * Vacío = directo, o no se sabe. DIRECTO = tenía una y alguien se la ha quitado: se guarda para que los otros ordenadores
 * también la quiten (los de antes de la 2.66 no mandan este dato, y eso no debe borrarla).
 */
final class Via {
    private Via() { }

    static final String DIRECTO = "DIRECTO", REPETIDOR = "REPETIDOR", WIRES = "WIRES-X", SATELITE = "SATÉLITE";
    /** Las que se pueden elegir. */
    static final String[] MENU = {REPETIDOR, WIRES, SATELITE};
    /** Todas: las tres últimas solo llegan al importar un ADI de otro programa. */
    private static final String[] TIPOS = {REPETIDOR, WIRES, SATELITE, "ECHOLINK", "IRLP", "INTERNET"};

    /** Como se guarda: en mayúsculas, sin espacios de más y corta. */
    static String limpia(String v) {
        String t = v == null ? "" : v.replaceAll("[<>|\\p{Cntrl}]", " ").trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
        return t.length() > 40 ? t.substring(0, 40).trim() : t;
    }

    /** Como se ve: un contacto directo no pone nada. */
    static String paraVer(String v) {
        String t = limpia(v);
        return t.equals(DIRECTO) ? "" : t;
    }

    static String tipo(String v) {
        String t = paraVer(v);
        for (String x : TIPOS) if (t.equals(x) || t.startsWith(x + " ")) return x;
        return "";
    }

    static String nombre(String v) {
        String t = paraVer(v), k = tipo(v);
        return k.isEmpty() ? t : t.substring(k.length()).trim();
    }

    /** Para la tabla y el formulario, donde no cabe entera: «REP. ED4ZAB», «SAT. RS-44». Sin nombre, el tipo entero. */
    static String corta(String v) {
        String t = paraVer(v), n = nombre(v);
        if (n.isEmpty()) return t;
        return switch (tipo(v)) { case REPETIDOR -> "REP. " + n; case SATELITE -> "SAT. " + n; default -> t; };
    }

    // ------------------------------------------------------------------ ADI
    /**
     * Los campos del ADI, como el PC: PROP_MODE y SAT_NAME son los que entienden los demás programas; el nuestro lleva la vía entera.
     * Por un satélite, además, la banda y la frecuencia en las que se ha escuchado (FREQ y BAND son las de subida).
     */
    static Map<String, String> campos(String v, String freqTx, String freqRx, String banda) {
        Map<String, String> r = new LinkedHashMap<>();
        String t = paraVer(v), n = nombre(v);
        if (t.isEmpty()) return r;
        String prop = switch (tipo(v)) {
            case REPETIDOR -> "RPT";
            case WIRES, "INTERNET" -> "INTERNET";
            case "ECHOLINK" -> "ECH";
            case "IRLP" -> "IRL";
            case SATELITE -> n.isEmpty() ? "" : "SAT";   // sin el nombre del satélite, otros programas lo dan por malo
            default -> "";
        };
        if (!prop.isEmpty()) r.put("PROP_MODE", prop);
        if (prop.equals("SAT")) r.put("SAT_NAME", n.equals("ISS") ? "ARISS" : n);      // ARISS es el nombre de la ISS en los diplomas
        r.put("APP_BITACORA26_VIA", t);
        String f = Frecuencia.adif(freqRx);
        if (tipo(v).equals(SATELITE) && !f.isEmpty() && !f.equals(Frecuencia.adif(freqTx))) {
            r.put("FREQ_RX", f);
            String b = Frecuencia.banda(Frecuencia.mhz(freqRx));
            if (b != null && !b.equalsIgnoreCase(banda)) r.put("BAND_RX", b);
        }
        return r;
    }
}
