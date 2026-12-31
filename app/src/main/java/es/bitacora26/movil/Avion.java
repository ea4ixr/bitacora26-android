package es.bitacora26.movil;

import java.util.ArrayList;
import java.util.List;

/** 0.55: un avión y lo que se sabe de él, como en el PC (Avion). */
final class Avion {
    static final int NO_SE = Integer.MIN_VALUE;
    final int hex;
    String vuelo = "", matricula = "", tipo = "", modelo = "", fabricado = "", squawk = "", categoria = "", emergencia = "";
    double lat = Double.NaN, lon = Double.NaN, velocidad = Double.NaN, rumbo = Double.NaN;
    int altura = NO_SE, sube = NO_SE;
    boolean suelo = false, militar = false;
    /** Cuándo se ha sabido algo de él, y su posición. */
    long visto = 0, vistoPos = 0;
    /** Por dónde ha pasado desde que se ve: {lat, lon, altura en pies, ms}. */
    final List<double[]> rastro = new ArrayList<>();

    Avion(int hex) { this.hex = hex; }
    String codigo() { return String.format(java.util.Locale.ROOT, "%06X", hex & 0xFFFFFF); }
    boolean hayPosicion() { return !Double.isNaN(lat); }
    /** Cómo se le llama en el mapa: su vuelo; si no lo dice, su matrícula; si no, su número. */
    String nombre() { return !vuelo.isEmpty() ? vuelo : !matricula.isEmpty() ? matricula : codigo(); }
    boolean helicoptero() { return categoria.equals("A7") || DatosAviones.especie(tipo).equals("H"); }

    void enSitio(double la, double lo, long ms) {
        lat = la;
        lon = lo;
        vistoPos = visto = Math.max(visto, ms);
        double[] u = rastro.isEmpty() ? null : rastro.get(rastro.size() - 1);
        if (u == null || distancia(u[0], u[1], la, lo) > 0.4) { rastro.add(new double[]{la, lo, altura == NO_SE ? 0 : altura, ms}); if (rastro.size() > 2000) rastro.remove(0); }
    }

    /** Kilómetros entre dos sitios. */
    static double distancia(double a1, double o1, double a2, double o2) {
        double p1 = Math.toRadians(a1), p2 = Math.toRadians(a2), d = Math.toRadians(o2 - o1), h = Math.sin((p2 - p1) / 2) * Math.sin((p2 - p1) / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(d / 2) * Math.sin(d / 2);
        return 2 * 6371 * Math.asin(Math.min(1, Math.sqrt(h)));
    }
    /** Hacia dónde queda el segundo desde el primero, en grados. */
    static double hacia(double a1, double o1, double a2, double o2) {
        double p1 = Math.toRadians(a1), p2 = Math.toRadians(a2), d = Math.toRadians(o2 - o1);
        return (Math.toDegrees(Math.atan2(Math.sin(d) * Math.cos(p2), Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(d))) + 360) % 360;
    }
    static final String[] EMERGENCIAS = {"", "Emergencia", "Emergencia médica", "Poco combustible", "Sin radio", "Interferencia ilícita", "Avión derribado", ""};
}
