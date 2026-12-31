package es.bitacora26.movil;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.osmdroid.api.IGeoPoint;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.CustomZoomButtonsController;
import org.osmdroid.views.MapView;
import org.osmdroid.views.Projection;
import org.osmdroid.views.overlay.Overlay;

import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.Executor;

/**
 * 0.55: AVIONES: el mapa con los que hay ahora y la ficha de cada uno al tocarlo, como en el PC por internet (VentanaAviones y MapaAviones). Entre dato y
 * dato, cada avión sigue avanzando con su velocidad. Al tocar un aeropuerto salen sus frecuencias. Las torres no se oyen con el móvil: hace falta el
 * RTL-SDR del PC, o un receptor de banda aérea.
 */
final class AvionesMovil {
    private static final int CLARO = Color.rgb(200, 212, 230), AMARILLO = Color.rgb(255, 205, 45), ROJO = Color.rgb(232, 58, 45), BORDE = Color.rgb(45, 40, 25), RASTRO = Color.rgb(170, 60, 200), RUTA = Color.rgb(40, 90, 200);
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static final Executor PANTALLA = ui::post;
    private static AvionesMovil actual;

    // «static»: siguen aunque Android rehaga la pantalla al girar el móvil
    private static final Trafico trafico = new Trafico(PANTALLA, () -> { if (actual != null) actual.latido(false); });
    private static double[] vista = null;      // {lat, lon, zoom}
    private static boolean aCasa = false;      // al volver a pintar, empezar donde está
    private static int elegidoHex = -1;
    private static boolean seguir = false;
    private static boolean listo = false;      // compañías, tipos de avión y aeropuertos, leídos

    private final MainActivity a;
    private final SharedPreferences prefs;
    private MapView mapa;
    private Capa capa;
    private Avion elegido;
    private FichaAvion ficha;
    private LinearLayout caja;
    private ScrollView panel;
    private TextView cuenta, aviso, pie;

    AvionesMovil(MainActivity a, SharedPreferences prefs) { this.a = a; this.prefs = prefs; }

    // ------------------------------------------------------------------ entrar y salir
    void pintar(FrameLayout marco) {
        parar();
        actual = this;
        DatosAviones.origen = () -> {      // al fabricar la app, Android descomprime el «.gz» y lo deja sin él
            try { return a.getAssets().open("aviones.dat"); } catch (java.io.IOException e) { return new java.util.zip.GZIPInputStream(a.getAssets().open("aviones.dat.gz")); }
        };
        double[] yo = SatelitesMovil.donde(prefs);
        LinearLayout todo = new LinearLayout(a);
        todo.setOrientation(LinearLayout.VERTICAL);
        todo.setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(8));
        marco.addView(todo, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout f = new LinearLayout(a);

        f.setBaselineAligned(false);
        f.setGravity(Gravity.CENTER_VERTICAL);
        Button vol = a.ficha("‹ Más", false);
        vol.setTextSize(13);
        vol.setOnClickListener(v -> a.mostrar("MAS"));
        f.addView(vol, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout t = new LinearLayout(a);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setPadding(a.dp(12), 0, 0, 0);
        t.addView(a.texto("Aviones", 19, MainActivity.NARANJA, true));
        cuenta = a.texto(" ", 12, MainActivity.GRIS, false);
        t.addView(cuenta);
        f.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        todo.addView(f);

        LinearLayout b = new LinearLayout(a);

        b.setBaselineAligned(false);
        EditText busca = a.campo("Vuelo o matrícula", false, 15);
        busca.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        busca.setOnEditorActionListener((v, que, e) -> { buscar(busca); return true; });
        Button ir = a.ficha("Buscar", false);
        ir.setOnClickListener(v -> buscar(busca));
        LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0, -2, 1), p2 = new LinearLayout.LayoutParams(-2, -1);
        p2.leftMargin = a.dp(6);
        b.addView(busca, p1);
        b.addView(ir, p2);
        todo.addView(b, a.separado(8));

        boolean tumbado = a.getResources().getDisplayMetrics().widthPixels > a.getResources().getDisplayMetrics().heightPixels;
        LinearLayout medio = new LinearLayout(a);
        medio.setOrientation(tumbado ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        LinearLayout.LayoutParams pm = new LinearLayout.LayoutParams(-1, 0, 1);
        pm.topMargin = a.dp(8);
        todo.addView(medio, pm);

        FrameLayout conMapa = new FrameLayout(a);
        mapa = new MapView(a);
        mapa.setTileSource(TileSourceFactory.MAPNIK);
        mapa.setMultiTouchControls(true);
        mapa.getZoomController().setVisibility(CustomZoomButtonsController.Visibility.NEVER);
        mapa.getOverlayManager().getTilesOverlay().setLoadingBackgroundColor(Color.rgb(170, 206, 226));
        mapa.getOverlayManager().getTilesOverlay().setLoadingLineColor(Color.rgb(170, 206, 226));
        mapa.setTilesScaledToDpi(true);
        mapa.setMinZoomLevel(4.0);
        mapa.setMaxZoomLevel(15.0);
        if (vista == null || aCasa && yo != null) vista = yo != null ? new double[]{yo[0], yo[1], 8} : new double[]{40.2, -3.7, 6};
        aCasa = false;
        mapa.getController().setZoom(vista[2]);
        mapa.getController().setCenter(new GeoPoint(vista[0], vista[1]));
        capa = new Capa(a.getResources().getDisplayMetrics().density, yo);
        mapa.getOverlays().add(capa);
        conMapa.addView(mapa, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout bs = new LinearLayout(a);
        bs.setOrientation(LinearLayout.VERTICAL);
        bs.addView(boton("+", "Acercar", v -> mapa.getController().zoomIn()));
        bs.addView(boton("−", "Alejar", v -> mapa.getController().zoomOut()));
        bs.addView(boton("⌂", "Volver a donde estás", v -> { double[] y = SatelitesMovil.donde(prefs); if (y == null) Toast.makeText(a, "Pon tu locator en Más → Mi locator, o pulsa GPS.", Toast.LENGTH_LONG).show(); else mirar(y[0], y[1], 8); }));
        Button gps = boton("GPS", "Dónde estoy ahora", v -> { aCasa = true; a.usarGps(); });
        gps.setTextSize(11);
        bs.addView(gps);
        FrameLayout.LayoutParams pb = new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.TOP);
        pb.setMargins(0, a.dp(8), a.dp(8), 0);
        conMapa.addView(bs, pb);
        aviso = a.texto("", 13, MainActivity.NARANJA, true);
        aviso.setGravity(Gravity.CENTER);
        aviso.setPadding(a.dp(10), a.dp(5), a.dp(10), a.dp(5));
        aviso.setBackground(a.fondo(Color.argb(225, 15, 20, 30), 0, 8));
        FrameLayout.LayoutParams pa = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        pa.setMargins(a.dp(10), a.dp(8), a.dp(60), 0);
        conMapa.addView(aviso, pa);
        pie = a.texto("Mapa © OpenStreetMap", 10, Color.rgb(40, 40, 40), false);
        pie.setPadding(a.dp(5), a.dp(1), a.dp(5), a.dp(1));
        pie.setBackgroundColor(Color.argb(190, 255, 255, 255));
        conMapa.addView(pie, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END));
        medio.addView(conMapa, tumbado ? new LinearLayout.LayoutParams(0, -1, 1.2f) : new LinearLayout.LayoutParams(-1, 0, 1));

        panel = new ScrollView(a);
        caja = new LinearLayout(a);
        caja.setOrientation(LinearLayout.VERTICAL);
        caja.setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(10));
        panel.addView(caja);
        panel.setBackground(a.fondo(MainActivity.TARJETA, MainActivity.BORDE, 12));
        LinearLayout.LayoutParams pf = tumbado ? new LinearLayout.LayoutParams(0, -1, 1) : new LinearLayout.LayoutParams(-1, 0, 1);
        if (tumbado) pf.leftMargin = a.dp(8); else pf.topMargin = a.dp(8);
        panel.setVisibility(View.GONE);
        medio.addView(panel, pf);

