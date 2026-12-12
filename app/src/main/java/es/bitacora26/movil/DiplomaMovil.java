package es.bitacora26.movil;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import com.tom_roush.pdfbox.cos.COSName;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.PDPage;
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream;
import com.tom_roush.pdfbox.pdmodel.PDResources;
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle;
import com.tom_roush.pdfbox.pdmodel.font.PDFont;
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font;
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory;
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory;
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject;
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;

import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * Diplomas en el móvil: SOLO generar (el diseño se hace en el PC). Lee el diseño que sube el PC al radioclub
 * (diseno.cfg, el fondo y letras.pdf, con las letras enteras dentro) y dibuja el PDF con las mismas reglas que
 * GeneradorDiplomaUI.generarPdfDiploma del PC: A4 según la plantilla, fondo centrado y escalado, cada campo en su caja,
 * centrado, con su letra, color, fondo, esquinas, sombra y opacidad; colores por banda y modo; hora UTC o LOCAL.
 */
final class DiplomaMovil {

    /** Un elemento del diseño (los mismos datos que PropiedadesCampo del PC). */
    private static final class Campo {
        String id, familia = "Helvetica", estilo = "Negrita", tipo = "CAMPO", texto = "", dato = "CALL", imagen = "";
        int tam = 16, ct = 0xFFFF0000, x = 50, y = 50, w = 200, h = 40, cf = 0xFFFFFFFF, tr = 100, rad = 0, op = 100;
        boolean visible = true, sombra = false;
    }

    private final Map<String, Campo> campos = new HashMap<>();
    private final List<String> orden = new ArrayList<>();
    private final Map<String, Integer> colB = new HashMap<>(), colM = new HashMap<>();
    private boolean colAuto, horaLocal;
    final String activacion, nombreFondo;
    private final byte[] fondo, letras;
    /** Imágenes del diseño que ha subido el PC: «img_<id>.<ext>» → contenido. */
    final Map<String, byte[]> imagenes = new HashMap<>();
    /** Avisos (letras o imágenes que no están): se enseñan al terminar. */
    final List<String> avisos = new ArrayList<>();

    /**
     * @param cfgArchivo el contenido de diseno.cfg tal como lo sube el PC: nombre del fondo, quién, cuándo y la configuración (base64)
     */
    DiplomaMovil(String cfgArchivo, byte[] fondo, byte[] letras, String actividadPorDefecto) throws Exception {
        String[] lineas = cfgArchivo.split("\n", 4);
        if (lineas.length < 4) throw new Exception("el diseño del diploma no se entiende (diseno.cfg)");
        nombreFondo = lineas[0].trim();
        Properties p = new Properties();
        p.load(new StringReader(new String(android.util.Base64.decode(lineas[3].trim(), android.util.Base64.DEFAULT), StandardCharsets.UTF_8)));
        String act = p.getProperty("act", "").trim();
        activacion = act.isEmpty() ? actividadPorDefecto : act;
        horaLocal = "LOCAL".equals(p.getProperty("hora", ""));
        colAuto = "1".equals(p.getProperty("colAuto", "0"));
        for (String k : p.stringPropertyNames()) {
            if (k.startsWith("colB.")) colB.put(k.substring(5), num(p.getProperty(k), 0xFF404040));
            if (k.startsWith("colM.")) colM.put(k.substring(5), num(p.getProperty(k), 0xFF404040));
            if (k.startsWith("f.") && k.endsWith(".x")) {
                String id = k.substring(2, k.length() - 2);
                String b = "f." + id + ".";
                Campo c = new Campo();
                c.id = id;
                c.visible = !"0".equals(p.getProperty(b + "vis", "1"));
                c.familia = p.getProperty(b + "fam", c.familia);
                c.estilo = p.getProperty(b + "est", c.estilo);
                c.tam = num(p.getProperty(b + "tam"), c.tam);
                c.ct = num(p.getProperty(b + "ct"), c.ct);
                c.x = num(p.getProperty(b + "x"), c.x);
                c.y = num(p.getProperty(b + "y"), c.y);
                c.w = num(p.getProperty(b + "w"), c.w);
                c.h = num(p.getProperty(b + "h"), c.h);
                c.cf = num(p.getProperty(b + "cf"), c.cf);
                c.tr = num(p.getProperty(b + "tr"), c.tr);
                c.rad = num(p.getProperty(b + "rad"), c.rad);
                c.tipo = p.getProperty(b + "tipo", c.tipo);
                c.texto = p.getProperty(b + "txt", "");
                c.dato = p.getProperty(b + "dat", "CALL");
                c.imagen = p.getProperty(b + "img", "");
                c.sombra = "1".equals(p.getProperty(b + "som", "0"));
                c.op = num(p.getProperty(b + "op"), 100);
                campos.put(id, c);
            }
        }
        for (String id : p.getProperty("orden", "").split(",")) if (campos.containsKey(id.trim()) && !orden.contains(id.trim())) orden.add(id.trim());
        for (String id : campos.keySet()) if (!orden.contains(id)) orden.add(id);
        this.fondo = fondo;
        this.letras = letras;
    }

