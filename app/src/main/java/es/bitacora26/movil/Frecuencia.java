package es.bitacora26.movil;

import java.util.Locale;

/** La frecuencia, guardada igual que en el PC («7,105,000» = 7,105 MHz) y su banda. */
final class Frecuencia {

    private Frecuencia() { }

    /** Lo que escribe el usuario (7.105, 7,105, 7105 kHz, 27265...) en MHz; NaN si no es un número. */
    static double mhz(String t) {
        if (t == null) return Double.NaN;
        String s = t.trim().replace(" ", "");
        if (s.isEmpty()) return Double.NaN;
        // Como en el PC: el primer punto o coma es el decimal; los demás separan miles
        int i = -1;
        for (int k = 0; k < s.length(); k++) if (s.charAt(k) == ',' || s.charAt(k) == '.') { i = k; break; }
        String num = i < 0 ? s : s.substring(0, i) + "." + s.substring(i + 1).replace(",", "").replace(".", "");
        double v;
        try { v = Double.parseDouble(num); } catch (Exception e) { return Double.NaN; }
        if (v >= 1000) v = v / 1000.0;   // escrita en kHz (7105 → 7,105 MHz)
        return v > 0 && v < 1000 ? v : Double.NaN;
    }

    /** En el formato del PC: 7,105,000 */
    static String texto(double mhz) {
        long hz = Math.round(mhz * 1_000_000);
        long m = hz / 1_000_000, r = hz % 1_000_000;
        return String.format(Locale.ROOT, "%d,%03d,%03d", m, r / 1000, r % 1000);
    }

    /** Para el ADIF: 7.105 (igual que freqAdif del PC). */
    static String adif(String f) {
        double v = mhz(f);
        if (Double.isNaN(v)) return "";
        String s = String.format(Locale.ROOT, "%.6f", v).replaceAll("0+$", "");
        return s.endsWith(".") ? s.substring(0, s.length() - 1) : s;
    }

    /** Banda de una frecuencia (la CB, de 26,965 a 27,405 MHz). null si no es de ninguna. */
    static String banda(double f) {
        double[][] r = {{1.81, 2.0}, {3.5, 3.8}, {5.3, 5.41}, {7.0, 7.2}, {10.1, 10.15}, {14.0, 14.35}, {18.068, 18.168}, {21.0, 21.45},
                {24.89, 24.99}, {26.965, 27.405}, {28.0, 29.7}, {50.0, 54.0}, {144.0, 146.0}, {430.0, 440.0}};
        String[] b = {"160m", "80m", "60m", "40m", "30m", "20m", "17m", "15m", "12m", "CB", "10m", "6m", "2m", "70cm"};
        for (int i = 0; i < r.length; i++) if (f >= r[i][0] && f <= r[i][1]) return b[i];
        return null;
    }
}