        ConnectivityManager cm = (ConnectivityManager) a.getSystemService(Context.CONNECTIVITY_SERVICE);
        trafico.cada = cm != null && cm.isActiveNetworkMetered() ? 10_000 : 5_000;      // con los datos del móvil, la mitad de gasto
        poner(aviso, "Buscando los aviones…");
        if (listo) reloj.run();
        else new Thread(() -> { DatosAviones.cargar(); try { OndaCorta.cargar(a.getAssets().open("radio_codigos.txt")); } catch (java.io.IOException e) { RegistroMovil.info("Aviones: " + e); } ui.post(() -> { listo = true; if (actual == this && mapa != null) reloj.run(); }); }, "DatosAviones").start();
    }

    /** Se deja de pedir: la pantalla se tapa o se cambia. */
    void parar() {
        ui.removeCallbacks(reloj);
        if (mapa != null) vista = new double[]{mapa.getMapCenter().getLatitude(), mapa.getMapCenter().getLongitude(), mapa.getZoomLevelDouble()};
        trafico.dejar();
        mapa = null;
        capa = null;
        panel = null;
        elegido = null;
        ficha = null;
        if (actual == this) actual = null;
    }
    /** El botón de atrás: primero cierra la ficha. false = no había. */
    boolean atras() {
        if (elegido == null) return false;
        elegir(null);
        return true;
    }

    private Button boton(String t, String que, View.OnClickListener l) {
        Button b = a.boton(t, Color.argb(235, 22, 36, 58), MainActivity.TEXTO);
        b.setTextSize(18);
        b.setPadding(0, 0, 0, 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setBackground(a.fondo(Color.argb(235, 22, 36, 58), MainActivity.BORDE, 8));
        b.setContentDescription(que);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(a.dp(44), a.dp(42));
        p.bottomMargin = a.dp(5);
        b.setLayoutParams(p);
        return b;
    }
    private void mirar(double la, double lo, double z) { if (mapa != null) { mapa.getController().setZoom(z); mapa.getController().setCenter(new GeoPoint(la, lo)); mapa.invalidate(); } }
    private static void poner(TextView v, String t) { SatelitesMovil.di(v, t); int q = t.trim().isEmpty() ? View.GONE : View.VISIBLE; if (v.getVisibility() != q) v.setVisibility(q); }

    // ------------------------------------------------------------------ cada segundo
    private final Runnable reloj = new Runnable() { @Override public void run() { latido(true); } };
    private void latido(boolean otra) {
        if (mapa == null || actual != this) return;
        if (otra) { ui.removeCallbacks(reloj); ui.postDelayed(reloj, 1000); }
        if (mapa.getWidth() > 0) {
            IGeoPoint c = mapa.getMapCenter(), e = mapa.getProjection().fromPixels(0, 0);
            trafico.zona(c.getLatitude(), c.getLongitude(), Avion.distancia(c.getLatitude(), c.getLongitude(), e.getLatitude(), e.getLongitude()));
        }
        if (otra) trafico.latido();
        long ya = System.currentTimeMillis();
        Avion x = elegidoHex < 0 ? null : trafico.aviones.get(elegidoHex);
        if (x != null && x != elegido) { if (elegido != null) x.rastro.addAll(0, elegido.rastro); elegido = x; ficha(); }
        else if (x == null && elegido != null && ya - elegido.visto > 90_000) { Toast.makeText(a, elegido.nombre() + " ya no se ve.", Toast.LENGTH_SHORT).show(); elegir(null); }
        if (elegido != null && seguir && elegido.hayPosicion()) mapa.getController().setCenter(new GeoPoint(elegido.lat, elegido.lon));
        int n = 0;
        for (Avion q : trafico.aviones.values()) if (q.hayPosicion()) n++;
        boolean viejo = trafico.cuando() > 0 && ya - trafico.cuando() > 30_000;
        SatelitesMovil.di(cuenta, trafico.cuando() == 0 ? " " : n + (n == 1 ? " avión" : " aviones") + (viejo ? " · de hace " + (ya - trafico.cuando()) / 1000 + " s" : ""));
        poner(aviso, !trafico.fallo().isEmpty() ? trafico.fallo() : trafico.cuando() == 0 ? "Buscando los aviones…" : n == 0 ? "No hay ninguno en esta zona" : "");
        SatelitesMovil.di(pie, "Mapa © OpenStreetMap" + (trafico.deQuien().isEmpty() ? "" : " · aviones: " + trafico.deQuien() + (trafico.deQuien().equals("adsb.lol") ? " (ODbL)" : "")));
        if (elegido != null) datos();
        mapa.invalidate();
    }

    private void elegir(Avion x) {
        elegido = x;
        elegidoHex = x == null ? -1 : x.hex;
        seguir = false;
        if (x == null) { ficha = null; if (panel != null) panel.setVisibility(View.GONE); } else ficha();
        if (mapa != null) mapa.invalidate();
    }
    private void buscar(EditText campo) {
        String b = campo.getText().toString().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        RadioPantalla.cerrarTeclado(campo);
        if (b.isEmpty()) return;
        Avion m = null;
        int mejor = 0;
        for (Avion x : trafico.aviones.values()) {
            if (!x.hayPosicion()) continue;
            for (String s : new String[]{x.vuelo, x.matricula.replace("-", ""), DatosAviones.deBillete(x.vuelo), x.codigo()}) { int v = s.equals(b) ? 3 : s.startsWith(b) ? 2 : s.contains(b) && b.length() > 2 ? 1 : 0; if (v > mejor) { mejor = v; m = x; } }
        }
        if (m == null) { Toast.makeText(a, "«" + campo.getText().toString().trim() + "» no está entre los aviones que se ven ahora en el mapa.", Toast.LENGTH_LONG).show(); return; }
        elegir(m);
        mirar(m.lat, m.lon, Math.max(8, mapa.getZoomLevelDouble()));
    }
    private void aeropuerto(DatosAviones.Aeropuerto x) {
        StringBuilder b = new StringBuilder(x.ciudad().isEmpty() ? "" : x.ciudad() + "\n");
        Set<Long> hay = new HashSet<>();
        for (DatosAviones.Frecuencia f : x.frecuencias()) if (f.hz() >= 108_000_000 && f.hz() <= 137_000_000 && hay.add(f.hz())) b.append('\n').append(DatosAviones.hzACanal(f.hz()).replace('.', ',')).append("  ").append(f.nombre());
        if (hay.isEmpty()) b.append("\nNo tengo sus frecuencias."); else b.append("\n\nEn MHz, en AM. Para oírlas hace falta un receptor de banda aérea, o el RTL-SDR en el PC. Es solo para escuchar: no cuentes ni publiques lo que oigas.");
        new AlertDialog.Builder(a).setTitle((x.iata().isEmpty() ? x.oaci() : x.iata()) + " · " + x.corto()).setMessage(b.toString().trim()).setPositiveButton("Cerrar", null).show();
    }

    // ------------------------------------------------------------------ la ficha
    private TextView fVuelo, fBillete, fCompania, fAutor, fDe, fA, fDeDonde, fADonde, fRuta, fLlega;
    private ImageView fFoto;
    private Bitmap fotoPuesta;
    private Linea fLinea;
    private LinearLayout fCamino;
    private final Map<String, TextView[]> filas = new HashMap<>();
    private static final String[] VIENTOS = {"norte", "nordeste", "este", "sureste", "sur", "suroeste", "oeste", "noroeste"};
    private static String viento(double g) { return VIENTOS[(int) Math.round(g / 45) % 8]; }
    static String miles(long n) { return String.format(new Locale("es"), "%,d", n).replace('\u00a0', '.').replace('\u202f', '.'); }
    static String metros(int pies) { return miles(Math.round(pies * 0.3048 / 10) * 10) + " m"; }
    private String hora(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("HH:mm", Locale.ROOT);
        boolean local = prefs.getBoolean("verLocal", false);
        if (!local) f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(ms)) + (local ? "" : " UTC");
    }
    private static String codigo(FichaAvion.Lugar l) { return l.iata().isEmpty() ? l.oaci() : l.iata(); }

    /** De dónde a dónde va, y por dónde anda. */
    private static final class Linea extends View {
        double hecho = 0;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float d;
        Linea(Context c) { super(c); d = getResources().getDisplayMetrics().density; }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth() - 16 * d, y = getHeight() / 2f, x = 8 * d + (float) (w * Math.max(0, Math.min(1, hecho)));
            p.setStrokeWidth(3 * d);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(MainActivity.BORDE);
            c.drawLine(8 * d, y, 8 * d + w, y, p);
            p.setColor(MainActivity.NARANJA);
            c.drawLine(8 * d, y, x, y, p);
            Path t = new Path();
            t.moveTo(x - 5 * d, y - 7 * d);
            t.lineTo(x + 8 * d, y);
            t.lineTo(x - 5 * d, y + 7 * d);
            t.close();
            c.drawPath(t, p);
        }
    }

    /** Se hace una vez por avión; después, cada segundo, «datos()». */
    private void ficha() {
        if (panel == null) return;
        ficha = FichaAvion.de(elegido, PANTALLA, () -> { if (actual == this && elegido != null) datos(); });
        caja.removeAllViews();
        filas.clear();
        fotoPuesta = null;
        LinearLayout c = new LinearLayout(a);
        c.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout n = new LinearLayout(a);
        n.setOrientation(LinearLayout.VERTICAL);
        fVuelo = a.texto("", 21, MainActivity.NARANJA, true);
        fBillete = a.texto("", 12, MainActivity.GRIS, false);
        fCompania = a.texto("", 14, CLARO, true);
        n.addView(fVuelo);
        n.addView(fBillete);
        n.addView(fCompania);
        c.addView(n, new LinearLayout.LayoutParams(0, -2, 1));
        Button x = a.ficha("✕", false);
        x.setContentDescription("Cerrar la ficha");
        x.setOnClickListener(v -> elegir(null));
        c.addView(x, new LinearLayout.LayoutParams(-2, -2));
        caja.addView(c);
        fCamino = new LinearLayout(a);
        fCamino.setOrientation(LinearLayout.VERTICAL);
        LinearLayout r = new LinearLayout(a), q = new LinearLayout(a);
        r.setGravity(Gravity.CENTER_VERTICAL);
        fDe = a.texto("", 22, MainActivity.TEXTO, true);
        fA = a.texto("", 22, MainActivity.TEXTO, true);
        fLinea = new Linea(a);
        r.addView(fDe);
        r.addView(fLinea, new LinearLayout.LayoutParams(0, a.dp(20), 1));
        r.addView(fA);
        fDeDonde = a.texto("", 12, MainActivity.GRIS, false);
        fADonde = a.texto("", 12, MainActivity.GRIS, false);
        fADonde.setGravity(Gravity.END);
        q.addView(fDeDonde, new LinearLayout.LayoutParams(0, -2, 1));
        q.addView(fADonde, new LinearLayout.LayoutParams(0, -2, 1));
        fCamino.addView(r);
        fCamino.addView(q);
        caja.addView(fCamino, a.separado(6));
        fRuta = a.texto("", 13, CLARO, false);
        fLlega = a.texto("", 13, CLARO, false);
        caja.addView(fRuta, a.separado(4));
        caja.addView(fLlega);
        fFoto = new ImageView(a);
        fFoto.setAdjustViewBounds(true);
        fFoto.setScaleType(ImageView.ScaleType.FIT_CENTER);
        fFoto.setMaxHeight(a.dp(190));
        caja.addView(fFoto, a.separado(8));
        fAutor = a.texto("", 11, MainActivity.GRIS, false);
        fAutor.setOnClickListener(v -> { if (ficha != null && ficha.enlace.matches("(?i)https?://.+")) try { a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(ficha.enlace))); } catch (Exception ignored) { } });
        caja.addView(fAutor);
        for (String s : new String[]{"Avión", "Matrícula", "Altura", "Velocidad", "Va hacia", "Sube o baja", "Está", "Código radar", "Dueño", "Fabricado", "Nº de serie"}) {
            LinearLayout l = new LinearLayout(a);
            TextView k = a.texto(s, 13, MainActivity.GRIS, false), v = a.texto("", 14, CLARO, true);
            l.addView(k, new LinearLayout.LayoutParams(a.dp(104), -2));
            l.addView(v, new LinearLayout.LayoutParams(0, -2, 1));
            caja.addView(l, a.separado(3));
            filas.put(s, new TextView[]{k, v});
        }
        CheckBox sg = new CheckBox(a);
        sg.setText("Seguirlo en el mapa");
        sg.setTextColor(CLARO);
        sg.setTextSize(14);
        sg.setChecked(seguir);
        sg.setOnCheckedChangeListener((v, si) -> seguir = si);
        caja.addView(sg, a.separado(4));
        panel.setVisibility(View.VISIBLE);
        panel.scrollTo(0, 0);
        datos();
    }
    private void dato(String n, String v) { dato(n, v, CLARO); }
    private void dato(String n, String v, int color) {
        TextView[] f = filas.get(n);
        View l = (View) f[0].getParent();
        int q = v == null || v.isEmpty() ? View.GONE : View.VISIBLE;
        if (l.getVisibility() != q) l.setVisibility(q);
        if (q == View.GONE) return;
        SatelitesMovil.di(f[1], v);
        f[1].setTextColor(color);
    }
    private void datos() {
        Avion x = elegido;
        if (x == null || panel == null || filas.isEmpty()) return;
        if (!ficha.vuelo.equals(x.vuelo)) { ficha(); return; }      // el vuelo se ha sabido después
        FichaAvion f = ficha;
        String[] pais = DatosAviones.pais(x.hex);
        String billete = !f.vueloIata.isEmpty() ? f.vueloIata : DatosAviones.deBillete(x.vuelo), comp = !f.compania.isEmpty() ? f.compania : DatosAviones.compania(x.vuelo), mat = !x.matricula.isEmpty() ? x.matricula : f.matricula;
        SatelitesMovil.di(fVuelo, x.nombre());
        poner(fBillete, billete.isEmpty() || billete.equals(x.vuelo) ? "" : "vuelo " + billete);
        poner(fCompania, !comp.isEmpty() ? comp : x.militar || !pais[1].isEmpty() ? "Militar" : x.helicoptero() ? "Helicóptero" : f.buscando ? "Buscando sus datos…" : f.mal ? "Sin internet no se sabe la ruta" : "");
        if (f.foto != fotoPuesta) { fotoPuesta = f.foto; fFoto.setImageBitmap(fotoPuesta); }
        fFoto.setVisibility(fotoPuesta == null ? View.GONE : View.VISIBLE);
        poner(fAutor, fotoPuesta == null ? "" : f.autor.isEmpty() ? "airport-data.com" : "Foto: © " + f.autor + " · airport-data.com");
        boolean hay = f.origen != null && f.destino != null, vale = hay && f.cuadra(x);
        fCamino.setVisibility(vale ? View.VISIBLE : View.GONE);
        if (hay) {
            double hechos = Avion.distancia(f.origen.lat(), f.origen.lon(), x.lat, x.lon), faltan = Avion.distancia(x.lat, x.lon, f.destino.lat(), f.destino.lon());
            SatelitesMovil.di(fDe, codigo(f.origen));
            SatelitesMovil.di(fA, codigo(f.destino));
            SatelitesMovil.di(fDeDonde, f.origen.ciudad());
            SatelitesMovil.di(fADonde, f.destino.ciudad());
            fLinea.hecho = hechos / Math.max(1, hechos + faltan);
            fLinea.invalidate();
            poner(fRuta, vale ? miles(Math.round(hechos)) + " km hechos · le faltan " + miles(Math.round(faltan)) + " km" : "Consta " + codigo(f.origen) + " → " + codigo(f.destino) + ", pero no cuadra con donde está");
            poner(fLlega, !vale ? "" : x.suelo || !(x.velocidad > 60) ? "En tierra" : "Llega hacia las " + hora(System.currentTimeMillis() + (long) (faltan / Math.max(x.velocidad * 1.852, faltan > 300 ? 700 : 450) * 3600_000) + 600_000) + " (aproximado)");
        } else { poner(fRuta, ""); poner(fLlega, ""); }
        String mod = DatosAviones.modelo(x.tipo), iso = pais[0], np = iso.isEmpty() ? "" : OndaCorta.pais(iso);
        dato("Avión", !f.modelo.isEmpty() && f.modelo.length() < 34 ? f.modelo : !mod.isEmpty() ? mod : x.modelo);
        dato("Matrícula", (mat.isEmpty() ? "código " + x.codigo() : mat) + (np.isEmpty() ? "" : " · " + np));
        dato("Fabricado", x.fabricado);
        dato("Nº de serie", f.serie);
        dato("Dueño", f.dueno.equalsIgnoreCase(comp) ? "" : f.dueno);
        dato("Altura", x.suelo ? "En tierra" : x.altura == Avion.NO_SE ? "" : metros(x.altura) + " (" + miles(x.altura) + " pies)");
        dato("Velocidad", Double.isNaN(x.velocidad) ? "" : Math.round(x.velocidad * 1.852) + " km/h (" + Math.round(x.velocidad) + " nudos)");
        dato("Va hacia", Double.isNaN(x.rumbo) ? "" : "el " + viento(x.rumbo) + " (" + Math.round(x.rumbo) % 360 + "°)");
        dato("Sube o baja", x.sube == Avion.NO_SE || x.suelo ? "" : Math.abs(x.sube) < 200 ? "va nivelado" : (x.sube > 0 ? "sube " : "baja ") + Math.round(Math.abs(x.sube) * 0.00508) + " m/s");
        String sq = x.squawk.equals("7700") ? " · EMERGENCIA" : x.squawk.equals("7600") ? " · SIN RADIO" : x.squawk.equals("7500") ? " · SECUESTRO" : x.emergencia.isEmpty() ? "" : " · " + x.emergencia;
        dato("Código radar", x.squawk.isEmpty() && sq.isEmpty() ? "" : x.squawk + sq, sq.isEmpty() ? CLARO : MainActivity.ROJO_CLARO);
        double[] yo = capa == null ? null : capa.yo;
        dato("Está", yo == null || !x.hayPosicion() ? "" : "a " + miles(Math.round(Avion.distancia(yo[0], yo[1], x.lat, x.lon))) + " km de ti, al " + viento(Avion.hacia(yo[0], yo[1], x.lat, x.lon)));
    }

    // ------------------------------------------------------------------ lo que se dibuja encima del mapa
    private static final Path AVION = figura(new float[][]{{0, -12}, {1.3f, -10.6f}, {1.7f, -8}, {1.7f, -3.6f}, {11.5f, 3.2f}, {11.5f, 5}, {1.7f, 2.2f}, {1.4f, 7.4f}, {4.6f, 10}, {4.6f, 11.4f}, {0, 10.3f}}),
            AVIONETA = figura(new float[][]{{0, -8.5f}, {1.2f, -7.6f}, {1.3f, -4.6f}, {9.5f, -4.2f}, {9.5f, -1.8f}, {1.3f, -1.6f}, {0.8f, 5}, {3.6f, 5.6f}, {3.6f, 7.2f}, {0, 7}}),
            CUERPO = figura(new float[][]{{0, -7}, {2, -5.8f}, {2.6f, -3}, {2.2f, 0}, {0.7f, 2}, {0.6f, 9}, {2.4f, 9.4f}, {2.4f, 10.4f}, {0, 10.4f}});
    /** Media figura, por la derecha; la otra media es igual. */
    private static Path figura(float[][] p) {
        Path s = new Path();
        s.moveTo(p[0][0], p[0][1]);
        for (int i = 1; i < p.length; i++) s.lineTo(p[i][0], p[i][1]);
        for (int i = p.length - 1; i >= 0; i--) s.lineTo(-p[i][0], p[i][1]);
        s.close();
        return s;
    }

    private final class Capa extends Overlay {
        final double[] yo;
        private final float d;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF caja = new RectF();
        private Projection pr;

        Capa(float d, double[] yo) { this.d = d; this.yo = yo; }

        private Point en(double la, double lo) { return pr.toPixels(new GeoPoint(la, lo), null); }
        /** Dónde estará ahora, si sigue igual. */
        private Point ahora(Avion x, long ya) {
            double s = Math.min(45, Math.max(0, (ya - x.vistoPos) / 1000.0));
            if (Double.isNaN(x.velocidad) || Double.isNaN(x.rumbo) || x.suelo || s < 0.3) return en(x.lat, x.lon);
            double km = x.velocidad * 1.852 / 3600 * s, r = Math.toRadians(x.rumbo);
            return en(x.lat + km / 111.2 * Math.cos(r), x.lon + km / 111.2 * Math.sin(r) / Math.cos(Math.toRadians(x.lat)));
        }

        @Override public void draw(Canvas c, MapView m, boolean sombra) {
            if (sombra) return;
            pr = m.getProjection();
            long ya = System.currentTimeMillis();
            double z = m.getZoomLevelDouble();
            int w = m.getWidth(), h = m.getHeight();
            Point cero = new Point();
            pr.toPixels(pr.fromPixels(0, 0), cero);      // el dibujo va en puntos del mapa: por si no empieza en 0,0
            if (yo != null) circulos(c, z);
            pistas(c, z, cero, w, h);
            if (yo != null) {
                Point q = en(yo[0], yo[1]);
                p.setStyle(Paint.Style.FILL);
                p.setColor(Color.WHITE);
                c.drawCircle(q.x, q.y, 7 * d, p);
                p.setColor(Color.rgb(30, 110, 220));
                c.drawCircle(q.x, q.y, 5 * d, p);
            }
            if (elegido != null && elegido.hayPosicion()) recorrido(c, ya);
            List<Object[]> l = new ArrayList<>();
            for (Avion x : trafico.aviones.values()) if (x.hayPosicion() && x != elegido) { Point q = ahora(x, ya); if (q.x > cero.x - 30 * d && q.y > cero.y - 30 * d && q.x < cero.x + w + 30 * d && q.y < cero.y + h + 30 * d) l.add(new Object[]{x, q}); }
            for (Object[] o : l) avion(c, (Avion) o[0], (Point) o[1], l.size() <= 32, z);
            if (elegido != null && elegido.hayPosicion()) avion(c, elegido, ahora(elegido, ya), true, z);
        }

        private void letrero(Canvas c, String t, float x, float y, float cuerpo, boolean negrita, int letra, int fondo) {
            p.setTextSize(cuerpo * d);
            p.setTypeface(negrita ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            p.setTextAlign(Paint.Align.CENTER);
            p.setStyle(Paint.Style.FILL);
            float an = p.measureText(t) / 2 + 3 * d;
            caja.set(x - an, y - cuerpo * d, x + an, y + 3.5f * d);
            p.setColor(fondo);
            c.drawRoundRect(caja, 3 * d, 3 * d, p);
            p.setColor(letra);
            c.drawText(t, x, y, p);
        }

        /** Lo lejos que está cada cosa. */
        private void circulos(Canvas c, double z) {
            double km = 40075 * Math.cos(Math.toRadians(yo[0])) / (256 * Math.pow(2, z));      // lo que mide un punto del mapa
            int paso = 1000;
            for (int q : new int[]{10, 20, 50, 100, 200, 500, 1000}) if (q / km > 60) { paso = q; break; }
            p.setStyle(Paint.Style.STROKE);
            for (int k = 1; k <= 4; k++) {
                Path s = new Path();
                double r = paso * k / 6371.0, la = Math.toRadians(yo[0]);
                Point arriba = null;
                for (int g = 0; g <= 360; g += 6) {
                    double t = Math.toRadians(g), b = Math.asin(Math.sin(la) * Math.cos(r) + Math.cos(la) * Math.sin(r) * Math.cos(t)), l = yo[1] + Math.toDegrees(Math.atan2(Math.sin(t) * Math.sin(r) * Math.cos(la), Math.cos(r) - Math.sin(la) * Math.sin(b)));
                    Point q = en(Math.toDegrees(b), l);
                    if (g == 0) { s.moveTo(q.x, q.y); arriba = q; } else s.lineTo(q.x, q.y);
                }
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(d);
                p.setColor(Color.argb(150, 40, 60, 110));
                p.setPathEffect(new DashPathEffect(new float[]{4 * d, 5 * d}, 0));
                c.drawPath(s, p);
                p.setPathEffect(null);
                letrero(c, paso * k + " km", arriba.x, arriba.y + 4 * d, 10, false, Color.rgb(40, 60, 110), Color.argb(170, 255, 255, 255));
            }
        }

        private boolean seVe(DatosAviones.Aeropuerto x, double z) { return x.grande() == 3 && z >= 6 || x.grande() == 2 && z >= 8 || z >= 10; }
        private void pistas(Canvas c, double z, Point cero, int w, int h) {
            for (DatosAviones.Aeropuerto x : DatosAviones.aeropuertos()) {
                if (!seVe(x, z)) continue;
                Point q = en(x.lat(), x.lon());
                if (q.x < cero.x - 20 || q.y < cero.y - 20 || q.x > cero.x + w + 20 || q.y > cero.y + h + 20) continue;
                p.setStyle(Paint.Style.FILL);
                p.setColor(Color.rgb(60, 80, 120));
                caja.set(q.x - 6 * d, q.y - 6 * d, q.x + 6 * d, q.y + 6 * d);
                c.drawRoundRect(caja, 2 * d, 2 * d, p);
                p.setColor(Color.WHITE);
                p.setStrokeWidth(1.4f * d);
                c.drawLine(q.x - 3 * d, q.y + 3 * d, q.x + 3 * d, q.y - 3 * d, p);
                if (z >= (x.grande() == 3 ? 7 : x.grande() == 2 ? 9 : 11)) letrero(c, x.iata().isEmpty() ? x.oaci() : x.iata(), q.x, q.y - 9 * d, 10, true, Color.WHITE, Color.argb(200, 60, 80, 120));
            }
        }

        private void recorrido(Canvas c, long ya) {
            Point aqui = ahora(elegido, ya);
            FichaAvion f = ficha;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            if (f != null && f.origen != null && f.destino != null && f.cuadra(elegido)) {
                double[] de = elegido.rastro.isEmpty() ? new double[]{elegido.lat, elegido.lon} : elegido.rastro.get(0);
                p.setColor(Color.argb(190, Color.red(RUTA), Color.green(RUTA), Color.blue(RUTA)));
                p.setStrokeWidth(2 * d);
                p.setPathEffect(new DashPathEffect(new float[]{7 * d, 7 * d}, 0));
                c.drawPath(arco(f.origen.lat(), f.origen.lon(), de[0], de[1]), p);
                c.drawPath(arco(elegido.lat, elegido.lon, f.destino.lat(), f.destino.lon()), p);
                p.setPathEffect(null);
                for (FichaAvion.Lugar l : new FichaAvion.Lugar[]{f.origen, f.destino}) {
                    Point q = en(l.lat(), l.lon());
                    p.setStyle(Paint.Style.FILL);
                    p.setColor(RUTA);
                    c.drawCircle(q.x, q.y, 4 * d, p);
                    letrero(c, codigo(l), q.x, q.y + 18 * d, 11, true, Color.WHITE, Color.argb(220, 40, 90, 200));
                }
            }
            if (!elegido.rastro.isEmpty()) {
                Path s = new Path();
                boolean pri = true;
                for (double[] r : elegido.rastro) { Point q = en(r[0], r[1]); if (pri) s.moveTo(q.x, q.y); else s.lineTo(q.x, q.y); pri = false; }
                s.lineTo(aqui.x, aqui.y);
                p.setStyle(Paint.Style.STROKE);
                p.setColor(RASTRO);
                p.setStrokeWidth(2.6f * d);
                c.drawPath(s, p);
            }
        }
        /** El camino más corto, que en el mapa sale curvado. */
        private Path arco(double a1, double o1, double a2, double o2) {
            Path s = new Path();
            double r = Avion.distancia(a1, o1, a2, o2) / 6371, p1 = Math.toRadians(a1), l1 = Math.toRadians(o1), p2 = Math.toRadians(a2), l2 = Math.toRadians(o2);
            int n = Math.max(1, Math.min(120, (int) (r * 6371 / 60)));
            for (int i = 0; i <= n; i++) {
                double t = i / (double) n, q = r < 1e-6 ? 1 - t : Math.sin((1 - t) * r) / Math.sin(r), b = r < 1e-6 ? t : Math.sin(t * r) / Math.sin(r);
                double x = q * Math.cos(p1) * Math.cos(l1) + b * Math.cos(p2) * Math.cos(l2), y = q * Math.cos(p1) * Math.sin(l1) + b * Math.cos(p2) * Math.sin(l2), z = q * Math.sin(p1) + b * Math.sin(p2);
                Point w = en(Math.toDegrees(Math.atan2(z, Math.hypot(x, y))), Math.toDegrees(Math.atan2(y, x)));
                if (i == 0) s.moveTo(w.x, w.y); else s.lineTo(w.x, w.y);
            }
            return s;
        }

        private void avion(Canvas c, Avion x, Point q, boolean nombre, double z) {
            boolean este = x == elegido, malo = !x.emergencia.isEmpty() || x.squawk.equals("7500") || x.squawk.equals("7600") || x.squawk.equals("7700"), heli = x.helicoptero();
            boolean chico = x.categoria.equals("A1") || x.categoria.startsWith("B") || x.categoria.isEmpty() && DatosAviones.estela(x.tipo).equals("L");
            float k = d * 1.15f * (x.suelo ? 0.72f : DatosAviones.estela(x.tipo).matches("[HJ]") || x.categoria.equals("A5") ? 1.25f : 1) * (este ? 1.2f : 1) * (z < 6 ? 0.75f : 1);
            Matrix t = new Matrix();
            t.postScale(k, k);
            t.postRotate((float) (Double.isNaN(x.rumbo) ? 0 : x.rumbo));
            t.postTranslate(q.x, q.y);
            Path s = new Path();
            (heli ? CUERPO : chico ? AVIONETA : AVION).transform(t, s);
            p.setStyle(Paint.Style.FILL);
            p.setColor(este ? ROJO : malo && System.currentTimeMillis() / 1000 % 2 == 0 ? Color.RED : x.suelo ? Color.rgb(170, 175, 185) : AMARILLO);
            c.drawPath(s, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.1f * d);
            p.setColor(BORDE);
            c.drawPath(s, p);
            if (heli) {      // las palas
                p.setStrokeWidth(1.7f * d);
                for (int j = 0; j < 2; j++) { float v = j == 0 ? 7.5f : -7.5f; float[] g = {-v, -10, v, 5}; t.mapPoints(g); c.drawLine(g[0], g[1], g[2], g[3], p); }
            }
            if (nombre) letrero(c, x.nombre(), q.x, q.y + 24 * k, 11, true, Color.WHITE, este ? Color.argb(225, 190, 40, 30) : Color.argb(190, 20, 27, 40));
        }

        @Override public boolean onSingleTapConfirmed(MotionEvent e, MapView m) {
            if (pr == null) return false;
            pr = m.getProjection();
            Point toque = new Point();
            pr.toPixels(pr.fromPixels((int) e.getX(), (int) e.getY()), toque);
            long ya = System.currentTimeMillis();
            Avion mejor = null;
            double cerca = 28 * d;
            for (Avion x : trafico.aviones.values()) { if (!x.hayPosicion()) continue; Point q = ahora(x, ya); double r = Math.hypot(q.x - toque.x, q.y - toque.y); if (r < cerca) { cerca = r; mejor = x; } }
            if (mejor != null) { elegir(mejor); return true; }
            DatosAviones.Aeropuerto a1 = null;
            cerca = 20 * d;
            for (DatosAviones.Aeropuerto x : DatosAviones.aeropuertos()) { if (!seVe(x, m.getZoomLevelDouble())) continue; Point q = en(x.lat(), x.lon()); double r = Math.hypot(q.x - toque.x, q.y - toque.y); if (r < cerca) { cerca = r; a1 = x; } }
            if (a1 != null) { aeropuerto(a1); return true; }
            if (elegido != null) { elegir(null); return true; }
            return false;
        }
    }
}