    private static int num(String v, int def) {
        try { return v == null || v.trim().isEmpty() ? def : Integer.parseInt(v.trim()); } catch (Exception e) { return def; }
    }

    /** Los nombres de archivo de las imágenes del diseño (como las sube el PC 2.10: «img_<id>.<ext>»). */
    List<String> archivosImagenes() {
        List<String> r = new ArrayList<>();
        for (Campo c : campos.values()) if ("IMAGEN".equals(c.tipo) && c.visible && !c.imagen.isEmpty()) r.add(archivoImagen(c));
        return r;
    }

    private static String archivoImagen(Campo c) {
        String n = new File(c.imagen.replace('\\', '/')).getName().toLowerCase(java.util.Locale.ROOT);
        return "img_" + c.id + (n.contains(".") ? n.substring(n.lastIndexOf('.')) : ".png");
    }

    /** Nombre del archivo como el PC: «INDICATIVO - ACTIVACIÓN.pdf». */
    String nombreArchivo(String call) {
        String a = activacion.replaceAll("[\\\\/:*?\"<>|]", "_"), c = call.replaceAll("[\\\\/:*?\"<>|]", "_");
        return a.isEmpty() ? c + ".pdf" : c + " - " + a + ".pdf";
    }

    /** Los textos del diploma (igual que textosDiploma del PC). qso: CALL, QSO_DATE (aaaammdd), TIME_ON (hhmm), BAND, MODE… */
    private Map<String, String> textos(Map<String, String> qso) {
        String call = v(qso, "CALL", "DESCONOCIDO"), dateRaw = v(qso, "QSO_DATE", ""), timeRaw = v(qso, "TIME_ON", "");
        String fecha = dateRaw.length() == 8 ? dateRaw.substring(6, 8) + "/" + dateRaw.substring(4, 6) + "/" + dateRaw.substring(0, 4) : dateRaw;
        String hora = timeRaw.length() >= 4 ? timeRaw.substring(0, 2) + ":" + timeRaw.substring(2, 4) + " UTC" : timeRaw;
        if (horaLocal && dateRaw.length() == 8 && timeRaw.length() >= 4) {
            try {
                java.util.Calendar u = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
                u.clear();
                u.set(Integer.parseInt(dateRaw.substring(0, 4)), Integer.parseInt(dateRaw.substring(4, 6)) - 1, Integer.parseInt(dateRaw.substring(6, 8)),
                        Integer.parseInt(timeRaw.substring(0, 2)), Integer.parseInt(timeRaw.substring(2, 4)));
                java.text.SimpleDateFormat fd = new java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale.ROOT), fh = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT);
                fecha = fd.format(u.getTime());
                hora = fh.format(u.getTime()) + " LOCAL";
            } catch (Exception ignored) { }
        }
        Map<String, String> t = new HashMap<>();
        t.put("CALL", call); t.put("DATE", fecha); t.put("TIME", hora); t.put("BAND", v(qso, "BAND", "")); t.put("MODE", v(qso, "MODE", ""));
        t.put("RST_SENT", v(qso, "RST_SENT", "59")); t.put("RST_RCVD", v(qso, "RST_RCVD", "59")); t.put("QTH", v(qso, "QTH", ""));
        t.put("QRA", v(qso, "NAME", "")); t.put("FREQ", v(qso, "FREQ", ""));
        return t;
    }

    private static String v(Map<String, String> m, String k, String def) {
        String s = m.get(k);
        return s == null || s.isEmpty() ? def : s;
    }

    private Integer colorBanda(String band) {
        if (band == null || !colAuto) return null;
        String b = band.trim().toUpperCase(java.util.Locale.ROOT).replace(" ", "");
        for (String k : new String[]{"160", "80", "40", "20", "15", "10", "6", "2"})
            if (b.equals(k) || b.equals(k + "M")) return colB.containsKey(k + "M") ? colB.get(k + "M") : 0xFF404040;
        if (b.contains("70")) return colB.containsKey("70CM") ? colB.get("70CM") : 0xFF404040;
        return 0xFF404040;
    }

    private Integer colorModo(String mode) {
        if (mode == null || !colAuto) return null;
        String m = mode.trim().toUpperCase(java.util.Locale.ROOT);
        String k = m.equals("SSB") || m.equals("USB") || m.equals("LSB") ? "SSB" : m;
        if (Arrays.asList("SSB", "FM", "AM", "CW").contains(k)) return colM.containsKey(k) ? colM.get(k) : 0xFF404040;
        return 0xFF404040;
    }

    /** Genera el diploma de un contacto en la carpeta dada. Devuelve el archivo. */
    File generar(Map<String, String> qso, File carpeta) throws Exception {
        Map<String, String> t = textos(qso);
        File destino = new File(carpeta, nombreArchivo(t.get("CALL")));
        PDDocument docLetras = letras == null ? null : PDDocument.load(letras);
        try (PDDocument doc = new PDDocument()) {
            Map<String, PDFont> fuentes = new HashMap<>();
            PDImageXObject img;
            String n = nombreFondo.toLowerCase(java.util.Locale.ROOT);
            if (n.endsWith(".jpg") || n.endsWith(".jpeg")) img = JPEGFactory.createFromByteArray(doc, fondo);
            else {
                Bitmap bm = BitmapFactory.decodeByteArray(fondo, 0, fondo.length);
                if (bm == null) throw new Exception("no se puede leer la imagen de fondo del diploma");
                img = LosslessFactory.createFromImage(doc, bm);
            }
            float imgW = img.getWidth(), imgH = img.getHeight();
            boolean horizontal = imgW >= imgH;
            final float MM = 72f / 25.4f, LARGO = 297f * MM, CORTO = 210f * MM;
            float pageW = horizontal ? LARGO : CORTO, pageH = horizontal ? CORTO : LARGO;
            PDPage page = new PDPage(new PDRectangle(pageW, pageH));
            doc.addPage(page);
            float escala = LARGO / (horizontal ? imgW : imgH);
            float iw = imgW * escala, ih = imgH * escala, ix = (pageW - iw) / 2f, iy = (pageH - ih) / 2f;
            try (PDPageContentStream s = new PDPageContentStream(doc, page)) {
                s.drawImage(img, ix, iy, iw, ih);
                for (String id : orden) {
                    Campo c = campos.get(id);
                    if (c == null || !c.visible) continue;
                    switch (c.tipo) {
                        case "TEXTO": escribir(s, c, c.texto, ix, iy, imgH, escala, null, fuentes, docLetras); break;
                        case "DATO": escribir(s, c, t.get(c.dato), ix, iy, imgH, escala,
                                "BAND".equals(c.dato) ? colorBanda(t.get("BAND")) : "MODE".equals(c.dato) ? colorModo(t.get("MODE")) : null, fuentes, docLetras); break;
                        case "RECUADRO": escribir(s, c, "", ix, iy, imgH, escala, null, fuentes, docLetras); break;
                        case "IMAGEN":
                            byte[] b = imagenes.get(archivoImagen(c));
                            if (b == null) {
                                String nom = new File(c.imagen.replace('\\', '/')).getName();
                                if (!avisos.contains("imagen " + nom)) avisos.add("imagen " + nom);
                            } else {
                                dibujarImagen(doc, s, c, b, ix, iy, imgH, escala);
                            }
                            break;
                        default: escribir(s, c, t.get(id), ix, iy, imgH, escala,
                                "BAND".equals(id) ? colorBanda(t.get("BAND")) : "MODE".equals(id) ? colorModo(t.get("MODE")) : null, fuentes, docLetras);
                    }
                }
            }
            doc.save(destino);
        } finally {
            if (docLetras != null) docLetras.close();
        }
        return destino;
    }

    /** Lo mismo que dibujarImagenPDF del PC: la imagen en su caja, con opacidad, sombra y esquinas. */
    private static void dibujarImagen(PDDocument doc, PDPageContentStream s, Campo c, byte[] datos, float imgX, float imgY, float imgAltoPx, float escala) throws Exception {
        float w = c.w * escala, h = c.h * escala;
        float x = imgX + c.x * escala;
        float y = imgY + (imgAltoPx - c.y) * escala - h;
        float opac = c.op / 100f;
        float rr = Math.min(c.rad * escala, Math.min(w, h) / 2f);
        PDImageXObject im;
        String n = c.imagen.toLowerCase(java.util.Locale.ROOT);
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) im = JPEGFactory.createFromByteArray(doc, datos);
        else {
            Bitmap bm = BitmapFactory.decodeByteArray(datos, 0, datos.length);
            if (bm == null) return;
            im = LosslessFactory.createFromImage(doc, bm);
        }
        s.saveGraphicsState();
        if (c.sombra) {
            float d = Math.max(1f, Math.min(w, h) * 0.04f);
            s.setGraphicsStateParameters(alfa(0.35f * opac));
            s.setNonStrokingColor(0f, 0f, 0f);
            rectangulo(s, x + d, y - d, w, h, rr);
            s.fill();
        }
        s.setGraphicsStateParameters(alfa(opac));
        rectangulo(s, x, y, w, h, rr);
        s.clip();
        s.drawImage(im, x, y, w, h);
        s.restoreGraphicsState();
    }

    private PDFont fuente(String familia, String estilo, Map<String, PDFont> cache, PDDocument docLetras) throws Exception {
        String clave = familia + "|" + estilo;
        if (cache.containsKey(clave)) return cache.get(clave);
        PDFont f = null;
        boolean estandar = familia.equals("Helvetica") || familia.equals("Times-Roman") || familia.equals("Courier");
        if (!estandar && docLetras != null) {
            int nl = num(docLetras.getDocumentInformation().getCustomMetadataValue("B26Letras"), 0);
            for (int i = 1; i <= nl && f == null; i++) {
                String quien = docLetras.getDocumentInformation().getCustomMetadataValue("B26Letra" + i);
                if (quien == null) continue;
                for (String q : quien.split(";")) {
                    if (!q.trim().equals(clave)) continue;
                    PDResources r = docLetras.getPage(i - 1).getResources();
                    f = r.getFont(COSName.getPDFName("B26L" + i));
                    break;
                }
            }
        }
        if (f == null && !estandar) {
            // No está en letras.pdf: se escribe con Helvetica y se avisa (en el PC saldría con su letra)
            if (!avisos.contains("letra " + familia)) avisos.add("letra " + familia);
        }
        if (f == null) {
            String fam = familia.equals("Times-Roman") ? "T" : familia.equals("Courier") ? "C" : "H";
            boolean neg = estilo.contains("Negrita"), cur = estilo.contains("Cursiva");
            switch (fam) {
                case "T": f = neg && cur ? PDType1Font.TIMES_BOLD_ITALIC : neg ? PDType1Font.TIMES_BOLD : cur ? PDType1Font.TIMES_ITALIC : PDType1Font.TIMES_ROMAN; break;
                case "C": f = neg && cur ? PDType1Font.COURIER_BOLD_OBLIQUE : neg ? PDType1Font.COURIER_BOLD : cur ? PDType1Font.COURIER_OBLIQUE : PDType1Font.COURIER; break;
                default: f = neg && cur ? PDType1Font.HELVETICA_BOLD_OBLIQUE : neg ? PDType1Font.HELVETICA_BOLD : cur ? PDType1Font.HELVETICA_OBLIQUE : PDType1Font.HELVETICA;
            }
        }
        cache.put(clave, f);
        return f;
    }

    private static float ancho(PDFont f, String t, float tam) {
        try { return f.getStringWidth(t) / 1000f * tam; } catch (Exception e) { return 0f; }
    }

    private static PDExtendedGraphicsState alfa(float a) {
        PDExtendedGraphicsState g = new PDExtendedGraphicsState();
        g.setNonStrokingAlphaConstant(Math.max(0f, Math.min(1f, a)));
        g.setStrokingAlphaConstant(Math.max(0f, Math.min(1f, a)));
        return g;
    }

    private static void color(PDPageContentStream s, int argb) throws IOException {
        s.setNonStrokingColor(((argb >> 16) & 255) / 255f, ((argb >> 8) & 255) / 255f, (argb & 255) / 255f);
    }

    private static void rectangulo(PDPageContentStream s, float x, float y, float w, float h, float r) throws IOException {
        if (r <= 0.1f) { s.addRect(x, y, w, h); return; }
        float k = 0.5523f * r;
        s.moveTo(x + r, y);
        s.lineTo(x + w - r, y);
        s.curveTo(x + w - r + k, y, x + w, y + r - k, x + w, y + r);
        s.lineTo(x + w, y + h - r);
        s.curveTo(x + w, y + h - r + k, x + w - r + k, y + h, x + w - r, y + h);
        s.lineTo(x + r, y + h);
        s.curveTo(x + r - k, y + h, x, y + h - r + k, x, y + h - r);
        s.lineTo(x, y + r);
        s.curveTo(x, y + r - k, x + r - k, y, x + r, y);
        s.closePath();
    }

    /** Lo mismo que escribirCampoPDF del PC. */
    private void escribir(PDPageContentStream s, Campo c, String texto, float imgX, float imgY, float imgAltoPx, float escala,
                          Integer colorForzado, Map<String, PDFont> cache, PDDocument docLetras) throws Exception {
        if (texto == null) texto = "";
        if (texto.isEmpty() && !"RECUADRO".equals(c.tipo)) return;
        float opac = c.op / 100f;
        PDFont f = fuente(c.familia, c.estilo, cache, docLetras);
        float cajaW = c.w * escala, cajaH = c.h * escala;
        float cajaX = imgX + c.x * escala;
        float cajaTop = imgY + (imgAltoPx - c.y) * escala;
        float cajaBottom = cajaTop - cajaH;
        float tam = c.tam * escala;
        float anchoT = ancho(f, texto, tam);
        while (anchoT > cajaW && tam > 6f) {
            tam -= 0.5f;
            anchoT = ancho(f, texto, tam);
        }
        if (c.tr < 100) {
            PDExtendedGraphicsState gs = alfa((100 - c.tr) / 100f * opac);
            s.saveGraphicsState();
            s.setGraphicsStateParameters(gs);
            float rr = Math.min(c.rad * escala, Math.min(cajaW, cajaH) / 2f);
            if (c.sombra && "RECUADRO".equals(c.tipo)) {
                float d = Math.max(1f, Math.min(cajaW, cajaH) * 0.04f);
                s.setGraphicsStateParameters(alfa(0.35f * opac));
                s.setNonStrokingColor(0f, 0f, 0f);
                rectangulo(s, cajaX + d, cajaBottom - d, cajaW, cajaH, rr);
                s.fill();
                s.setGraphicsStateParameters(gs);
            }
            color(s, c.cf);
            rectangulo(s, cajaX, cajaBottom, cajaW, cajaH, rr);
            s.fill();
            s.restoreGraphicsState();
        }
        if (texto.isEmpty()) return;
        float inicioX = cajaX + (cajaW - anchoT) / 2f;
        float cap = f.getFontDescriptor() == null ? 0.7f * tam : f.getFontDescriptor().getCapHeight() / 1000f * tam;
        float baseY = cajaBottom + cajaH / 2f - cap / 2f;
        s.saveGraphicsState();
        if (c.sombra) {
            float d = Math.max(0.6f, tam * 0.06f);
            s.setGraphicsStateParameters(alfa(0.45f * opac));
            s.beginText();
            s.setFont(f, tam);
            s.setNonStrokingColor(0f, 0f, 0f);
            s.newLineAtOffset(inicioX + d, baseY - d);
            try { s.showText(texto); } catch (IllegalArgumentException ignored) { }
            s.endText();
        }
        s.setGraphicsStateParameters(alfa(opac));
        s.beginText();
        s.setFont(f, tam);
        color(s, colorForzado != null ? colorForzado : c.ct);
        s.newLineAtOffset(inicioX, baseY);
        try {
            s.showText(texto);
        } catch (IllegalArgumentException sinLetra) {
            throw new Exception("la tipografía «" + c.familia + "» no puede escribir «" + texto + "»");
        }
        s.endText();
        s.restoreGraphicsState();
    }
}
