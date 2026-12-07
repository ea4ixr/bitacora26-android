package es.bitacora26.movil;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.osmdroid.config.Configuration;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.TilesOverlay;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * Bitácora 26 móvil. Cinco pestañas abajo (Contacto, Mi LOG, En el aire, Radioclub, Más), como en la propuesta.
 * Reglas del PC: hora guardada en UTC, indicativos en mayúsculas, RST solo números, operador en cada contacto,
 * en CB nunca se consulta QRZ.com, y primero los datos propios.
 */
public class MainActivity extends Activity {

    static final String VERSION = "0.14";

    // Colores (los mismos que las pantallas de ejemplo)
    static final int FONDO = Color.rgb(20, 32, 51), TARJETA = Color.rgb(29, 43, 66), BORDE = Color.rgb(51, 68, 92),
            CAMPO = Color.rgb(14, 24, 40), TEXTO = Color.rgb(232, 238, 247), GRIS = Color.rgb(159, 176, 200),
            NARANJA = Color.rgb(255, 176, 46), VERDE = Color.rgb(61, 220, 106), OSCURO = Color.rgb(26, 19, 0),
            AZUL = Color.rgb(124, 196, 255), ROJO = Color.rgb(255, 90, 79);

    static final String[] BANDAS_HF = {"160m", "80m", "60m", "40m", "30m", "20m", "17m", "15m", "12m", "10m", "6m", "2m", "70cm"};
    static final String[] MODOS_HF = {"SSB", "LSB", "USB", "AM", "FM", "CW", "FT8", "FT4"};
    static final String[] MODOS_CB = {"AM", "FM", "USB", "LSB"};
    private static final int PEDIR_VOZ = 26;

    private Db db;
    private SharedPreferences prefs;
    private Nube nube;
    private Qrz qrz;
    private Wifi wifi;
    private Central central;
    private Servicios servicios;
    private final java.util.concurrent.ExecutorService hiloServicios = java.util.concurrent.Executors.newSingleThreadExecutor();
    private final java.util.concurrent.ExecutorService fondo = java.util.concurrent.Executors.newSingleThreadExecutor();
    private final java.util.concurrent.ExecutorService hiloCluster = java.util.concurrent.Executors.newSingleThreadExecutor();
    private final java.util.concurrent.ExecutorService hiloMapa = java.util.concurrent.Executors.newSingleThreadExecutor();
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private volatile String estadoSync = "";
    private LinearLayout contenido, barra;
    private FrameLayout marco;
    private TextView avisoRed;
    private String pantalla = "CONTACTO";
    private volatile boolean hayRed = true;

    // Estado del formulario de contacto
    private String bandaSel, modoSel, tipoSel;   // tipoSel: HF o CB
    private EditText campoIndicativo;            // para poner lo dictado por voz
    // Estado de Mi LOG
    private String filtroBanda = "TODOS", filtroPeriodo = "TODO", buscaLog = "";
    private boolean filtrosAbiertos = false;
    private String qsoElegido = null;
    // ON AIR
    private boolean onAir = false;
    private String cuentaOnAir = "";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        db = new Db(this);
        prefs = getSharedPreferences("bitacora26", MODE_PRIVATE);
        nube = new Nube(prefs, db);
        qrz = new Qrz(prefs);
        wifi = new Wifi(prefs, db, nube);
        servicios = new Servicios(prefs);
        central = new Central(this, prefs, db, nube, this::operador);
        if (central.pares().length() > 0) central.encender();   // otro móvil o tablet emparejado con este: se le atiende
        tipoSel = prefs.getString("tipo", "HF");
        bandaSel = prefs.getString("banda", "40m");
        if ("CB".equals(bandaSel)) { bandaSel = "40m"; tipoSel = "CB"; }
        modoSel = prefs.getString("modo", "SSB");

        // Mapa (OpenStreetMap): su caché va en la carpeta de la app; no pide permisos de almacenamiento
        Configuration.getInstance().setUserAgentValue("Bitacora26-movil/" + VERSION);
        Configuration.getInstance().setOsmdroidBasePath(new File(getCacheDir(), "osmdroid"));
        Configuration.getInstance().setOsmdroidTileCache(new File(getCacheDir(), "osmdroid/tiles"));

