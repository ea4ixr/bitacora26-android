package es.bitacora26.movil;

import java.util.Locale;
import java.util.function.Function;

/**
 * 0.52, como el PC (2.64; Javier, 29-dic-2026: «hay que mirar también los portables, porque qrz.com los reconoce, pero bitácora no»): indicativos con
 * barra (EA1QAB/P, EA1QAB/7, EA8/DL0QRP). QRZ.com y HamQTH tienen la ficha con el indicativo de casa. Sin nada de Android: se puede probar en el ordenador.
 */
final class Portable {
    private Portable() { }

    /** El indicativo de casa (EA1QAB/P → EA1QAB, EA8/DL0QRP → DL0QRP); «» si no lleva barra o no se ve cuál es. */
    static String casa(String call) {
        if (call == null) return "";
        String c = call.trim().toUpperCase(Locale.ROOT), r = "";
        if (c.indexOf('/') < 0) return "";
        for (String p : c.split("/")) if (p.matches("[A-Z0-9]{1,3}[0-9][A-Z0-9]*[A-Z]") && p.length() >= r.length()) r = p;
        return r;
    }

    /** ¿Está en otro país que el de su casa, en el mar o en el aire? Entonces de su ficha solo vale el nombre: el QTH y el locator son los de casa. */
    static boolean soloNombre(String call, Function<String, String> pais) {
        String casa = casa(call);
        if (casa.isEmpty()) return false;
        if (call.trim().toUpperCase(Locale.ROOT).matches(".*/(MM|AM)(/.*)?")) return true;
        String aqui = pais.apply(call), suyo = pais.apply(casa);
        return aqui != null && suyo != null && !aqui.isEmpty() && !suyo.isEmpty() && !aqui.equals(suyo);
    }

    /** Lo que vale de una ficha {nombre, qth, grid} para ese indicativo (null se queda en null). */
    static String[] recorta(String call, String[] ficha, Function<String, String> pais) {
        return ficha == null || !soloNombre(call, pais) ? ficha : new String[]{ficha[0], "", ""};
    }
}
