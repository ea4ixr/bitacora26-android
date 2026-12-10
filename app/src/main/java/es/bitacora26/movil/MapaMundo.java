package es.bitacora26.movil;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;

/** Mapamundi de Propagación (los mismos contornos que el PC, mapa_mundo.dat.gz) con una línea por señal. */
final class MapaMundo extends View {
    private static Path tierra;
    private static volatile String errorCarga = "";
    /** La tierra se pinta una vez en una imagen: algunos móviles no dibujan un contorno tan grande directamente en pantalla. */
    private Bitmap fondoTierra;
    private final Path dibujo = new Path();
    private final Matrix m = new Matrix();
    private final Paint pTierra = new Paint(Paint.ANTI_ALIAS_FLAG), pBorde = new Paint(Paint.ANTI_ALIAS_FLAG),
            pLinea = new Paint(Paint.ANTI_ALIAS_FLAG), pCasa = new Paint(Paint.ANTI_ALIAS_FLAG), pTexto = new Paint(Paint.ANTI_ALIAS_FLAG);
    private double[] casa;
    private List<double[]> lineas = new ArrayList<>();
    private List<Integer> colores = new ArrayList<>();
    private String banda;

    MapaMundo(Context c) {
        super(c);
        setBackgroundColor(Color.rgb(11, 26, 46));
        pTierra.setColor(Color.rgb(34, 50, 74));
        pTierra.setStyle(Paint.Style.FILL);
        pBorde.setColor(Color.rgb(52, 73, 106));
        pBorde.setStyle(Paint.Style.STROKE);
        pLinea.setStrokeWidth(getResources().getDisplayMetrics().density * 1.1f);
        pCasa.setColor(Color.rgb(255, 176, 46));
        pTexto.setColor(Color.rgb(154, 165, 181));
        pTexto.setTextSize(getResources().getDisplayMetrics().scaledDensity * 11);
        pTexto.setFakeBoldText(true);
        cargar(c);
    }

    void poner(double[] casa, List<double[]> l, List<Integer> c, String banda) {
        this.casa = casa; this.lineas = l; this.colores = c; this.banda = banda;
        invalidate();
    }

    private static synchronized void cargar(Context c) {
        if (tierra != null) return;
        tierra = new Path();
        tierra.setFillType(Path.FillType.EVEN_ODD);
        // Al fabricar la app, Android descomprime el «.gz» y lo deja como «mapa_mundo.dat»: se busca así y, si no, comprimido
        java.io.InputStream entrada;
        try { entrada = c.getAssets().open("mapa_mundo.dat"); }
        catch (Exception e) {
            try { entrada = new GZIPInputStream(c.getAssets().open("mapa_mundo.dat.gz")); }
            catch (Exception e2) { errorCarga = e2.getClass().getSimpleName() + (e2.getMessage() == null ? "" : ": " + e2.getMessage()); return; }
        }
        try (BufferedReader br = new BufferedReader(new InputStreamReader(entrada, StandardCharsets.US_ASCII))) {
            for (String l; (l = br.readLine()) != null; ) {
                if (l.length() < 3 || l.charAt(0) != 'T') continue;
                String[] pts = l.substring(2).split(" ");
                for (int i = 0; i < pts.length; i++) {
                    int coma = pts[i].indexOf(',');
                    if (coma < 0) continue;
                    float lon = Integer.parseInt(pts[i].substring(0, coma)) / 100f, lat = Integer.parseInt(pts[i].substring(coma + 1)) / 100f;
                    if (i == 0) tierra.moveTo(lon, -lat); else tierra.lineTo(lon, -lat);
                }
                tierra.close();
            }
        } catch (Exception e) {
            errorCarga = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
        }
    }

    @Override protected void onDraw(Canvas g) {
        super.onDraw(g);
        int w = getWidth(), h = getHeight();
        // Proyección sencilla, la del PC: longitud -180..180, latitud 82..-58
        float sx = w / 360f, sy = h / 140f;
        if (fondoTierra == null || fondoTierra.getWidth() != w || fondoTierra.getHeight() != h) {
            if (fondoTierra != null) fondoTierra.recycle();
            fondoTierra = null;
            if (w > 0 && h > 0 && tierra != null && !tierra.isEmpty()) {
                m.reset();
                m.setTranslate(180, 82);
                m.postScale(sx, sy);
                dibujo.reset();
                tierra.transform(m, dibujo);
                fondoTierra = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(fondoTierra);   // dibujo normal, sin la tarjeta gráfica
                c.drawPath(dibujo, pTierra);
                c.drawPath(dibujo, pBorde);
            }
        }
        if (fondoTierra != null) g.drawBitmap(fondoTierra, 0, 0, null);
        else g.drawText("No se ha podido cargar el mapa" + (errorCarga.isEmpty() ? "" : " (" + errorCarga + ")"),
                getResources().getDisplayMetrics().density * 8, getResources().getDisplayMetrics().density * 18, pTexto);
        float r = getResources().getDisplayMetrics().density * 2f;
        for (int i = 0; i < lineas.size(); i++) {
            double[] l = lineas.get(i);
            float x1 = (float) ((l[1] + 180) * sx), y1 = (float) ((82 - l[0]) * sy), x2 = (float) ((l[3] + 180) * sx), y2 = (float) ((82 - l[2]) * sy);
            int c = colores.get(i);
            pLinea.setColor(Color.argb(150, Color.red(c), Color.green(c), Color.blue(c)));
            g.drawLine(x1, y1, x2, y2, pLinea);
            g.drawCircle(x2, y2, r, pLinea);
        }
        if (casa != null) {
            float x = (float) ((casa[1] + 180) * sx), y = (float) ((82 - casa[0]) * sy), rc = getResources().getDisplayMetrics().density * 5;
            pCasa.setColor(Color.rgb(255, 176, 46));
            g.drawCircle(x, y, rc, pCasa);
        }
        String t = banda == null ? "Todas las bandas · " + lineas.size() + " señales" : "Solo " + banda + " · " + lineas.size() + " señales";
        g.drawText(t, getResources().getDisplayMetrics().density * 8, h - getResources().getDisplayMetrics().density * 8, pTexto);
    }
}
