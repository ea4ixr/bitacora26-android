package es.bitacora26.movil;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * País de un indicativo y su bandera. Misma lista y mismas reglas que el programa del PC
 * (prefijos_dxcc.txt y banderas.zip, copiados del PC). En CB se usa el número de división (30 = España...).
 */
final class Paises {

    private static final Map<String, String> DIVISIONES_CB = new HashMap<>();
    static {
        DIVISIONES_CB.put("1", "IT"); DIVISIONES_CB.put("13", "DE"); DIVISIONES_CB.put("14", "FR");
        DIVISIONES_CB.put("26", "NL"); DIVISIONES_CB.put("30", "ES");
    }

    private static Map<String, String[]> prefijos;
    private static int largoMax = 1;
    private static final Map<String, Bitmap> banderas = new HashMap<>();

    private static synchronized void cargar(Context c) {
        if (prefijos != null) return;
        prefijos = new HashMap<>();
        try (InputStream is = c.getAssets().open("prefijos_dxcc.txt")) {
            BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
            String l;
            while ((l = br.readLine()) != null) {
                if (l.startsWith("#") || l.trim().isEmpty()) continue;
                String[] p = l.split("\\|", 3);
                if (p.length < 3) continue;
                prefijos.put(p[0], new String[]{p[1], p[2]});
                largoMax = Math.max(largoMax, p[0].length());
            }
        } catch (Exception ignored) { }
    }

    /** Indicativo de radioaficionado "de verdad": lleva algún número y termina en letra (EA4IXR, EA8/DL1ABC/P). */
    static boolean esIndicativoRadioaficionado(String indicativo) {
        if (indicativo == null) return false;
        for (String parte : indicativo.trim().toUpperCase(Locale.ROOT).split("/"))
            if (parte.matches("[A-Z0-9]{1,3}[0-9][A-Z0-9]*[A-Z]")) return true;
        return false;
    }

    /** {ISO, entidad} o null. Igual que paisDeIndicativo del PC. */
    static String[] de(Context ctx, String indicativo, String banda) {
        if (indicativo == null) return null;
        String c = indicativo.trim().toUpperCase(Locale.ROOT);
        if (c.length() < 2) return null;
        if ("CB".equalsIgnoreCase(banda)) {
            Matcher m = Pattern.compile("^(\\d{1,3})[A-Z]").matcher(c);
            if (m.find()) {
                String iso = DIVISIONES_CB.get(m.group(1));
                return iso == null ? null : new String[]{iso, "División CB " + m.group(1)};
            }
            return null;
        }
        if (!esIndicativoRadioaficionado(c)) return null;
        String base = c;
        if (c.contains("/")) {
            String elegido = null;
            for (String parte : c.split("/")) {
                if (parte.isEmpty() || parte.matches("P|M|MM|AM|QRP|A|\\d")) continue;
                if (elegido == null || parte.length() < elegido.length()) elegido = parte;
            }
            if (elegido == null) return null;
            base = elegido;
        }
        cargar(ctx);
        for (int n = Math.min(largoMax, base.length()); n >= 1; n--) {
            String[] r = prefijos.get(base.substring(0, n));
            if (r != null) return r;
        }
        return null;
    }

    /** Nombre del país en español y en mayúsculas (ESPAÑA). Para Baleares, Canarias... se pone la entidad. */
    static String nombre(String[] p) {
        if (p == null) return "";
        String ent = p[1];
        if (ent.startsWith("División CB")) return new Locale("", p[0]).getDisplayCountry(new Locale("es", "ES")).toUpperCase(Locale.ROOT);
        switch (ent) {
            case "Balearic Islands": return "ESPAÑA · BALEARES";
            case "Canary Islands": return "ESPAÑA · CANARIAS";
            case "Ceuta and Melilla": return "ESPAÑA · CEUTA Y MELILLA";
            default: break;
        }
        if ("ZZ".equals(p[0]) || p[0].length() != 2) return ent.toUpperCase(Locale.ROOT);
        String es = new Locale("", p[0]).getDisplayCountry(new Locale("es", "ES"));
        return (es == null || es.isEmpty() || es.equals(p[0]) ? ent : es).toUpperCase(Locale.ROOT);
    }

    /** Bandera (la misma imagen que en el PC) o null si no la hay. */
    static synchronized Bitmap bandera(Context ctx, String iso) {
        if (iso == null || iso.length() != 2) return null;
        String clave = iso.toLowerCase(Locale.ROOT);
        if (banderas.containsKey(clave)) return banderas.get(clave);
        Bitmap b = null;
        try (ZipInputStream zip = new ZipInputStream(ctx.getAssets().open("banderas.zip"))) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                if (!e.getName().equals(clave + ".png")) continue;
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = zip.read(buf)) > 0) bo.write(buf, 0, n);
                byte[] d = bo.toByteArray();
                b = BitmapFactory.decodeByteArray(d, 0, d.length);
                break;
            }
        } catch (Exception ignored) { }
        banderas.put(clave, b);
        return b;
    }
}