        LinearLayout raiz = new LinearLayout(this);
        raiz.setOrientation(LinearLayout.VERTICAL);
        raiz.setBackgroundColor(FONDO);
        avisoRed = texto("", 13, OSCURO, true);
        avisoRed.setBackgroundColor(NARANJA);
        avisoRed.setPadding(dp(14), dp(8), dp(14), dp(8));
        avisoRed.setVisibility(View.GONE);
        raiz.addView(avisoRed, new LinearLayout.LayoutParams(-1, -2));
        marco = new FrameLayout(this);
        raiz.addView(marco, new LinearLayout.LayoutParams(-1, 0, 1));
        barra = new LinearLayout(this);
        barra.setOrientation(LinearLayout.HORIZONTAL);
        barra.setBackgroundColor(Color.rgb(14, 24, 40));
        barra.setPadding(dp(2), dp(4), dp(2), dp(6));
        raiz.addView(barra, new LinearLayout.LayoutParams(-1, -2));
        setContentView(raiz);
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        vigilarRed();
        if (operador().isEmpty()) pedirIndicativo(true);
        mostrar("CONTACTO");
        // Móviles conectados antes de esta versión: se leen sus cuentas de HF y CB y su locator
        if (nube.conectada() && prefs.getLong("perfilLeido", 0) == 0) fondo.execute(() -> { try { nube.leerPerfil(); } catch (Exception ignored) { } });
    }

    @Override protected void onDestroy() {
        if (onAir) { String c = cuentaOnAir; hiloCluster.execute(() -> nube.offAir(c)); }
        super.onDestroy();
    }

    /** Recuento anónimo de programas abiertos: mientras la app está en pantalla, cada 4 minutos "sigo abierta". */
    private final Runnable latido = new Runnable() {
        @Override public void run() {
            String id = prefs.getString("latido", "");
            if (!id.matches("[0-9a-f]{32}")) { id = Db.nuevoUuid(); prefs.edit().putString("latido", id).apply(); }
            String fid = id;
            fondo.execute(() -> {
                try {
                    org.json.JSONObject p = new org.json.JSONObject();
                    p.put("i", fid);
                    p.put("p", "MOVIL");
                    Nube.post("/latido", p);
                } catch (Exception ignored) { }
            });
            ui.postDelayed(this, 240_000);
        }
    };

    @Override protected void onPause() {
        super.onPause();
        ui.removeCallbacks(latido);
        ui.removeCallbacks(syncPeriodica);
    }

    @Override protected void onResume() {
        super.onResume();
        ui.removeCallbacks(latido);
        ui.post(latido);
        mirarActualizacion(false);
        ui.removeCallbacks(syncPeriodica);
        ui.postDelayed(syncPeriodica, System.currentTimeMillis() - prefs.getLong("ultimaSync", 0) > 60_000 ? 500 : 300_000);
    }

    // ------------------------------------------------------------------ sin cobertura

    /** Avisa arriba cuando no hay conexión y sincroniza en cuanto vuelve. */
    private void vigilarRed() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        try {
            Network n = cm.getActiveNetwork();
            NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
            hayRed = nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
            cm.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network network) {
                    hayRed = true;
                    ui.post(() -> { pintarAvisoRed(); sincronizar(false); });
                }
                @Override public void onLost(Network network) {
                    hayRed = false;
                    ui.post(MainActivity.this::pintarAvisoRed);
                }
            });
        } catch (Exception ignored) { }
        pintarAvisoRed();
    }

    private void pintarAvisoRed() {
        if (hayRed) { avisoRed.setVisibility(View.GONE); return; }
        int pend = db.numPendientes();
        avisoRed.setText("Sin conexión: puedes seguir apuntando, se guarda en el móvil"
                + (pend > 0 ? " · " + pend + " esperando" : "") + ". Se mandará solo al volver la cobertura.");
        avisoRed.setVisibility(View.VISIBLE);
    }

    /** Se pone al día con el PC por el WiFi de casa (sin servidor). Con «avisar», dice el resultado aunque no haya nada. */
    void sincronizar(boolean avisar) {
        pintarAvisoRed();
        if (!wifi.emparejado()) {
            if (avisar) Toast.makeText(this, "Empareja antes el móvil con tu PC: Más → Emparejar con el PC por WiFi", Toast.LENGTH_LONG).show();
            return;
        }
        if (!hayRed) {
            if (avisar) Toast.makeText(this, "Sin conexión: se mandará al volver a estar en la red de casa", Toast.LENGTH_LONG).show();
            return;
        }
        estadoSync = "Buscando el PC…";
        fondo.execute(() -> {
            String msg;
            boolean cambios = false;
            try {
                Wifi.Resultado r = wifi.sincronizar(operador());
                String h = new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date());
                if (r.pc == null) msg = "No encuentro el PC en esta red (" + h + "). ¿Está encendido con Bitácora 26 abierto?";
                else {
                    cambios = r.recibidos > 0;
                    msg = "Sincronizado con " + r.pc + " " + h + (r.enviados > 0 ? " · enviados " + r.enviados : "") + (r.recibidos > 0 ? " · recibidos " + r.recibidos : "");
                }
            } catch (Exception e) {
                msg = "Sin sincronizar: " + e.getMessage();
            }
            String fm = msg;
            boolean refrescar = cambios;
            ui.post(() -> {
                estadoSync = fm;
                pintarAvisoRed();
                if (avisar) Toast.makeText(this, fm, Toast.LENGTH_LONG).show();
                if (refrescar && !"CONTACTO".equals(pantalla)) mostrar(pantalla);   // el formulario no se borra mientras se escribe
            });
        });
    }

    /** Mientras la app está abierta, cada 5 minutos se pone al día con el PC (si está en la red). */
    private final Runnable syncPeriodica = new Runnable() {
        @Override public void run() {
            sincronizar(false);
            ui.postDelayed(this, 300_000);
        }
    };

    @Override public void onBackPressed() {
        if ("ACTIVIDADES".equals(pantalla) || "CONFIRMACIONES".equals(pantalla) || "SERVICIOS".equals(pantalla)) mostrar("MAS");
        else if (!"CONTACTO".equals(pantalla)) mostrar("CONTACTO");
        else super.onBackPressed();
    }

    // ------------------------------------------------------------------ utilidades


    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    String operador() { return prefs.getString("operador", ""); }

    static String ahoraUtc(String patron) {
        SimpleDateFormat f = new SimpleDateFormat(patron, Locale.ROOT);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date());
    }

    /** La hora se guarda en UTC; si el usuario lo elige, se muestra en hora local. */
    String horaParaVer(String fecha, String hora) {
        if (!prefs.getBoolean("verLocal", false) || hora == null || fecha == null) return hora;
        try {
            SimpleDateFormat u = new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ROOT);
            u.setTimeZone(TimeZone.getTimeZone("UTC"));
            SimpleDateFormat l = new SimpleDateFormat("HH:mm", Locale.ROOT);
            return l.format(u.parse(fecha + " " + hora));
        } catch (Exception e) {
            return hora;
        }
    }

    private GradientDrawable fondo(int color, int borde, int radio) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radio));
        if (borde != 0) g.setStroke(dp(1), borde);
        return g;
    }

    private TextView texto(String t, int sp, int color, boolean negrita) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(sp);
        v.setTextColor(color);
        if (negrita) v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }

    private TextView rotulo(String t) {
        TextView v = texto(t, 12, GRIS, true);
        v.setLetterSpacing(0.06f);
        v.setPadding(0, dp(14), 0, dp(6));
        return v;
    }

    private Button boton(String t, int fondo, int letra) {
        Button b = new Button(this);
        b.setText(t);
        b.setAllCaps(false);
        b.setTextColor(letra);
        b.setTextSize(16);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(fondo(fondo, 0, 14));
        b.setMinHeight(dp(52));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setStateListAnimator(null);   // sin la sombra de Android, que tapaba el borde
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(4), 0, dp(4), 0);
        return b;
    }

    private EditText campo(String pista, boolean numerico, int sp) {
        EditText e = new EditText(this);
        e.setHint(pista);
        e.setHintTextColor(Color.rgb(110, 125, 150));
        e.setTextColor(Color.WHITE);
        e.setTextSize(sp);
        e.setSingleLine(true);
        e.setBackground(fondo(CAMPO, BORDE, 10));
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        if (numerico) e.setInputType(InputType.TYPE_CLASS_NUMBER);
        else e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        // Todo en mayúsculas, como en el PC
        if (!numerico) e.setFilters(new InputFilter[]{new InputFilter.AllCaps()});
        return e;
    }

    private LinearLayout tarjeta() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(fondo(TARJETA, BORDE, 14));
        l.setPadding(dp(14), dp(12), dp(14), dp(12));
        return l;
    }

    private LinearLayout.LayoutParams separado(int arriba) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(arriba);
        return p;
    }

    /** Fila de botones para elegir uno (banda o modo). */
    private LinearLayout fichas(String[] opciones, String elegido, java.util.function.Consumer<String> alElegir) {
        LinearLayout todo = new LinearLayout(this);
        todo.setOrientation(LinearLayout.VERTICAL);
        LinearLayout fila = null;
        for (int i = 0; i < opciones.length; i++) {
            if (i % 5 == 0) {
                fila = new LinearLayout(this);
                fila.setOrientation(LinearLayout.HORIZONTAL);
        fila.setBaselineAligned(false);
                todo.addView(fila, separado(i == 0 ? 0 : 6));
            }
            String o = opciones[i];
            boolean si = o.equals(elegido);
            Button b = boton(o, si ? NARANJA : TARJETA, si ? OSCURO : TEXTO);
            b.setTextSize(14);
            if (!si) b.setBackground(fondo(TARJETA, BORDE, 10));
            else b.setBackground(fondo(NARANJA, 0, 10));
            b.setOnClickListener(v -> alElegir.accept(o));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(46), 1);
            p.rightMargin = dp(6);
            fila.addView(b, p);
        }
        // Rellenar la última fila para que los botones tengan el mismo ancho
        int resto = opciones.length % 5;
        if (resto != 0 && fila != null)
            for (int i = resto; i < 5; i++) { View hueco = new View(this); LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(46), 1); p.rightMargin = dp(6); fila.addView(hueco, p); }
        return todo;
    }

    /** Pantalla con desplazamiento normal (todas menos Mi LOG, que lleva el mapa fijo). */
    private void pantallaConScroll() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        contenido = new LinearLayout(this);
        contenido.setOrientation(LinearLayout.VERTICAL);
        contenido.setPadding(dp(16), dp(14), dp(16), dp(18));
        sv.addView(contenido);
        marco.addView(sv, new FrameLayout.LayoutParams(-1, -1));
    }

    private TextView titulo(String t) {
        TextView v = texto(t, 22, NARANJA, true);
        v.setPadding(0, 0, 0, dp(6));
        return v;
    }

    // ------------------------------------------------------------------ navegación: 5 pestañas

    void mostrar(String p) {
        pantalla = p;
        marco.removeAllViews();
        mapa = null;
        if ("LOG".equals(p)) pantallaLog();
        else {
            pantallaConScroll();
            switch (p) {
                case "AIRE": pantallaAire(); break;
                case "RADIOCLUB": pantallaRadioclub(); break;
                case "MAS": pantallaMas(); break;
                case "ACTIVIDADES": pantallaActividades(); break;
                case "CONFIRMACIONES": pantallaConfirmaciones(); break;
                case "SERVICIOS": pantallaServicios(); break;
                default: pantallaContacto();
            }
        }
        pintarBarra();
    }

    private String pestanaDe(String p) {
        if ("ACTIVIDADES".equals(p) || "CONFIRMACIONES".equals(p) || "SERVICIOS".equals(p)) return "MAS";
        return p;
    }

    private void pintarBarra() {
        barra.removeAllViews();
        String[][] items = {{"CONTACTO", "+", "Contacto"}, {"LOG", "L", "Mi LOG"}, {"AIRE", "((", "En el aire"}, {"RADIOCLUB", "RC", "Radioclub"}, {"MAS", "···", "Más"}};
        String actual = pestanaDe(pantalla);
        for (String[] it : items) {
            boolean si = it[0].equals(actual);
            LinearLayout b = new LinearLayout(this);
            b.setOrientation(LinearLayout.VERTICAL);
            b.setGravity(Gravity.CENTER);
            b.setMinimumHeight(dp(56));
            TextView ic = texto(it[1], 13, si ? OSCURO : TEXTO, true);
            ic.setGravity(Gravity.CENTER);
            ic.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            ic.setBackground(fondo(si ? NARANJA : TARJETA, 0, 8));
            b.addView(ic, new LinearLayout.LayoutParams(dp(30), dp(28)));
            TextView t = texto(it[2], 11, si ? NARANJA : GRIS, true);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(3), 0, 0);
            b.addView(t);
            b.setOnClickListener(v -> mostrar(it[0]));
            barra.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
        }
    }

    // ------------------------------------------------------------------ CONTACTO

    /** Botones de elegir con el mismo aspecto que las bandas (uno elegido en naranja). */
    private Button ficha(String t, boolean si) {
        Button b = boton(t, si ? NARANJA : TARJETA, si ? OSCURO : TEXTO);
        b.setTextSize(14);
        b.setBackground(si ? fondo(NARANJA, 0, 10) : fondo(TARJETA, BORDE, 10));
        b.setMinHeight(dp(44));
        b.setMinWidth(dp(60));
        b.setPadding(dp(14), 0, dp(14), 0);
        return b;
    }

    private void pantallaContacto() {
        boolean cb = "CB".equals(tipoSel);
        String banda = cb ? "CB" : bandaSel;
        if (cb && !java.util.Arrays.asList(MODOS_CB).contains(modoSel)) modoSel = "AM";

        // Dónde va el contacto: bien visible arriba del todo (pulsando se cambia)
        int act = prefs.getInt("actividad", 0);
        String nomAct = act > 0 ? db.nombreActividad(act) : null;
        LinearLayout franja = new LinearLayout(this);
        franja.setOrientation(LinearLayout.VERTICAL);
        franja.setPadding(dp(14), dp(10), dp(14), dp(10));
        franja.setBackground(nomAct != null ? fondo(NARANJA, 0, 12) : fondo(Color.rgb(36, 52, 78), AZUL, 12));
        franja.addView(texto(nomAct != null ? "APUNTANDO EN LA ACTIVIDAD" : "APUNTANDO EN", 12, nomAct != null ? OSCURO : AZUL, true));
        franja.addView(texto(nomAct != null ? nomAct + " · " + db.contar("actividad_numeral = ?", String.valueOf(act)) + " contactos"
                : "LOG PRINCIPAL", 18, nomAct != null ? OSCURO : TEXTO, true));
        franja.addView(texto("Toca para cambiar", 11, nomAct != null ? OSCURO : GRIS, false));
        franja.setOnClickListener(v -> mostrar("ACTIVIDADES"));
        LinearLayout.LayoutParams pfr = new LinearLayout.LayoutParams(-1, -2);
        pfr.bottomMargin = dp(10);
        contenido.addView(franja, pfr);

        // HF / CB y ON AIR en la misma fila
        LinearLayout fila = new LinearLayout(this);
        fila.setOrientation(LinearLayout.HORIZONTAL);
        fila.setBaselineAligned(false);
        fila.setGravity(Gravity.CENTER_VERTICAL);
        for (String t : new String[]{"HF", "CB"}) {
            Button b = ficha(t, t.equals(tipoSel));
            b.setOnClickListener(v -> { tipoSel = t; prefs.edit().putString("tipo", t).apply(); if (onAir) enviarOnAir(); mostrar("CONTACTO"); });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(44));
            p.rightMargin = dp(6);
            fila.addView(b, p);
        }
        fila.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        Button air = boton("ON AIR", onAir ? ROJO : Color.rgb(28, 20, 22), onAir ? Color.WHITE : Color.rgb(199, 122, 116));
        air.setLetterSpacing(0.12f);
        air.setBackground(fondo(onAir ? ROJO : Color.rgb(28, 20, 22), onAir ? ROJO : Color.rgb(74, 42, 42), 10));
        air.setPadding(dp(16), 0, dp(16), 0);
        air.setOnClickListener(v -> cambiarOnAir());
        fila.addView(air, new LinearLayout.LayoutParams(-2, dp(44)));
        contenido.addView(fila);

        TextView reloj = texto(ahoraUtc("dd/MM") + " · " + ahoraUtc("HH:mm") + " UTC", 12, GRIS, false);
        reloj.setPadding(0, dp(8), 0, 0);
        contenido.addView(reloj);

        contenido.addView(rotulo("INDICATIVO · ESCRÍBELO O DÍCTALO"));
        LinearLayout filaInd = new LinearLayout(this);
        filaInd.setOrientation(LinearLayout.HORIZONTAL);
        filaInd.setBaselineAligned(false);
        EditText ind = campo(cb ? "30AB123" : "EA1XYZ", false, 26);
        ind.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        ind.setTextColor(NARANJA);
        ind.setBackground(fondo(CAMPO, NARANJA, 10));
        filaInd.addView(ind, new LinearLayout.LayoutParams(0, dp(60), 1));
        Button voz = boton("VOZ", TARJETA, TEXTO);
        voz.setTextSize(13);
        voz.setBackground(fondo(TARJETA, BORDE, 10));
        voz.setOnClickListener(v -> dictar());
        LinearLayout.LayoutParams pv = new LinearLayout.LayoutParams(dp(64), dp(60));
        pv.leftMargin = dp(8);
        filaInd.addView(voz, pv);
        contenido.addView(filaInd);
        campoIndicativo = ind;

        // Tarjeta con la bandera, el país y lo que ya se sabe de él
        LinearLayout tarjPais = tarjeta();
        tarjPais.setOrientation(LinearLayout.HORIZONTAL);
        tarjPais.setGravity(Gravity.CENTER_VERTICAL);
        ImageView bandera = new ImageView(this);
        bandera.setScaleType(ImageView.ScaleType.FIT_XY);
        LinearLayout.LayoutParams pb = new LinearLayout.LayoutParams(dp(54), dp(36));
        pb.rightMargin = dp(12);
        tarjPais.addView(bandera, pb);
        LinearLayout txtPais = new LinearLayout(this);
        txtPais.setOrientation(LinearLayout.VERTICAL);
        TextView pais = texto("", 16, TEXTO, true), sub = texto("Escribe o dicta el indicativo", 13, GRIS, false);
        txtPais.addView(pais);
        txtPais.addView(sub);
        tarjPais.addView(txtPais, new LinearLayout.LayoutParams(0, -2, 1));
        tarjPais.setVisibility(View.GONE);   // sale al escribir el indicativo
        tarjPais.setOnClickListener(v -> {   // al pulsarla, la página de ese indicativo en QRZ.com (en CB no)
            String i = ind.getText().toString().trim().toUpperCase(Locale.ROOT);
            if (!cb && i.length() >= 3) abrirQrz(i);
        });
        contenido.addView(tarjPais, separado(10));

        EditText nombre = campo("Nombre", false, 16), qth = campo("QTH (ciudad)", false, 16), grid = campo("Locator (si lo sabes)", false, 15);
        contenido.addView(rotulo("NOMBRE"));
        contenido.addView(nombre);
        contenido.addView(rotulo("QTH"));
        contenido.addView(qth);
        contenido.addView(grid, separado(8));

        Button verQrz = boton("Ver en QRZ.com", TARJETA, NARANJA);
        verQrz.setTextSize(14);
        verQrz.setBackground(fondo(TARJETA, NARANJA, 10));
        verQrz.setVisibility(View.GONE);
        final String[] qrzDe = {""};
        verQrz.setOnClickListener(v -> abrirQrz(qrzDe[0]));
        contenido.addView(verQrz, separado(8));

        Runnable pintarPais = () -> {
            String i = ind.getText().toString().trim();
            String[] p = Paises.de(this, i, banda);
            pais.setText(p == null ? (i.length() < 2 ? "" : "PAÍS DESCONOCIDO") : Paises.nombre(p));
            Bitmap bm = p == null ? null : Paises.bandera(this, p[0]);
            bandera.setImageBitmap(bm);
            bandera.setVisibility(bm == null ? View.GONE : View.VISIBLE);
            tarjPais.setVisibility(i.length() < 2 ? View.GONE : View.VISIBLE);
            if (i.length() < 3) { sub.setText(""); sub.setTextColor(GRIS); return; }
            String ya = db.yaTrabajado(i.toUpperCase(Locale.ROOT));
            int n = db.contar("indicativo = ?", i.toUpperCase(Locale.ROOT));
            StringBuilder s = new StringBuilder();
            if (nombre.getText().length() > 0) s.append(nombre.getText());
            if (qth.getText().length() > 0) s.append(s.length() > 0 ? " · " : "").append(qth.getText());
            s.append(s.length() > 0 ? " · " : "").append(n == 0 ? "Nuevo: no lo tienes en el LOG" : n + (n == 1 ? " contacto anterior" : " contactos anteriores") + " (" + ya + ")");
            sub.setText(s);
            sub.setTextColor(n == 0 ? VERDE : GRIS);
        };

        final Runnable[] buscarQrz = new Runnable[1];
        buscarQrz[0] = () -> {
            String i = ind.getText().toString().trim().toUpperCase(Locale.ROOT);
            if (i.length() < 3 || cb) { verQrz.setVisibility(View.GONE); return; }   // en CB nunca QRZ.com
            boolean faltan = nombre.getText().length() == 0 || qth.getText().length() == 0 || grid.getText().length() == 0;
            fondo.execute(() -> {
                String[] d = qrz.buscar(i);
                ui.post(() -> {
                    if (!i.equals(ind.getText().toString().trim().toUpperCase(Locale.ROOT))) return;   // ya ha escrito otro
                    if (d == null) {
                        verQrz.setVisibility(View.GONE);
                        if (!qrz.ultimoError.isEmpty() && faltan) Toast.makeText(this, "No se ha buscado " + i + ": " + qrz.ultimoError, Toast.LENGTH_LONG).show();
                        return;
                    }
                    qrzDe[0] = i;
                    verQrz.setText("Ver " + i + " en QRZ.com");
                    verQrz.setVisibility(View.VISIBLE);
                    if (faltan) {   // solo lo que falta: primero van los datos propios
                        if (nombre.getText().length() == 0 && !d[0].isEmpty()) nombre.setText(d[0].toUpperCase(Locale.ROOT));
                        if (qth.getText().length() == 0 && !d[1].isEmpty()) qth.setText(d[1].toUpperCase(Locale.ROOT));
                        if (grid.getText().length() == 0 && !d[2].isEmpty()) grid.setText(d[2].toUpperCase(Locale.ROOT));
                    }
                    pintarPais.run();
                });
            });
        };
        final Runnable esperaQrz = () -> buscarQrz[0].run();

        ind.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable s) {
                String i = s.toString().trim();
                ui.removeCallbacks(esperaQrz);
                verQrz.setVisibility(View.GONE);
                if (i.length() >= 3) {
                    String[] d = db.datosDe(i.toUpperCase(Locale.ROOT));   // primero los datos propios, como en el PC
                    if (d == null && cb) { String[] l = db.datosCb(i.toUpperCase(Locale.ROOT)); if (l != null) d = new String[]{l[0], l[1], null}; }   // luego la lista BANDA CIUDADANA
                    if (d != null) {
                        if (nombre.getText().length() == 0 && d[0] != null) nombre.setText(d[0]);
                        if (qth.getText().length() == 0 && d[1] != null) qth.setText(d[1]);
                        if (grid.getText().length() == 0 && d[2] != null) grid.setText(d[2]);
                    }
                    ui.postDelayed(esperaQrz, 900);   // se busca en QRZ.com cuando deja de escribir
                }
                pintarPais.run();
            }
        });

        // Frecuencia (como en el PC); al escribirla se elige sola la banda
        contenido.addView(rotulo("FRECUENCIA (MHZ)"));
        EditText frec = campo(cb ? "27.265" : "7.105", false, 20);
        frec.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        frec.setKeyListener(android.text.method.DigitsKeyListener.getInstance("0123456789.,"));
        contenido.addView(frec);

        // Banda y modo (en CB la banda es CB y solo sus modos)
        LinearLayout cajaBanda = new LinearLayout(this);
        cajaBanda.setOrientation(LinearLayout.VERTICAL);
        LinearLayout cajaModo = new LinearLayout(this);
        cajaModo.setOrientation(LinearLayout.VERTICAL);
        if (!cb) {
            contenido.addView(rotulo("BANDA"));
            contenido.addView(cajaBanda);
        }
        contenido.addView(rotulo("MODO"));
        contenido.addView(cajaModo);
        Runnable[] repintar = new Runnable[1];
        repintar[0] = () -> {
            cajaBanda.removeAllViews();
            if (!cb) cajaBanda.addView(fichas(BANDAS_HF, bandaSel, x -> { bandaSel = x; repintar[0].run(); if (onAir) enviarOnAir(); }));
            cajaModo.removeAllViews();
            cajaModo.addView(fichas(cb ? MODOS_CB : MODOS_HF, modoSel, x -> { modoSel = x; repintar[0].run(); if (onAir) enviarOnAir(); }));
        };
        repintar[0].run();
        frec.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable s) {
                double f = Frecuencia.mhz(s.toString());
                String b = Double.isNaN(f) ? null : Frecuencia.banda(f);
                if (!cb && b != null && !"CB".equals(b) && !b.equals(bandaSel)) { bandaSel = b; repintar[0].run(); }
            }
        });

        LinearLayout rst = new LinearLayout(this);
        rst.setOrientation(LinearLayout.HORIZONTAL);
        rst.setBaselineAligned(false);
        EditText rs = campo("RST enviado", true, 20), rr = campo("RST recibido", true, 20);
        rs.setText("59");
        rr.setText("59");
        LinearLayout c1 = new LinearLayout(this); c1.setOrientation(LinearLayout.VERTICAL);
        c1.addView(rotulo("RST ENVIADO")); c1.addView(rs);
        LinearLayout c2 = new LinearLayout(this); c2.setOrientation(LinearLayout.VERTICAL);
        c2.addView(rotulo("RST RECIBIDO")); c2.addView(rr);
        LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0, -2, 1); p1.rightMargin = dp(10);
        rst.addView(c1, p1);
        rst.addView(c2, new LinearLayout.LayoutParams(0, -2, 1));
        contenido.addView(rst);

        EditText coment = campo("Comentario", false, 16);
        contenido.addView(coment, separado(10));


        Button guardar = boton("Guardar contacto", NARANJA, OSCURO);
        guardar.setTextSize(18);
        guardar.setOnClickListener(v -> {
            String i = ind.getText().toString().trim().toUpperCase(Locale.ROOT);
            if (!i.matches("[A-Z0-9/]{3,15}")) { ind.setError("Indicativo no válido"); return; }
            if (operador().isEmpty()) { pedirIndicativo(false); return; }
            String ft = frec.getText().toString().trim();
            double fm = Frecuencia.mhz(ft);
            if (!ft.isEmpty() && Double.isNaN(fm)) { frec.setError("Frecuencia no válida (ejemplo: 7.105)"); return; }
            if (!ft.isEmpty()) {
                String bf = Frecuencia.banda(fm);
                if (bf == null || !bf.equals(banda)) { frec.setError("Esa frecuencia no es de la banda " + banda); return; }
            }
            Db.Qso q = new Db.Qso();
            q.indicativo = i;
            q.freq = ft.isEmpty() ? "" : Frecuencia.texto(fm);
            // Hora del momento de guardar, siempre en UTC
            q.fecha = ahoraUtc("dd/MM/yyyy");
            q.hora = ahoraUtc("HH:mm");
            q.banda = banda;
            q.modo = modoSel;
            q.rstS = rs.getText().toString().trim();
            q.rstR = rr.getText().toString().trim();
            q.nombre = nombre.getText().toString().trim().toUpperCase(Locale.ROOT);
            q.qth = qth.getText().toString().trim().toUpperCase(Locale.ROOT);
            q.grid = grid.getText().toString().trim().toUpperCase(Locale.ROOT);
            q.comentario = coment.getText().toString().trim().toUpperCase(Locale.ROOT);
            q.operador = operador();
            if (nomAct != null) { q.actividadNumeral = act; q.actividad = nomAct; }
            String uuid = db.guardar(q);
            String op = operador();
            hiloServicios.execute(() -> {
                // Primero a los servicios online (con las cuentas del PC); luego a la cola del PC diciendo a cuáles ya ha ido
                String[] subida = servicios.subir(q, prefs.getString("miLocator", "").isEmpty() ? prefs.getString("gridCuenta", "") : prefs.getString("miLocator", ""));
                nube.encolarQso(q, uuid, op, subida[0]);
                ui.post(() -> {
                    if (!subida[1].isEmpty()) Toast.makeText(this, "No se ha podido subir " + q.indicativo + " a: " + subida[1] + ". Lo subirá el PC.", Toast.LENGTH_LONG).show();
                    sincronizar(false);
                });
            });
            prefs.edit().putString("banda", bandaSel).putString("modo", modoSel).apply();
            Toast.makeText(this, "Guardado: " + i + " · " + q.hora + " UTC", Toast.LENGTH_SHORT).show();
            mostrar("CONTACTO");   // formulario limpio para el siguiente
        });
        contenido.addView(guardar, separado(18));
        // El teclado no sale solo al abrir: sale al tocar el indicativo
        contenido.setFocusableInTouchMode(true);
        contenido.requestFocus();
    }

    // ------------------------------------------------------------------ dictar el indicativo por voz

    private void dictar() {
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-ES");
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5);
        i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Di el indicativo en fonético: «Eco Alfa Cuatro…»");
        try {
            startActivityForResult(i, PEDIR_VOZ);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Este móvil no tiene reconocimiento de voz (instala o activa «Google» o «Dictado por voz»)", Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void onActivityResult(int pedido, int resultado, Intent datos) {
        super.onActivityResult(pedido, resultado, datos);
        if (pedido != PEDIR_VOZ || resultado != RESULT_OK || datos == null) return;
        ArrayList<String> oidos = datos.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
        String mejor = null;
        if (oidos != null)
            for (String o : oidos) {
                String c = Voz.aIndicativo(o);
                if (c.matches("[A-Z0-9/]{3,15}") && (mejor == null || (Paises.esIndicativoRadioaficionado(c) && !Paises.esIndicativoRadioaficionado(mejor)))) mejor = c;
            }
        if (mejor == null) {
            Toast.makeText(this, "No lo he entendido" + (oidos != null && !oidos.isEmpty() ? ": «" + oidos.get(0) + "»" : "") + ". Prueba otra vez despacio.", Toast.LENGTH_LONG).show();
            return;
        }
        if (campoIndicativo != null && "CONTACTO".equals(pantalla)) {
            campoIndicativo.setText(mejor);
            campoIndicativo.setSelection(mejor.length());
        }
    }

    // ------------------------------------------------------------------ ON AIR (Cluster de Bitácora 26, igual que el PC)

    private String indicativoOnAir() {
        String cb = prefs.getString("indCb", "");
        return "CB".equals(tipoSel) && !cb.isEmpty() ? cb : operador();
    }

    private void cambiarOnAir() {
        if (!nube.conectada()) {
            Toast.makeText(this, "Para salir en el Cluster, conecta antes tu cuenta (Más → Sincronización)", Toast.LENGTH_LONG).show();
            return;
        }
        onAir = !onAir;
        ui.removeCallbacks(repetirOnAir);
        if (onAir) {
            Toast.makeText(this, "ON AIR: sales en el Cluster de Bitácora 26 como " + indicativoOnAir(), Toast.LENGTH_SHORT).show();
            enviarOnAir();
        } else {
            String c = cuentaOnAir;
            cuentaOnAir = "";
            if (!c.isEmpty()) hiloCluster.execute(() -> nube.offAir(c));
        }
        mostrar(pantalla);
    }

    /** Se repite cada minuto (si no, el Cluster lo quita a los 3 minutos). */
    private final Runnable repetirOnAir = new Runnable() {
        @Override public void run() {
            if (!onAir) return;
            enviarOnAir();
        }
    };

    private void enviarOnAir() {
        ui.removeCallbacks(repetirOnAir);
        String banda = "CB".equals(tipoSel) ? "CB" : bandaSel, modo = modoSel, op = indicativoOnAir();
        String[] p = Paises.de(this, op, banda);
        String cuenta = nube.cuentaPara(banda), antes = cuentaOnAir;
        cuentaOnAir = cuenta;
        hiloCluster.execute(() -> {
            if (!antes.isEmpty() && !antes.equals(cuenta)) nube.offAir(antes);   // de HF a CB: la otra cuenta deja de estar en el aire
            String e = nube.onAir(cuenta, op, banda, modo, p == null ? "" : p[0]);
            if (e != null) ui.post(() -> { if (onAir) Toast.makeText(this, "ON AIR: " + e + ". Se seguirá intentando.", Toast.LENGTH_LONG).show(); });
        });
        ui.postDelayed(repetirOnAir, 60_000);
    }

    // ------------------------------------------------------------------ MI LOG: mapa fijo arriba y la lista debajo

    private MapView mapa;
    private final Map<String, Marker> marcas = new HashMap<>();
    private final Map<String, double[]> posiciones = new HashMap<>();
    private final Map<String, View> filasLog = new HashMap<>();
    private final Map<String, Db.Qso> qsosLog = new HashMap<>();

    /** Mi locator: el de la ficha de la cuenta o el que se ponga en Más. */
    private double[] miPosicion() {
        String g = prefs.getString("miLocator", "");
        if (g.isEmpty()) g = prefs.getString("gridCuenta", "");
        return Geo.grid(g);
    }

    private void pantallaLog() {
        LinearLayout todo = new LinearLayout(this);
        todo.setOrientation(LinearLayout.VERTICAL);
        todo.setPadding(dp(12), dp(10), dp(12), 0);
        marco.addView(todo, new FrameLayout.LayoutParams(-1, -1));

        // Fila de arriba: Filtros, resumen, leyenda y el botón ⋮
        LinearLayout arriba = new LinearLayout(this);
        arriba.setOrientation(LinearLayout.HORIZONTAL);
        arriba.setBaselineAligned(false);
        arriba.setGravity(Gravity.CENTER_VERTICAL);
        Button bFiltros = ficha(filtrosAbiertos ? "Ocultar filtros" : "Filtros", false);
        if (filtrosAbiertos) bFiltros.setBackground(fondo(TARJETA, NARANJA, 10));
        bFiltros.setOnClickListener(v -> { filtrosAbiertos = !filtrosAbiertos; mostrar("LOG"); });
        arriba.addView(bFiltros, new LinearLayout.LayoutParams(-2, dp(44)));
        String per = "HOY".equals(filtroPeriodo) ? "Hoy" : "ACT".equals(filtroPeriodo) ? "Esta actividad" : "Todo";
        TextView resumen = texto("  " + filtroBanda + " · " + per + (buscaLog.isEmpty() ? "" : " · «" + buscaLog + "»"), 12, GRIS, false);
        resumen.setSingleLine(true);
        resumen.setEllipsize(android.text.TextUtils.TruncateAt.END);
        arriba.addView(resumen, new LinearLayout.LayoutParams(0, -2, 1));
        TextView leyenda = texto("ámbar = confirmado", 11, NARANJA, false);
        arriba.addView(leyenda);
        TextView menu = texto("  ⋮  ", 22, TEXTO, true);
        menu.setOnClickListener(v -> menuLog());
        arriba.addView(menu);
        todo.addView(arriba);

        if (filtrosAbiertos) {
            LinearLayout panel = tarjeta();
            EditText busca = campo("Buscar indicativo, nombre o QTH", false, 15);
            busca.setText(buscaLog);
            panel.addView(busca);
            LinearLayout fb = new LinearLayout(this);
            fb.setOrientation(LinearLayout.HORIZONTAL);
            fb.setBaselineAligned(false);
            for (String t : new String[]{"TODOS", "HF", "CB"}) {
                Button b = ficha(t, t.equals(filtroBanda));
                b.setOnClickListener(v -> { filtroBanda = t; mostrar("LOG"); });
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(42)); p.rightMargin = dp(6);
                fb.addView(b, p);
            }
            panel.addView(fb, separado(8));
            LinearLayout fp = new LinearLayout(this);
            fp.setOrientation(LinearLayout.HORIZONTAL);
            fp.setBaselineAligned(false);
            String[][] ps = {{"HOY", "Hoy"}, {"ACT", "Esta actividad"}, {"TODO", "Todo"}};
            for (String[] t : ps) {
                Button b = ficha(t[1], t[0].equals(filtroPeriodo));
                b.setOnClickListener(v -> { filtroPeriodo = t[0]; mostrar("LOG"); });
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(42)); p.rightMargin = dp(6);
                fp.addView(b, p);
            }
            panel.addView(fp, separado(8));
            busca.setOnEditorActionListener((v, a, e) -> { buscaLog = busca.getText().toString().trim(); mostrar("LOG"); return true; });
            Button aplicar = boton("Buscar", NARANJA, OSCURO);
            aplicar.setTextSize(14);
            aplicar.setOnClickListener(v -> { buscaLog = busca.getText().toString().trim(); mostrar("LOG"); });
            panel.addView(aplicar, separado(8));
            todo.addView(panel, separado(8));
        }

        // El mapa: siempre visible, fijo arriba
        mapa = new MapView(this);
        mapa.setTileSource(TileSourceFactory.MAPNIK);
        mapa.setMultiTouchControls(true);
        mapa.getZoomController().setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER);
        // El mismo mapa que el PC: OpenStreetMap con sus colores de siempre, mar azul mientras carga, y la noche oscurecida
        mapa.getOverlayManager().getTilesOverlay().setLoadingBackgroundColor(Color.rgb(28, 74, 128));
        mapa.getOverlayManager().getTilesOverlay().setLoadingLineColor(Color.rgb(28, 74, 128));
        mapa.getOverlays().add(new CapaNoche());
        mapa.setTilesScaledToDpi(true);
        mapa.getController().setZoom(4.0);
        double[] casa = miPosicion();
        mapa.getController().setCenter(casa != null ? new GeoPoint(casa[0], casa[1]) : new GeoPoint(40.4, -3.7));
        LinearLayout.LayoutParams pm = new LinearLayout.LayoutParams(-1, dp(filtrosAbiertos ? 200 : 260));
        pm.topMargin = dp(8);
        todo.addView(mapa, pm);
        marcas.clear();
        if (casa != null) {
            Marker m = new Marker(mapa);
            m.setPosition(new GeoPoint(casa[0], casa[1]));
            m.setIcon(punto(VERDE, 14, true));
            m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER);
            m.setTitle("Mi QTH");
            mapa.getOverlays().add(m);
        }

        TextView ayuda = texto("Toca un contacto para verlo en el mapa · mantén pulsado para más opciones", 11, GRIS, false);
        ayuda.setPadding(0, dp(6), 0, dp(4));
        todo.addView(ayuda);

        // La lista: lo único que se mueve
        ScrollView sv = new ScrollView(this);
        LinearLayout lista = new LinearLayout(this);
        lista.setOrientation(LinearLayout.VERTICAL);
        lista.setPadding(0, 0, 0, dp(12));
        sv.addView(lista);
        todo.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));

        int act = prefs.getInt("actividad", 0);
        List<Db.Qso> qs = db.buscarLog(filtroBanda, filtroPeriodo, buscaLog, act, ahoraUtc("dd/MM/yyyy"), 300);
        if (qs.isEmpty()) {
            String porque = "HOY".equals(filtroPeriodo) ? "No hay contactos de hoy (UTC). Pulsa Filtros → Todo para ver los demás."
                    : "ACT".equals(filtroPeriodo) && act == 0 ? "No hay actividad en uso (Más → Mis actividades)." : "No hay contactos con estos filtros.";
            lista.addView(texto(porque, 14, GRIS, false));
        }
        Map<String, View> filas = filasLog;
        filasLog.clear();
        qsosLog.clear();
        for (Db.Qso q : qs) {
            LinearLayout fila = new LinearLayout(this);
            fila.setOrientation(LinearLayout.HORIZONTAL);
        fila.setBaselineAligned(false);
            fila.setGravity(Gravity.CENTER_VERTICAL);
            fila.setPadding(dp(12), dp(8), dp(12), dp(8));
            boolean elegido = q.uuid != null && q.uuid.equals(qsoElegido);
            fila.setBackground(fondo(elegido ? Color.rgb(19, 36, 58) : TARJETA, elegido ? AZUL : BORDE, 10));
            LinearLayout izq = new LinearLayout(this);
            izq.setOrientation(LinearLayout.VERTICAL);
            izq.addView(texto(q.indicativo, 15, q.confirmado() ? NARANJA : TEXTO, true));
            String fv = Frecuencia.adif(q.freq);
            StringBuilder det = new StringBuilder(q.banda + (fv.isEmpty() ? "" : " · " + fv) + " · " + q.modo + " · " + q.fecha.substring(0, Math.min(5, q.fecha.length())) + " "
                    + horaParaVer(q.fecha, q.hora));
            if (q.nombre != null && !q.nombre.isEmpty()) det.append(" · ").append(q.nombre);
            if (q.qth != null && !q.qth.isEmpty()) det.append(" · ").append(q.qth);
            String[] p = Paises.de(this, q.indicativo, q.banda);
            if (p != null) det.append(" · ").append(Paises.nombre(p));
            TextView td = texto(det.toString(), 12, GRIS, false);
            izq.addView(td);
            fila.addView(izq, new LinearLayout.LayoutParams(0, -2, 1));
            TextView km = texto("", 12, GRIS, true);
            km.setTag("km");
            fila.addView(km);
            fila.setOnClickListener(v -> elegirEnMapa(q, true));
            fila.setOnLongClickListener(v -> { opcionesQso(q); return true; });
            LinearLayout.LayoutParams pf = new LinearLayout.LayoutParams(-1, -2);
            pf.bottomMargin = dp(6);
            lista.addView(fila, pf);
            if (q.uuid != null) { filas.put(q.uuid, fila); qsosLog.put(q.uuid, q); }
        }
        situarEnMapa(qs, filas, casa);
    }

    /** Un punto redondo para el mapa. */
    private BitmapDrawable punto(int color, int tamDp, boolean cuadrado) {
        int t = dp(tamDp);
        Bitmap b = Bitmap.createBitmap(t, t, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(b);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.rgb(12, 20, 32));
        if (cuadrado) c.drawRect(0, 0, t, t, p); else c.drawCircle(t / 2f, t / 2f, t / 2f, p);
        p.setColor(color);
        int borde = dp(2);
        if (cuadrado) c.drawRect(borde, borde, t - borde, t - borde, p); else c.drawCircle(t / 2f, t / 2f, t / 2f - borde, p);
        return new BitmapDrawable(getResources(), b);
    }

    /** Pone en el mapa los contactos de la lista: con su locator o, si no, con su QTH (buscado una sola vez). */
    private void situarEnMapa(List<Db.Qso> qs, Map<String, View> filas, double[] casa) {
        MapView este = mapa;
        hiloMapa.execute(() -> {
            int buscados = 0;
            for (Db.Qso q : qs) {
                if (mapa != este || q.uuid == null) return;   // ya se ha cambiado de pantalla
                double[] pos = posiciones.get(q.uuid);
                if (pos == null) {
                    pos = Geo.grid(q.grid);
                    if (pos == null && q.qth != null && !q.qth.isEmpty()) {
                        String[] p = Paises.de(this, q.indicativo, q.banda);
                        String iso = p == null ? null : p[0];
                        double[] g = Geo.guardado(db.getReadableDatabase(), q.qth, iso);
                        if (g == null && hayRed && buscados < 25) { buscados++; g = Geo.buscar(db.getWritableDatabase(), q.qth, iso); }
                        pos = g == Geo.NO_ENCONTRADO ? null : g;
                    }
                    if (pos != null) posiciones.put(q.uuid, pos);
                }
                if (pos == null) continue;
                double[] fp = pos;
                ui.post(() -> {
                    if (mapa != este) return;
                    Marker m = new Marker(este);
                    m.setPosition(new GeoPoint(fp[0], fp[1]));
                    m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER);
                    m.setTitle(q.indicativo);
                    if (casa != null) m.setSnippet(String.format(Locale.ROOT, "%,d km", Geo.km(casa, fp)).replace(',', ' '));   // debajo del indicativo
                    String[] pq = Paises.de(this, q.indicativo, q.banda);
                    Bitmap bq = pq == null ? null : Paises.bandera(this, pq[0]);
                    if (bq != null) m.setImage(new BitmapDrawable(getResources(), Bitmap.createScaledBitmap(bq, dp(36), dp(24), true)));   // bandera en el bocadillo
                    boolean el = q.uuid.equals(qsoElegido);
                    m.setIcon(punto(el ? AZUL : (q.confirmado() ? NARANJA : GRIS), el ? 18 : 11, false));
                    m.setOnMarkerClickListener((mk, mv) -> { elegirEnMapa(q, false); return true; });
                    este.getOverlays().add(m);
                    marcas.put(q.uuid, m);
                    View f = filas.get(q.uuid);
                    if (f != null && casa != null) {
                        TextView km = f.findViewWithTag("km");
                        if (km != null) km.setText(String.format(Locale.ROOT, "%,d km", Geo.km(casa, fp)).replace(',', ' '));
                    }
                    if (el) este.getController().animateTo(m.getPosition());
                    este.invalidate();
                });
            }
        });
    }

    private void elegirEnMapa(Db.Qso q, boolean desdeLista) {
        qsoElegido = q.uuid;
        if (mapa == null) return;
        for (Map.Entry<String, Marker> e : marcas.entrySet()) {
            boolean el = e.getKey().equals(q.uuid);
            Db.Qso otro = qsosLog.get(e.getKey());
            e.getValue().setIcon(punto(el ? AZUL : (otro != null && otro.confirmado() ? NARANJA : GRIS), el ? 18 : 11, false));
        }
        Marker m = marcas.get(q.uuid);
        if (m != null) {
            m.setIcon(punto(AZUL, 18, false));
            mapa.getOverlays().remove(m);
            mapa.getOverlays().add(m);   // encima de los demás
            mapa.getController().animateTo(m.getPosition());
            m.showInfoWindow();
        } else if (desdeLista) {
            Toast.makeText(this, q.indicativo + ": no tiene locator ni QTH que se encuentre en el mapa", Toast.LENGTH_SHORT).show();
        }
        mapa.invalidate();
        // Marcar la fila elegida (sin mover el mapa ni la lista)
        for (Map.Entry<String, View> e : filasLog.entrySet()) {
            boolean el = e.getKey().equals(q.uuid);
            e.getValue().setBackground(fondo(el ? Color.rgb(19, 36, 58) : TARJETA, el ? AZUL : BORDE, 10));
        }
    }


    private void opcionesQso(Db.Qso q) {
        boolean cb = "CB".equals(q.banda);
        String[] ops = cb ? new String[]{"Borrar contacto"} : new String[]{"Ver " + q.indicativo + " en QRZ.com", "Borrar contacto"};
        new AlertDialog.Builder(this).setTitle(q.indicativo + " · " + q.fecha + " " + q.hora + " UTC").setItems(ops, (dd, w) -> {
            if (!cb && w == 0) { abrirQrz(q.indicativo); return; }
            new AlertDialog.Builder(this)
                    .setTitle("Borrar contacto")
                    .setMessage("¿Borrar el contacto con " + q.indicativo + " (" + q.fecha + " " + q.hora + " UTC)?"
                            + (nube.conectada() ? "\n\nTambién se borrará en tu PC." : ""))
                    .setPositiveButton("Borrar", (d, ww) -> {
                        db.borrar(q.id);
                        nube.encolarQso(null, q.uuid, operador());
                        sincronizar(false);
                        mostrar("LOG");
                    })
                    .setNegativeButton("Cancelar", null)
                    .show();
        }).show();
    }

    private void menuLog() {
        String[] ops = {"Exportar ADI (todo el LOG)", "Ver confirmaciones"};
        new AlertDialog.Builder(this).setItems(ops, (d, w) -> {
            if (w == 0) exportarAdi();
            else mostrar("CONFIRMACIONES");
        }).show();
    }

    private void pantallaConfirmaciones() {
        contenido.addView(titulo("Confirmaciones"));
        int[] r = db.resumenConfirmaciones();
        LinearLayout t = tarjeta();
        t.addView(texto(r[0] + " contactos confirmados", 18, NARANJA, true));
        t.addView(texto("LoTW " + r[1] + " · eQSL " + r[2] + " · QRZ.com " + r[3] + " · Bitácora 26 " + r[4], 14, GRIS, false));
        contenido.addView(t, separado(8));
        TextView n = texto("No hay que bajarlas desde aquí: las baja el PC y llegan al móvil al sincronizar, igual que al portátil. "
                + "En Mi LOG, el indicativo en ámbar es un contacto confirmado.", 13, GRIS, false);
        n.setPadding(0, dp(12), 0, 0);
        contenido.addView(n);
        contenido.addView(rotulo("ÚLTIMOS CONFIRMADOS"));
        int vistos = 0;
        for (Db.Qso q : db.buscarLog("TODOS", "TODO", "", 0, "", 2000)) {
            if (!q.confirmado()) continue;
            LinearLayout f = tarjeta();
            f.addView(texto(q.indicativo, 15, NARANJA, true));
            f.addView(texto(q.banda + " · " + q.modo + " · " + q.fecha + " · " + textoConf(q), 12, GRIS, false));
            contenido.addView(f, separado(6));
            if (++vistos >= 30) break;
        }
        if (vistos == 0) contenido.addView(texto("Todavía no ha llegado ninguna confirmación del PC.", 14, GRIS, false));
    }

    /** Con quién está confirmado, como la columna «Confirmación» del PC (versión corta). */
    static String textoConf(Db.Qso q) {
        List<String> s = new ArrayList<>();
        if ((q.qsl & 8) != 0) s.add("LoTW");
        if ((q.qsl & 4) != 0) s.add("eQSL");
        if ((q.qsl & 16) != 0) s.add("QRZ");
        if ((q.qsl & 34) != 0 || (q.conf != null && !q.conf.isEmpty())) s.add("Bitácora 26");
        return String.join(" · ", s);
    }

    // ------------------------------------------------------------------ EN EL AIRE y RADIOCLUB (siguientes tandas)

    private void pantallaAire() {
        contenido.addView(titulo("En el aire"));
        LinearLayout t = tarjeta();
        t.addView(texto(onAir ? "ON AIR: estás en el Cluster de Bitácora 26 como " + indicativoOnAir() : "No estás ON AIR", 16, onAir ? ROJO : TEXTO, true));
        t.addView(texto("El botón ON AIR está en la pestaña Contacto, al lado de HF y CB.", 13, GRIS, false));
        contenido.addView(t, separado(8));
        TextView n = texto("En las siguientes versiones de la app llegan aquí: la lista del Cluster (Bitácora 26, DX Fun y CB), "
                + "tu emisora por cable USB, FT8 y FT4, y el mapa de propagación.", 13, GRIS, false);
        n.setPadding(0, dp(14), 0, 0);
        contenido.addView(n);
    }

    private void pantallaRadioclub() {
        contenido.addView(titulo("Radioclub"));
        TextView n = texto("La gestión del radioclub (socios, papeles, cuotas, actividades, LOG Radioclub y lista BANDA CIUDADANA) "
                + "llega en una de las siguientes versiones de la app. De momento se hace desde el PC.", 14, GRIS, false);
        contenido.addView(n);
    }

    // ------------------------------------------------------------------ MÁS

    private void opcionMas(String titulo, String sub, Runnable alPulsar) {
        LinearLayout t = tarjeta();
        t.addView(texto(titulo, 16, TEXTO, true));
        if (sub != null && !sub.isEmpty()) t.addView(texto(sub, 12, GRIS, false));
        t.setOnClickListener(v -> alPulsar.run());
        contenido.addView(t, separado(8));
    }

    private void pantallaMas() {
        contenido.addView(titulo("Más"));
        contenido.addView(rotulo("SINCRONIZACIÓN CON EL PC (WIFI DE CASA)"));
        int pend = db.numPendientes();
        if (wifi.emparejado()) {
            opcionMas("Sincronizar ahora con el PC", (estadoSync.isEmpty() ? "Por el WiFi de casa, sin servidor" : estadoSync) + (pend > 0 ? " · " + pend + " sin enviar" : ""), () -> sincronizar(true));
            java.util.Iterator<String> it = wifi.pcs().keys();
            while (it.hasNext()) { String eq = it.next(); opcionMas("Emparejado con " + eq, "Pulsa para olvidar este PC", () -> olvidarPc(eq)); }
            opcionMas("Emparejar con otro PC, móvil o tablet", "Por ejemplo, el portátil del campo o tu tablet", this::emparejarWifi);
        } else {
            opcionMas("Emparejar con el PC, móvil o tablet por WiFi", "Una sola vez, con el código que sale en el otro" + (pend > 0 ? " · " + pend + " sin enviar" : ""), this::emparejarWifi);
        }
        contenido.addView(rotulo("OTRO MÓVIL O TABLET CON ESTE (SIN PC)"));
        opcionMas("Dejar que se empareje otro móvil o tablet", "Sale un código: escríbelo en el otro aparato", this::recibirPar);
        java.util.Iterator<String> itp = central.pares().keys();
        while (itp.hasNext()) {
            String id = itp.next();
            String nom = central.pares().optJSONObject(id).optString("nombre", id);
            opcionMas("Se sincroniza con este: " + nom, "Pulsa para dejar de sincronizar con él", () -> new AlertDialog.Builder(this).setTitle("Quitar " + nom)
                    .setMessage(nom + " dejará de sincronizar con este aparato. Sus contactos se quedan donde están.")
                    .setPositiveButton("Quitar", (d, w) -> { central.quitar(id); mostrar("MAS"); }).setNegativeButton("Cancelar", null).show());
        }
        List<String> act0 = servicios.activos();
        opcionMas("Servicios online", act0.isEmpty() ? "Llegan del PC al sincronizar (Mi Estación → Servicios online)"
                : "Cada contacto sube solo a: " + String.join(", ", act0) + (servicios.delPc() ? ". LoTW lo firma el PC." : "."), () -> mostrar("SERVICIOS"));
        int ncb = db.tamListaCb();
        if (ncb > 0) opcionMas("Lista BANDA CIUDADANA: " + ncb + " indicativos", "Llega del PC: en CB pone solos el nombre y el QTH", () -> { });
        opcionMas("Confirmaciones", "LoTW, eQSL, QRZ.com y Bitácora 26 (llegan del PC)", () -> mostrar("CONFIRMACIONES"));
        contenido.addView(rotulo("CLUSTER (ON AIR)"));
        if (nube.conectada()) opcionMas("Cuenta de Bitácora 26: " + nube.cuenta(), "Para salir en el Cluster con ON AIR · pulsa para desconectar", this::desconectarCuenta);
        else opcionMas("Conectar mi cuenta de Bitácora 26", "Solo hace falta para salir en el Cluster con ON AIR", this::conectarCuenta);

        contenido.addView(rotulo("MI LOG"));
        int act = prefs.getInt("actividad", 0);
        String nomAct = act > 0 ? db.nombreActividad(act) : null;
        opcionMas("Mis actividades", nomAct == null ? "Apuntando en el LOG principal" : "En uso: " + nomAct, () -> mostrar("ACTIVIDADES"));
        opcionMas("Exportar ADI (todo el LOG)", "Compartir por WhatsApp, correo o Drive", this::exportarAdi);

        contenido.addView(rotulo("AJUSTES"));
        opcionMas("Mi indicativo: " + (operador().isEmpty() ? "sin poner" : operador()), "Va como operador en cada contacto", () -> pedirIndicativo(false));
        String loc = prefs.getString("miLocator", "");
        String locCuenta = prefs.getString("gridCuenta", "");
        opcionMas("Mi locator: " + (!loc.isEmpty() ? loc : !locCuenta.isEmpty() ? locCuenta + " (de tu cuenta)" : "sin poner"),
                "Tu QTH en el mapa y las distancias", this::pedirLocator);
        opcionMas(prefs.getBoolean("verLocal", false) ? "Horas en hora local" : "Horas en UTC",
                "Pulsa para cambiar. Se guardan siempre en UTC.", () -> { prefs.edit().putBoolean("verLocal", !prefs.getBoolean("verLocal", false)).apply(); mostrar("MAS"); });
        opcionMas("Buscar actualización", "Versión " + VERSION + ". Se mira sola al abrir la app.", () -> mirarActualizacion(true));
        opcionMas("Acerca de Bitácora 26 móvil " + VERSION, "bitacora26.es · EA4IXR", () ->
                new AlertDialog.Builder(this).setTitle("Bitácora 26 móvil " + VERSION)
                        .setMessage("Acompañante de Bitácora 26 para PC.\n\nLa hora se guarda siempre en UTC.\n\nMapa: © colaboradores de OpenStreetMap.\n\nbitacora26.es · EA4IXR")
                        .setPositiveButton("Vale", null)
                        .setNeutralButton("Abrir la web", (x, y) -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://bitacora26.es"))))
                        .show());
    }

    /** ¿Hay versión nueva en bitacora26.es? Al abrir, como mucho cada 6 horas; desde Más, siempre. */
    private void mirarActualizacion(boolean aMano) {
        if (!aMano && System.currentTimeMillis() - prefs.getLong("mirarActualizacion", 0) < 6 * 3600_000L) return;
        if (!hayRed) { if (aMano) Toast.makeText(this, "Sin conexión", Toast.LENGTH_SHORT).show(); return; }
        prefs.edit().putLong("mirarActualizacion", System.currentTimeMillis()).apply();
        fondo.execute(() -> {
            String v = Actualizar.hayNueva();
            ui.post(() -> {
                if (v == null) { if (aMano) Toast.makeText(this, "Ya tienes la última versión (" + VERSION + ")", Toast.LENGTH_SHORT).show(); return; }
                new AlertDialog.Builder(this).setTitle("Versión nueva: " + v)
                        .setMessage("Tienes la " + VERSION + ". ¿Actualizar ahora? Tus contactos y ajustes se conservan.")
                        .setPositiveButton("Actualizar", (d, w) -> {
                            Toast.makeText(this, "Bajando la versión " + v + "…", Toast.LENGTH_SHORT).show();
                            fondo.execute(() -> {
                                java.io.File apk = Actualizar.bajar(this);
                                ui.post(() -> {
                                    if (apk == null) Toast.makeText(this, "No se ha podido bajar. Inténtalo luego.", Toast.LENGTH_LONG).show();
                                    else Actualizar.instalar(this, apk);
                                });
                            });
                        })
                        .setNegativeButton("Luego", null).show();
            });
        });
    }

    /** Emparejar con el PC: se busca en la red y se escribe el código que enseña el PC. */
    private void emparejarWifi() {
        if (!hayRed) { Toast.makeText(this, "Conéctate al WiFi de casa (el mismo que el PC)", Toast.LENGTH_LONG).show(); return; }
        Toast.makeText(this, "Buscando el PC en la red…", Toast.LENGTH_SHORT).show();
        fondo.execute(() -> {
            List<String> vistos = Wifi.buscar();
            String yo = central.direccion();
            vistos.removeIf(v -> v.startsWith(yo + "|"));   // este mismo aparato no
            ui.post(() -> {
                EditText ip = campo("Dirección del PC (192.168.1.20)", false, 16);
                ip.setFilters(new InputFilter[0]);
                ip.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
                if (!vistos.isEmpty()) ip.setText(vistos.get(0).substring(0, vistos.get(0).indexOf('|')));
                EditText cod = campo("Código del PC (ABCD-EFGH)", false, 20);
                TextView nota = texto((vistos.isEmpty()
                        ? "No lo he encontrado solo. Escribe la dirección que sale en el otro (en la ventana del código).\n\n"
                        : "Encontrado: " + vistos.get(0).substring(vistos.get(0).indexOf('|') + 1) + ".\n\n")
                        + "En el PC: Sincronizar mis ordenadores → Móvil por WiFi. En otro móvil o tablet: Más → Dejar que se empareje otro móvil o tablet. Escribe aquí el código que sale.", 12, Color.GRAY, false);
                new AlertDialog.Builder(this).setTitle("Emparejar con el PC").setView(caja(nota, ip, cod))
                        .setPositiveButton("Emparejar", (d, w) -> {
                            String dir = ip.getText().toString().trim(), c = cod.getText().toString().trim();
                            if (dir.isEmpty() || c.isEmpty()) return;
                            Toast.makeText(this, "Emparejando…", Toast.LENGTH_SHORT).show();
                            fondo.execute(() -> {
                                try {
                                    String eq = wifi.emparejar(dir, c);
                                    ui.post(() -> {
                                        Toast.makeText(this, "Emparejado con " + eq + ". Trayendo tu LOG…", Toast.LENGTH_LONG).show();
                                        sincronizar(true);
                                        mostrar("MAS");
                                    });
                                } catch (Exception e) {
                                    ui.post(() -> Toast.makeText(this, "No se ha podido emparejar: " + e.getMessage(), Toast.LENGTH_LONG).show());
                                }
                            });
                        })
                        .setNegativeButton("Cancelar", null).show();
            });
        });
    }

    /**
     * Servicios online. Emparejado con un PC: las cuentas son las del PC (se ven y se prueban aquí; se cambian en el PC).
     * Sin PC: se ponen aquí, y cada una se puede probar.
     */
    private void pantallaServicios() {
        contenido.addView(titulo("Servicios online"));
        boolean pc = servicios.delPc();
        org.json.JSONObject d = servicios.datos();
        TextView nota = texto(pc ? "Son las mismas cuentas que en el aparato con el que estás emparejado (PC o tablet). Si cambias algo aquí, se cambia también allí al sincronizar. Cada contacto se sube solo a los que tengan «SÍ». LoTW lo firma y lo sube el PC."
                : "Pon aquí tus cuentas. Cada contacto que apuntes se subirá solo a los que marques. En CB no se sube nada. LoTW necesita el PC (TQSL).", 13, GRIS, false);
        contenido.addView(nota);
        // {título, clave de «sube solo», {etiqueta, clave, tipo (T texto, P contraseña)}...}
        Object[][] lista = {
                {"QRZ.com: buscar indicativos", null, new String[][]{{"Usuario", "BUSCAR_QRZ_USER", "T"}, {"Contraseña", "BUSCAR_QRZ_PWD", "P"}}},
                {"QRZ.com: subir contactos", "QRZ_SUBIR_AUTO", new String[][]{{"API Key del logbook", "QRZ_API_KEY", "P"}, {"Indicativo forzado (opcional)", "QRZ_FORZAR_INDICATIVO", "T"}}},
                {"eQSL", "EQSL_SUBIR_AUTO", new String[][]{{"Usuario", "EQSL_USER", "T"}, {"Contraseña", "EQSL_PWD", "P"}, {"QTH Nickname (opcional)", "EQSL_QTH_NICK", "T"}}},
                {"Club Log", "CLUBLOG_SUBIR_AUTO", new String[][]{{"E-mail", "CLUBLOG_EMAIL", "T"}, {"Contraseña de aplicación", "CLUBLOG_PWD", "P"}, {"Indicativo", "CLUBLOG_CALL", "T"}}},
                {"HRDLog", "HRDLOG_SUBIR_AUTO", new String[][]{{"Indicativo", "HRDLOG_USER", "T"}, {"Código de subida", "HRDLOG_CODE", "P"}}},
                {"HamQTH", "HAMQTH_SUBIR_AUTO", new String[][]{{"Usuario", "HAMQTH_USER", "T"}, {"Contraseña", "HAMQTH_PWD", "P"}, {"Indicativo", "HAMQTH_CALL", "T"}}}};
        Map<String, EditText> campos = new HashMap<>();
        Map<String, boolean[]> marcas = new HashMap<>();
        for (Object[] sv : lista) {
            LinearLayout t = tarjeta();
            t.addView(texto((String) sv[0], 16, NARANJA, true));
            for (String[] c : (String[][]) sv[2]) {
                t.addView(rotulo(c[0].toUpperCase(Locale.ROOT)));
                String v = d.optString(c[1], "");
                {
                    EditText e = campo(c[0], false, 15);
                    e.setFilters(new InputFilter[0]);   // las contraseñas pueden llevar minúsculas
                    e.setInputType(InputType.TYPE_CLASS_TEXT | ("P".equals(c[2]) ? InputType.TYPE_TEXT_VARIATION_PASSWORD : InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
                    e.setText(v);
                    t.addView(e);
                    campos.put(c[1], e);
                }
            }
            if (sv[1] != null) {
                String clave = (String) sv[1];
                boolean[] on = {"1".equals(d.optString(clave, ""))};
                marcas.put(clave, on);
                Button b = ficha(on[0] ? "Sube cada contacto: SÍ" : "Sube cada contacto: NO", on[0]);
                b.setOnClickListener(v -> { on[0] = !on[0]; b.setText(on[0] ? "Sube cada contacto: SÍ" : "Sube cada contacto: NO");
                    b.setBackground(on[0] ? fondo(NARANJA, 0, 10) : fondo(TARJETA, BORDE, 10)); b.setTextColor(on[0] ? OSCURO : TEXTO); });
                t.addView(b, separado(8));
            }
            String titulo = (String) sv[0];
            Runnable prueba = titulo.startsWith("QRZ.com: buscar") ? () -> probar("QRZ.com (buscar)", () -> qrz.configurado() ? qrz.probar() : "faltan el usuario o la contraseña")
                    : titulo.startsWith("QRZ.com: subir") ? () -> probar("QRZ.com (subir)", servicios::probarQrzApi)
                    : titulo.equals("eQSL") ? () -> probar("eQSL", servicios::probarEqsl)
                    : titulo.equals("HamQTH") ? () -> probar("HamQTH", servicios::probarHamQth) : null;
            if (prueba != null) {
                Button bp = ficha("Probar", false);
                bp.setOnClickListener(v -> {
                    guardarServicios(campos, marcas, false);   // se prueba lo que está escrito
                    prueba.run();
                });
                t.addView(bp, separado(6));
            } else {
                t.addView(texto("Se comprueba al subir el primer contacto (si falla, sale un aviso).", 12, GRIS, false));
            }
            contenido.addView(t, separado(10));
        }
        Button g = boton("Guardar", NARANJA, OSCURO);
        g.setOnClickListener(v -> {
            guardarServicios(campos, marcas, true);
            if (pc) sincronizar(false);   // que llegue ya al PC (o a la tablet) si está en la red
            mostrar("MAS");
        });
        contenido.addView(g, separado(14));
    }

    private void guardarServicios(Map<String, EditText> campos, Map<String, boolean[]> marcas, boolean avisar) {
        try {
            org.json.JSONObject d = new org.json.JSONObject();
            for (Map.Entry<String, EditText> e : campos.entrySet()) d.put(e.getKey(), e.getValue().getText().toString().trim());
            for (Map.Entry<String, boolean[]> e : marcas.entrySet()) d.put(e.getKey(), e.getValue()[0] ? "1" : "0");
            servicios.guardar(d);
            if (avisar) Toast.makeText(this, "Cuentas guardadas", Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) { }
    }

    private interface Prueba { String hacer(); }

    private void probar(String nombre, Prueba p) {
        Toast.makeText(this, "Probando " + nombre + "…", Toast.LENGTH_SHORT).show();
        fondo.execute(() -> {
            String e = p.hacer();
            ui.post(() -> Toast.makeText(this, nombre + (e == null ? ": funciona" : ": " + e), Toast.LENGTH_LONG).show());
        });
    }

    /** Este aparato hace de «PC» para otro móvil o tablet: enseña un código mientras la ventana está abierta. */
    private void recibirPar() {
        if (!hayRed) { Toast.makeText(this, "Conéctate al WiFi (el mismo que el otro aparato)", Toast.LENGTH_LONG).show(); return; }
        String error = central.encender();
        if (error != null) { Toast.makeText(this, "No se puede: " + error, Toast.LENGTH_LONG).show(); return; }
        String cod = Central.nuevoCodigo();
        central.codigo = cod;
        TextView grande = texto(cod, 34, NARANJA, true);
        grande.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        grande.setGravity(Gravity.CENTER);
        String ip = central.direccion();
        TextView nota = texto("En el otro aparato: Más → Emparejar con el PC, móvil o tablet por WiFi, y escribe este código."
                + (ip.isEmpty() ? "" : "\n\nSi no encuentra este solo, su dirección es " + ip + ".")
                + "\n\nLos dos tienen que estar en la misma red y con Bitácora 26 abierto para sincronizarse.", 13, Color.GRAY, false);
        AlertDialog dlg = new AlertDialog.Builder(this).setTitle("Emparejar otro móvil o tablet").setView(caja(grande, nota))
                .setPositiveButton("Cerrar", null).create();
        central.alEmparejar = () -> ui.post(() -> { grande.setText("¡Emparejado!"); grande.setTextColor(VERDE); });
        dlg.setOnDismissListener(x -> {
            central.codigo = null;
            central.alEmparejar = null;
            if (central.pares().length() == 0) central.apagar();
            mostrar("MAS");
        });
        dlg.show();
    }

    private void olvidarPc(String eq) {
        new AlertDialog.Builder(this).setTitle("Olvidar " + eq)
                .setMessage("Este móvil dejará de sincronizar con " + eq + ". Tus contactos se quedan en el móvil.")
                .setPositiveButton("Olvidar", (d, w) -> { wifi.olvidar(eq); mostrar("MAS"); })
                .setNegativeButton("Cancelar", null).show();
    }

    private void pedirLocator() {
        EditText e = campo("IN80DG", false, 20);
        e.setText(prefs.getString("miLocator", ""));
        new AlertDialog.Builder(this).setTitle("Mi locator")
                .setMessage("Déjalo vacío para usar el de tu cuenta de Bitácora 26.")
                .setView(caja(e))
                .setPositiveButton("Guardar", (d, w) -> {
                    String g = e.getText().toString().trim().toUpperCase(Locale.ROOT);
                    if (!g.isEmpty() && Geo.grid(g) == null) { Toast.makeText(this, "Locator no válido (ejemplo: IN80DG)", Toast.LENGTH_LONG).show(); return; }
                    prefs.edit().putString("miLocator", g).apply();
                    mostrar("MAS");
                })
                .setNegativeButton("Cancelar", null).show();
    }

    // ------------------------------------------------------------------ MIS ACTIVIDADES

    /** Mismos colores de fonía que la cuadrícula del PC: SSB verde, AM naranja, FM azul. */
    static int colorModo(String m) {
        if (m == null) return GRIS;
        switch (m) {
            case "AM": return NARANJA;
            case "FM": return Color.rgb(108, 180, 255);
            case "CW": return TEXTO;
            case "FT8": case "FT4": return Color.rgb(199, 155, 255);
            default: return VERDE;
        }
    }

    // ------------------------------------------------------------------ ACTIVIDADES

    private void pantallaActividades() {
        contenido.addView(texto("Actividades", 22, TEXTO, true));
        int activa = prefs.getInt("actividad", 0);

        LinearLayout logp = tarjeta();
        logp.addView(texto("LOG principal", 16, activa == 0 ? NARANJA : TEXTO, true));
        logp.addView(texto(activa == 0 ? "En uso: los contactos van solo al LOG" : "Pulsa para apuntar sin actividad", 12, GRIS, false));
        logp.setOnClickListener(v -> { prefs.edit().putInt("actividad", 0).apply(); mostrar("ACTIVIDADES"); });
        if (activa == 0) logp.setBackground(fondo(TARJETA, NARANJA, 14));
        contenido.addView(logp, separado(14));

        for (Db.Actividad a : db.actividades()) {
            LinearLayout t = tarjeta();
            boolean si = a.numeral == activa;
            t.addView(texto(a.numeral + " - " + a.nombre, 16, si ? NARANJA : TEXTO, true));
            t.addView(texto(a.contactos + " contactos" + (si ? " · EN USO" : ""), 12, GRIS, false));
            if (si) t.setBackground(fondo(TARJETA, NARANJA, 14));
            t.setOnClickListener(v -> { prefs.edit().putInt("actividad", a.numeral).apply(); Toast.makeText(this, "Actividad en uso: " + a.nombre, Toast.LENGTH_SHORT).show(); mostrar("ACTIVIDADES"); });
            t.setOnLongClickListener(v -> {
                new AlertDialog.Builder(this)
                        .setTitle("Borrar actividad")
                        .setMessage("¿Borrar la actividad «" + a.nombre + "»?\n\nLos contactos NO se borran: se quedan en tu LOG.")
                        .setPositiveButton("Borrar", (d, w) -> {
                            db.borrarActividad(a.numeral);
                            if (a.uuid != null && !a.uuid.isEmpty()) { nube.encolarActividad(a.uuid, null, operador()); sincronizar(false); }
                            if (prefs.getInt("actividad", 0) == a.numeral) prefs.edit().putInt("actividad", 0).apply();
                            mostrar("ACTIVIDADES");
                        })
                        .setNegativeButton("Cancelar", null)
                        .show();
                return true;
            });
            contenido.addView(t, separado(10));
        }

        Button nueva = boton("+  Nueva actividad", TARJETA, NARANJA);
        nueva.setBackground(fondo(TARJETA, NARANJA, 14));
        nueva.setOnClickListener(v -> {
            EditText nombre = campo("Nombre de la actividad", false, 16);
            new AlertDialog.Builder(this)
                    .setTitle("Nueva actividad")
                    .setView(nombre)
                    .setPositiveButton("Crear", (d, w) -> {
                        String n = nombre.getText().toString().trim().toUpperCase(Locale.ROOT);
                        if (n.isEmpty()) return;
                        Object[] na = db.crearActividad(n);
                        int num = (Integer) na[0];
                        nube.encolarActividad((String) na[1], n, operador());
                        sincronizar(false);
                        prefs.edit().putInt("actividad", num).apply();
                        mostrar("ACTIVIDADES");
                    })
                    .setNegativeButton("Cancelar", null)
                    .show();
        });
        contenido.addView(nueva, separado(16));
        TextView ayuda = texto("Pulsa una actividad para apuntar en ella. Mantén pulsado para borrarla (sus contactos se quedan en el LOG). "
                + "Las actividades del radioclub se gestionan en el PC.", 12, GRIS, false);
        ayuda.setPadding(0, dp(10), 0, 0);
        contenido.addView(ayuda);
    }

    // ------------------------------------------------------------------ cuentas, ajustes y exportar

    // ------------------------------------------------------------------ ajustes y exportar

    private void pedirIndicativo(boolean primeraVez) {
        EditText e = campo("Tu indicativo (EA4XXX)", false, 20);
        e.setText(operador());
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(primeraVez ? "Bienvenido a Bitácora 26" : "Tu indicativo")
                .setMessage("Escribe tu indicativo. Irá como operador en cada contacto.")
                .setView(e)
                .setPositiveButton("Guardar", (d, w) -> {
                    String i = e.getText().toString().trim().toUpperCase(Locale.ROOT);
                    if (i.matches("[A-Z0-9/]{3,15}")) prefs.edit().putString("operador", i).apply();
                    mostrar(pantalla);
                });
        if (primeraVez) b.setCancelable(false); else b.setNegativeButton("Cancelar", null);
        b.show();
    }


    private void abrirQrz(String call) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.qrz.com/db/" + Uri.encode(call)))); } catch (Exception ignored) { }
    }

    private EditText campoClave(String pista) {
        EditText e = new EditText(this);
        e.setHint(pista);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return e;
    }

    private LinearLayout caja(View... vs) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(20), dp(8), dp(20), 0);
        for (View v : vs) l.addView(v, separado(8));
        return l;
    }

    /** Usuario y contraseña de QRZ.com (los escribe el usuario; se guardan solo en este móvil). */
    private void cuentaQrz() {
        EditText u = new EditText(this);
        u.setHint("Usuario de QRZ.com");
        u.setSingleLine(true);
        u.setText(prefs.getString("qrzUsuario", ""));
        EditText c = campoClave("Contraseña de QRZ.com");
        TextView nota = texto("Hace falta una suscripción de QRZ.com que permita consultas XML (como en el PC). En banda CB nunca se consulta.", 12, Color.GRAY, false);
        new AlertDialog.Builder(this).setTitle("Cuenta de QRZ.com").setView(caja(u, c, nota))
                .setPositiveButton("Guardar", (d, w) -> {
                    String usuario = u.getText().toString().trim(), clave = c.getText().toString();
                    if (usuario.isEmpty()) { prefs.edit().remove("qrzUsuario").remove("qrzClave").apply(); return; }
                    SharedPreferences.Editor ed = prefs.edit().putString("qrzUsuario", usuario);
                    if (!clave.isEmpty()) ed.putString("qrzClave", clave);
                    ed.apply();
                    fondo.execute(() -> {
                        String e = qrz.probar();
                        ui.post(() -> Toast.makeText(this, e == null ? "QRZ.com: cuenta correcta" : "QRZ.com: " + e, Toast.LENGTH_LONG).show());
                    });
                })
                .setNegativeButton("Cancelar", null).show();
    }

    /** Conectar el móvil a la cuenta de Bitácora 26: indicativo + contraseña, y luego el código que llega al correo. */
    private void conectarCuenta() {
        EditText ind = campo("Indicativo (o correo) de tu cuenta", false, 16);
        ind.setFilters(new InputFilter[0]);
        ind.setText(operador());
        EditText clave = campoClave("Contraseña de Bitácora 26");
        TextView nota = texto("Es la cuenta que usas en el programa del PC. Tu PC tiene que tener activado «Sincronizar mis ordenadores».", 12, Color.GRAY, false);
        new AlertDialog.Builder(this).setTitle("Conectar con el PC").setView(caja(ind, clave, nota))
                .setPositiveButton("Siguiente", (d, w) -> {
                    String quien = ind.getText().toString().trim(), c = clave.getText().toString();
                    if (quien.isEmpty() || c.isEmpty()) return;
                    fondo.execute(() -> {
                        try {
                            String correo = nube.vincular(quien, c);
                            ui.post(() -> pedirCodigo(quien, correo));
                        } catch (Exception e) {
                            ui.post(() -> Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show());
                        }
                    });
                })
                .setNegativeButton("Cancelar", null).show();
    }

    private void pedirCodigo(String quien, String correo) {
        EditText cod = campo("Código", true, 20);
        new AlertDialog.Builder(this).setTitle("Código del correo")
                .setMessage("Te hemos mandado un código a " + correo + ". Escríbelo aquí.")
                .setView(caja(cod)).setCancelable(false)
                .setPositiveButton("Conectar", (d, w) -> {
                    String c = cod.getText().toString().trim();
                    fondo.execute(() -> {
                        try {
                            String ind = nube.vincularCodigo(quien, c);
                            ui.post(() -> {
                                if (!ind.isEmpty() && !ind.equals(operador())) prefs.edit().putString("operador", ind).apply();
                                new AlertDialog.Builder(this).setTitle("Móvil conectado")
                                        .setMessage("Listo: ya puedes salir en el Cluster con ON AIR. "
                                                + "Tus contactos van con el PC por el WiFi de casa (Más → Emparejar con el PC por WiFi).")
                                        .setPositiveButton("Vale", null).show();
                                sincronizar(false);
                            });
                        } catch (Exception e) {
                            ui.post(() -> Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show());
                        }
                    });
                })
                .setNegativeButton("Cancelar", null).show();
    }

    /** Lo apuntado en el móvil antes de conectar también va al PC. */
    private void subirLoQueYaHabia() {
        for (Db.Actividad a : db.actividades()) if (a.uuid != null && !a.uuid.isEmpty()) nube.encolarActividad(a.uuid, a.nombre, operador());
        for (Db.Qso q : db.todos()) nube.encolarQso(q, q.uuid, operador());
    }

    private void desconectarCuenta() {
        new AlertDialog.Builder(this).setTitle("Desconectar")
                .setMessage("El móvil dejará de sincronizar con tu PC. Tus contactos se quedan en el móvil.")
                .setPositiveButton("Desconectar", (d, w) -> { nube.desconectar(); mostrar(pantalla); })
                .setNegativeButton("Cancelar", null).show();
    }

    private void exportarAdi() {
        List<Db.Qso> qs = db.todos();
        if (qs.isEmpty()) { Toast.makeText(this, "No hay contactos que exportar", Toast.LENGTH_SHORT).show(); return; }
        try {
            File dir = new File(getCacheDir(), "exportar");
            dir.mkdirs();
            File f = new File(dir, "bitacora26_movil_" + ahoraUtc("yyyyMMdd_HHmm") + ".adi");
            try (FileOutputStream o = new FileOutputStream(f)) { o.write(Adi.exportar(qs, VERSION).getBytes(StandardCharsets.UTF_8)); }
            Uri uri = FileProvider.getUriForFile(this, "es.bitacora26.movil.archivos", f);
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("application/octet-stream");
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.putExtra(Intent.EXTRA_SUBJECT, "LOG Bitácora 26 móvil (" + qs.size() + " contactos)");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "Enviar el LOG (ADI)"));
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo exportar: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }
}
