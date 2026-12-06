package es.bitacora26.movil;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Pasa lo dictado («eco alfa cuatro india x-ray romeo») a un indicativo (EA4IXR). Fonético en español e inglés. */
final class Voz {

    private Voz() { }

    private static final Map<String, String> PALABRAS = new HashMap<>();
    static {
        String[][] p = {
                {"A", "alfa", "alpha", "alfa."}, {"B", "bravo"}, {"C", "charlie", "charli", "chali", "charly"}, {"D", "delta"},
                {"E", "eco", "echo"}, {"F", "foxtrot", "foxtrott", "fox"}, {"G", "golf"}, {"H", "hotel"}, {"I", "india"},
                {"J", "julieta", "juliet", "juliett", "julieth"}, {"K", "kilo", "quilo"}, {"L", "lima"}, {"M", "mike", "maik", "maic"},
                {"N", "noviembre", "november"}, {"O", "oscar"}, {"P", "papa"}, {"Q", "quebec", "quebeck", "kebec"}, {"R", "romeo"},
                {"S", "sierra"}, {"T", "tango"}, {"U", "uniform", "uniforme"}, {"V", "victor"}, {"W", "whisky", "whiskey", "wiski", "güisqui", "guisqui"},
                {"X", "xray", "x-ray", "equis", "exray", "eksrei"}, {"Y", "yankee", "yanqui", "yanki"}, {"Z", "zulu", "zulú"},
                {"0", "cero", "zero"}, {"1", "uno", "una", "one"}, {"2", "dos", "two"}, {"3", "tres", "three"}, {"4", "cuatro", "four"},
                {"5", "cinco", "five"}, {"6", "seis", "six"}, {"7", "siete", "seven"}, {"8", "ocho", "eight"}, {"9", "nueve", "nine"},
                {"/", "barra", "stroke", "slash", "portable"}
        };
        for (String[] f : p) for (int i = 1; i < f.length; i++) PALABRAS.put(sinAcentos(f[i]), f[0]);
    }

    private static String sinAcentos(String s) {
        String n = Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        return n.replaceAll("\\p{M}", "");
    }

    /** Lo oído pasado a indicativo, en mayúsculas. Las palabras que no conoce se saltan; números y letras sueltas se respetan. */
    static String aIndicativo(String oido) {
        if (oido == null) return "";
        StringBuilder sb = new StringBuilder();
        for (String w : sinAcentos(oido).replace("x-ray", "xray").split("[\\s,.;:\\-]+")) {
            if (w.isEmpty()) continue;
            String r = PALABRAS.get(w);
            if (r != null) { sb.append(r); continue; }
            // Letras sueltas («x») y trozos con número («ea4», «4»). Palabras como «de» o «la» no son parte del indicativo.
            if (w.matches("[a-z]") || w.matches("[a-z0-9/]*[0-9][a-z0-9/]*")) sb.append(w.toUpperCase(Locale.ROOT));
        }
        return sb.toString();
    }
}
