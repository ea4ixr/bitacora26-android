package es.bitacora26.movil;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 0.52: qué contactos admite una actividad, con las mismas reglas que el PC (al guardar a mano y en DIGITALES). Sin nada de Android. */
final class ReglasActividad {
    private ReglasActividad() { }

    /**
     * Lo que admite la actividad, si ese contacto no entra («40m SSB»); «» = entra.
     * d = los datos de la actividad, ya abiertos. Si todavía no han llegado del PC (o no tiene puesta la tabla de puntos), entra, como hasta ahora.
     */
    static String soloAdmite(Map<String, String> d, String banda, String modo) {
        if (d == null || d.isEmpty()) return "";
        List<String> bs = new ArrayList<>(), ms = new ArrayList<>();
        if ("PUNTOS".equals(v(d, "tipo"))) {
            for (String f : v(d, "puntos").split("\n")) {
                String[] c = f.split("\t");
                if (c.length < 2 || c[1].trim().isEmpty()) continue;
                if ("BANDA".equals(c[0])) bs.add(c[1].trim());
                else if ("MODO".equals(c[0])) ms.add(c[1].trim());
            }
            if (bs.isEmpty() && ms.isEmpty()) return "";
            if (hay(bs, banda) && hay(ms, modo)) return "";
        } else {
            if (!v(d, "banda").isEmpty()) bs.add(v(d, "banda"));
            if (!v(d, "modo").isEmpty()) ms.add(v(d, "modo"));
            if ((bs.isEmpty() || hay(bs, banda)) && (ms.isEmpty() || hay(ms, modo))) return "";
        }
        String r = (String.join(", ", bs) + (bs.isEmpty() || ms.isEmpty() ? "" : " en ") + String.join(", ", ms)).trim();
        return r.isEmpty() ? "otra banda o modo" : r;
    }

    private static boolean hay(List<String> l, String x) {
        for (String y : l) if (y.equalsIgnoreCase(x == null ? "" : x.trim())) return true;
        return false;
    }

    private static String v(Map<String, String> d, String k) { String s = d.get(k); return s == null ? "" : s.trim(); }

    /** 0.52, como el PC (2.34): contacto de una actividad en CB cuyo indicativo no está en la lista BANDA CIUDADANA: se apunta en el comentario. */
    static String comentarioCb(String comentario, boolean enLista) {
        String c = comentario == null ? "" : comentario.trim();
        if (enLista || c.toUpperCase(Locale.ROOT).contains("CONTACTO SIN REGISTRAR")) return c;
        return c.isEmpty() ? "CONTACTO SIN REGISTRAR" : "CONTACTO SIN REGISTRAR · " + c;
    }
}
