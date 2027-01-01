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
import android.media.AudioManager;
import android.os.Build;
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
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.ProgressBar;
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
 * Bitácora 26 móvil. Cinco pestañas abajo (Contacto, Mi LOG, Digitales, Radioclub, Más).
 * 0.38 (Javier): la Emisora se abre desde Contacto; Clúster y Propagación, desde Más; «En el aire» pasa a ser «Digitales».
 * Por dentro las cuatro siguen siendo la pantalla "AIRE" (aireVista dice cuál se ve), para no cambiar cómo funcionan.
 * Reglas del PC: hora guardada en UTC, indicativos en mayúsculas, RST solo números, operador en cada contacto,
 * en CB nunca se consulta QRZ.com, y primero los datos propios.
 */
public class MainActivity extends Activity {

    static final String VERSION = "0.56";

    // Colores (los mismos que las pantallas de ejemplo)
    static final int FONDO = Color.rgb(20, 32, 51), TARJETA = Color.rgb(29, 43, 66), BORDE = Color.rgb(51, 68, 92),
            CAMPO = Color.rgb(14, 24, 40), TEXTO = Color.rgb(232, 238, 247), GRIS = Color.rgb(159, 176, 200),
            NARANJA = Color.rgb(255, 176, 46), VERDE = Color.rgb(61, 220, 106), OSCURO = Color.rgb(26, 19, 0),
            AZUL = Color.rgb(124, 196, 255), ROJO = Color.rgb(255, 90, 79);

    static final String[] BANDAS_HF = {"160m", "80m", "60m", "40m", "30m", "20m", "17m", "15m", "12m", "10m", "6m", "2m", "70cm"};
    static final String[] MODOS_HF = {"SSB", "LSB", "USB", "AM", "FM", "CW", "FT8", "FT4", "DIGITALVOICE", "DMR", "DSTAR", "C4FM"};   // voz digital: como el PC (2.08; C4FM, 0.53), solo para el log
    static final String[] MODOS_CB = {"AM", "FM", "USB", "LSB"};
    private static final int PEDIR_VOZ = 26, PEDIR_LOGO = 27;

    private Db db;
    private SharedPreferences prefs;
    private Nube nube;
    private RadioclubMovil radioclub;
    private volatile boolean actualizandoRc = false;
    private String buscaRc = "", rcAct = null, avisoRc = "", informeRc = "", rcVista = "INICIO";
    private ProgressBar barraRc;
    private TextView textoBarraRc;
    private int vueltaBarraRc = 0;
    private long ultimoIntentoRc = 0;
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
    // 0.54: por dónde va (ver Via): se queda puesta para el siguiente contacto, con sus frecuencias. «» = directo. Static: no se pierde si Android rehace la pantalla al girar el móvil
    private static String viaSel = "", viaCual = "", viaTx = "", viaRx = "";
    private static boolean viaDeAntes = false;      // la vía es la del contacto anterior: si cambia la banda o el modo, este ya es directo (como en el PC)
    // Estado de Mi LOG
    private String filtroBanda = "TODOS", filtroPeriodo = "TODO", buscaLog = "";
    private boolean filtrosAbiertos = false;
    private String qsoElegido = null;
    // ON AIR
    private boolean onAir = false;
    private String cuentaOnAir = "";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        actual = this;
        db = new Db(this);
        prefs = getSharedPreferences("bitacora26", MODE_PRIVATE);
        RegistroMovil.iniciar(getApplicationContext(), prefs);   // 0.41: registro de lo que hace la app y envío de fallos
        nube = new Nube(prefs, db);
        radioclub = new RadioclubMovil(this, nube);
        qrz = new Qrz(prefs);
        qrz.pais = this::entidad;      // 0.52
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

        // 0.16: una vez, se vuelve a traer todo del PC para tener los datos completos de las actividades (para cambiarles el nombre)
        if (!prefs.getBoolean("actDatosPedidos", false)) { wifi.traerTodoOtraVez(); prefs.edit().putBoolean("actDatosPedidos", true).apply(); }
        vigilarRed();
        if (operador().isEmpty()) pedirIndicativo(true);
        mostrar("CONTACTO");
        @SuppressWarnings("deprecation") Object deAntes = getLastNonConfigurationInstance();
        if (deAntes instanceof ExportarMovil.Estado) exportando = new ExportarMovil(this, (ExportarMovil.Estado) deAntes);   // 0.50
        // Móviles conectados antes de esta versión: se leen sus cuentas de HF y CB y su locator
        if (nube.conectada() && prefs.getLong("perfilLeido", 0) == 0) fondo.execute(() -> { try { nube.leerPerfil(); } catch (Exception ignored) { } });
    }

    @Override protected void onDestroy() {
        if (actual == this) actual = null;
        if (exportando != null) exportando.cerrar();   // 0.50
        if (radio != null) radio.parar();      // 0.55
        if (aviones != null) aviones.parar();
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
        if (aireEnMarcha) pararAire();   // con la app en segundo plano no se gastan datos ni batería
        if (satelites != null) satelites.parar();      // 0.54: la brújula, apagada
        if (imagenes != null) imagenes.ocultar();      // las imágenes se siguen recibiendo; solo se deja de pintar
        if (aviones != null) aviones.parar();      // 0.55: no se piden más aviones; la radio sí sigue sonando
        soltarPtt();   // si estaba transmitiendo con el PTT del móvil, deja de transmitir
        // FT8 y la emisora siguen funcionando en segundo plano (ServicioEnElAire, 0.36)
        ui.removeCallbacks(latido);
        ui.removeCallbacks(syncPeriodica);
    }

    @Override protected void onResume() {
        super.onResume();
        actual = this;
        prepararTx();
        guardarPendientesFt8();   // contactos FT8 terminados con la app cerrada
        ui.removeCallbacks(latido);
        ui.post(latido);
        mirarActualizacion(false);
        ui.removeCallbacks(syncPeriodica);
        ui.postDelayed(syncPeriodica, System.currentTimeMillis() - prefs.getLong("ultimaSync", 0) > 60_000 ? 500 : 300_000);
        if ("AIRE".equals(pantalla) && !aireEnMarcha && marco != null) mostrar("AIRE");   // vuelve a conectar al volver a la app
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
        if ("AIRE".equals(pantalla) && "SATELITES".equals(prefs.getString("aireVista", "")) && satelites != null && satelites.atras()) { irArriba(); mostrar("AIRE"); return; }      // 0.54
        if ("AIRE".equals(pantalla) && "AVIONES".equals(prefs.getString("aireVista", "")) && aviones != null && aviones.atras()) return;      // 0.55: cierra la ficha
        if ("ACTIVIDADES".equals(pantalla) || "CONFIRMACIONES".equals(pantalla) || "SERVICIOS".equals(pantalla)) mostrar("MAS");
        else if ("AIRE".equals(pantalla) && "MAS".equals(pestanaDe("AIRE"))) mostrar("MAS");   // 0.38: Clúster y Propagación vuelven a Más
        else if ("CW_APRENDER".equals(pantalla)) mostrar("AIRE");   // 0.48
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

    /** 0.52: y la fecha de ese momento: de noche, en hora local puede ser ya otro día. */
    String fechaParaVer(String fecha, String hora) {
        if (!prefs.getBoolean("verLocal", false) || hora == null || fecha == null) return fecha;
        try {
            SimpleDateFormat u = new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ROOT);
            u.setTimeZone(TimeZone.getTimeZone("UTC"));
            return new SimpleDateFormat("dd/MM/yyyy", Locale.ROOT).format(u.parse(fecha + " " + hora));
        } catch (Exception e) {
            return fecha;
        }
    }

    /** El país (entidad) de un indicativo, o «». */
    private String entidad(String indicativo) { String[] p = Paises.de(this, indicativo, ""); return p == null ? "" : p[1]; }

    GradientDrawable fondo(int color, int borde, int radio) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radio));
        if (borde != 0) g.setStroke(dp(1), borde);
        return g;
    }

    TextView texto(String t, int sp, int color, boolean negrita) {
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

    Button boton(String t, int fondo, int letra) {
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

    EditText campo(String pista, boolean numerico, int sp) {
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

    LinearLayout tarjeta() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(fondo(TARJETA, BORDE, 14));
        l.setPadding(dp(14), dp(12), dp(14), dp(12));
        return l;
    }

    LinearLayout.LayoutParams separado(int arriba) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(arriba);
        return p;
    }

    /** Fila de botones para elegir uno (banda o modo). */
    /** Cómo se ve cada modo de voz digital en su botón (en el log se guarda como en el PC: DIGITALVOICE, DMR, DSTAR, C4FM). */
    static String etiquetaFicha(String o) {
        return "DIGITALVOICE".equals(o) ? "DIG.\nVOICE" : "DSTAR".equals(o) ? "D-STAR" : o;
    }

    /** 0.42: las mismas fichas, en una sola fila que se desliza con el dedo; la elegida queda a la vista. */
    HorizontalScrollView fichasDeslizantes(String[] opciones, String elegido, java.util.function.Consumer<String> alElegir) {
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout fila = new LinearLayout(this);
        fila.setOrientation(LinearLayout.HORIZONTAL);
        Button[] marcada = {null};
        for (String o : opciones) {
            boolean si = o.equals(elegido);
            Button b = boton(etiquetaFicha(o), si ? NARANJA : TARJETA, si ? OSCURO : TEXTO);
            b.setTextSize(o.equals("DIGITALVOICE") ? 12 : 14);
            b.setMinWidth(dp(58));
            b.setMinimumWidth(dp(58));
            b.setPadding(dp(12), 0, dp(12), 0);
            b.setBackground(si ? fondo(NARANJA, 0, 10) : fondo(TARJETA, BORDE, 10));
            b.setOnClickListener(v -> alElegir.accept(o));
            if (si) marcada[0] = b;
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(46));
            p.rightMargin = dp(6);
            fila.addView(b, p);
        }
        hs.addView(fila);
        if (marcada[0] != null) hs.post(() -> hs.scrollTo(Math.max(0, marcada[0].getLeft() - dp(60)), 0));
        return hs;
    }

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
            Button b = boton(etiquetaFicha(o), si ? NARANJA : TARJETA, si ? OSCURO : TEXTO);
            b.setTextSize(o.equals("DIGITALVOICE") ? 12 : 14);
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
    private ScrollView svActual;   // el desplazamiento de la pantalla que se ve

    private void pantallaConScroll() {
        ScrollView sv = new ScrollView(this);
        svActual = sv;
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

    /** 0.54: la pantalla siguiente, desde arriba (al volver a pintar la misma, se queda donde estaba). */
    void irArriba() { if (svActual != null) svActual.scrollTo(0, 0); }

    void mostrar(String p) {
        if (satelites != null) { if ("AIRE".equals(p) && "SATELITES".equals(prefs.getString("aireVista", ""))) satelites.parar(); else satelites.salir(); }      // 0.54
        if (imagenes != null) imagenes.ocultar();
        if (radio != null) radio.parar();      // 0.55: se deja de pintar; la radio sigue sonando
        if (aviones != null) aviones.parar();
        boolean fija = "AIRE".equals(p) && ("RADIO".equals(prefs.getString("aireVista", "")) || "AVIONES".equals(prefs.getString("aireVista", "")));      // en estas dos, como en Satélites, la pantalla no gira: al girar, Android rehace la app y volvería a Contacto
        if (fija != fijada) { fijada = fija; setRequestedOrientation(fija ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LOCKED : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED); }
        if (!"AIRE".equals(p) && aireEnMarcha) pararAire();   // al salir de «En el aire» se cierran el clúster y PSK Reporter
        listaCluster = null; pestanasCluster = null; estadoCluster = null; pieCluster = null;
        tablaProp = null; mapaProp = null; lPsk = null; lClu = null; lPrev = null;
        catFrec = null; catModo = null; catEstado = null; catVfo = null; catTx = null; catPtt = null;
        digVolTxt = null; digTx = null;
        digCascada = null; digLista = null; digReloj = null; digNivel = null; digNivelTxt = null; digPeriodo = null; digEstadoTxt = null;
        digTurnoTxt = null; digHoraChip = null; digTxAjustes = null;
        cwTextoVista = null; cwDatos = null;
        if (!"CW_APRENDER".equals(p)) { cwParar(); cwManipTexto = null; cwMedidas = null; ui.removeCallbacks(relojCw); }
        ui.removeCallbacks(refrescoDig);
        if (!("AIRE".equals(p) && "DIGITALES".equals(prefs.getString("aireVista", ""))))
            getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);   // sigue escuchando, pero la pantalla ya se puede apagar
        soltarPtt();
        ui.removeCallbacks(refrescoCat);
        // 0.37 (Javier): en «En el aire», al volver a pintar la misma pantalla (filtros, botones, encender la pantalla)
        // se queda donde estaba, sin subir arriba del todo
        int volverA = "AIRE".equals(p) && p.equals(pantalla) && svActual != null ? svActual.getScrollY() : -1;
        pantalla = p;
        marco.removeAllViews();
        mapa = null;
        if ("LOG".equals(p)) pantallaLog();
        else if ("AIRE".equals(p) && "AVIONES".equals(prefs.getString("aireVista", ""))) {      // 0.55: el mapa, a toda la pantalla
            if (aireEnMarcha) pararAire();
            if (aviones == null) aviones = new AvionesMovil(this, prefs);
            aviones.pintar(marco);
        } else {
            pantallaConScroll();
            switch (p) {
                case "AIRE": pantallaAire(); break;
                case "RADIOCLUB": pantallaRadioclub(); break;
                case "MAS": pantallaMas(); break;
                case "ACTIVIDADES": pantallaActividades(); break;
                case "CONFIRMACIONES": pantallaConfirmaciones(); break;
                case "SERVICIOS": pantallaServicios(); break;
                case "LISTACB": pantallaListaCb(); break;
                case "CW_APRENDER": pantallaAprenderCw(); break;
                default: pantallaContacto();
            }
            if (volverA > 0 && svActual != null) { ScrollView sv = svActual; sv.post(() -> sv.scrollTo(0, volverA)); }
        }
        pintarBarra();
    }

    private String pestanaDe(String p) {
        if ("ACTIVIDADES".equals(p) || "CONFIRMACIONES".equals(p) || "SERVICIOS".equals(p) || "LISTACB".equals(p)) return "MAS";
        if ("CW_APRENDER".equals(p)) return "AIRE";   // 0.48: Aprender CW va dentro de Digitales
        if ("AIRE".equals(p)) {   // 0.38: la Emisora está en Contacto; Clúster y Propagación, en Más
            String v = prefs.getString("aireVista", "DIGITALES");
            if ("EMISORA".equals(v)) return "CONTACTO";
            if ("CLUSTER".equals(v) || "PROPAGACION".equals(v) || "SATELITES".equals(v) || "RADIO".equals(v) || "AVIONES".equals(v)) return "MAS";
        }
        return p;
    }

    private void pintarBarra() {
        barra.removeAllViews();
        String[][] items = {{"CONTACTO", "+", "Contacto"}, {"LOG", "L", "Mi LOG"}, {"AIRE", "D", "Digitales"}, {"RADIOCLUB", "RC", "Radioclub"}, {"MAS", "···", "Más"}};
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
            b.setOnClickListener(v -> {
                if ("AIRE".equals(it[0])) { prefs.edit().putString("aireVista", "DIGITALES").apply(); ft8AlEntrar(); }   // 0.38: la pestaña es Digitales; 0.49: siempre FT8
                mostrar(it[0]);
            });
            barra.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
        }
    }

    // ------------------------------------------------------------------ CONTACTO

    /** Botones de elegir con el mismo aspecto que las bandas (uno elegido en naranja). */
    Button ficha(String t, boolean si) {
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

        // 0.38 (Javier): la Emisora (CAT) se abre desde aquí
        boolean conectada = CatMovil.abierta();
        // 0.39 (Javier): ámbar sin conectar; verde con letra negra conectada (como ACTIVAR TX)
        Button emi = boton(conectada ? "Emisora · conectada" : "Emisora", conectada ? VERDE : NARANJA, OSCURO);
        emi.setTextSize(14);
        emi.setBackground(fondo(conectada ? VERDE : NARANJA, 0, 12));
        emi.setOnClickListener(v -> abrirAire("EMISORA"));
        LinearLayout.LayoutParams pem = new LinearLayout.LayoutParams(-1, dp(46));
        pem.bottomMargin = dp(10);
        contenido.addView(emi, pem);

        // HF / CB y ON AIR en la misma fila
        LinearLayout fila = new LinearLayout(this);
        fila.setOrientation(LinearLayout.HORIZONTAL);
        fila.setBaselineAligned(false);
        fila.setGravity(Gravity.CENTER_VERTICAL);
        for (String t : new String[]{"HF", "CB"}) {
            Button b = ficha(t, t.equals(tipoSel));
            b.setOnClickListener(v -> { if (!t.equals(tipoSel)) viaDirecta(true); tipoSel = t; prefs.edit().putString("tipo", t).apply(); if (onAir) enviarOnAir(); mostrar("CONTACTO"); });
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
        if (cb) contenido.addView(cajaSugerenciasCb(ind), separado(6));   // la lista BANDA CIUDADANA, para elegir bien escrito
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
        TextView antes = texto("", 12, TEXTO, false);      // 0.52 (PC 2.63): los últimos contactos con esa estación
        antes.setPadding(0, dp(4), 0, 0);
        antes.setVisibility(View.GONE);
        txtPais.addView(pais);
        txtPais.addView(sub);
        txtPais.addView(antes);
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
            if (i.length() < 3) { sub.setText(""); sub.setTextColor(GRIS); antes.setVisibility(View.GONE); return; }
            int n = db.contar("indicativo = ?", i.toUpperCase(Locale.ROOT));
            StringBuilder ult = new StringBuilder();
            if (n > 0) for (Db.Qso x : db.anteriores(i.toUpperCase(Locale.ROOT), 5))
                ult.append(ult.length() > 0 ? "\n" : "").append(fechaParaVer(x.fecha, x.hora)).append("  ").append(horaParaVer(x.fecha, x.hora)).append(prefs.getBoolean("verLocal", false) ? " local" : " UTC")
                        .append("  ·  ").append(x.banda).append("  ·  ").append(x.modo);
            if (n > 5) ult.append("\n… y ").append(n - 5).append(" más");
            antes.setText(ult);
            antes.setVisibility(n > 0 ? View.VISIBLE : View.GONE);
            StringBuilder s = new StringBuilder();
            if (nombre.getText().length() > 0) s.append(nombre.getText());
            if (qth.getText().length() > 0) s.append(s.length() > 0 ? " · " : "").append(qth.getText());
            s.append(s.length() > 0 ? " · " : "").append(n == 0 ? "Nuevo: no lo tienes en el LOG" : n + (n == 1 ? " contacto anterior:" : " contactos anteriores:"));
            sub.setText(s);
            sub.setTextColor(n == 0 ? VERDE : GRIS);
        };

        // Lo que se ha rellenado solo (de tus contactos, de la lista BANDA CIUDADANA, de QRZ.com o del Cluster): si cambias
        // o borras el indicativo, se quita, para que no se quede el nombre y el QTH de otro. Lo que escribas tú no se toca.
        final EditText[] autoCampos = {nombre, qth, grid};
        final String[] autoValor = {"", "", ""};
        final java.util.function.BiConsumer<Integer, String> rellenar = (k, val) -> {
            if (val == null || val.isEmpty() || autoCampos[k].getText().length() > 0) return;
            autoCampos[k].setText(val);
            autoValor[k] = autoCampos[k].getText().toString();
        };
        final String[] enLugar = {""};      // 0.52: el indicativo que viene de un aviso de POTA o SOTA: de su ficha solo vale el nombre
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
                        rellenar.accept(0, d[0].toUpperCase(Locale.ROOT));
                        if (!i.equals(enLugar[0])) {
                            rellenar.accept(1, d[1].toUpperCase(Locale.ROOT));
                            rellenar.accept(2, d[2].toUpperCase(Locale.ROOT));
                        }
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
                for (int k = 0; k < 3; k++) {   // fuera lo que se rellenó solo para el indicativo de antes (si no lo has cambiado tú)
                    if (!autoValor[k].isEmpty() && autoValor[k].equals(autoCampos[k].getText().toString())) autoCampos[k].setText("");
                    autoValor[k] = "";
                }
                if (i.length() >= 3) {
                    String[] d = misDatos(i.toUpperCase(Locale.ROOT), cb);   // primero los datos propios, como en el PC
                    if (d == null && cb) { String[] l = db.datosCb(i.toUpperCase(Locale.ROOT)); if (l != null) d = new String[]{l[0], l[1], null}; }   // luego la lista BANDA CIUDADANA
                    if (d != null) {
                        rellenar.accept(0, d[0]);
                        rellenar.accept(1, d[1]);
                        rellenar.accept(2, d[2]);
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
        Runnable[] repintar = new Runnable[1], pintarVia = new Runnable[1];
        repintar[0] = () -> {
            cajaBanda.removeAllViews();
            // 0.42 (Javier): bandas y modos en una sola fila que se desliza con el dedo (ocupa menos)
            if (!cb) cajaBanda.addView(fichasDeslizantes(BANDAS_HF, bandaSel, x -> { if (!x.equals(bandaSel)) viaDirecta(false); bandaSel = x; repintar[0].run(); if (onAir) enviarOnAir(); }));
            cajaModo.removeAllViews();
            cajaModo.addView(fichasDeslizantes(cb ? MODOS_CB : MODOS_HF, modoSel, x -> { if (!x.equals(modoSel)) viaDirecta(false); modoSel = x; repintar[0].run(); if (onAir) enviarOnAir(); }));
            if (pintarVia[0] != null) pintarVia[0].run();
        };
        repintar[0].run();
        frec.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable s) {
                double f = Frecuencia.mhz(s.toString());
                String b = Double.isNaN(f) ? null : Frecuencia.banda(f);
                if (!cb && b != null && !"CB".equals(b) && !b.equals(bandaSel)) { viaDirecta(false); bandaSel = b; repintar[0].run(); }
            }
        });
        if (!cb) barraCatContacto(frec, repintar[0]);   // 0.35: con la emisora conectada por el cable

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

        // 0.54: la vía, junto al comentario, como en el PC (2.66)
        LinearLayout cajaVia = new LinearLayout(this);
        cajaVia.setOrientation(LinearLayout.VERTICAL);
        EditText cual = campo("", false, 16), frx = campo("Donde escuchas (MHz)", false, 16);
        frx.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        frx.setKeyListener(android.text.method.DigitsKeyListener.getInstance("0123456789.,"));
        cual.setText(viaCual);
        frx.setText(viaRx);
        viaDeAntes = !viaSel.isEmpty();
        if (viaDeAntes && !viaTx.isEmpty()) frec.setText(viaTx);
        contenido.addView(rotulo("VÍA"));
        contenido.addView(cajaVia);
        pintarVia[0] = () -> {
            cajaVia.removeAllViews();
            cajaVia.addView(fichasDeslizantes(new String[]{Via.DIRECTO, Via.REPETIDOR, Via.WIRES, Via.SATELITE}, viaSel.isEmpty() ? Via.DIRECTO : viaSel, x -> {
                String nueva = x.equals(Via.DIRECTO) ? "" : x;
                if (nueva.equals(viaSel)) return;
                viaDirecta(true);
                viaSel = nueva;
                cual.setText("");
                frx.setText("");
                pintarVia[0].run();
            }));
            if (viaSel.isEmpty()) return;
            cual.setHint(viaSel.equals(Via.REPETIDOR) ? "Qué repetidor (ED4ZAB)" : viaSel.equals(Via.WIRES) ? "Qué sala o nodo (21080)" : "Qué satélite (ISS)");
            cajaVia.addView(cual, separado(8));
            if (viaSel.equals(Via.SATELITE)) {
                cajaVia.addView(frx, separado(8));
                Button pasan = boton("Ver cuáles pasan ahora", TARJETA, AZUL);
                pasan.setTextSize(13);
                pasan.setBackground(fondo(TARJETA, AZUL, 10));
                pasan.setOnClickListener(v -> abrirAire("SATELITES"));
                cajaVia.addView(pasan, new LinearLayout.LayoutParams(-1, dp(42)) {{ topMargin = dp(8); }});
            }
        };
        pintarVia[0].run();

        EditText coment = campo("Comentario", false, 16);
        contenido.addView(coment, separado(10));

        // Viene de tocar un aviso de «En el aire»: frecuencia e indicativo puestos; sus datos se buscan como al escribirlo
        if (preparado != null) {
            String[] pr = preparado;
            preparado = null;
            if (!pr[1].isEmpty()) frec.setText(pr[1]);
            ind.setText(pr[0]);
            ind.setSelection(ind.getText().length());
            if (!pr[5].isEmpty()) {      // 0.52
                enLugar[0] = pr[0].toUpperCase(Locale.ROOT);
                String[] suyo = {null, pr[6].toUpperCase(Locale.ROOT), pr[7]};
                for (int k = 1; k < 3; k++) { autoCampos[k].setText(suyo[k]); autoValor[k] = autoCampos[k].getText().toString(); }
                coment.setText(pr[5]);
                pintarPais.run();
                if (pr[7].isEmpty() && pr[5].startsWith("SOTA ")) hiloParques.execute(() -> {
                    String g = Parques.locatorDeCima(pr[5].substring(5));
                    if (!g.isEmpty()) ui.post(() -> { if (pr[0].equalsIgnoreCase(ind.getText().toString().trim())) rellenar.accept(2, g); });
                });
            }
            // Cuando termine la búsqueda normal, se completa con lo que da el Cluster de Bitácora 26 (solo lo vacío), como el PC
            if (!pr[2].isEmpty() || !pr[3].isEmpty() || !pr[4].isEmpty()) ui.postDelayed(() -> {
                if (!pr[0].equalsIgnoreCase(ind.getText().toString().trim())) return;
                rellenar.accept(0, pr[2].toUpperCase(Locale.ROOT));
                rellenar.accept(1, pr[3].toUpperCase(Locale.ROOT));
                rellenar.accept(2, pr[4].toUpperCase(Locale.ROOT));
                pintarPais.run();
            }, 1500);
        }


        Button guardar = boton("Guardar contacto", NARANJA, OSCURO);
        guardar.setTextSize(18);
        guardar.setOnClickListener(v -> {
            String i = limpiarIndicativo(ind.getText().toString(), cb);
            String malInd = errorIndicativo(i, cb);
            if (malInd != null) { ind.setError(malInd); return; }
            if (operador().isEmpty()) { pedirIndicativo(false); return; }
            String bandaAhora = cb ? "CB" : bandaSel;      // 0.52: la que está marcada al guardar (hasta la 0.51, la que había al abrir la pantalla)
            String ft = frec.getText().toString().trim();
            double fm = Frecuencia.mhz(ft);
            if (!ft.isEmpty() && Double.isNaN(fm)) { frec.setError("Frecuencia no válida (ejemplo: 7.105)"); return; }
            if (!ft.isEmpty()) {
                String bf = Frecuencia.banda(fm);
                if (bf == null || !bf.equals(bandaAhora)) { frec.setError("Esa frecuencia no es de la banda " + bandaAhora); return; }
            }
            boolean porSat = viaSel.equals(Via.SATELITE);
            String fr = porSat ? frx.getText().toString().trim() : "";
            double frm = Frecuencia.mhz(fr);
            if (!fr.isEmpty() && Double.isNaN(frm)) { frx.setError("Frecuencia no válida (ejemplo: 437.800)"); return; }
            Db.Qso q = new Db.Qso();
            q.indicativo = i;
            q.freq = ft.isEmpty() ? "" : Frecuencia.texto(fm);
            q.freqRx = fr.isEmpty() ? "" : Frecuencia.texto(frm);
            q.via = viaSel.isEmpty() ? "" : Via.limpia(viaSel + " " + cual.getText());
            viaCual = viaSel.isEmpty() ? "" : cual.getText().toString().trim();
            viaTx = viaSel.isEmpty() ? "" : ft;
            viaRx = fr;
            // Hora del momento de guardar, siempre en UTC
            q.fecha = ahoraUtc("dd/MM/yyyy");
            q.hora = ahoraUtc("HH:mm");
            q.banda = bandaAhora;
            q.modo = modoSel;
            q.rstS = rs.getText().toString().trim();
            q.rstR = rr.getText().toString().trim();
            q.nombre = nombre.getText().toString().trim().toUpperCase(Locale.ROOT);
            q.qth = qth.getText().toString().trim().toUpperCase(Locale.ROOT);
            q.grid = grid.getText().toString().trim().toUpperCase(Locale.ROOT);
            q.comentario = coment.getText().toString().trim().toUpperCase(Locale.ROOT);
            q.operador = operador();
            if (nomAct != null) { q.actividadNumeral = act; q.actividad = nomAct; }
            // 0.52: las reglas del PC: la banda y el modo de la actividad, y no contar dos veces el mismo contacto
            String noEntra = noEntra(q);
            if (!noEntra.isEmpty()) {
                new AlertDialog.Builder(this).setTitle("No entra en la actividad").setMessage(noEntra + "\n\n¿Lo guardo solo en tu LOG, sin actividad?")
                        .setPositiveButton("Solo en el LOG", (d, w) -> { q.actividadNumeral = 0; q.actividad = ""; guardarContacto(q); })
                        .setNegativeButton("Volver", null).show();
                return;
            }
            guardarContacto(q);
        });
        contenido.addView(guardar, separado(18));
        // El teclado no sale solo al abrir: sale al tocar el indicativo
        contenido.setFocusableInTouchMode(true);
        contenido.requestFocus();
    }

    /** 0.54: el siguiente contacto, directo (al cambiar de banda o de modo, como en el PC). */
    private void viaDirecta(boolean siempre) {
        if (!siempre && !viaDeAntes) return;      // la acaba de elegir para este contacto: se queda, aunque escriba la frecuencia después
        viaSel = ""; viaCual = ""; viaTx = ""; viaRx = "";
        viaDeAntes = false;
    }

    /** 0.52: por qué ese contacto no entra en su actividad («» = entra, o no lleva actividad), con las mismas reglas que el PC. */
    private String noEntra(Db.Qso q) {
        if (q.actividadNumeral <= 0) return "";
        try {
            String solo = ReglasActividad.soloAdmite(Nube.decodificar(db.datosActividad(q.actividadNumeral)), q.banda, q.modo);
            if (!solo.isEmpty()) return "«" + q.actividad + "» solo admite " + solo + ", y este contacto es de " + q.banda + " en " + q.modo + ".";
            String hora = db.yaEnActividad(q);
            if (hora != null) return "Hoy ya has apuntado a " + q.indicativo + " en " + q.banda + " en " + q.modo + " en «" + q.actividad + "», a las "
                    + horaParaVer(q.fecha, hora) + (prefs.getBoolean("verLocal", false) ? "" : " UTC") + ". No cuenta dos veces.";
        } catch (Exception ignored) { }
        return "";
    }

    /** 0.52, como el PC (2.34): en una actividad de CB, si el indicativo no está en la lista BANDA CIUDADANA, se apunta en el comentario. */
    private void marcarSinRegistrar(Db.Qso q) {
        if (q.actividadNumeral > 0 && "CB".equals(q.banda) && db.tamListaCb() > 0) q.comentario = ReglasActividad.comentarioCb(q.comentario, db.datosCb(q.indicativo) != null);
    }

    /** Si es de una actividad del radioclub, va también al LOG Radioclub. */
    private void apuntarEnElClub(Db.Qso q, String uuid) {
        if (q.actividadNumeral <= 0 || !RadioclubMovil.LISTO.equals(radioclub.estado())) return;
        String actUuid = db.uuidActividad(q.actividadNumeral);
        if (radioclub.esActividadDelClub(actUuid)) new Thread(() -> {
            String r = radioclub.apuntarContacto(q, uuid, actUuid);
            if (!r.isEmpty()) ui.post(() -> Toast.makeText(this, "No ha llegado al LOG Radioclub: " + r + ". Llegará cuando lo sincronice el PC.", Toast.LENGTH_LONG).show());
        }, "QsoRc").start();
    }

    /** Guarda el contacto escrito a mano: en Mi LOG, en el del radioclub si toca, en los servicios online y en la cola del PC. */
    private void guardarContacto(Db.Qso q) {
            marcarSinRegistrar(q);
            String uuid = db.guardar(q);
            String op = operador();
            apuntarEnElClub(q, uuid);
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
            Toast.makeText(this, "Guardado: " + q.indicativo + " · " + q.hora + " UTC", Toast.LENGTH_SHORT).show();
            mostrar("CONTACTO");   // formulario limpio para el siguiente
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
        if (pedido == PEDIR_LOGO) { if (resultado == RESULT_OK && datos != null && datos.getData() != null) logoElegido(datos.getData()); return; }
        if (pedido != PEDIR_VOZ || resultado != RESULT_OK || datos == null) return;
        ArrayList<String> oidos = datos.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
        String mejor = "CB".equals(tipoSel) ? indicativoCbDictado(oidos) : null;
        if (mejor == null && oidos != null)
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

    /**
     * En CB los indicativos suelen ser palabras («PICUA», «LOBO BLANCO»), no fonético: se usa lo que se ha oído tal cual.
     * Primero, lo que esté en la lista BANDA CIUDADANA; si no, lo oído con números sin espacios; si no, lo dicho en
     * fonético con números («tres cero charlie…»); si no, lo primero que se ha oído. null si no hay nada que valga.
     */
    private String indicativoCbDictado(List<String> oidos) {
        if (oidos == null || oidos.isEmpty()) return null;
        List<String> tal = new ArrayList<>(), fon = new ArrayList<>();
        for (String o : oidos) {
            String t = limpiarIndicativo(o == null ? "" : o.replaceAll("[^\\p{L}\\p{N}/ ]", " "), true);
            if (errorIndicativo(t, true) == null) tal.add(t);
            String f = Voz.aIndicativo(o);
            if (f.matches("[A-Z0-9/]{3,15}") && f.matches(".*\\d.*")) fon.add(f);
        }
        for (String t : tal) {
            if (db.datosCb(t) != null) return t;
            if (db.datosCb(t.replace(" ", "")) != null) return t.replace(" ", "");
        }
        for (String f : fon) if (db.datosCb(f) != null) return f;
        if (!tal.isEmpty() && tal.get(0).matches(".*\\d.*")) return tal.get(0).replace(" ", "");   // «30 AB 123» → 30AB123
        if (!fon.isEmpty()) return fon.get(0);   // dicho en fonético: «tres cero charlie sierra dos seis» → 30CS26
        return tal.isEmpty() ? null : tal.get(0);   // una palabra: «picua» → PICUA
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
        svLog = sv;   // 0.39: tocar un punto del mapa lleva la lista hasta ese contacto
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
            String dia = fechaParaVer(q.fecha, q.hora);
            StringBuilder det = new StringBuilder(q.banda + (fv.isEmpty() ? "" : " · " + fv) + " · " + q.modo + " · " + dia.substring(0, Math.min(5, dia.length())) + " "
                    + horaParaVer(q.fecha, q.hora));
            if (q.nombre != null && !q.nombre.isEmpty()) det.append(" · ").append(q.nombre);
            if (q.qth != null && !q.qth.isEmpty()) det.append(" · ").append(q.qth);
            String[] p = Paises.de(this, q.indicativo, q.banda);
            if (p != null) det.append(" · ").append(Paises.nombre(p));
            if (!Via.corta(q.via).isEmpty()) det.append(" · ").append(Via.corta(q.via));      // 0.54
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
                    if (casa != null) m.setSnippet(SeleccionExportar.miles(Geo.km(casa, fp)).replace('.', ' ') + " km");   // debajo del indicativo. Con Locale.ROOT, los miles cerraban la app en Android 7.0 («divide by zero»)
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
                        if (km != null) km.setText(SeleccionExportar.miles(Geo.km(casa, fp)).replace('.', ' ') + " km");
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
        // Marcar la fila elegida
        for (Map.Entry<String, View> e : filasLog.entrySet()) {
            boolean el = e.getKey().equals(q.uuid);
            e.getValue().setBackground(fondo(el ? Color.rgb(19, 36, 58) : TARJETA, el ? AZUL : BORDE, 10));
        }
        // 0.39 (Javier): al tocar el punto en el mapa, la lista va sola hasta ese contacto
        View f = filasLog.get(q.uuid);
        ScrollView sv = svLog;
        if (!desdeLista && f != null && sv != null) sv.post(() -> sv.smoothScrollTo(0, Math.max(0, f.getTop() - dp(6))));
    }

    private ScrollView svLog;


    private void opcionesQso(Db.Qso q) {
        boolean cb = "CB".equals(q.banda);
        String[] ops = cb ? new String[]{"Corregir contacto", "Borrar contacto"} : new String[]{"Corregir contacto", "Ver " + q.indicativo + " en QRZ.com", "Borrar contacto"};
        new AlertDialog.Builder(this).setTitle(q.indicativo + " · " + q.fecha + " " + q.hora + " UTC").setItems(ops, (dd, w) -> {
            if (w == 0) { corregirQso(q); return; }
            if (!cb && w == 1) { abrirQrz(q.indicativo); return; }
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

    /** Indicativo como se guarda: en mayúsculas y sin espacios de sobra (en CB, los espacios de dentro se quedan: «LOBO BLANCO»). */
    static String limpiarIndicativo(String t, boolean cb) {
        String i = t == null ? "" : t.trim().toUpperCase(Locale.ROOT);
        return cb ? i.replaceAll("\\s+", " ") : i;
    }

    /** null si el indicativo vale; si no, qué le pasa. En CB no hay reglas (como en el PC), solo que no esté vacío ni sea larguísimo. */
    static String errorIndicativo(String i, boolean cb) {
        if (cb) return i.isEmpty() ? "Escribe el indicativo" : i.length() > 30 ? "Indicativo demasiado largo" : null;
        return i.matches("[A-Z0-9/]{3,15}") ? null : "Indicativo no válido";
    }

    /**
     * Lista de la BANDA CIUDADANA debajo del indicativo: al escribir salen los de la lista que empiezan así, destacados,
     * para elegirlos bien escritos (y que no se cuelen «LOBOBLANCO» y «LOBO BLANCO» como si fueran dos).
     */
    private LinearLayout cajaSugerenciasCb(EditText ind) {
        LinearLayout caja = new LinearLayout(this);
        caja.setOrientation(LinearLayout.VERTICAL);
        caja.setVisibility(View.GONE);
        Runnable pintar = () -> {
            caja.removeAllViews();
            String i = limpiarIndicativo(ind.getText().toString(), true);
            List<String[]> l = i.length() < 2 ? new ArrayList<>() : db.sugerenciasCb(i, 5);
            if (l.isEmpty() || (l.size() == 1 && l.get(0)[0].equalsIgnoreCase(i))) { caja.setVisibility(View.GONE); return; }
            caja.addView(texto("DE LA LISTA BANDA CIUDADANA · TOCA PARA ELEGIRLO", 11, VERDE, true));
            for (String[] e : l) {
                LinearLayout f = new LinearLayout(this);
                f.setOrientation(LinearLayout.HORIZONTAL);
                f.setGravity(Gravity.CENTER_VERTICAL);
                f.setBackground(fondo(Color.rgb(20, 40, 32), VERDE, 10));
                f.setPadding(dp(12), dp(8), dp(10), dp(8));
                LinearLayout t = new LinearLayout(this);
                t.setOrientation(LinearLayout.VERTICAL);
                t.addView(texto(e[0], 18, NARANJA, true));
                String resto = e[1] + (e[2].isEmpty() ? "" : (e[1].isEmpty() ? "" : " · ") + e[2]);
                if (!resto.isEmpty()) t.addView(texto(resto, 13, TEXTO, false));
                f.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
                TextView marca = texto(" LISTA CB ", 11, OSCURO, true);
                marca.setBackground(fondo(VERDE, 0, 6));
                marca.setPadding(dp(6), dp(2), dp(6), dp(2));
                f.addView(marca);
                f.setOnClickListener(v -> { ind.setText(e[0]); ind.setSelection(ind.getText().length()); });
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
                p.topMargin = dp(6);
                caja.addView(f, p);
            }
            caja.setVisibility(View.VISIBLE);
        };
        ind.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable s) { pintar.run(); }
        });
        return caja;
    }

    /** Corregir un contacto ya guardado: indicativo, nombre, QTH, locator, RST y comentario. La fecha, la hora, la banda y el modo no se cambian. */
    private void corregirQso(Db.Qso q) {
        boolean cb = "CB".equals(q.banda);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(18), dp(4), dp(18), dp(4));
        EditText ind = campo(cb ? "30AB123" : "EA1XYZ", false, 20), nom = campo("Nombre", false, 16), qth = campo("QTH (ciudad)", false, 16),
                grid = campo("Locator", false, 16), rs = campo("RST enviado", true, 16), rr = campo("RST recibido", true, 16), com = campo("Comentario", false, 16);
        ind.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        ind.setTextColor(NARANJA);
        ind.setText(q.indicativo); nom.setText(q.nombre); qth.setText(q.qth); grid.setText(q.grid);
        rs.setText(q.rstS); rr.setText(q.rstR); com.setText(q.comentario);
        l.addView(texto(q.fecha + " " + q.hora + " UTC · " + q.banda + " · " + q.modo, 13, GRIS, false));
        if (!Via.paraVer(q.via).isEmpty()) l.addView(texto("Vía: " + Via.paraVer(q.via) + " (se cambia en el PC)", 13, GRIS, false));      // 0.54
        l.addView(rotulo("INDICATIVO"));
        l.addView(ind);
        if (cb) l.addView(cajaSugerenciasCb(ind), separado(4));
        l.addView(rotulo("NOMBRE")); l.addView(nom);
        l.addView(rotulo("QTH")); l.addView(qth);
        l.addView(rotulo("LOCATOR")); l.addView(grid);
        l.addView(rotulo("RST ENVIADO")); l.addView(rs);
        l.addView(rotulo("RST RECIBIDO")); l.addView(rr);
        l.addView(rotulo("COMENTARIO")); l.addView(com);
        boolean delClub = q.actividadNumeral > 0 && RadioclubMovil.LISTO.equals(radioclub.estado())
                && radioclub.esActividadDelClub(db.uuidActividad(q.actividadNumeral));
        if (delClub) l.addView(texto("Este contacto también está en el LOG Radioclub: allí se corrige desde el PC.", 12, NARANJA, false), separado(10));
        ScrollView sv = new ScrollView(this);
        sv.addView(l);
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Corregir contacto").setView(sv)
                .setPositiveButton("Guardar", null).setNegativeButton("Cancelar", null).create();
        d.setOnShowListener(x -> d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String i = limpiarIndicativo(ind.getText().toString(), cb);
            String mal = errorIndicativo(i, cb);
            if (mal != null) { ind.setError(mal); return; }
            Db.Qso n = q;
            n.indicativo = i;
            n.nombre = nom.getText().toString().trim().toUpperCase(Locale.ROOT);
            n.qth = qth.getText().toString().trim().toUpperCase(Locale.ROOT);
            n.grid = grid.getText().toString().trim().toUpperCase(Locale.ROOT);
            n.rstS = rs.getText().toString().trim();
            n.rstR = rr.getText().toString().trim();
            n.comentario = com.getText().toString().trim().toUpperCase(Locale.ROOT);
            db.corregir(n);
            if (n.uuid != null) nube.encolarCorreccion(n, operador());   // al PC (y a los emparejados) al sincronizar
            d.dismiss();
            Toast.makeText(this, "Corregido: " + i + (nube.conectada() ? ". Se cambiará también en tu PC." : ""), Toast.LENGTH_SHORT).show();
            sincronizar(false);
            mostrar("LOG");
        }));
        d.show();
    }

    private void menuLog() {
        String[] ops = {"Exportar contactos (ADI)…", "Ver confirmaciones"};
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
        t.addView(texto("LoTW " + r[1] + " · eQSL " + r[2] + " · QRZ.com " + r[3] + " · Bitácora 26 " + r[4] + " · en papel " + r[5], 14, GRIS, false));
        contenido.addView(t, separado(8));
        TextView n = texto("Si tienes PC, las baja el PC y llegan al móvil al sincronizar. También puedes bajarlas desde aquí "
                + "(eQSL, LoTW y QRZ.com, con las cuentas de Servicios online): solo se marca qué contactos están confirmados, sin tarjetas QSL. "
                + "En Mi LOG, el indicativo en ámbar es un contacto confirmado.", 13, GRIS, false);
        n.setPadding(0, dp(12), 0, 0);
        contenido.addView(n);
        Button bajar = boton(bajandoConf ? "Bajando confirmaciones…" : "Bajar confirmaciones ahora", NARANJA, OSCURO);
        bajar.setOnClickListener(v -> bajarConfirmaciones());
        contenido.addView(bajar, separado(12));
        contenido.addView(rotulo("ÚLTIMOS CONFIRMADOS"));
        int vistos = 0;
        for (Db.Qso q : db.buscarLog("TODOS", "TODO", "", 0, "", 2000)) {
            if (!q.confirmado()) continue;
            LinearLayout f = tarjeta();
            f.addView(texto(q.indicativo, 15, NARANJA, true));
            f.addView(texto(q.banda + " · " + q.modo + " · " + fechaParaVer(q.fecha, q.hora) + " · " + textoConf(q), 12, GRIS, false));
            contenido.addView(f, separado(6));
            if (++vistos >= 30) break;
        }
        if (vistos == 0) contenido.addView(texto("Todavía no ha llegado ninguna confirmación del PC.", 14, GRIS, false));
    }

    private volatile boolean bajandoConf = false;

    /**
     * Baja las confirmaciones de eQSL, LoTW y QRZ.com desde este aparato (como el PC, sin pasar por bitacora26.es).
     * Solo marca los contactos; no baja tarjetas. La primera vez, desde el contacto más antiguo del LOG; luego, lo nuevo.
     */
    private void bajarConfirmaciones() {
        if (bajandoConf) { Toast.makeText(this, "Ya se están bajando; espera un poco.", Toast.LENGTH_SHORT).show(); return; }
        if (!hayRed) { Toast.makeText(this, "Sin conexión", Toast.LENGTH_SHORT).show(); return; }
        bajandoConf = true;
        mostrar("CONFIRMACIONES");
        Confirmar.agente = "Bitacora26-movil/" + VERSION + " (info@bitacora26.es)";
        fondo.execute(() -> {
            StringBuilder res = new StringBuilder();
            int marcados = 0;
            boolean algo = false;
            String antiguo = db.contactoMasAntiguo();
            String hoyIso = ahoraUtc("yyyy-MM-dd");
            if (antiguo == null) antiguo = hoyIso;
            // eQSL
            String eu = servicios.s("EQSL_USER"), ep = servicios.datos().optString("EQSL_PWD", "");
            if (!eu.isEmpty() && !ep.isEmpty()) {
                algo = true;
                String clave = "confEqsl_" + eu.toUpperCase(Locale.ROOT);
                try {
                    List<Confirmar.Conf> l = Confirmar.eqsl(eu, ep, servicios.s("EQSL_QTH_NICK"), prefs.getString(clave, antiguo.replace("-", "")));
                    int m = db.marcarConfirmados(l, 4);
                    marcados += m;
                    prefs.edit().putString(clave, hoyIso.replace("-", "")).apply();
                    res.append("eQSL: ").append(l.size()).append(" QSL · ").append(m).append(" contactos marcados\n");
                } catch (Exception e) { res.append("eQSL: ").append(e.getMessage()).append("\n"); }
            } else res.append("eQSL: sin cuenta (Servicios online)\n");
            // LoTW
            String lu = prefs.getString("lotwUsuario", "").trim(), lp = prefs.getString("lotwClave", "");
            if (!lu.isEmpty() && !lp.isEmpty()) {
                algo = true;
                String clave = "confLotw_" + lu.toUpperCase(Locale.ROOT);
                try {
                    List<Confirmar.Conf> l = Confirmar.lotw(lu, lp, prefs.getString(clave, antiguo));
                    int m = db.marcarConfirmados(l, 8);
                    marcados += m;
                    prefs.edit().putString(clave, hoyIso).apply();
                    res.append("LoTW: ").append(l.size()).append(" confirmaciones · ").append(m).append(" contactos marcados\n");
                } catch (Exception e) { res.append("LoTW: ").append(e.getMessage()).append("\n"); }
            } else res.append("LoTW: sin cuenta (Servicios online → LoTW)\n");
            // QRZ.com
            String key = servicios.s("QRZ_API_KEY");
            if (!key.isEmpty()) {
                algo = true;
                try {
                    List<Confirmar.Conf> l = Confirmar.qrz(key, antiguo, hoyIso);
                    int m = db.marcarConfirmados(l, 16);
                    marcados += m;
                    res.append("QRZ.com: ").append(l.size()).append(" confirmados · ").append(m).append(" contactos marcados\n");
                } catch (Exception e) { res.append("QRZ.com: ").append(e.getMessage()).append("\n"); }
            } else res.append("QRZ.com: sin API Key (Servicios online)\n");
            String txt = res.toString().trim() + (algo ? "\n\nContactos marcados ahora: " + marcados : "");
            ui.post(() -> {
                bajandoConf = false;
                if ("CONFIRMACIONES".equals(pantalla)) mostrar("CONFIRMACIONES");
                new AlertDialog.Builder(this).setTitle("Confirmaciones").setMessage(txt).setPositiveButton("Vale", null).show();
            });
        });
    }

    /** Lista BANDA CIUDADANA (la que llega del PC): solo para verla y buscar. */
    private String buscaListaCb = "";

    private void pantallaListaCb() {
        contenido.addView(titulo("Lista BANDA CIUDADANA"));
        contenido.addView(texto(db.tamListaCb() + " indicativos. Llega del PC al sincronizar; se cambia en el PC. En CB pone solos el nombre y el QTH.", 13, GRIS, false));
        LinearLayout fila = new LinearLayout(this);
        fila.setOrientation(LinearLayout.HORIZONTAL);
        fila.setBaselineAligned(false);
        EditText busca = campo("Buscar indicativo, nombre o QTH", false, 15);
        busca.setText(buscaListaCb);
        fila.addView(busca, new LinearLayout.LayoutParams(0, -2, 1));
        Button b = boton("Buscar", NARANJA, OSCURO);
        b.setTextSize(14);
        LinearLayout.LayoutParams pb = new LinearLayout.LayoutParams(dp(96), dp(48));
        pb.leftMargin = dp(8);
        fila.addView(b, pb);
        contenido.addView(fila, separado(12));
        Runnable buscar = () -> { buscaListaCb = busca.getText().toString().trim(); mostrar("LISTACB"); };
        b.setOnClickListener(v -> buscar.run());
        busca.setOnEditorActionListener((v, a, e) -> { buscar.run(); return true; });
        List<String[]> l = db.buscarListaCb(buscaListaCb, 300);
        if (l.isEmpty()) contenido.addView(texto(db.tamListaCb() == 0 ? "Todavía no ha llegado la lista del PC." : "No hay ninguno con ese texto.", 14, GRIS, false), separado(10));
        for (int i = 0; i < l.size(); i++) {
            String[] r = l.get(i);
            LinearLayout t = tarjeta();
            TextView ind = texto(r[0], 16, NARANJA, true);
            ind.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            t.addView(ind);
            String d = r[1] + (r[1].isEmpty() || r[2].isEmpty() ? "" : " · ") + r[2];
            if (!d.isEmpty()) t.addView(texto(d, 13, GRIS, false));
            contenido.addView(t, separado(i == 0 ? 10 : 6));
        }
        if (l.size() >= 300) contenido.addView(texto("Salen los 300 primeros: escribe algo para buscar.", 12, GRIS, false), separado(8));
    }

    /** Con quién está confirmado, como la columna «Confirmación» del PC (versión corta). */
    static String textoConf(Db.Qso q) {
        List<String> s = new ArrayList<>();
        if ((q.qsl & 8) != 0) s.add("LoTW");
        if ((q.qsl & 4) != 0) s.add("eQSL");
        if ((q.qsl & 16) != 0) s.add("QRZ");
        if ((q.qsl & 34) != 0 || (q.conf != null && !q.conf.isEmpty())) s.add("Bitácora 26");
        if ((q.qsl & Db.PAPEL_REC) != 0) s.add("en papel");      // 0.52
        return String.join(" · ", s);
    }

    // ------------------------------------------------------------------ EN EL AIRE y RADIOCLUB (siguientes tandas)

    /** 0.49 (Javier): al pulsar la pestaña Digitales se elige FT8 y la emisora va a la frecuencia de FT8 de su banda, en modo datos. */
    private void ft8AlEntrar() {
        if (ImagenesMovil.escuchando()) return;      // 0.54: se están recibiendo imágenes: se sigue con ellas
        boolean deCw = !"FTX".equals(prefs.getString("digTipo", "FTX"));
        prefs.edit().putString("digTipo", "FTX").apply();
        if (deCw) quitarCw();
        boolean transmitiendo = QsoMovil.txActivo || QsoMovil.emisor().transmitiendo();
        if (!"FT8".equals(modoDig().name())) {
            if (transmitiendo) QsoMovil.parar("Se ha cambiado a FT8: transmisión parada.");
            transmitiendo = false;
            prefs.edit().putString("digModo", "FT8").apply();
            if (digMotor != null) digMotor.ponerModo(modoDig());
            QsoMovil.generarMensajes();
        }
        if (!CatMovil.abierta() || transmitiendo) return;   // transmitiendo en FT8 no se toca la emisora
        long f = CatMovil.frecuencia();
        String bnd = f > 0 ? Frecuencia.banda(f / 1_000_000.0) : null;
        for (String[] x : FREC_FT8) if (x[0].equals(bnd)) {
            long hz = Long.parseLong(x[1]);
            catOrden(() -> CatMovil.irA(hz, "DATA"));
            if (hz != f) Toast.makeText(this, "FT8: emisora a " + frecCat(hz), Toast.LENGTH_SHORT).show();
            ui.postDelayed(() -> { if ("AIRE".equals(pantalla) && digLista != null) mostrar("AIRE"); }, 700);
            return;
        }
        Toast.makeText(this, "FT8: elige la banda en la fila de bandas.", Toast.LENGTH_SHORT).show();
    }

    // ------------------------------------------------------------------ 0.54: Satélites y las imágenes (SSTV)
    private SatelitesMovil satelites;
    private ImagenesMovil imagenes;
    // 0.55
    private RadioPantalla radio;
    private AvionesMovil aviones;
    private boolean fijada = false;

    void radioLlenar() { if (radio != null && "AIRE".equals(pantalla) && "RADIO".equals(prefs.getString("aireVista", ""))) radio.llega(); }
    /** Con Digitales en marcha no se pone la radio: se estorbarían, y nada de esto puede acabar saliendo por la emisora. «» = libre. */
    String ocupadoConDigitales() { return digEscuchando() || ImagenesMovil.escuchando() || QsoMovil.txActivo ? "Estás escuchando en Digitales: páralo allí antes." : ""; }
    void aLaFrecuencia(long hz, String modo) { catOrden(() -> CatMovil.irA(hz, modo)); }
    /** Dónde está el móvil, también para el mapa de aviones. */
    void usarGps() {
        if (satelites == null) satelites = new SatelitesMovil(this, prefs);
        satelites.usarGps();
    }

    /** De Satélites: el contacto, preparado con su banda, su modo, las dos frecuencias y la vía. */
    void apuntarPorSatelite(String sat, String modo, long sube, long baja) {
        String b = Frecuencia.banda(sube / 1_000_000.0);
        tipoSel = "HF";
        if (b != null) bandaSel = b;
        modoSel = modo;
        prefs.edit().putString("tipo", tipoSel).putString("banda", bandaSel).putString("modo", modoSel).apply();
        viaSel = Via.SATELITE;
        viaCual = sat;
        viaTx = Frecuencia.adif(Frecuencia.texto(sube / 1_000_000.0));
        viaRx = Frecuencia.adif(Frecuencia.texto(baja / 1_000_000.0));
        mostrar("CONTACTO");
    }

    /** De Satélites: a ver las imágenes de ese, hasta que acabe su pase. */
    void abrirSstv(String sat, long hz, long hasta) {
        ImagenesMovil.delSatelite(sat, hz, hasta);
        elegirSstv();
    }

    private void elegirSstv() {
        if (QsoMovil.txActivo || QsoMovil.emisor().transmitiendo()) QsoMovil.parar("Se ha cambiado a SSTV: transmisión parada.");
        quitarCw();
        if (digEscuchando()) pararDig();      // la entrada de sonido, para las imágenes
        prefs.edit().putString("digTipo", "SSTV").putString("aireVista", "DIGITALES").apply();
        mostrar("AIRE");
    }

    void irConLaEmisora(long hz, String modo) {
        catOrden(() -> CatMovil.irA(hz, modo));
        ui.postDelayed(() -> { if ("AIRE".equals(pantalla)) mostrar("AIRE"); }, 700);
    }

    /** 0.38: abre una de las vistas de la pantalla "AIRE" (Digitales, Emisora, Clúster o Propagación). */
    private void abrirAire(String vista) {
        prefs.edit().putString("aireVista", vista).apply();
        mostrar("AIRE");
    }

    private void pantallaAire() {
        String vista = prefs.getString("aireVista", "DIGITALES");
        boolean ra = "RADIO".equals(vista), sat = "SATELITES".equals(vista), deMas = "CLUSTER".equals(vista) || "PROPAGACION".equals(vista) || sat || ra;      // 0.54: Satélites; 0.55: Radio
        contenido.addView(titulo("EMISORA".equals(vista) ? "Emisora" : "CLUSTER".equals(vista) ? "Clúster"
                : "PROPAGACION".equals(vista) ? "Propagación" : sat ? "Satélites" : ra ? "Radio" : "Digitales"));
        if ("EMISORA".equals(vista) || deMas && !(sat && SatelitesMovil.conPase())) {   // 0.38: se vuelve a donde se abrió
            Button vol = boton(deMas ? "‹ Volver a Más" : "‹ Volver a Contacto", TARJETA, TEXTO);
            vol.setTextSize(13);
            vol.setBackground(fondo(TARJETA, BORDE, 12));
            vol.setOnClickListener(v -> mostrar(deMas ? "MAS" : "CONTACTO"));
            contenido.addView(vol, new LinearLayout.LayoutParams(-2, dp(42)));
        }
        if (deMas && !sat && !ra) {
            LinearLayout t = tarjeta();
            t.addView(texto(onAir ? "ON AIR: estás en el Cluster de Bitácora 26 como " + indicativoOnAir() : "No estás ON AIR", 16, onAir ? ROJO : TEXTO, true));
            t.addView(texto("El botón ON AIR está en la pestaña Contacto, al lado de HF y CB.", 13, GRIS, false));
            contenido.addView(t, separado(8));
        }

        // 0.36: con la emisora conectada o escuchando FT8, siempre a mano: desconectar la emisora y cerrar todo
        boolean enDigitales = !"EMISORA".equals(vista) && !deMas;
        if (CatMovil.abierta() || digEscuchando() || enDigitales) {
            LinearLayout fila = new LinearLayout(this);
            fila.setOrientation(LinearLayout.HORIZONTAL);
            if (!CatMovil.abierta() && enDigitales) {   // 0.49 (Javier): desconectada, el botón es «Emisora» y lleva a su configuración
                Button d = boton("Emisora", NARANJA, OSCURO);
                d.setTextSize(13);
                d.setBackground(fondo(NARANJA, 0, 12));
                d.setOnClickListener(v -> abrirAire("EMISORA"));
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(48), 1);
                p.rightMargin = dp(8);
                fila.addView(d, p);
            }
            if (CatMovil.abierta()) {
                Button d = boton("Desconectar emisora", TARJETA, TEXTO);
                d.setTextSize(13);
                d.setBackground(fondo(TARJETA, BORDE, 12));
                d.setOnClickListener(v -> { soltarPtt(); hiloCat.execute(() -> { CatMovil.desconectar(); ui.post(() -> { ServicioEnElAire.actualizar(this, digEscuchando()); mostrar("AIRE"); }); }); });
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(48), 1);
                p.rightMargin = dp(8);
                fila.addView(d, p);
            }
            Button c = boton("Cerrar todo", Color.rgb(60, 30, 32), Color.rgb(255, 190, 185));
            c.setTextSize(13);
            c.setBackground(fondo(Color.rgb(60, 30, 32), ROJO, 12));
            c.setOnClickListener(v -> cerrarTodo(this));
            fila.addView(c, new LinearLayout.LayoutParams(0, dp(48), 1));
            contenido.addView(fila, separado(4));
        }

        // 0.38: ya no hay fila de Clúster / Propagación / Emisora / FT8 (cada una se abre desde su sitio)
        if (!"EMISORA".equals(vista) && !deMas) vista = "DIGITALES";
        if ("DIGITALES".equals(vista)) {
            if (aireEnMarcha) pararAire();
            pantallaDigitales();
            return;
        }
        if ("EMISORA".equals(vista)) {
            if (aireEnMarcha) pararAire();   // la emisora no necesita el clúster ni PSK Reporter
            pantallaEmisora();
            return;
        }
        if (sat) {      // 0.54
            if (aireEnMarcha) pararAire();
            if (satelites == null) satelites = new SatelitesMovil(this, prefs);
            satelites.pintar(contenido);
            return;
        }
        if (ra) {      // 0.55
            if (aireEnMarcha) pararAire();
            if (radio == null) radio = new RadioPantalla(this, prefs);
            radio.pintar(contenido, marco);
            return;
        }
        if ("PROPAGACION".equals(vista)) pantallaPropagacion(); else pantallaCluster();
        arrancarAire();
    }

    // ------------------------------------------------------------------ EN EL AIRE: Emisora (CAT por el cable USB, 0.35)

    private final java.util.concurrent.ExecutorService hiloCat = java.util.concurrent.Executors.newSingleThreadExecutor();
    private TextView catFrec, catModo, catEstado, catVfo, catTx;
    private Button catPtt;
    private volatile boolean pttPulsado = false;
    private android.content.BroadcastReceiver permisoUsb;

    static final String[][] CAT_PASOS = {{"10", "10 Hz"}, {"100", "100 Hz"}, {"1000", "1 kHz"}, {"5000", "5 kHz"}, {"10000", "10 kHz"}};
    static final String[] CAT_MODOS = {"LSB", "USB", "CW", "AM", "FM", "DATA"};
    static final Map<String, Long> CAT_BANDA_INICIO = new HashMap<>();
    static {
        String[] b = {"160m", "80m", "60m", "40m", "30m", "20m", "17m", "15m", "12m", "10m", "6m", "2m", "70cm"};
        long[] f = {1_840_000, 3_700_000, 5_354_000, 7_100_000, 10_120_000, 14_200_000, 18_130_000, 21_250_000, 24_950_000, 28_500_000, 50_150_000, 145_500_000, 433_500_000};
        for (int i = 0; i < b.length; i++) CAT_BANDA_INICIO.put(b[i], f[i]);
    }

    /** Frecuencia como la ve el radioaficionado: 14.074.000 */
    static String frecCat(long hz) {
        if (hz <= 0) return "—";
        long m = hz / 1_000_000, r = hz % 1_000_000;
        return String.format(Locale.ROOT, "%d.%03d.%03d", m, r / 1000, r % 1000);
    }

    /** El aviso de Android de «¿Dejar que Bitácora 26 use el cable?»: al contestar, se vuelve a pintar la pantalla. */
    private void escucharPermisoUsb() {
        if (permisoUsb != null) return;
        permisoUsb = new android.content.BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                boolean si = i.getBooleanExtra(android.hardware.usb.UsbManager.EXTRA_PERMISSION_GRANTED, false);
                CatMovil.registro(si ? "Permiso del cable USB: aceptado" : "Permiso del cable USB: no aceptado");
                if ("AIRE".equals(pantalla)) mostrar("AIRE");
            }
        };
        androidx.core.content.ContextCompat.registerReceiver(this, permisoUsb, new android.content.IntentFilter(CatMovil.PERMISO),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    private void pantallaEmisora() {
        escucharPermisoUsb();
        if (CatMovil.abierta()) pantallaEmisoraConectada(); else pantallaConectarEmisora();
    }

    private void pantallaConectarEmisora() {
        LinearLayout t = tarjeta();
        t.addView(texto("Conectar la emisora", 18, NARANJA, true));
        t.addView(texto("Enchufa el cable USB de la emisora al móvil o la tablet (con un adaptador OTG si hace falta).", 13, GRIS, false));
        CatMovil.cableElegido = prefs.getString("catCable", "");
        android.hardware.usb.UsbDevice d = CatMovil.cableEnchufado(this);
        TextView cable = texto(d == null ? "○ No hay ningún cable de emisora enchufado" : "● " + CatMovil.nombreCable(this, d), 15, d == null ? GRIS : VERDE, true);
        cable.setPadding(0, dp(10), 0, 0);
        t.addView(cable);
        // Si hay varios aparatos USB que parecen cables (por ejemplo con un hub), se elige cuál es el de la emisora
        List<android.hardware.usb.UsbDevice> cables = CatMovil.cablesEnchufados(this);
        if (cables.size() > 1) {
            t.addView(texto("Hay " + cables.size() + " aparatos USB. Toca el de la emisora:", 13, TEXTO, false), separado(8));
            for (android.hardware.usb.UsbDevice c : cables) {
                boolean es = d != null && c.getDeviceId() == d.getDeviceId();
                Button bc = ficha(CatMovil.nombreCable(this, c), es);
                bc.setTextSize(13);
                bc.setOnClickListener(v -> { prefs.edit().putString("catCable", CatMovil.claveCable(c)).apply(); mostrar("AIRE"); });
                t.addView(bc, separado(4));
            }
        }
        Button mirar = ficha("Volver a mirar", false);
        mirar.setOnClickListener(v -> mostrar("AIRE"));
        t.addView(mirar, separado(8));
        contenido.addView(t, separado(4));
        if (d == null) { verRegistroCat(); return; }

        if (!CatMovil.tienePermiso(this, d)) {
            LinearLayout p = tarjeta();
            p.addView(texto("Android tiene que dejar que Bitácora 26 use este cable.", 14, TEXTO, false));
            Button dar = boton("Dar permiso al cable", NARANJA, OSCURO);
            dar.setOnClickListener(v -> CatMovil.pedirPermiso(this, d));
            p.addView(dar, separado(8));
            contenido.addView(p, separado(10));
            return;
        }

        // Emisora (la misma lista que el PC; las no probadas llevan «EN PRUEBAS»)
        String modelo = prefs.getString("catModelo", "Kenwood TS-870");
        contenido.addView(rotulo("TU EMISORA"));
        Button elegir = boton(modelo + (RigDirecto.probada(modelo) ? "" : "  ·  EN PRUEBAS"), TARJETA, TEXTO);
        elegir.setBackground(fondo(TARJETA, BORDE, 10));
        elegir.setOnClickListener(v -> elegirModeloCat());
        contenido.addView(elegir);
        if (!RigDirecto.probada(modelo)) contenido.addView(texto("EN PRUEBAS: hecha según el manual de la emisora, todavía sin probar con una de verdad. Si te funciona (o no), avísanos.", 12, NARANJA, false), separado(4));

        // Puerto del cable (la FT-891 trae dos: el primero, «Enhanced», es el del CAT)
        int puertos = CatMovil.puertosDe(this, d);
        int puerto = Math.min(prefs.getInt("catPuerto", 0), Math.max(0, puertos - 1));
        if (puertos > 1) {
            contenido.addView(rotulo("PUERTO DEL CABLE"));
            LinearLayout f = new LinearLayout(this);
            f.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < puertos; i++) {
                int n = i;
                Button b = ficha("Puerto " + (i + 1) + (i == 0 ? " (CAT)" : ""), i == puerto);
                b.setOnClickListener(v -> { prefs.edit().putInt("catPuerto", n).apply(); mostrar("AIRE"); });
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(44), 1);
                p.rightMargin = dp(6);
                f.addView(b, p);
            }
            contenido.addView(f);
        }

        // Velocidad: la busca la app sola (primero prueba la que funcionó la última vez)
        int vel = prefs.getInt("catBaudios", 0);
        TextView nota = texto("La velocidad (baudios) la busca la app sola" + (vel > 0 ? ": la última vez fue " + vel + "." : "."), 12, GRIS, false);
        nota.setPadding(0, dp(10), 0, 0);
        contenido.addView(nota);

        TextView avance = texto(CatMovil.conectando ? "Conectando…" : "", 14, AZUL, false);
        avance.setPadding(0, dp(10), 0, 0);
        contenido.addView(avance);
        Button con = boton("CONECTAR", VERDE, OSCURO);
        con.setTextSize(18);
        con.setEnabled(!CatMovil.conectando);
        con.setOnClickListener(v -> {
            if (CatMovil.conectando) return;
            con.setEnabled(false);
            avance.setText("Conectando…");
            hiloCat.execute(() -> {
                CatMovil.civ = prefs.getInt("catCiv", 0);      // 0.52: Icom: la dirección con la que contestó la última vez
                String error = CatMovil.conectar(this, modelo, puerto, vel, txt -> ui.post(() -> avance.setText(txt)));
                if (error == null && digEscuchando() && "FTX".equals(prefs.getString("digTipo", "FTX"))) FiltroFt8.abrir();   // 0.51
                ui.post(() -> {
                    if (error == null) {
                        // Se guarda la que ha contestado, para probarla primero la próxima vez
                        prefs.edit().putInt("catBaudios", CatMovil.ultimaVelocidad(CatMovil.estado)).putInt("catCiv", CatMovil.civ).apply();
                        ServicioEnElAire.actualizar(this, digEscuchando());   // la emisora sigue conectada en segundo plano
                        if ("AIRE".equals(pantalla)) mostrar("AIRE");
                    } else {
                        con.setEnabled(true);
                        avance.setText("");
                        new AlertDialog.Builder(this).setTitle("No conecta").setMessage(error).setPositiveButton("Aceptar", null).show();
                    }
                });
            });
        });
        contenido.addView(con, separado(8));
        verRegistroCat();
    }

    private void elegirModeloCat() {
        String[] nombres = new String[CatMovil.MODELOS.length];
        for (int i = 0; i < nombres.length; i++) nombres[i] = CatMovil.MODELOS[i] + (CatMovil.MODELOS[i].startsWith("Otra") || RigDirecto.probada(CatMovil.MODELOS[i]) ? "" : "   (EN PRUEBAS)");
        new AlertDialog.Builder(this).setTitle("Tu emisora").setItems(nombres, (dlg, i) -> {
            prefs.edit().putString("catModelo", CatMovil.MODELOS[i]).putInt("catBaudios", 0).putInt("catCiv", 0).apply();
            mostrar("AIRE");
        }).show();
    }

    private void verRegistroCat() {
        Button reg = ficha("Ver lo que pasa con la emisora", false);
        reg.setTextSize(13);
        reg.setOnClickListener(v -> {
            TextView tv = texto(CatMovil.registroTexto().isEmpty() ? "Todavía no ha pasado nada." : CatMovil.registroTexto(), 12, TEXTO, false);
            tv.setTypeface(Typeface.MONOSPACE);
            tv.setTextIsSelectable(true);
            tv.setPadding(dp(16), dp(8), dp(16), dp(8));
            ScrollView sv = new ScrollView(this);
            sv.addView(tv);
            new AlertDialog.Builder(this).setTitle("Lo que pasa con la emisora").setView(sv).setPositiveButton("Cerrar", null).show();
        });
        contenido.addView(reg, separado(14));
    }

    private void pantallaEmisoraConectada() {
        String modelo = CatMovil.modelo;
        LinearLayout t = tarjeta();
        LinearLayout cab = new LinearLayout(this);
        cab.setOrientation(LinearLayout.HORIZONTAL);
        cab.setGravity(Gravity.CENTER_VERTICAL);
        cab.addView(texto(CatMovil.modeloCorto(modelo), 15, TEXTO, true));
        cab.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        catEstado = texto("", 12, VERDE, true);
        cab.addView(catEstado);
        t.addView(cab);
        catFrec = texto("—", 38, NARANJA, true);
        catFrec.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        catFrec.setGravity(Gravity.CENTER);
        catFrec.setPadding(0, dp(6), 0, 0);
        catFrec.setOnClickListener(v -> escribirFrecuenciaCat());
        t.addView(catFrec);
        LinearLayout l2 = new LinearLayout(this);
        l2.setOrientation(LinearLayout.HORIZONTAL);
        l2.setGravity(Gravity.CENTER);
        catModo = texto("", 16, AZUL, true);
        catVfo = texto("", 14, GRIS, true);
        catTx = texto("", 14, ROJO, true);
        l2.addView(catModo);
        l2.addView(catVfo);
        l2.addView(catTx);
        t.addView(l2);
        t.addView(texto("Toca la frecuencia para escribirla.", 11, GRIS, false));
        contenido.addView(t, separado(4));

        // Mover la frecuencia a pasos
        int paso = prefs.getInt("catPaso", 1000);
        LinearLayout mover = new LinearLayout(this);
        mover.setOrientation(LinearLayout.HORIZONTAL);
        Button menos = boton("−", TARJETA, TEXTO), mas = boton("+", TARJETA, TEXTO);
        for (Button b : new Button[]{menos, mas}) { b.setTextSize(26); b.setBackground(fondo(TARJETA, BORDE, 12)); }
        menos.setOnClickListener(v -> moverCat(-paso));
        mas.setOnClickListener(v -> moverCat(paso));
        LinearLayout.LayoutParams pm = new LinearLayout.LayoutParams(0, dp(56), 1);
        pm.rightMargin = dp(8);
        mover.addView(menos, pm);
        mover.addView(mas, new LinearLayout.LayoutParams(0, dp(56), 1));
        contenido.addView(mover, separado(10));
        LinearLayout pasos = new LinearLayout(this);
        pasos.setOrientation(LinearLayout.HORIZONTAL);
        for (String[] ps : CAT_PASOS) {
            int n = Integer.parseInt(ps[0]);
            Button b = ficha(ps[1], n == paso);
            b.setTextSize(12);
            b.setPadding(dp(2), 0, dp(2), 0);
            b.setMinWidth(0);
            b.setOnClickListener(v -> { prefs.edit().putInt("catPaso", n).apply(); mostrar("AIRE"); });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(40), 1);
            p.rightMargin = dp(4);
            pasos.addView(b, p);
        }
        contenido.addView(pasos, separado(6));

        // Banda y modo
        contenido.addView(rotulo("BANDA"));
        String bandaAhora = Frecuencia.banda(CatMovil.frecuencia() / 1_000_000.0);
        contenido.addView(fichasDeslizantes(BANDAS_HF, bandaAhora == null ? "" : bandaAhora, this::bandaCat));
        contenido.addView(rotulo("MODO"));
        contenido.addView(fichasDeslizantes(CAT_MODOS, CatMovil.modoTexto(CatMovil.modoPm()).replace("DIGI", "DATA"), m -> {
            catOrden(() -> m.equals("DATA") ? CatMovil.ponerModoDatos() : CatMovil.ponerModo(m));
            // se vuelve a pintar para que se marque el modo que tiene ahora la emisora (antes se quedaba marcado el de antes)
            ui.postDelayed(() -> { if ("AIRE".equals(pantalla) && catFrec != null) mostrar("AIRE"); }, 700);
        }));

        // VFO y SPLIT
        contenido.addView(rotulo("VFO"));
        LinearLayout vf = new LinearLayout(this);
        vf.setOrientation(LinearLayout.HORIZONTAL);
        boolean b = CatMovil.vfoB(), sp = CatMovil.split();
        String[][] bot = {{"A", "VFO A"}, {"B", "VFO B"}, {"=", "A = B"}, {"S", sp ? "SPLIT ●" : "SPLIT"}};
        for (String[] x : bot) {
            boolean si = x[0].equals("A") && !b || x[0].equals("B") && b || x[0].equals("S") && sp;
            Button bt = ficha(x[1], si);
            bt.setTextSize(13);
            bt.setMinWidth(0);
            bt.setPadding(dp(2), 0, dp(2), 0);
            bt.setOnClickListener(v -> {
                switch (x[0]) {
                    case "A": catOrden(() -> CatMovil.ponerVfo(false)); break;
                    case "B": catOrden(() -> CatMovil.ponerVfo(true)); break;
                    case "=": catOrden(CatMovil::igualarVfo); break;
                    default: catOrden(() -> CatMovil.ponerSplit(!CatMovil.split()));
                }
                ui.postDelayed(() -> { if ("AIRE".equals(pantalla) && catFrec != null) mostrar("AIRE"); }, 700);
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(44), 1);
            p.rightMargin = dp(4);
            vf.addView(bt, p);
        }
        contenido.addView(vf);

        // Potencia (solo donde el PC la deja tocar)
        int[] rango = CatMovil.potenciaRango(modelo);
        if (rango != null) {
            contenido.addView(rotulo("POTENCIA"));
            LinearLayout fp = new LinearLayout(this);
            fp.setOrientation(LinearLayout.HORIZONTAL);
            fp.setGravity(Gravity.CENTER_VERTICAL);
            TextView vatios = texto(CatMovil.potencia >= 0 ? CatMovil.potencia + " W" : "… W", 15, TEXTO, true);
            android.widget.SeekBar barra = new android.widget.SeekBar(this);
            barra.setMax(rango[1] - rango[0]);
            barra.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
                public void onProgressChanged(android.widget.SeekBar s, int v, boolean usuario) { vatios.setText((v + rango[0]) + " W"); }
                public void onStartTrackingTouch(android.widget.SeekBar s) { }
                public void onStopTrackingTouch(android.widget.SeekBar s) { int w = s.getProgress() + rango[0]; hiloCat.execute(() -> CatMovil.ponerPotencia(w)); }
            });
            if (CatMovil.potencia >= 0) barra.setProgress(Math.max(0, CatMovil.potencia - rango[0]));   // la última conocida, ya mismo
            fp.addView(barra, new LinearLayout.LayoutParams(0, dp(44), 1));
            fp.addView(vatios, new LinearLayout.LayoutParams(dp(70), -2));
            contenido.addView(fp);
            hiloCat.execute(() -> {   // la potencia que tiene ahora la emisora
                try {
                    int w = CatMovil.leerPotencia();
                    CatMovil.registro(w >= 0 ? "Potencia leída: " + w + " W" : "La emisora no ha dicho su potencia (PC;)");
                    ui.post(() -> {
                        // el número se pone siempre aquí (si la barra no se mueve, Android no avisa y se quedaba en «… W»)
                        if (w >= 0) { barra.setProgress(Math.max(0, w - rango[0])); vatios.setText(w + " W"); }
                        else if (CatMovil.potencia < 0) vatios.setText("? W");
                    });
                } catch (InterruptedException ignored) { }
            });
        }

        // ACOPLAR (como el PC: baja a 10 W, enciende el acoplador, pregunta, acopla y devuelve la potencia)
        if (CatMovil.acopladorInterno(modelo) != null) {
            Button ac = boton("ACOPLAR  (a " + CatMovil.POTENCIA_ACOPLAR + " W)", TARJETA, NARANJA);
            ac.setBackground(fondo(TARJETA, NARANJA, 12));
            ac.setOnClickListener(v -> acoplarCat(ac));
            contenido.addView(ac, separado(14));
        }

        // PTT: mientras lo tengas pulsado, la emisora transmite
        catPtt = boton("PTT · mantén pulsado para transmitir", Color.rgb(60, 30, 32), Color.rgb(255, 190, 185));
        catPtt.setTextSize(15);
        catPtt.setMinHeight(dp(70));
        catPtt.setBackground(fondo(Color.rgb(60, 30, 32), ROJO, 14));
        catPtt.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == android.view.MotionEvent.ACTION_DOWN) { pttPulsado = true; hiloCat.execute(() -> CatMovil.ptt(true)); ui.postDelayed(cortarPtt, 180_000); }
            else if (a == android.view.MotionEvent.ACTION_UP || a == android.view.MotionEvent.ACTION_CANCEL) soltarPtt();
            return true;
        });
        contenido.addView(catPtt, separado(16));
        contenido.addView(texto("Al soltar vuelve a recibir. Por seguridad se suelta solo a los 3 minutos.", 11, GRIS, false));

        Button desc = boton("Desconectar la emisora", TARJETA, GRIS);
        desc.setBackground(fondo(TARJETA, BORDE, 12));
        desc.setOnClickListener(v -> { soltarPtt(); hiloCat.execute(() -> { CatMovil.desconectar(); ui.post(() -> { ServicioEnElAire.actualizar(this, digEscuchando()); if ("AIRE".equals(pantalla)) mostrar("AIRE"); }); }); });
        contenido.addView(desc, separado(18));
        verRegistroCat();

        ui.removeCallbacks(refrescoCat);
        ui.post(refrescoCat);
    }

    private final Runnable cortarPtt = () -> { if (pttPulsado) { CatMovil.registro("PTT: 3 minutos seguidos, se suelta solo"); soltarPtt(); } };

    private void soltarPtt() {
        ui.removeCallbacks(cortarPtt);
        if (!pttPulsado) return;
        pttPulsado = false;
        hiloCat.execute(() -> CatMovil.ptt(false));
    }

    /** Lo que dice la emisora, en pantalla cada poco (mientras se ve la pantalla Emisora). */
    private final Runnable refrescoCat = new Runnable() {
        @Override public void run() {
            if (catFrec == null || !"AIRE".equals(pantalla)) return;
            if (!CatMovil.abierta()) { mostrar("AIRE"); return; }
            boolean ok = CatMovil.conectada();
            catEstado.setText(ok ? "● EN LÍNEA" : "○ NO CONTESTA");
            catEstado.setTextColor(ok ? VERDE : ROJO);
            catFrec.setText(frecCat(CatMovil.frecuencia()));
            String m = CatMovil.modoTexto(CatMovil.modoPm());
            catModo.setText(m.isEmpty() ? "" : m + "   ");
            catVfo.setText((CatMovil.vfoB() ? "VFO B" : "VFO A") + (CatMovil.split() ? " · SPLIT  " : "  "));
            boolean tx = CatMovil.transmite();
            catTx.setText(tx ? "● TX" : "");
            if (catPtt != null) catPtt.setBackground(fondo(tx ? ROJO : Color.rgb(60, 30, 32), ROJO, 14));
            ui.postDelayed(this, 300);
        }
    };

    /** Manda una orden a la emisora sin parar la pantalla; si no se puede, lo dice. */
    private void catOrden(java.util.function.Supplier<String> orden) {
        hiloCat.execute(() -> {
            String e = orden.get();
            if (e != null) ui.post(() -> Toast.makeText(this, e, Toast.LENGTH_LONG).show());
        });
    }

    private void moverCat(int hz) {
        long f = CatMovil.frecuencia();
        if (f <= 0) return;
        long n = Math.max(0, (f / Math.abs(hz)) * Math.abs(hz) + hz);   // redondeado al paso, como el mando de la emisora
        if (hz > 0 && f % hz != 0) n = (f / hz) * hz + hz;
        if (hz < 0 && f % -hz != 0) n = (f / -hz) * -hz;
        long fn = n;
        catOrden(() -> CatMovil.ponerFrecuencia(fn));
    }

    private void bandaCat(String banda) {
        long actual = CatMovil.frecuencia();
        String ba = Frecuencia.banda(actual / 1_000_000.0);
        if (ba != null && actual > 0) prefs.edit().putLong("catEn_" + ba, actual).apply();   // se recuerda dónde estabas en esa banda
        long f = prefs.getLong("catEn_" + banda, CAT_BANDA_INICIO.containsKey(banda) ? CAT_BANDA_INICIO.get(banda) : 0);
        if (f <= 0) return;
        catOrden(() -> CatMovil.ponerFrecuencia(f));
        ui.postDelayed(() -> { if ("AIRE".equals(pantalla) && catFrec != null) mostrar("AIRE"); }, 700);
    }

    private void escribirFrecuenciaCat() {
        EditText e = campo("14.074", false, 22);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        e.setKeyListener(android.text.method.DigitsKeyListener.getInstance("0123456789.,"));
        e.setFilters(new InputFilter[0]);
        FrameLayout f = new FrameLayout(this);
        f.setPadding(dp(20), dp(8), dp(20), 0);
        f.addView(e);
        new AlertDialog.Builder(this).setTitle("Frecuencia (MHz)").setView(f)
                .setPositiveButton("Poner", (d, w) -> {
                    double mhz = Frecuencia.mhz(e.getText().toString());
                    if (Double.isNaN(mhz)) { Toast.makeText(this, "Frecuencia no válida (ejemplo: 14.074)", Toast.LENGTH_LONG).show(); return; }
                    long hz = Math.round(mhz * 1_000_000);
                    catOrden(() -> CatMovil.ponerFrecuencia(hz));
                })
                .setNegativeButton("Cancelar", null).show();
    }

    private void acoplarCat(Button b) {
        b.setEnabled(false);
        b.setText("ACOPLANDO…");
        hiloCat.execute(() -> {
            String[] error = new String[1];
            CatMovil.Acople a = null;
            try { a = CatMovil.acoplarPaso1(error); } catch (InterruptedException ignored) { }
            CatMovil.Acople fa = a;
            ui.post(() -> {
                if (fa == null) {
                    terminarAcoplar(b, error[0] == null ? "No se ha podido acoplar." : error[0]);
                    return;
                }
                new AlertDialog.Builder(this).setTitle("Acoplar").setCancelable(false)
                        .setMessage("Potencia bajada a " + CatMovil.POTENCIA_ACOPLAR + " W y acoplador encendido.\n\n"
                                + "Al pulsar Aceptar la emisora transmitirá unos segundos para acoplar. Mira que la frecuencia esté libre.\n\n"
                                + "Si acopla bien, vuelvo a poner la potencia que tenías.")
                        .setPositiveButton("Aceptar", (d, w) -> hiloCat.execute(() -> {
                            String r;
                            try { r = CatMovil.acoplarPaso2(fa); } catch (InterruptedException e) { r = "Acoplar se ha interrumpido."; }
                            String fr = r;
                            ui.post(() -> terminarAcoplar(b, fr));
                        }))
                        .setNegativeButton("Cancelar", (d, w) -> hiloCat.execute(() -> {
                            String r = CatMovil.acoplarCancelar(fa);
                            ui.post(() -> terminarAcoplar(b, r));
                        })).show();
            });
        });
    }

    private void terminarAcoplar(Button b, String aviso) {
        b.setEnabled(true);
        b.setText("ACOPLAR  (a " + CatMovil.POTENCIA_ACOPLAR + " W)");
        if (aviso != null) new AlertDialog.Builder(this).setTitle("Acoplar").setMessage(aviso).setPositiveButton("Aceptar", null).show();
    }

    /** Barra de la emisora en la pestaña Contacto: lo que tiene puesto y un botón para pasarlo al contacto. */
    private void barraCatContacto(EditText frec, Runnable alPonerModo) {
        if (!CatMovil.abierta()) return;
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.HORIZONTAL);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setBackground(fondo(Color.rgb(22, 44, 36), VERDE, 10));
        b.setPadding(dp(12), dp(6), dp(8), dp(6));
        TextView t = texto("", 14, TEXTO, true);
        t.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        b.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        Button usar = ficha("Usar", false);
        usar.setTextSize(13);
        b.addView(usar, new LinearLayout.LayoutParams(-2, dp(40)));
        java.util.function.Consumer<Boolean> pasar = conModo -> {
            long hz = CatMovil.frecuencia();
            if (hz > 0) frec.setText(Frecuencia.adif(Frecuencia.texto(hz / 1_000_000.0)));
            String m = CatMovil.modoTexto(CatMovil.modoPm());
            if (conModo && !m.isEmpty() && !"DIGI".equals(m) && java.util.Arrays.asList(MODOS_HF).contains(m) && !m.equals(modoSel)) { viaDirecta(false); modoSel = m; prefs.edit().putString("modo", m).apply(); alPonerModo.run(); }
        };
        usar.setOnClickListener(v -> pasar.accept(true));
        Runnable vivo = new Runnable() {
            @Override public void run() {
                if (!b.isAttachedToWindow() || !"CONTACTO".equals(pantalla)) return;   // ya no se ve: se para
                t.setText("EMISORA  " + frecCat(CatMovil.frecuencia()) + "  " + CatMovil.modoTexto(CatMovil.modoPm()) + (CatMovil.transmite() ? "  TX" : ""));
                ui.postDelayed(this, 500);
            }
        };
        contenido.addView(b, contenido.indexOfChild(frec) + 1, separado(6));
        t.setText("EMISORA  " + frecCat(CatMovil.frecuencia()) + "  " + CatMovil.modoTexto(CatMovil.modoPm()));
        ui.postDelayed(vivo, 300);
        ui.postDelayed(() -> { if (frec.getText().toString().trim().isEmpty()) pasar.accept(false); }, 400);   // al abrir: la frecuencia de la emisora
    }

    // ------------------------------------------------------------------ EN EL AIRE: Digitales FT8/FT4 (0.36: escuchar; transmitir llega después)

    /** Una línea descodificada. */
    static final class LineaDig {
        final long inicio; final int snr; final double dt, hz; final String msg; final digitales.GeneradorFtx.Modo modo;
        LineaDig(long inicio, int snr, double dt, double hz, String msg, digitales.GeneradorFtx.Modo modo) {
            this.inicio = inicio; this.snr = snr; this.dt = dt; this.hz = hz; this.msg = msg; this.modo = modo;
        }
    }

    // Frecuencias de llamada (dial, USB) de FT8 y FT4: las mismas que el PC
    static final String[][] FREC_FT8 = {{"160m", "1840000"}, {"80m", "3573000"}, {"60m", "5357000"}, {"40m", "7074000"},
            {"30m", "10136000"}, {"20m", "14074000"}, {"17m", "18100000"}, {"15m", "21074000"}, {"12m", "24915000"},
            {"10m", "28074000"}, {"6m", "50313000"}, {"2m", "144174000"}, {"70cm", "432174000"}};
    static final String[][] FREC_FT4 = {{"80m", "3575000"}, {"40m", "7047500"}, {"30m", "10140000"}, {"20m", "14080000"},
            {"17m", "18104000"}, {"15m", "21140000"}, {"12m", "24919000"}, {"10m", "28180000"}, {"6m", "50318000"}, {"2m", "144170000"}};

    // Lo de FT8 es «static»: sigue escuchando aunque Android cierre y vuelva a abrir la pantalla de la app (0.36)
    private static digitales.MotorDigitales digMotor;
    private static volatile long digDesfase = 0;          // lo que hay que sumar al reloj del móvil (por la hora de internet)
    private static volatile String digRelojTexto = "Mirando la hora exacta…";
    private static volatile long digRelojMs = 0;
    private static final List<LineaDig> digLineas = new ArrayList<>();
    private static volatile double digNivelDb = 0;
    private static volatile String digEstado = "";
    static volatile MainActivity actual;          // la pantalla de la app que se ve ahora (o null)
    private CascadaVista digCascada;
    private LinearLayout digLista;
    private TextView digReloj, digNivelTxt, digEstadoTxt;
    private ProgressBar digNivel, digPeriodo;
    // 0.38: pantalla nueva de FT8/FT4 (como el interactivo)
    private TextView digTurnoTxt, digHoraChip;
    private LinearLayout digTxAjustes;
    static final int ROJO_CLARO = Color.rgb(255, 138, 128), LISTA = Color.rgb(14, 24, 40);
    /** «Me llaman»: una línea por estación que me ha llamado en esta sesión {indicativo, inicio, snr, mensaje} (no se borra hasta cerrar la app). */
    private static final java.util.LinkedHashMap<String, Object[]> digLlaman = new java.util.LinkedHashMap<>();

    // ------------------------------------------------------------------ 0.48: CW (descodificador y Aprender CW)
    static final String[][] FREC_CW = {{"160m", "1830000"}, {"80m", "3530000"}, {"60m", "5354000"}, {"40m", "7030000"}, {"30m", "10116000"},
            {"20m", "14050000"}, {"17m", "18080000"}, {"15m", "21050000"}, {"12m", "24900000"}, {"10m", "28050000"}};
    private static digitales.cw.CwDemod cwDemod;
    private static final StringBuilder cwTexto = new StringBuilder();   // lo descodificado en esta sesión
    private static java.util.function.BiConsumer<float[], Integer> cwOyente;
    private static final float[] cwAnillo = new float[digitales.MotorDigitales.FS];   // el último segundo, para «Buscar señal»
    private static int cwPos = 0;
    private TextView cwTextoVista, cwDatos;

    /** Al elegir CW: la emisora a CW en la banda en la que está y el descodificador en marcha. */
    private void elegirCw() {
        if (QsoMovil.txActivo || QsoMovil.emisor().transmitiendo()) QsoMovil.parar("Se ha cambiado a CW: transmisión parada.");
        prefs.edit().putString("digTipo", "CW").apply();
        if (ImagenesMovil.escuchando()) { ImagenesMovil.parar(); ServicioEnElAire.actualizar(this, false); }      // 0.54
        long f = CatMovil.abierta() ? CatMovil.frecuencia() : 0;
        String bnd = f > 0 ? Frecuencia.banda(f / 1_000_000.0) : null;
        if (bnd != null) for (String[] x : FREC_CW) if (x[0].equals(bnd)) {
            long hz = Long.parseLong(x[1]);
            catOrden(() -> CatMovil.irA(hz, "CW"));
            Toast.makeText(this, "CW: emisora a " + frecCat(hz), Toast.LENGTH_SHORT).show();
        }
        ponerCw();
        mostrar("AIRE");
    }

    /** El descodificador de CW escucha el mismo sonido que DIGITALES (la tarjeta USB). */
    private void ponerCw() {
        if (cwDemod == null) {
            cwDemod = new digitales.cw.CwDemod(t -> ui.post(() -> {
                synchronized (cwTexto) { cwTexto.append(t); if (cwTexto.length() > 20000) cwTexto.delete(0, cwTexto.length() - 15000); }
                if (cwTextoVista != null) cwTextoVista.setText(cwTexto);
            }));
            cwDemod.ponerTono(prefs.getInt("cwTono", 700));
        }
        if (cwOyente == null) {
            cwOyente = (buf, n) -> {
                digitales.cw.CwDemod d = cwDemod;
                if (d != null) d.procesar(buf, n);
                synchronized (cwAnillo) { for (int i = 0; i < n; i++) { cwAnillo[cwPos] = buf[i]; cwPos = (cwPos + 1) % cwAnillo.length; } }
            };
            digitales.MotorDigitales.OYENTES.add(cwOyente);
        }
    }

    private void quitarCw() {
        if (cwOyente != null) { digitales.MotorDigitales.OYENTES.remove(cwOyente); cwOyente = null; }
    }

    /** «Buscar señal»: la frecuencia más fuerte entre 300 y 1500 Hz del último segundo. */
    private static double buscarTonoCw() {
        float[] a;
        synchronized (cwAnillo) { a = cwAnillo.clone(); }
        double mejor = -1, hzMejor = -1, fs = digitales.MotorDigitales.FS;
        for (double hz = 300; hz <= 1500; hz += 5) {
            double w = 2 * Math.PI * hz / fs, c = 2 * Math.cos(w), s1 = 0, s2 = 0;
            for (float x : a) { double s0 = x + c * s1 - s2; s2 = s1; s1 = s0; }
            double pot = s1 * s1 + s2 * s2 - c * s1 * s2;
            if (pot > mejor) { mejor = pot; hzMejor = hz; }
        }
        return hzMejor;
    }

    private void pantallaCw() {
        ponerCw();
        digCascada = new CascadaVista(this);
        double tono = cwDemod.tono();
        digCascada.ponerRaya(tono);
        digCascada.alTocar(hz -> {
            cwDemod.ponerTono(hz);
            prefs.edit().putInt("cwTono", (int) hz).apply();
            digCascada.ponerRaya(hz);
            if (cwDatos != null) cwDatos.setText(datosCw());
        });
        contenido.addView(digCascada, new LinearLayout.LayoutParams(-1, dp(96)) {{ topMargin = dp(10); }});
        contenido.addView(texto("Toca la cascada sobre la señal (raya roja) o pulsa «Buscar señal».", 11, GRIS, false), separado(4));
        LinearLayout fila = new LinearLayout(this);
        fila.setOrientation(LinearLayout.HORIZONTAL);
        fila.setGravity(Gravity.CENTER_VERTICAL);
        cwDatos = texto(datosCw(), 13, TEXTO, true);
        fila.addView(cwDatos, new LinearLayout.LayoutParams(0, -2, 1));
        Button buscar = ficha("Buscar señal", false);
        buscar.setTextSize(13);
        buscar.setOnClickListener(v -> {
            double hz = buscarTonoCw();
            if (hz > 0) { cwDemod.ponerTono(hz); prefs.edit().putInt("cwTono", (int) hz).apply(); digCascada.ponerRaya(hz); cwDatos.setText(datosCw()); }
        });
        fila.addView(buscar, new LinearLayout.LayoutParams(-2, dp(42)));
        contenido.addView(fila, separado(8));
        LinearLayout caja = new LinearLayout(this);
        caja.setOrientation(LinearLayout.VERTICAL);
        caja.setPadding(dp(12), dp(10), dp(12), dp(10));
        cwTextoVista = texto("", 16, TEXTO, false);
        cwTextoVista.setTypeface(Typeface.MONOSPACE);
        synchronized (cwTexto) { cwTextoVista.setText(cwTexto.length() == 0 ? "" : cwTexto); }
        cwTextoVista.setHint(digEscuchando() ? "Esperando CW…" : "Pulsa ESCUCHAR.");
        cwTextoVista.setHintTextColor(GRIS);
        caja.addView(cwTextoVista);
        CajaDeslizante cd = cajaDeslizante(caja, dp(240));
        contenido.addView(cd, separado(8));
        cd.post(() -> cd.fullScroll(View.FOCUS_DOWN));
        Button borrar = ficha("Borrar", false);
        borrar.setOnClickListener(v -> { synchronized (cwTexto) { cwTexto.setLength(0); } cwTextoVista.setText(""); });
        contenido.addView(borrar, new LinearLayout.LayoutParams(-2, dp(42)) {{ topMargin = dp(8); }});
        Button aprender = boton("Aprender CW · llave en la pantalla y lecciones", NARANJA, FONDO);
        aprender.setTextSize(14);
        aprender.setBackground(fondo(NARANJA, 0, 12));
        aprender.setOnClickListener(v -> mostrar("CW_APRENDER"));
        contenido.addView(aprender, new LinearLayout.LayoutParams(-1, dp(52)) {{ topMargin = dp(14); }});
        contenido.addView(texto("Transmitir en CW desde el móvil: todavía no (solo recibir).", 11, GRIS, false), separado(6));
    }

    private String datosCw() {
        digitales.cw.CwDemod d = cwDemod;
        if (d == null) return "";
        return String.format(Locale.ROOT, "Tono %.0f Hz · %.0f ppm", d.tono(), d.ppm());
    }

    // ------------------------------------------------------------------ 0.48: Aprender CW
    static final String KOCH = "KMURESNAPTLWI.JZ=FOY,VG5/Q92H38B?47C1D60X";
    private TonoCw tonoCw;
    private digitales.cw.Manipulador manipCw;
    private digitales.cw.AnalizadorManipulacion analCw;
    private final java.util.Random azarCw = new java.util.Random();
    private final List<Character> bolsaCw = new ArrayList<>(), bolsaCwM = new ArrayList<>();
    private TextView cwGrande, cwMorse, cwUltima, cwTanda, cwManipTexto, cwMedidas, cwCopiaRes;
    private EditText cwCopia;
    private boolean cwTandaActiva, cwEsperando, cwManipActiva, cwEsperandoManip;
    private char cwLetra, cwLetraManip;
    private int cwOk, cwTotal, cwMOk, cwMTotal;
    private long cwFinTanda, cwFinManip;
    private String cwTextoCopiar = "";
    private final Runnable relojCw = new Runnable() {
        @Override public void run() {
            if (analCw != null) analCw.reloj(System.nanoTime() / 1_000_000);
            if ("CW_APRENDER".equals(pantalla)) ui.postDelayed(this, 30);
        }
    };

    private int cwPpm() { return prefs.getInt("cwPpm", 20); }
    private int cwEfec() { return Math.min(cwPpm(), prefs.getInt("cwEfec", 8)); }
    private int cwLeccion() { return Math.max(2, Math.min(KOCH.length(), prefs.getInt("cwLeccion", 2))); }

    private void prepararAprenderCw() {
        if (tonoCw == null) tonoCw = new TonoCw();
        tonoCw.ponerTono(prefs.getInt("cwTonoPractica", 650));
        tonoCw.ponerVolumen(prefs.getInt("cwVolumen", 70) / 100.0);
        if (analCw == null) analCw = new digitales.cw.AnalizadorManipulacion(this::cwManipulado, cwPpm());
        String tipo = prefs.getString("cwLlave", "RECTA");
        digitales.cw.Manipulador.Tipo t = "YAMBICO_A".equals(tipo) ? digitales.cw.Manipulador.Tipo.YAMBICO_A
                : "YAMBICO_B".equals(tipo) ? digitales.cw.Manipulador.Tipo.YAMBICO_B : digitales.cw.Manipulador.Tipo.RECTA;
        if (manipCw == null) manipCw = new digitales.cw.Manipulador(t, cwPpm(), (ap, ms) -> {
            TonoCw tc = tonoCw;
            if (tc != null) tc.tecla(ap);
            digitales.cw.AnalizadorManipulacion an = analCw;
            if (an != null) an.cambio(ap, ms);
        });
        manipCw.ponerTipo(t);
        manipCw.ponerPpm(cwPpm());
        ui.removeCallbacks(relojCw);
        ui.post(relojCw);
    }

    /** Lo que se manipula con la llave de la pantalla (letra a letra). */
    private void cwManipulado(String s) {
        ui.post(() -> {
            if (cwManipActiva && cwEsperandoManip) { for (char c : s.toCharArray()) if (c != ' ') cwResponderManip(c); return; }
            if (cwManipTexto != null) {
                cwManipTexto.append(s);
                CharSequence t = cwManipTexto.getText();
                if (t.length() > 600) cwManipTexto.setText(t.subSequence(t.length() - 400, t.length()));
            }
            cwPintarMedidas();
        });
    }

    private void cwPintarMedidas() {
        if (cwMedidas == null || analCw == null) return;
        double[] m = analCw.medidas();
        if (Double.isNaN(m[0])) { cwMedidas.setText("Manipula unas letras y aquí verás tu velocidad y tus medidas."); return; }
        cwMedidas.setText(String.format(Locale.ROOT, "Tu velocidad: %.0f ppm\nRayas: %s\nEspacio dentro de la letra: %s\nEspacio entre letras: %s",
                analCw.ppm(), cwMedida(m[1], 3, "cortas", "largas"), cwMedida(m[2], 1, "cortos", "largos"), cwMedida(m[3], 3, "cortos", "largos")));
    }

    private static String cwMedida(double v, double ideal, String corto, String largo) {
        if (Double.isNaN(v)) return "—";
        double r = v / ideal;
        return String.format(Locale.ROOT, "%s (%.1f puntos; deberían ser %.0f)", r > 0.8 && r < 1.25 ? "bien" : r < 1 ? "algo " + corto : "algo " + largo, v, ideal);
    }

    /** Hace sonar un texto en CW por el altavoz del móvil (velocidad y espaciado Farnsworth de los ajustes). */
    private void cwTocar(String texto, Runnable alAcabar) {
        if (tonoCw == null) return;
        double ppm = cwPpm(), efec = cwEfec();
        double farns = efec >= ppm ? 1 : Math.max(1, (60 * ppm - 37.2 * efec) / (19 * 1.2 * efec));
        List<Double> el = new ArrayList<>(digitales.cw.CwMod.elementos(texto, farns));
        el.add(0, -2.0);
        tonoCw.tocar(digitales.cw.CwMod.audio(el, TonoCw.FS, ppm, prefs.getInt("cwTonoPractica", 650), 5), alAcabar);
    }

    private static String cwCodigo(char c) {
        String m = digitales.cw.Morse.codigo(String.valueOf(c));
        return m == null ? "" : m.replace('.', '·').replace('-', '—');
    }

    private char cwDeLaBolsa(List<Character> b) {
        if (b.isEmpty()) {
            String sab = KOCH.substring(0, cwLeccion());
            for (int r = 0; r < 3; r++) for (char c : sab.toCharArray()) b.add(c);
            if (sab.length() >= 4) b.add(sab.charAt(sab.length() - 1));
            java.util.Collections.shuffle(b, azarCw);
        }
        return b.remove(b.size() - 1);
    }

    private void pantallaAprenderCw() {
        prepararAprenderCw();
        String vista = prefs.getString("cwVista", "LLAVE");
        contenido.addView(titulo("Aprender CW"));
        Button vol = boton("‹ Volver a CW", TARJETA, TEXTO);
        vol.setTextSize(13);
        vol.setBackground(fondo(TARJETA, BORDE, 12));
        vol.setOnClickListener(v -> { cwParar(); mostrar("AIRE"); });
        contenido.addView(vol, new LinearLayout.LayoutParams(-2, dp(42)));
        String[][] vistas = {{"LLAVE", "Llave"}, {"ESCUCHAR", "Oír letras"}, {"MANIPULAR", "Manipular letras"}, {"COPIAR", "Copiar"}, {"AJUSTES", "Ajustes"}};
        String[] et = new String[vistas.length];
        String elegida = vistas[0][1];
        for (int i = 0; i < vistas.length; i++) { et[i] = vistas[i][1]; if (vistas[i][0].equals(vista)) elegida = vistas[i][1]; }
        contenido.addView(fichasDeslizantes(et, elegida, x -> {
            for (String[] v2 : vistas) if (v2[1].equals(x)) { cwParar(); prefs.edit().putString("cwVista", v2[0]).apply(); mostrar("CW_APRENDER"); }
        }), separado(10));
        switch (vista) {
            case "ESCUCHAR": cwVistaEscuchar(); break;
            case "MANIPULAR": cwVistaManipular(); break;
            case "COPIAR": cwVistaCopiar(); break;
            case "AJUSTES": cwVistaAjustes(); break;
            default: cwVistaLlave();
        }
    }

    private void cwParar() {
        cwTandaActiva = false; cwEsperando = false; cwManipActiva = false; cwEsperandoManip = false;
        if (tonoCw != null) { tonoCw.pararTexto(); tonoCw.tecla(false); }
        if (manipCw != null) manipCw.contactos(0);
    }

    /** La llave en la pantalla: vertical (un botón) o paddle (dos botones: punto y raya). */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private View cwLlave() {
        boolean paddle = !"RECTA".equals(prefs.getString("cwLlave", "RECTA"));
        LinearLayout f = new LinearLayout(this);
        f.setOrientation(LinearLayout.HORIZONTAL);
        int[] bits = {0};
        String[][] botones = paddle ? new String[][]{{"·", "1"}, {"—", "2"}} : new String[][]{{"PULSA AQUÍ", "1"}};
        for (String[] bt : botones) {
            int bit = Integer.parseInt(bt[1]);
            TextView t = texto(bt[0], paddle ? 44 : 22, OSCURO, true);
            t.setGravity(Gravity.CENTER);
            t.setBackground(fondo(NARANJA, 0, 18));
            t.setOnTouchListener((v, e) -> {
                int a = e.getActionMasked();
                if (a == android.view.MotionEvent.ACTION_DOWN) {
                    bits[0] |= bit;
                    v.setBackground(fondo(Color.rgb(255, 214, 120), 0, 18));
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                } else if (a == android.view.MotionEvent.ACTION_UP || a == android.view.MotionEvent.ACTION_CANCEL) {
                    bits[0] &= ~bit;
                    v.setBackground(fondo(NARANJA, 0, 18));
                } else return true;
                if (manipCw != null) manipCw.contactos(bits[0]);
                return true;
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(150), 1);
            if (paddle && bit == 1) p.rightMargin = dp(10);
            f.addView(t, p);
        }
        return f;
    }

    private void cwVistaLlave() {
        boolean paddle = !"RECTA".equals(prefs.getString("cwLlave", "RECTA"));
        contenido.addView(texto(paddle ? "Paddle: la izquierda hace puntos y la derecha rayas (yámbico " + ("YAMBICO_B".equals(prefs.getString("cwLlave", "")) ? "B" : "A")
                + ", " + cwPpm() + " ppm). Cámbialo en Ajustes." : "Llave vertical: suena mientras pulsas. Cámbiala a paddle en Ajustes.", 12, GRIS, false));
        LinearLayout caja = new LinearLayout(this);
        caja.setOrientation(LinearLayout.VERTICAL);
        caja.setPadding(dp(12), dp(10), dp(12), dp(10));
        cwManipTexto = texto("", 18, TEXTO, true);
        cwManipTexto.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        cwManipTexto.setHint("Lo que manipulas sale aquí");
        cwManipTexto.setHintTextColor(GRIS);
        caja.addView(cwManipTexto);
        contenido.addView(cajaDeslizante(caja, dp(120)), separado(8));
        cwMedidas = texto("", 13, TEXTO, false);
        contenido.addView(cwMedidas, separado(8));
        cwPintarMedidas();
        contenido.addView(cwLlave(), separado(12));
        Button borrar = ficha("Borrar", false);
        borrar.setOnClickListener(v -> { if (analCw != null) analCw.borrar(); cwManipTexto.setText(""); cwPintarMedidas(); });
        contenido.addView(borrar, new LinearLayout.LayoutParams(-2, dp(42)) {{ topMargin = dp(10); }});
    }

    private void cwVistaEscuchar() {
        int n = cwLeccion();
        contenido.addView(texto("Lección " + (n - 1) + " · " + n + " letras · " + cwPpm() + " ppm (espaciado a " + cwEfec() + ")", 13, NARANJA, true));
        cwGrande = texto("?", 72, TEXTO, true);
        cwGrande.setGravity(Gravity.CENTER);
        cwGrande.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        contenido.addView(cwGrande, separado(4));
        cwMorse = texto("pulsa Empezar", 20, GRIS, false);
        cwMorse.setGravity(Gravity.CENTER);
        contenido.addView(cwMorse);
        LinearLayout fb = new LinearLayout(this);
        fb.setOrientation(LinearLayout.HORIZONTAL);
        Button emp = boton(cwTandaActiva ? "Parar" : "Empezar (2 min)", NARANJA, OSCURO);
        emp.setBackground(fondo(NARANJA, 0, 12));
        emp.setOnClickListener(v -> { if (cwTandaActiva) { cwParar(); mostrar("CW_APRENDER"); } else { cwOk = cwTotal = 0; cwTandaActiva = true; cwFinTanda = System.currentTimeMillis() + 120_000; emp.setText("Parar"); cwSiguiente(); } });
        Button rep = ficha("Repetir", false);
        rep.setOnClickListener(v -> { if (cwLetra != 0) cwTocar(String.valueOf(cwLetra), null); });
        Button ver = ficha("Ver letra", false);
        ver.setOnClickListener(v -> { if (cwLetra != 0) { cwGrande.setText(String.valueOf(cwLetra)); cwMorse.setText(cwCodigo(cwLetra)); } });
        fb.addView(emp, new LinearLayout.LayoutParams(0, dp(48), 1.3f) {{ rightMargin = dp(6); }});
        fb.addView(rep, new LinearLayout.LayoutParams(0, dp(48), 1) {{ rightMargin = dp(6); }});
        fb.addView(ver, new LinearLayout.LayoutParams(0, dp(48), 1));
        contenido.addView(fb, separado(10));
        cwUltima = texto("—", 14, TEXTO, true);
        cwTanda = texto("", 13, GRIS, false);
        contenido.addView(cwUltima, separado(8));
        contenido.addView(cwTanda);
        contenido.addView(texto("Toca la letra que has oído (la ámbar es la nueva):", 12, GRIS, false), separado(10));
        // Letras de la lección, en filas de 7
        LinearLayout todas = new LinearLayout(this);
        todas.setOrientation(LinearLayout.VERTICAL);
        LinearLayout fila = null;
        for (int i = 0; i < n; i++) {
            if (i % 7 == 0) { fila = new LinearLayout(this); fila.setOrientation(LinearLayout.HORIZONTAL); todas.addView(fila, separado(i == 0 ? 0 : 6)); }
            char ch = KOCH.charAt(i);
            Button b = boton(String.valueOf(ch), i == n - 1 ? NARANJA : TARJETA, i == n - 1 ? OSCURO : TEXTO);
            b.setTextSize(18);
            b.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            b.setBackground(i == n - 1 ? fondo(NARANJA, 0, 10) : fondo(TARJETA, BORDE, 10));
            b.setOnClickListener(v -> { if (cwTandaActiva) { if (cwEsperando) cwResponder(ch); } else { cwGrande.setText(String.valueOf(ch)); cwMorse.setText(cwCodigo(ch)); cwTocar(String.valueOf(ch), null); } });
            fila.addView(b, new LinearLayout.LayoutParams(0, dp(46), 1) {{ rightMargin = dp(4); }});
        }
        if (fila != null) for (int i = n % 7; i != 0 && i < 7; i++) fila.addView(new View(this), new LinearLayout.LayoutParams(0, dp(46), 1) {{ rightMargin = dp(4); }});
        contenido.addView(todas, separado(6));
        contenido.addView(texto(cwEstadoLeccion(), 12, GRIS, false), separado(10));
        contenido.addView(texto("Para pasar de lección: al menos 20 letras con un 90 % oyendo y otro 90 % manipulando.", 11, GRIS, false), separado(4));
    }

    private String cwEstadoLeccion() {
        int n = cwLeccion();
        return "Oír esta lección: " + (prefs.getInt("cwOkEsc", 0) >= n ? "superado" : "pendiente")
                + " · Manipular esta lección: " + (prefs.getInt("cwOkMan", 0) >= n ? "superado" : "pendiente");
    }

    private void cwSiguiente() {
        if (!cwTandaActiva || !"CW_APRENDER".equals(pantalla)) return;
        if (System.currentTimeMillis() > cwFinTanda) { cwAcabarTanda(); return; }
        cwLetra = cwDeLaBolsa(bolsaCw);
        cwGrande.setText("?");
        cwGrande.setTextColor(TEXTO);
        cwMorse.setText("escucha…");
        cwEsperando = true;
        cwTocar(String.valueOf(cwLetra), null);
    }

    private void cwResponder(char c) {
        cwEsperando = false;
        boolean bien = c == cwLetra;
        cwTotal++;
        if (bien) cwOk++;
        cwGrande.setText(String.valueOf(cwLetra));
        cwGrande.setTextColor(bien ? VERDE : ROJO);
        cwMorse.setText(cwCodigo(cwLetra));
        cwUltima.setText(bien ? cwLetra + " · correcto" : "era " + cwLetra + ", tocaste " + c);
        cwUltima.setTextColor(bien ? VERDE : ROJO);
        cwTanda.setText(cwOk + " de " + cwTotal + " (" + (100 * cwOk / cwTotal) + " %)");
        ui.postDelayed(this::cwSiguiente, bien ? 500 : 1300);
    }

    private void cwAcabarTanda() {
        cwTandaActiva = false;
        int pct = cwTotal == 0 ? 0 : 100 * cwOk / cwTotal;
        String msg = "Tanda terminada: " + cwOk + " de " + cwTotal + " (" + pct + " %).";
        if (cwTotal >= 20 && pct >= 90 && cwLeccion() < KOCH.length()) { prefs.edit().putInt("cwOkEsc", cwLeccion()).apply(); msg += "\n¡Muy bien! Oír esta lección: superado." + cwSubir(); }
        else if (cwTotal < 20) msg += "\nHaz al menos 20 letras en la tanda para poder pasar de lección.";
        else msg += "\nNecesitas un 90 % para pasar de lección. ¡Otra tanda!";
        new AlertDialog.Builder(this).setTitle("Aprender CW").setMessage(msg).setPositiveButton("Vale", (d, w) -> mostrar("CW_APRENDER")).show();
    }

    private String cwSubir() {
        int n = cwLeccion();
        boolean esc = prefs.getInt("cwOkEsc", 0) >= n, man = prefs.getInt("cwOkMan", 0) >= n;
        if (esc && man && n < KOCH.length()) {
            prefs.edit().putInt("cwLeccion", n + 1).apply();
            bolsaCw.clear(); bolsaCwM.clear();
            return "\n¡Lección superada oyendo y manipulando! Letra nueva: «" + KOCH.charAt(n) + "».";
        }
        return !man ? "\nAhora supérala también en «Manipular letras»." : "\nAhora supérala también en «Oír letras».";
    }

    private void cwVistaManipular() {
        contenido.addView(texto("Lección " + (cwLeccion() - 1) + " · manipula la letra que sale, con la llave de abajo. Al acabar la letra, deja un silencio corto.", 12, GRIS, false));
        cwGrande = texto("?", 72, TEXTO, true);
        cwGrande.setGravity(Gravity.CENTER);
        cwGrande.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        contenido.addView(cwGrande, separado(4));
        cwMorse = texto("pulsa Empezar", 20, GRIS, false);
        cwMorse.setGravity(Gravity.CENTER);
        contenido.addView(cwMorse);
        LinearLayout fb = new LinearLayout(this);
        fb.setOrientation(LinearLayout.HORIZONTAL);
        Button emp = boton(cwManipActiva ? "Parar" : "Empezar (2 min)", NARANJA, OSCURO);
        emp.setBackground(fondo(NARANJA, 0, 12));
        emp.setOnClickListener(v -> {
            if (cwManipActiva) { cwParar(); mostrar("CW_APRENDER"); return; }
            cwMOk = cwMTotal = 0; cwManipActiva = true; cwFinManip = System.currentTimeMillis() + 120_000; emp.setText("Parar");
            if (analCw != null) analCw.borrar();
            cwSiguienteManip();
        });
        Button oir = ficha("Oír cómo suena", false);
        oir.setOnClickListener(v -> { if (cwLetraManip != 0) cwTocar(String.valueOf(cwLetraManip), null); });
        Button saltar = ficha("Saltar", false);
        saltar.setOnClickListener(v -> { if (cwEsperandoManip) cwSiguienteManip(); });
        fb.addView(emp, new LinearLayout.LayoutParams(0, dp(48), 1.3f) {{ rightMargin = dp(6); }});
        fb.addView(oir, new LinearLayout.LayoutParams(0, dp(48), 1.2f) {{ rightMargin = dp(6); }});
        fb.addView(saltar, new LinearLayout.LayoutParams(0, dp(48), 0.8f));
        contenido.addView(fb, separado(10));
        cwUltima = texto("—", 14, TEXTO, true);
        cwTanda = texto("", 13, GRIS, false);
        contenido.addView(cwUltima, separado(8));
        contenido.addView(cwTanda);
        contenido.addView(cwLlave(), separado(12));
        contenido.addView(texto(cwEstadoLeccion(), 12, GRIS, false), separado(10));
    }

    private void cwSiguienteManip() {
        if (!cwManipActiva || !"CW_APRENDER".equals(pantalla)) return;
        if (System.currentTimeMillis() > cwFinManip) { cwAcabarManip(); return; }
        cwLetraManip = cwDeLaBolsa(bolsaCwM);
        cwGrande.setText(String.valueOf(cwLetraManip));
        cwGrande.setTextColor(TEXTO);
        cwMorse.setText(cwCodigo(cwLetraManip));
        cwEsperandoManip = true;
    }

    private void cwResponderManip(char c) {
        cwEsperandoManip = false;
        boolean bien = c == cwLetraManip;
        cwMTotal++;
        if (bien) cwMOk++;
        cwGrande.setTextColor(bien ? VERDE : ROJO);
        cwUltima.setText(bien ? cwLetraManip + " · correcto" : "mandaste " + (c == '_' ? "algo que no es una letra" : "«" + c + "» (" + cwCodigo(c) + ")"));
        cwUltima.setTextColor(bien ? VERDE : ROJO);
        cwTanda.setText(cwMOk + " de " + cwMTotal + " (" + (100 * cwMOk / cwMTotal) + " %)");
        if (!bien) cwTocar(String.valueOf(cwLetraManip), null);
        ui.postDelayed(this::cwSiguienteManip, bien ? 600 : 1800);
    }

    private void cwAcabarManip() {
        cwManipActiva = false;
        int pct = cwMTotal == 0 ? 0 : 100 * cwMOk / cwMTotal;
        String msg = "Tanda terminada: " + cwMOk + " de " + cwMTotal + " (" + pct + " %).";
        if (cwMTotal >= 20 && pct >= 90 && cwLeccion() < KOCH.length()) { prefs.edit().putInt("cwOkMan", cwLeccion()).apply(); msg += "\n¡Muy bien! Manipular esta lección: superado." + cwSubir(); }
        else if (cwMTotal < 20) msg += "\nManipula al menos 20 letras en la tanda para poder superar la lección.";
        else msg += "\nNecesitas un 90 % para superar la lección. ¡Otra tanda!";
        new AlertDialog.Builder(this).setTitle("Aprender CW").setMessage(msg).setPositiveButton("Vale", (d, w) -> mostrar("CW_APRENDER")).show();
    }

    private static final String[] CW_PREFIJOS = {"EA1", "EA2", "EA3", "EA4", "EA5", "EA6", "EA7", "EA8", "EB1", "EC4", "DL", "DK", "F", "G", "M", "I", "IK", "IZ",
            "K", "W", "N", "AA", "VE", "JA", "OK", "SP", "ON", "PA", "HB9", "OE", "CT", "LZ", "YO", "UA", "RX", "9A", "S5", "OM", "LA", "SM", "OH", "OZ", "4X", "LU", "PY", "VK", "ZL"};
    private static final String[] CW_ABREV = {"CQ", "DE", "TNX", "TU", "73", "RST", "UR", "NAME", "QTH", "HW?", "BK", "K", "<KN>", "<SK>", "599", "5NN", "GM", "GA",
            "GE", "FB", "OM", "YL", "WX", "RIG", "ANT", "PWR", "AGN", "PSE", "QRZ?", "QSL", "QRM", "QRN", "QSB", "QRP", "ES", "HR", "R", "=", "CFM", "GL", "DX"};
    private static final String[] CW_NOMBRES = {"JUAN", "PEPE", "ANA", "LUIS", "PIERRE", "HANS", "JOHN", "MARIO", "JAN", "PAUL", "TONI", "MIKE", "JOSE", "ELENA"};
    private static final String[] CW_QTHS = {"MADRID", "SEVILLA", "LYON", "BERLIN", "LONDON", "ROMA", "PRAHA", "WIEN", "LISBOA", "OSLO", "BOSTON", "TOKYO", "VALENCIA"};
    private static final String[] CW_FRASES = {"HOLA DESDE MADRID", "BUENAS NOCHES Y GRACIAS", "LA PROPAGACION ESTA BIEN", "MI ANTENA ES UN DIPOLO",
            "HOY HACE BUEN TIEMPO", "NOS VEMOS EN LA BANDA", "GRACIAS POR EL CONTACTO", "EL RADIOCLUB TE SALUDA"};

    private String cwIndicativoAzar() {
        String p = CW_PREFIJOS[azarCw.nextInt(CW_PREFIJOS.length)];
        if (!Character.isDigit(p.charAt(p.length() - 1))) p += azarCw.nextInt(10);
        StringBuilder s = new StringBuilder(p);
        for (int i = 0, n = 1 + azarCw.nextInt(3); i < n; i++) s.append((char) ('A' + azarCw.nextInt(26)));
        return s.toString();
    }

    private String cwGenerarCopia(String tipo) {
        StringBuilder s = new StringBuilder();
        switch (tipo) {
            case "ABREV": for (int i = 0; i < 7; i++) s.append(i > 0 ? " " : "").append(CW_ABREV[azarCw.nextInt(CW_ABREV.length)]); break;
            case "QSO": s.append(cwIndicativoAzar()).append(" DE ").append(cwIndicativoAzar()).append(" GM UR RST 5NN NAME ").append(CW_NOMBRES[azarCw.nextInt(CW_NOMBRES.length)])
                    .append(" QTH ").append(CW_QTHS[azarCw.nextInt(CW_QTHS.length)]).append(" HW? <KN>"); break;
            case "TEXTO": s.append(CW_FRASES[azarCw.nextInt(CW_FRASES.length)]); break;
            default: for (int i = 0; i < 5; i++) s.append(i > 0 ? " " : "").append(cwIndicativoAzar());
        }
        return s.toString();
    }

    private void cwVistaCopiar() {
        String tipo = prefs.getString("cwCopiaTipo", "INDICATIVOS");
        String[][] tipos = {{"INDICATIVOS", "Indicativos"}, {"ABREV", "Abreviaturas"}, {"QSO", "QSO típico"}, {"TEXTO", "Texto en español"}};
        String[] et = new String[tipos.length];
        String el = tipos[0][1];
        for (int i = 0; i < tipos.length; i++) { et[i] = tipos[i][1]; if (tipos[i][0].equals(tipo)) el = tipos[i][1]; }
        contenido.addView(fichasDeslizantes(et, el, x -> { for (String[] t : tipos) if (t[1].equals(x)) { prefs.edit().putString("cwCopiaTipo", t[0]).apply(); cwTextoCopiar = ""; mostrar("CW_APRENDER"); } }));
        contenido.addView(texto("Escucha y escribe lo que oyes (separa las palabras con espacios).", 12, GRIS, false), separado(8));
        cwCopia = new EditText(this);
        cwCopia.setTextColor(TEXTO);
        cwCopia.setTypeface(Typeface.MONOSPACE);
        cwCopia.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        cwCopia.setBackground(fondo(LISTA, BORDE, 10));
        cwCopia.setPadding(dp(12), dp(10), dp(12), dp(10));
        contenido.addView(cwCopia, separado(6));
        cwCopiaRes = texto("", 18, TEXTO, true);
        cwCopiaRes.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        contenido.addView(cwCopiaRes, separado(8));
        LinearLayout fb = new LinearLayout(this);
        fb.setOrientation(LinearLayout.HORIZONTAL);
        Button otra = boton("Otra", NARANJA, OSCURO);
        otra.setBackground(fondo(NARANJA, 0, 12));
        otra.setOnClickListener(v -> { cwTextoCopiar = cwGenerarCopia(prefs.getString("cwCopiaTipo", "INDICATIVOS")); cwCopia.setText(""); cwCopiaRes.setText(""); cwTocar(cwTextoCopiar, null); });
        Button oir = ficha("Volver a oír", false);
        oir.setOnClickListener(v -> { if (!cwTextoCopiar.isEmpty()) cwTocar(cwTextoCopiar, null); });
        Button comp = ficha("Comprobar", false);
        comp.setOnClickListener(v -> cwComprobarCopia());
        fb.addView(otra, new LinearLayout.LayoutParams(0, dp(48), 1) {{ rightMargin = dp(6); }});
        fb.addView(oir, new LinearLayout.LayoutParams(0, dp(48), 1.2f) {{ rightMargin = dp(6); }});
        fb.addView(comp, new LinearLayout.LayoutParams(0, dp(48), 1.1f));
        contenido.addView(fb, separado(10));
    }

    /** Compara lo escrito con lo que sonó, letra a letra (verde bien, rojo mal). */
    private void cwComprobarCopia() {
        if (cwTextoCopiar.isEmpty()) return;
        String ref = cwTextoCopiar.replace("<", "").replace(">", ""), yo = cwCopia.getText().toString().trim().toUpperCase(Locale.ROOT).replaceAll("\\s+", " ");
        int[][] d = new int[ref.length() + 1][yo.length() + 1];
        for (int i = 0; i <= ref.length(); i++) d[i][0] = i;
        for (int j = 0; j <= yo.length(); j++) d[0][j] = j;
        for (int i = 1; i <= ref.length(); i++) for (int j = 1; j <= yo.length(); j++)
            d[i][j] = Math.min(Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + (ref.charAt(i - 1) == yo.charAt(j - 1) ? 0 : 1));
        boolean[] bien = new boolean[ref.length()];
        int i = ref.length(), j = yo.length();
        while (i > 0 && j > 0) {
            if (ref.charAt(i - 1) == yo.charAt(j - 1) && d[i][j] == d[i - 1][j - 1]) { bien[i - 1] = true; i--; j--; }
            else if (d[i][j] == d[i - 1][j - 1] + 1) { i--; j--; }
            else if (d[i][j] == d[i - 1][j] + 1) i--; else j--;
        }
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
        int ok = 0, total = 0;
        for (int k = 0; k < ref.length(); k++) {
            char c = ref.charAt(k);
            if (c != ' ') { total++; if (bien[k]) ok++; }
            int ini = sb.length();
            sb.append(c);
            sb.setSpan(new android.text.style.ForegroundColorSpan(bien[k] || c == ' ' ? VERDE : ROJO), ini, ini + 1, 0);
            if (!bien[k] && c != ' ') sb.setSpan(new android.text.style.UnderlineSpan(), ini, ini + 1, 0);
        }
        sb.append("\n").append(String.valueOf(ok)).append(" de ").append(String.valueOf(total)).append(" letras (").append(String.valueOf(total == 0 ? 0 : 100 * ok / total)).append(" %)");
        cwCopiaRes.setText(sb);
    }

    private void cwVistaAjustes() {
        LinearLayout t = tarjeta();
        t.addView(texto("LLAVE", 12, GRIS, true));
        String tipo = prefs.getString("cwLlave", "RECTA");
        String[][] tipos = {{"RECTA", "Vertical"}, {"YAMBICO_A", "Paddle A"}, {"YAMBICO_B", "Paddle B"}};
        String[] et = new String[tipos.length];
        String el = tipos[0][1];
        for (int i = 0; i < tipos.length; i++) { et[i] = tipos[i][1]; if (tipos[i][0].equals(tipo)) el = tipos[i][1]; }
        t.addView(fichasDeslizantes(et, el, x -> { for (String[] tp : tipos) if (tp[1].equals(x)) { prefs.edit().putString("cwLlave", tp[0]).apply(); prepararAprenderCw(); mostrar("CW_APRENDER"); } }), separado(6));
        t.addView(texto("Paddle A y B: con las dos palas apretadas alterna punto y raya; el B añade un elemento más al soltarlas.", 11, GRIS, false), separado(4));
        java.util.function.IntConsumer ppm = n -> { prefs.edit().putInt("cwPpm", Math.max(5, Math.min(40, n))).apply(); prepararAprenderCw(); mostrar("CW_APRENDER"); };
        t.addView(filaMasMenos("Velocidad", cwPpm() + " ppm", () -> ppm.accept(cwPpm() - 1), () -> ppm.accept(cwPpm() + 1),
                () -> escribirNumero("Velocidad (palabras por minuto)", cwPpm(), 5, 40, ppm)), separado(10));
        java.util.function.IntConsumer efec = n -> { prefs.edit().putInt("cwEfec", Math.max(3, Math.min(40, n))).apply(); mostrar("CW_APRENDER"); };
        t.addView(filaMasMenos("Espaciado", cwEfec() + " ppm", () -> efec.accept(cwEfec() - 1), () -> efec.accept(cwEfec() + 1),
                () -> escribirNumero("Espaciado entre letras (ppm, Farnsworth)", cwEfec(), 3, 40, efec)), separado(6));
        t.addView(texto("Espaciado: las letras suenan a la velocidad de arriba, pero con más hueco entre ellas (método Farnsworth).", 11, GRIS, false), separado(4));
        java.util.function.IntConsumer tono = n -> { prefs.edit().putInt("cwTonoPractica", Math.max(400, Math.min(1000, n))).apply(); prepararAprenderCw(); mostrar("CW_APRENDER"); };
        int tn = prefs.getInt("cwTonoPractica", 650);
        t.addView(filaMasMenos("Tono", tn + " Hz", () -> tono.accept(tn - 25), () -> tono.accept(tn + 25),
                () -> escribirNumero("Tono (Hz)", tn, 400, 1000, tono)), separado(10));
        java.util.function.IntConsumer volu = n -> { prefs.edit().putInt("cwVolumen", Math.max(0, Math.min(100, n))).apply(); prepararAprenderCw(); mostrar("CW_APRENDER"); };
        int vo = prefs.getInt("cwVolumen", 70);
        t.addView(filaMasMenos("Volumen", vo + " %", () -> volu.accept(vo - 10), () -> volu.accept(vo + 10),
                () -> escribirNumero("Volumen (%)", vo, 0, 100, volu)), separado(6));
        t.addView(texto("LECCIÓN", 12, GRIS, true), separado(14));
        t.addView(texto("Lección " + (cwLeccion() - 1) + " de " + (KOCH.length() - 1) + " · letras: " + KOCH.substring(0, cwLeccion()), 13, TEXTO, false), separado(4));
        Button reset = ficha("Empezar las lecciones desde el principio", false);
        reset.setTextSize(13);
        reset.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Aprender CW").setMessage("¿Volver a la lección 1?")
                .setPositiveButton("Sí", (d, w) -> { prefs.edit().putInt("cwLeccion", 2).putInt("cwOkEsc", 0).putInt("cwOkMan", 0).apply(); bolsaCw.clear(); bolsaCwM.clear(); mostrar("CW_APRENDER"); })
                .setNegativeButton("No", null).show());
        t.addView(reset, separado(8));
        contenido.addView(t);
    }

    private digitales.GeneradorFtx.Modo modoDig() {
        return "FT4".equals(prefs.getString("digModo", "FT8")) ? digitales.GeneradorFtx.Modo.FT4 : digitales.GeneradorFtx.Modo.FT8;
    }

    /** «Cerrar todo» (aquí y en el aviso): deja de escuchar, deja de transmitir, desconecta la emisora y cierra la app. */
    static void cerrarTodo(Context c) {
        QsoMovil.parar("Cerrado.");
        RadioMovil.parar();      // 0.55
        if (digMotor != null) digMotor.parar();
        ImagenesMovil.parar();
        AltavozMovil.apagar();
        digEstado = "Parado";
        Thread t = new Thread(() -> { CatMovil.desconectar(); }, "CerrarTodo");   // desconectar ya pone la emisora en recepción
        t.start();
        try { t.join(1500); } catch (InterruptedException ignored) { }
        c.stopService(new Intent(c, ServicioEnElAire.class));
        MainActivity a = actual;
        if (a != null) a.finishAndRemoveTask();
    }

    private static boolean digEscuchando() { return digMotor != null && digMotor.enMarcha(); }

    @Override public void onRequestPermissionsResult(int codigo, String[] permisos, int[] respuestas) {
        super.onRequestPermissionsResult(codigo, permisos, respuestas);
        if (codigo == 77 && "AIRE".equals(pantalla)) mostrar("AIRE");
        if (codigo == SatelitesMovil.PERMISO_SITIO && satelites != null) {      // 0.54
            boolean si = false;
            for (int r : respuestas) si |= r == android.content.pm.PackageManager.PERMISSION_GRANTED;
            if (si) ui.post(() -> satelites.usarGps()); else Toast.makeText(this, "Sin ese permiso, se usa tu locator.", Toast.LENGTH_LONG).show();
        }
    }

    private void pantallaDigitales() {
        medirHoraDig(false);
        digitales.GeneradorFtx.Modo modo = modoDig();
        boolean permiso = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED;
        // 0.38 (Javier): solo la tarjeta de sonido USB (el micrófono del móvil, fuera)
        FuenteAndroid.Entrada usb = null;
        if (permiso) for (FuenteAndroid.Entrada e : FuenteAndroid.entradas(this)) if (e.usb) { usb = e; break; }
        FuenteAndroid.Entrada tarjetaUsb = usb;

        // FT8 / FT4 y ESCUCHAR
        LinearLayout fm = new LinearLayout(this);
        fm.setOrientation(LinearLayout.HORIZONTAL);
        String tipo = prefs.getString("digTipo", "FTX");   // 0.48: FTX (FT8/FT4) o CW; 0.54: SSTV
        for (String m : new String[]{"FT8", "FT4", "CW", "SSTV"}) {
            Button b = ficha(m, "CW".equals(m) || "SSTV".equals(m) ? m.equals(tipo) : "FTX".equals(tipo) && m.equals(modo.name()));
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            b.setPadding(dp(4), 0, dp(4), 0);
            b.setOnClickListener(v -> {
                if ("SSTV".equals(m)) { if (!"SSTV".equals(prefs.getString("digTipo", "FTX"))) { ImagenesMovil.delSatelite("", 0, 0); elegirSstv(); } return; }
                if ("CW".equals(m)) { if (!"CW".equals(prefs.getString("digTipo", "FTX"))) elegirCw(); return; }
                boolean deOtro = !"FTX".equals(prefs.getString("digTipo", "FTX"));
                prefs.edit().putString("digTipo", "FTX").apply();
                if (deOtro) quitarCw();
                if (ImagenesMovil.escuchando()) { ImagenesMovil.parar(); ServicioEnElAire.actualizar(this, false); }
                if (m.equals(modoDig().name()) && !deOtro) return;
                if (QsoMovil.txActivo || QsoMovil.emisor().transmitiendo()) QsoMovil.parar("Se ha cambiado de modo: transmisión parada.");
                prefs.edit().putString("digModo", m).apply();
                if (digMotor != null) digMotor.ponerModo(modoDig());
                QsoMovil.generarMensajes();
                // 0.37 (Javier): con la emisora conectada, se va sola a la frecuencia de FT8 o FT4 de la banda en la que está
                long f = CatMovil.abierta() ? CatMovil.frecuencia() : 0;
                String bnd = f > 0 ? Frecuencia.banda(f / 1_000_000.0) : null;
                if (bnd != null) for (String[] x : "FT4".equals(m) ? FREC_FT4 : FREC_FT8) if (x[0].equals(bnd)) {
                    long hz = Long.parseLong(x[1]);
                    catOrden(() -> CatMovil.irA(hz, "DATA"));
                    Toast.makeText(this, m + ": emisora a " + frecCat(hz), Toast.LENGTH_SHORT).show();
                }
                ui.postDelayed(() -> { if ("AIRE".equals(pantalla) && digLista != null) mostrar("AIRE"); }, 700);
                mostrar("AIRE");
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(46), 1);
            p.rightMargin = "SSTV".equals(m) ? 0 : dp(6);
            fm.addView(b, p);
        }
        if ("SSTV".equals(tipo)) {      // 0.54: tiene su propia pantalla
            contenido.addView(fm, separado(10));
            if (imagenes == null) imagenes = new ImagenesMovil(this, prefs);
            imagenes.pintar(contenido);
            return;
        }
        boolean oyendo = digEscuchando();
        Button esc = boton(oyendo ? "PARAR" : "ESCUCHAR", oyendo ? TARJETA : VERDE, oyendo ? TEXTO : OSCURO);
        if (oyendo) esc.setBackground(fondo(TARJETA, BORDE, 12));
        esc.setOnClickListener(v -> {
            if (!permiso) { requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 77); return; }
            if (digEscuchando()) pararDig();
            else if (tarjetaUsb != null) escucharDig(tarjetaUsb.id);
            else { Toast.makeText(this, "No veo la tarjeta de sonido USB.", Toast.LENGTH_LONG).show(); return; }
            mostrar("AIRE");
        });
        contenido.addView(fm, separado(10));   // 0.39: separado de «Desconectar emisora / Cerrar todo»
        contenido.addView(esc, new LinearLayout.LayoutParams(-1, dp(46)) {{ topMargin = dp(8); }});   // 0.49: ESCUCHAR en su fila (con CW no cabía)
        if (!permiso) contenido.addView(texto("Toca ESCUCHAR y deja que Bitácora 26 use el sonido de la tarjeta USB.", 12, NARANJA, false), separado(6));
        else if (tarjetaUsb == null) contenido.addView(texto("No veo la tarjeta de sonido USB. Enchúfala (con el divisor si también llevas el cable del CAT) y vuelve a entrar.", 12, NARANJA, false), separado(6));

        // Frecuencia, hora y sonido, en una línea
        long fAhora = CatMovil.abierta() ? CatMovil.frecuencia() : 0;
        String bAhora = fAhora > 0 ? Frecuencia.banda(fAhora / 1_000_000.0) : null;
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        TextView cf = chip(fAhora > 0 ? frecCat(fAhora) + (bAhora != null ? " · " + bAhora : "") : "Sin emisora", fAhora > 0 ? NARANJA : GRIS);
        chips.addView(cf);
        digHoraChip = chip(horaCorta(), horaCorta().equals("Hora OK") ? VERDE : NARANJA);
        digHoraChip.setOnClickListener(v -> medirHoraDig(true));
        chips.addView(digHoraChip, new LinearLayout.LayoutParams(-2, -2) {{ leftMargin = dp(6); }});
        digNivelTxt = chip("Sonido —", GRIS);
        chips.addView(digNivelTxt, new LinearLayout.LayoutParams(-2, -2) {{ leftMargin = dp(6); }});
        contenido.addView(chips, separado(8));

        // Bandas: una fila que se desliza con el dedo
        String[][] tabla = "CW".equals(tipo) ? FREC_CW : modo == digitales.GeneradorFtx.Modo.FT4 ? FREC_FT4 : FREC_FT8;
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout fb = new LinearLayout(this);
        fb.setOrientation(LinearLayout.HORIZONTAL);
        Button[] marcada = {null};
        for (String[] t : tabla) {
            Button b = ficha(t[0], t[0].equals(bAhora));
            b.setTextSize(13);
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            b.setPadding(dp(12), 0, dp(12), 0);
            if (t[0].equals(bAhora)) marcada[0] = b;
            b.setOnClickListener(v -> {
                if (!CatMovil.abierta()) { Toast.makeText(this, "Conecta la emisora (Contacto → Emisora) o pon tú la frecuencia en la emisora.", Toast.LENGTH_LONG).show(); return; }
                long hz = Long.parseLong(t[1]);
                boolean cw = "CW".equals(prefs.getString("digTipo", "FTX"));
                catOrden(() -> CatMovil.irA(hz, cw ? "CW" : "DATA"));
                ui.postDelayed(() -> { if ("AIRE".equals(pantalla) && digCascada != null) mostrar("AIRE"); }, 700);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(40));
            lp.rightMargin = dp(6);
            fb.addView(b, lp);
        }
        hs.addView(fb);
        contenido.addView(hs, separado(8));
        if (marcada[0] != null) hs.post(() -> hs.scrollTo(Math.max(0, marcada[0].getLeft() - dp(60)), 0));

        // 0.48: CW (descodificar lo que suena en la emisora y Aprender CW)
        if ("CW".equals(tipo)) { pantallaCw(); ui.removeCallbacks(refrescoDig); ui.post(refrescoDig); return; }

        // Cascada y turno
        digCascada = new CascadaVista(this);
        contenido.addView(digCascada, new LinearLayout.LayoutParams(-1, dp(96)) {{ topMargin = dp(10); }});
        LinearLayout fper = new LinearLayout(this);
        fper.setOrientation(LinearLayout.HORIZONTAL);
        fper.setGravity(Gravity.CENTER_VERTICAL);
        digPeriodo = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        digPeriodo.setMax(1000);
        fper.addView(digPeriodo, new LinearLayout.LayoutParams(0, dp(8), 1));
        digTurnoTxt = texto("", 12, VERDE, true);
        digTurnoTxt.setGravity(Gravity.END);
        fper.addView(digTurnoTxt, new LinearLayout.LayoutParams(dp(130), -2));
        contenido.addView(fper, separado(6));

        // Filtros y lista
        prepararTx();
        QsoMovil.auto = prefs.getBoolean("digAuto", true);
        QsoMovil.primero = prefs.getBoolean("digPrimero", true);
        if (QsoMovil.nivel != prefs.getInt("digNivelTx", 60)) QsoMovil.ponerNivel(prefs.getInt("digNivelTx", 60));
        String filtro = prefs.getString("digFiltro", "TODOS");
        LinearLayout ff = new LinearLayout(this);
        ff.setOrientation(LinearLayout.HORIZONTAL);
        for (String[] f : new String[][]{{"TODOS", "Todos"}, {"CQ", "CQ"}, {"MIO", "Me llaman"}}) {
            Button b = ficha(f[1], f[0].equals(filtro));
            b.setTextSize(13);
            b.setOnClickListener(v -> { prefs.edit().putString("digFiltro", f[0]).apply(); mostrar("AIRE"); });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(42), 1);
            if (!f[0].equals("MIO")) p.rightMargin = dp(6);
            ff.addView(b, p);
        }
        contenido.addView(ff, separado(10));
        digLista = new LinearLayout(this);
        digLista.setOrientation(LinearLayout.VERTICAL);
        digLista.setPadding(dp(1), dp(1), dp(1), dp(1));
        // 0.38/0.39 (Javier): 10 líneas a la vista; lo más antiguo de la sesión, deslizando dentro de la lista
        // 0.43 (Javier): como mucho 10 líneas; si hay menos, el recuadro es más corto. Se desliza por dentro y la
        // pantalla se sigue deslizando fuera de la lista. Las esquinas de abajo, redondeadas.
        contenido.addView(cajaDeslizante(digLista, dp(10 * 39)), separado(6));
        if ("MIO".equals(filtro))
            contenido.addView(texto("Rojo: te llama y aún no le has contestado · Ámbar: a medias · Al guardarse en Mi LOG, desaparece.", 11, GRIS, false), separado(4));
        pintarDig();

        // Contacto, botones y registro de la sesión
        digTx = new LinearLayout(this);
        digTx.setOrientation(LinearLayout.VERTICAL);
        contenido.addView(digTx, separado(10));

        // Ajustes (plegados)
        digVolAuto = prefs.getBoolean("digVolAuto", false);   // el AUTO del volumen funciona aunque los ajustes estén plegados
        boolean abierto = prefs.getBoolean("digAjustes", false);
        Button aj = boton("Ajustes   " + (abierto ? "▲" : "▼"), TARJETA, TEXTO);
        aj.setTextSize(14);
        aj.setBackground(fondo(TARJETA, BORDE, 12));
        aj.setOnClickListener(v -> { prefs.edit().putBoolean("digAjustes", !prefs.getBoolean("digAjustes", false)).apply(); mostrar("AIRE"); });
        contenido.addView(aj, new LinearLayout.LayoutParams(-1, dp(46)) {{ topMargin = dp(12); }});
        if (abierto) {
            LinearLayout ts = tarjeta();
            ts.addView(texto("SONIDO · TARJETA USB", 12, GRIS, true));
            ts.addView(texto(tarjetaUsb != null ? tarjetaUsb.nombre : "Sin tarjeta USB", 13, tarjetaUsb != null ? VERDE : NARANJA, false), separado(4));
            digNivel = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            digNivel.setMax(90);
            ts.addView(digNivel, new LinearLayout.LayoutParams(-1, dp(18)) {{ topMargin = dp(6); }});
            // Volumen del sonido de la emisora, por CAT (FT-891: menú 08-11 DATA OUT LEVEL). Lo arregla antes de que se corte.
            digVolAuto = prefs.getBoolean("digVolAuto", false);
            if (CatMovil.volumenPorCat()) {
                LinearLayout fvol = new LinearLayout(this);
                fvol.setOrientation(LinearLayout.HORIZONTAL);
                fvol.setGravity(Gravity.CENTER_VERTICAL);
                Button bajar = ficha("−", false), subir = ficha("+", false), auto = ficha(digVolAuto ? "AUTO ●" : "AUTO", digVolAuto);
                TextView valor = texto("Volumen …", 14, TEXTO, true);
                valor.setGravity(Gravity.CENTER);
                bajar.setOnClickListener(v -> cambiarVolumenDig(-1, valor));
                subir.setOnClickListener(v -> cambiarVolumenDig(1, valor));
                digVolTxt = valor;
                valor.setOnClickListener(v -> escribirVolumenDig(valor));   // tocar el número: escribirlo (de 5 a 50 de golpe)
                auto.setOnClickListener(v -> { prefs.edit().putBoolean("digVolAuto", !digVolAuto).apply(); mostrar("AIRE"); });
                fvol.addView(bajar, new LinearLayout.LayoutParams(dp(52), dp(44)));
                fvol.addView(valor, new LinearLayout.LayoutParams(0, -2, 1));
                fvol.addView(subir, new LinearLayout.LayoutParams(dp(52), dp(44)));
                LinearLayout.LayoutParams pa = new LinearLayout.LayoutParams(dp(92), dp(44));
                pa.leftMargin = dp(8);
                fvol.addView(auto, pa);
                ts.addView(fvol, separado(8));
                ts.addView(texto(digVolAuto ? "AUTO: la app sube o baja sola el volumen de la emisora (menú 08-11 DATA OUT LEVEL) para dejarlo en BIEN."
                        : "Volumen de la emisora (menú 08-11 DATA OUT LEVEL): − y + de 1 en 1; toca el número para escribirlo. Con AUTO lo hace sola.", 11, GRIS, false));
                hiloCat.execute(() -> {
                    try { int v = CatMovil.leerVolumenDatos(); ui.post(() -> valor.setText(v < 0 ? "Volumen ?" : "Volumen " + v)); } catch (InterruptedException ignored) { }
                });
            }
            // Oír por el móvil (nunca por la tarjeta USB: eso iría a la emisora)
            boolean oir = prefs.getBoolean("digOir", false);
            Button bOir = ficha(oir ? "Oír por el móvil ●" : "Oír por el móvil", oir);
            bOir.setTextSize(13);
            bOir.setOnClickListener(v -> {
                boolean nuevo = !prefs.getBoolean("digOir", false);
                prefs.edit().putBoolean("digOir", nuevo).apply();
                if (!nuevo) AltavozMovil.apagar();
                else if (digEscuchando()) try { AltavozMovil.encender(this); } catch (Exception x) { Toast.makeText(this, "No se puede: " + x.getMessage(), Toast.LENGTH_LONG).show(); }
                mostrar("AIRE");
            });
            ts.addView(bOir, separado(8));
            if (oir) ts.addView(texto("Suena por el altavoz del móvil (o sus auriculares). El volumen, con los botones de volumen del móvil.", 11, GRIS, false));
            digEstadoTxt = texto(digEstado, 12, NARANJA, false);
            ts.addView(digEstadoTxt, separado(6));
            digReloj = texto(digRelojTexto, 12, GRIS, false);
            digReloj.setOnClickListener(v -> medirHoraDig(true));
            ts.addView(digReloj, separado(6));

            ts.addView(texto("TRANSMITIR", 12, GRIS, true), separado(14));
            digTxAjustes = new LinearLayout(this);
            digTxAjustes.setOrientation(LinearLayout.VERTICAL);
            ts.addView(digTxAjustes);

            Button revisar = ficha("Enviar el sonido del último periodo", false);
            revisar.setTextSize(13);
            revisar.setOnClickListener(v -> enviarAudioDig());
            ts.addView(revisar, separado(12));
            contenido.addView(ts, separado(8));
        }
        pintarTx();

        ui.removeCallbacks(refrescoDig);
        ui.post(refrescoDig);
    }

    /** Un recuadro pequeño con texto (frecuencia, hora, sonido). */
    private TextView chip(String t, int color) {
        TextView c = texto(t, 12, color, true);
        c.setPadding(dp(8), dp(5), dp(8), dp(5));
        c.setBackground(fondo(TARJETA, BORDE, 8));
        c.setSingleLine(true);
        return c;
    }

    private static String horaCorta() {
        return digRelojTexto.startsWith("Hora:") ? "Hora OK" : digRelojTexto.startsWith("Mirando") ? "Hora …" : "Hora ?";
    }

    /** Una lista con altura fija que se desliza con el dedo dentro de la pantalla (que también se desliza). */
    /** 0.43: recuadro redondeado con lo de dentro deslizable (como mucho «maxAlto»). */
    private CajaDeslizante cajaDeslizante(View dentro, int maxAlto) {
        CajaDeslizante c = new CajaDeslizante(this, maxAlto);
        c.setBackground(fondo(LISTA, BORDE, 12));
        c.setClipToOutline(true);
        c.setPadding(dp(1), dp(1), dp(1), dp(1));
        c.addView(dentro);
        return c;
    }

    private LinearLayout.LayoutParams altoFijo(int alto, int arriba) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, alto);
        p.topMargin = dp(arriba);
        return p;
    }

    private ScrollView dentroDeScroll(View dentro, int alto) {
        ScrollView sv = new ScrollView(this);
        sv.setLayoutParams(new LinearLayout.LayoutParams(-1, alto));
        sv.setOnTouchListener((v, e) -> {
            v.getParent().requestDisallowInterceptTouchEvent(e.getAction() != android.view.MotionEvent.ACTION_UP && e.getAction() != android.view.MotionEvent.ACTION_CANCEL);
            return false;
        });
        sv.addView(dentro);
        return sv;
    }

    /** La hora exacta de internet (como el reloj de DIGITALES del PC): el desfase se usa dentro de la app. */
    private void medirHoraDig(boolean ya) {
        if (!ya && System.currentTimeMillis() - digRelojMs < 10 * 60_000) return;
        digRelojMs = System.currentTimeMillis();
        digRelojTexto = "Mirando la hora exacta…";
        fondo.execute(() -> {
            try {
                digitales.HoraNtp.Medida m = digitales.HoraNtp.medir();
                digDesfase = m.desfaseMs();
                double s = -m.desfaseMs() / 1000.0;   // positivo = el móvil va adelantado
                digRelojTexto = String.format(Locale.ROOT, "Hora: el móvil va %s %.1f s · la app lo corrige sola (%s). Toca para volver a mirar.",
                        Math.abs(s) < 0.05 ? "bien," : s > 0 ? "adelantado" : "atrasado", Math.abs(s), m.servidor());
            } catch (Exception e) {
                digDesfase = 0;
                digRelojTexto = "No he podido mirar la hora exacta (sin internet). Se usa la del móvil. Toca para volver a intentarlo.";
            }
            ui.post(() -> {
                if (digReloj != null) digReloj.setText(digRelojTexto);
                if (digHoraChip != null) { digHoraChip.setText(horaCorta()); digHoraChip.setTextColor(horaCorta().equals("Hora OK") ? VERDE : NARANJA); }
            });
        });
    }

    private static final digitales.MotorDigitales.Oyente oyenteDig = new digitales.MotorDigitales.Oyente() {
        @Override public void lineaCascada(float[] db, double hz) { MainActivity a = actual; CascadaVista c = a == null ? null : a.digCascada; if (c != null) c.anadir(db, hz); }
        @Override public void nivel(double db) { digNivelDb = db; }
        @Override public void estado(String t) { digEstado = t; }
        @Override public void resultados(long inicio, digitales.GeneradorFtx.Modo m, List<digitales.DescodificadorFt8.Resultado> r, long ms) {
            List<LineaDig> nuevas = new ArrayList<>();
            for (digitales.DescodificadorFt8.Resultado x : r) nuevas.add(new LineaDig(inicio, x.snr(), x.dt(), x.frecuencia(), x.mensaje(), m));
            double[] marcas = new double[r.size()];
            for (int i = 0; i < marcas.length; i++) marcas[i] = r.get(i).frecuencia();
            String yo = QsoMovil.miIndicativo;   // 0.38: «Me llaman» (una línea por estación, toda la sesión)
            if (yo.length() >= 3) for (digitales.DescodificadorFt8.Resultado x : r) {
                String[] w = x.mensaje().trim().split("\s+");
                if (w.length < 2 || !w[0].replace("<", "").replace(">", "").equals(yo)) continue;
                String de = QsoMovil.emisorDe(x.mensaje().trim());
                if (!de.isEmpty() && QsoMovil.guardadoEnSesion(de) && QsoMovil.empiezaContacto(x.mensaje().trim())) QsoMovil.vuelveALlamar(de);   // 0.52
                if (de.isEmpty() || QsoMovil.guardadoEnSesion(de)) continue;
                synchronized (digLlaman) { digLlaman.remove(de); digLlaman.put(de, new Object[]{de, inicio, x.snr(), x.frecuencia(), x.mensaje().trim(), m}); }
            }
            synchronized (digLineas) {
                digLineas.addAll(0, nuevas);
                if (digLineas.size() > 400) digLineas.subList(400, digLineas.size()).clear();
            }
            digEstado = r.size() + " mensajes · descodificado en " + String.format(Locale.ROOT, "%.1f", ms / 1000.0) + " s";
            volumenAuto(m);   // 0.36: si está en AUTO, ajusta el volumen de la emisora por CAT
            try { QsoMovil.recibido(inicio, m, r); } catch (Throwable ignored) { }   // 0.37: la secuencia del contacto
            MainActivity a = actual;
            if (a != null) a.ui.post(() -> {
                if (a.digCascada != null) a.digCascada.ponerMarcas(marcas);
                a.pintarDig();
            });
        }
    };

    private void escucharDig(int idEntrada) {
        try {
            FuenteAndroid f = FuenteAndroid.abrir(this, idEntrada);
            if (digMotor == null) digMotor = new digitales.MotorDigitales(oyenteDig, () -> System.currentTimeMillis() + digDesfase);
            digitales.DescodificadorFt8.Opciones o = new digitales.DescodificadorFt8.Opciones();
            o.miIndicativo = operador();
            o.profundidad = 2;   // en el móvil: normal (a fondo tarda demasiado en algunos móviles)
            digMotor.ponerOpciones(o);
            digMotor.ponerModo(modoDig());
            RadioMovil.parar();      // 0.55
            digMotor.arrancar(f);
            if ("FTX".equals(prefs.getString("digTipo", "FTX"))) FiltroFt8.abrir();   // 0.51: el filtro de la FT-891, abierto
            FuenteAndroid.medidaYEmpezar();
            if (prefs.getBoolean("digOir", false)) try { AltavozMovil.encender(this); } catch (Exception x) { CatMovil.registro("Oír por el móvil: " + x.getMessage()); }
            int sesion = ++digSesion;
            Thread vigila = new Thread(() -> {   // volumen AUTO: cada 1,5 s, mientras se escucha (también en segundo plano)
                while (digEscuchando() && sesion == digSesion) {
                    try { Thread.sleep(1500); } catch (InterruptedException e) { return; }
                    try { volumenAutoRapido(); } catch (Throwable ignored) { }
                }
            }, "VolumenAuto");
            vigila.setDaemon(true);
            vigila.start();
            digComo = f.como;
            digEstado = "Escuchando (" + f.como + "). Los mensajes salen al acabar cada periodo.";
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 78);   // el aviso «Bitácora 26 en el aire»
            ServicioEnElAire.actualizar(this, true);   // sigue escuchando con la app en segundo plano o la pantalla apagada
        } catch (Exception e) {
            digEstado = "No se puede escuchar: " + e.getMessage();
        }
    }

    private static volatile String digComo = "";
    private static volatile boolean digVolAuto = false;
    private static volatile int digSesion = 0;   // cada ESCUCHAR, un vigilante de volumen nuevo
    private static volatile boolean digCortado = false;   // el último periodo llegó cortado (demasiado alto)

    private TextView digVolTxt;   // «Volumen N» en pantalla (se refresca solo, también cuando lo cambia AUTO)

    /** A mano: sube o baja 1 el volumen de datos de la emisora. */
    private void cambiarVolumenDig(int sentido, TextView valor) {
        hiloCat.execute(() -> {
            try {
                int v = CatMovil.volumenDatos >= 0 ? CatMovil.volumenDatos : CatMovil.leerVolumenDatos();
                if (v < 0) { ui.post(() -> Toast.makeText(this, "La emisora no dice su volumen de datos.", Toast.LENGTH_LONG).show()); return; }
                int n = Math.max(0, Math.min(100, v + sentido));   // siempre de 1 en 1 (para escribir otro número: tocar el número)
                CatMovil.ponerVolumenDatos(n);
                CatMovil.registro("Volumen de datos (08-11): " + v + " → " + n + " (a mano)");
                ui.post(() -> valor.setText("Volumen " + n));
            } catch (InterruptedException ignored) { }
        });
    }

    /** Escribir el volumen de datos a mano (0-100). */
    private void escribirVolumenDig(TextView valor) {
        EditText e = campo(CatMovil.volumenDatos >= 0 ? String.valueOf(CatMovil.volumenDatos) : "", false, 22);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(3)});
        if (CatMovil.volumenDatos >= 0) e.setText(String.valueOf(CatMovil.volumenDatos));
        FrameLayout f = new FrameLayout(this);
        f.setPadding(dp(20), dp(8), dp(20), 0);
        f.addView(e);
        new AlertDialog.Builder(this).setTitle("Volumen de la emisora (0 a 100)").setView(f)
                .setPositiveButton("Poner", (d, w) -> {
                    int n;
                    try { n = Integer.parseInt(e.getText().toString().trim()); } catch (Exception x) { n = -1; }
                    if (n < 0 || n > 100) { Toast.makeText(this, "Escribe un número de 0 a 100.", Toast.LENGTH_LONG).show(); return; }
                    int fn = n;
                    hiloCat.execute(() -> {
                        int antes = CatMovil.volumenDatos;
                        CatMovil.ponerVolumenDatos(fn);
                        CatMovil.registro("Volumen de datos (08-11): " + antes + " → " + fn + " (escrito a mano)");
                        ui.post(() -> valor.setText("Volumen " + fn));
                    });
                })
                .setNegativeButton("Cancelar", null).show();
    }

    /**
     * AUTO: al final de cada periodo mira el sonido y, si hace falta, cambia el volumen de datos de la emisora
     * para que quede en BIEN (sin cortarse). Nunca mientras transmite.
     */
    private static void volumenAuto(digitales.GeneradorFtx.Modo m) {
        float[] a = digMotor == null ? null : digMotor.audioUltimoPeriodo();
        if (a == null) return;
        double s2 = 0; int cortadas = 0, n = 0;
        for (float x : a) { if (x == 0) continue; s2 += x * (double) x; n++; if (Math.abs(x) >= 32000) cortadas++; }
        if (n < 1000) return;
        double rms = Math.sqrt(s2 / n);
        // (el ajuste AUTO ya no espera al final del periodo: lo hace volumenAutoRapido cada segundo y medio)
    }

    /**
     * AUTO rápido: cada 1,5 s mira el sonido tal como llega de la tarjeta y corrige el volumen de datos de la emisora.
     * Si se corta, lo baja a la mitad; si no, lo lleva hacia un nivel medio (rms ~3000) en uno o dos pasos.
     */
    private static volatile long ultimoTxAuto = 0;

    private static void volumenAutoRapido() {
        double[] m = FuenteAndroid.medidaYEmpezar();
        if (m == null) return;
        double rms = m[0];
        long cortadas = (long) m[1];
        digCortado = cortadas > 0;
        // 0.44: mientras se transmite o se afina (y justo después) el sonido medido no es el de la recepción:
        // antes el AUTO cambiaba el volumen de la emisora durante AFINAR y al terminar (visto en el registro del 18-dic)
        boolean tx = CatMovil.transmite() || QsoMovil.emisor().transmitiendo() || QsoMovil.emisor().afinando();
        if (tx) ultimoTxAuto = System.currentTimeMillis();
        if (!digVolAuto || !CatMovil.volumenPorCat() || tx || System.currentTimeMillis() - ultimoTxAuto < 3000) return;
        try {
            int v = CatMovil.volumenDatos >= 0 ? CatMovil.volumenDatos : CatMovil.leerVolumenDatos();
            if (v < 0) return;
            int nv = v;
            if (cortadas > 0) nv = Math.min(v - 1, v / 2);                                   // se corta: a la mitad
            else if (rms > 6000 || rms < 1500) {                                             // alto o bajo: hacia el medio
                double ideal = rms < 1 ? v * 2.0 : v * 3000 / rms;
                nv = (int) Math.round(Math.max(v / 2.0, Math.min(v * 2.0 + 1, ideal)));
                if (nv == v) nv += rms > 6000 ? -1 : 1;
            }
            nv = Math.max(1, Math.min(100, nv));
            if (nv != v) {
                CatMovil.ponerVolumenDatos(nv);
                CatMovil.registro(String.format(Locale.ROOT, "Volumen de datos (08-11) AUTO: %d → %d (nivel %.0f, cortadas %d)", v, nv, rms, cortadas));
            }
        } catch (InterruptedException ignored) { }
    }

    /** Guarda el sonido del último periodo (lo mismo que ha mirado el descodificador) en un WAV y lo comparte, para revisarlo. */
    private void enviarAudioDig() {
        float[] a = digMotor == null ? null : digMotor.audioUltimoPeriodo();
        if (a == null) { Toast.makeText(this, "Todavía no hay ningún periodo escuchado.", Toast.LENGTH_LONG).show(); return; }
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            String nombre = "B26_" + modoDig().name() + "_" + f.format(new Date(digMotor.inicioUltimoPeriodo())) + ".wav";
            File dir = new File(getCacheDir(), "exportar");
            dir.mkdirs();
            File w = new File(dir, nombre);
            int n = a.length;
            java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(44 + n * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            b.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + n * 2).put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII))
                    .putInt(16).putShort((short) 1).putShort((short) 1).putInt(12000).putInt(24000).putShort((short) 2).putShort((short) 16)
                    .put("data".getBytes(StandardCharsets.US_ASCII)).putInt(n * 2);
            for (float x : a) b.putShort((short) Math.max(-32768, Math.min(32767, Math.round(x))));
            try (FileOutputStream o = new FileOutputStream(w)) { o.write(b.array()); }
            Uri uri = FileProvider.getUriForFile(this, "es.bitacora26.movil.archivos", w);
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("audio/wav");
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.putExtra(Intent.EXTRA_SUBJECT, nombre);
            i.putExtra(Intent.EXTRA_TEXT, nombre + " · sonido: " + digComo + " · hora corregida " + digDesfase + " ms · emisora "
                    + (CatMovil.abierta() ? frecCat(CatMovil.frecuencia()) + " " + CatMovil.modoTexto(CatMovil.modoPm()) : "sin CAT") + " · " + digEstado);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "Enviar el sonido"));
        } catch (Exception e) {
            Toast.makeText(this, "No se ha podido guardar el sonido: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void pararDig() {
        if (digMotor != null) digMotor.parar();
        AltavozMovil.apagar();
        digEstado = "Parado";
        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ServicioEnElAire.actualizar(this, false);
    }

    private final Runnable refrescoDig = new Runnable() {
        @Override public void run() {
            if (digLista == null || !"AIRE".equals(pantalla)) return;
            long per = modoDig() == digitales.GeneradorFtx.Modo.FT8 ? 15000 : 7500;
            long ahora = System.currentTimeMillis() + digDesfase;
            if (digPeriodo != null) digPeriodo.setProgress((int) ((ahora % per) * 1000 / per));
            {
                int n = (int) Math.max(0, Math.min(90, digNivelDb));
                if (digNivel != null) digNivel.setProgress(digEscuchando() ? n : 0);
                // BIEN: ni bajo ni tan alto que se corte (nivel parecido al «Audio» de DIGITALES del PC)
                String t = !digEscuchando() ? "" : digCortado ? "CORTADO" : n < 50 ? "BAJO" : n > 76 ? "ALTO" : "BIEN";
                if (digNivelTxt != null) {
                    digNivelTxt.setText(t.isEmpty() ? "Sonido —" : "Sonido " + t);
                    digNivelTxt.setTextColor(t.isEmpty() ? GRIS : "BIEN".equals(t) ? VERDE : digCortado ? ROJO : NARANJA);
                }
            }
            if (digTurnoTxt != null) {   // 0.38: «Escuchando · 9 s» / «Transmitiendo»
                boolean txAhora = QsoMovil.emisor().transmitiendo();
                long falta = (per - (ahora % per) + 999) / 1000;
                digTurnoTxt.setText(!digEscuchando() && !txAhora ? "Parado" : (txAhora ? "Transmitiendo" : "Escuchando") + " · " + falta + " s");
                int col = txAhora ? ROJO : VERDE;
                digTurnoTxt.setTextColor(digEscuchando() || txAhora ? col : GRIS);
                if (digPeriodo != null) digPeriodo.setProgressTintList(android.content.res.ColorStateList.valueOf(col));
            }
            if (digEstadoTxt != null) digEstadoTxt.setText(digEstado);
            if (digTx != null && QsoMovil.emisor().transmitiendo() != txPintado) { txPintado = !txPintado; pintarTx(); }
            if (digVolTxt != null && CatMovil.volumenDatos >= 0) digVolTxt.setText("Volumen " + CatMovil.volumenDatos);
            ui.postDelayed(this, 250);
        }
    };

    /**
     * La lista de lo descodificado (0.38, como el interactivo): una línea por mensaje, lo más nuevo arriba.
     * CQ en verde, los que me llaman en rojo, la estación elegida en ámbar. «Me llaman»: una línea por estación.
     */
    private void pintarDig() {
        if (digLista == null) return;
        digLista.removeAllViews();
        String filtro = prefs.getString("digFiltro", "TODOS");
        String yo = operador().toUpperCase(Locale.ROOT);
        SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.ROOT);
        hm.setTimeZone(TimeZone.getTimeZone("UTC"));
        String dxSel = QsoMovil.dx;
        if ("MIO".equals(filtro)) {
            List<Object[]> mios = new ArrayList<>();
            synchronized (digLlaman) {
                digLlaman.values().removeIf(x -> QsoMovil.guardadoEnSesion((String) x[0]));   // terminado y en Mi LOG: fuera
                mios.addAll(digLlaman.values());
            }
            java.util.Collections.reverse(mios);   // lo más nuevo arriba
            for (Object[] x : mios) {
                String call = (String) x[0];
                boolean medias = call.equals(dxSel) || QsoMovil.leHeTransmitido(call);
                long ini = (Long) x[1];
                int snr = (Integer) x[2];
                double hz = (Double) x[3];
                String msg = (String) x[4];
                digitales.GeneradorFtx.Modo md = (digitales.GeneradorFtx.Modo) x[5];
                filaDig(hm.format(new Date(ini)), snr, msg, medias ? NARANJA : ROJO_CLARO, call.equals(dxSel), ini, hz, md);
            }
            if (mios.isEmpty()) vacioDig(digEscuchando() ? "Todavía no te ha llamado nadie." : "Pulsa ESCUCHAR.");
            return;
        }
        List<LineaDig> copia;
        synchronized (digLineas) { copia = new ArrayList<>(digLineas); }
        int vistas = 0;
        for (LineaDig l : copia) {
            String[] w = l.msg.trim().split("\\s+");
            boolean cq = w.length > 0 && w[0].equals("CQ");
            boolean mio = !yo.isEmpty() && w.length > 0 && w[0].replace("<", "").replace(">", "").equals(yo);
            if ("CQ".equals(filtro) && !cq) continue;
            if (vistas++ >= 150) break;
            boolean elegida = !dxSel.isEmpty() && dxSel.equals(QsoMovil.emisorDe(l.msg.trim()));
            filaDig(hm.format(new Date(l.inicio)), l.snr, l.msg, mio ? ROJO_CLARO : cq ? VERDE : TEXTO, elegida, l.inicio, l.hz, l.modo);
        }
        if (digLista.getChildCount() == 0) vacioDig(digEscuchando() ? "Esperando el final del periodo…" : "Pulsa ESCUCHAR.");
    }

    private void vacioDig(String t) {
        TextView v = texto(t, 13, GRIS, false);
        v.setPadding(dp(12), dp(10), dp(12), dp(10));
        digLista.addView(v);
    }

    /** Una línea de la lista: hora, dB y mensaje. Tocarla elige esa estación para llamarle. */
    private void filaDig(String hora, int snr, String msg, int color, boolean elegida, long inicio, double hz, digitales.GeneradorFtx.Modo modo) {
        LinearLayout f = new LinearLayout(this);
        f.setOrientation(LinearLayout.HORIZONTAL);
        f.setGravity(Gravity.CENTER_VERTICAL);
        f.setPadding(dp(10), dp(8), dp(10), dp(8));
        f.setMinimumHeight(dp(38));
        int gris = elegida ? Color.rgb(0x4a, 0x3a, 0x10) : GRIS;
        TextView h = texto(hora, 13, gris, false);
        h.setTypeface(Typeface.MONOSPACE);
        TextView d = texto(String.format(Locale.ROOT, "%+03d", snr), 13, gris, false);
        d.setTypeface(Typeface.MONOSPACE);
        TextView m = texto(msg, 13, elegida ? OSCURO : color, true);
        m.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        m.setSingleLine(true);
        m.setEllipsize(android.text.TextUtils.TruncateAt.END);
        f.addView(h, new LinearLayout.LayoutParams(dp(50), -2));
        f.addView(d, new LinearLayout.LayoutParams(dp(40), -2));
        f.addView(m, new LinearLayout.LayoutParams(0, -2, 1));
        if (elegida) f.setBackgroundColor(NARANJA);
        f.setOnClickListener(v -> {   // elegir esa estación para llamarle
            String r = QsoMovil.elegir(inicio, msg, snr, hz, modo);
            Toast.makeText(this, r, Toast.LENGTH_SHORT).show();
            pintarTx();
            pintarDig();
        });
        if (digLista.getChildCount() > 0) {
            View raya = new View(this);
            raya.setBackgroundColor(TARJETA);
            digLista.addView(raya, new LinearLayout.LayoutParams(-1, 1));
        }
        digLista.addView(f, new LinearLayout.LayoutParams(-1, -2));
    }

    // ------------------------------------------------------------------ FT8/FT4: TRANSMITIR (0.37, como DIGITALES del PC)

    private LinearLayout digTx;   // la tarjeta TRANSMITIR (se vuelve a pintar sola)
    private boolean txPintado = false;
    private static final List<Object[]> qsosPendientes = new ArrayList<>();   // contactos terminados con la pantalla cerrada

    /** Prepara QsoMovil con lo de la app (al abrir la app y al entrar en FT8). */
    private void prepararTx() {
        QsoMovil.app = getApplicationContext();
        QsoMovil.miIndicativo = operador().trim().toUpperCase(Locale.ROOT);
        String g = prefs.getString("miLocator", "").isEmpty() ? prefs.getString("gridCuenta", "") : prefs.getString("miLocator", "");
        g = g.trim().toUpperCase(Locale.ROOT);
        QsoMovil.miGrid4 = g.length() >= 4 ? g.substring(0, 4) : g;
        QsoMovil.modo = () -> digMotor != null ? digMotor.modo() : digitales.GeneradorFtx.Modo.FT8;
        digitales.EmisorDigitales.RELOJ = () -> System.currentTimeMillis() + digDesfase;   // la hora corregida con la de internet
        QsoMovil.guardador = MainActivity::guardarQsoFt8;
        QsoMovil.alAvisar = t -> { MainActivity a = actual; if (a != null) a.ui.post(() -> {
            try {
                new AlertDialog.Builder(a).setTitle("No sale potencia").setMessage(t).setPositiveButton("Vale", null).show();
            } catch (Exception ignored) { }
        }); };
        QsoMovil.alCambiar = () -> { MainActivity a = actual; if (a != null) a.ui.post(() -> { a.pintarTx(); if ("MIO".equals(a.prefs.getString("digFiltro", ""))) a.pintarDig(); }); };
        if (QsoMovil.txMsg[5].isEmpty()) QsoMovil.generarMensajes();
    }

    /** Nombre, QTH y locator de un contacto anterior. 0.52 (PC 2.64): si es un portable (EA1QAB/P) y no se ha hablado con él así, los de casa. */
    private String[] misDatos(String call, boolean cb) {
        String[] d = db.datosDe(call);
        String casa = cb ? "" : Portable.casa(call);
        return d != null || casa.isEmpty() ? d : Portable.recorta(call, db.datosDe(casa), this::entidad);
    }

    /** Un contacto FT8/FT4 terminado: a Mi LOG (si la pantalla no está, se guarda al volver). */
    private static void guardarQsoFt8(String call, String grid, String rstS, String rstR, long cuando, long hz, digitales.GeneradorFtx.Modo m) {
        Object[] q = {call, grid, rstS, rstR, cuando, hz, m};
        MainActivity a = actual;
        if (a != null) a.ui.post(() -> a.guardarQsoDigital(q));
        else synchronized (qsosPendientes) { qsosPendientes.add(q); }
    }

    private void guardarPendientesFt8() {
        List<Object[]> l;
        synchronized (qsosPendientes) { l = new ArrayList<>(qsosPendientes); qsosPendientes.clear(); }
        for (Object[] q : l) guardarQsoDigital(q);
    }

    /**
     * Antes de guardar un contacto FT8/FT4: nombre, QTH y locator como en «Contacto» y como DIGITALES del PC
     * (primero los datos propios de Mi LOG; luego QRZ.com solo para lo que falte). El locator de la estación (4) se
     * cambia por uno más largo solo si empieza igual.
     */
    private void guardarQsoDigital(Object[] d) {
        String call = (String) d[0];
        String grid4 = ((String) d[1]).toUpperCase(Locale.ROOT);
        fondo.execute(() -> {
            String[] datos = {"", "", grid4};
            java.util.function.BiConsumer<String[], Boolean> completar = (x, deQrz) -> {
                if (x == null) return;
                if (datos[0].isEmpty() && x[0] != null) datos[0] = x[0].trim().toUpperCase(Locale.ROOT);
                if (datos[1].isEmpty() && x[1] != null) datos[1] = x[1].trim().toUpperCase(Locale.ROOT);
                String g = x[2] == null ? "" : x[2].trim().toUpperCase(Locale.ROOT);
                if (g.length() >= 4 && (datos[2].isEmpty() || (g.startsWith(datos[2]) && g.length() > datos[2].length()))) datos[2] = g;
            };
            try { completar.accept(misDatos(call, false), false); } catch (Exception ignored) { }   // primero los datos propios
            if (datos[0].isEmpty() || datos[1].isEmpty() || datos[2].length() < 6) {
                try { completar.accept(qrz.buscar(call), true); } catch (Exception ignored) { }   // luego QRZ.com, solo lo que falta
            }
            ui.post(() -> guardarQsoDigitalYa(d, datos));
        });
    }

    /** Guarda en Mi LOG como «Guardar contacto» (y de ahí al PC y a los servicios), con la hora del contacto en UTC. */
    private void guardarQsoDigitalYa(Object[] d, String[] datos) {
        Db.Qso q = new Db.Qso();
        q.indicativo = (String) d[0];
        q.grid = datos[2];
        q.rstS = (String) d[2];
        q.rstR = (String) d[3];
        long cuando = (Long) d[4], hz = (Long) d[5];
        SimpleDateFormat fd = new SimpleDateFormat("dd/MM/yyyy", Locale.ROOT), fh = new SimpleDateFormat("HH:mm", Locale.ROOT);
        fd.setTimeZone(TimeZone.getTimeZone("UTC"));
        fh.setTimeZone(TimeZone.getTimeZone("UTC"));
        q.fecha = fd.format(new Date(cuando));
        q.hora = fh.format(new Date(cuando));
        q.freq = hz > 0 ? Frecuencia.texto(hz / 1_000_000.0) : "";
        String b = hz > 0 ? Frecuencia.banda(hz / 1_000_000.0) : null;
        q.banda = b == null ? "" : b;
        q.modo = ((digitales.GeneradorFtx.Modo) d[6]).name();
        q.nombre = datos[0]; q.qth = datos[1]; q.comentario = "";
        q.operador = operador();
        // 0.52, como el PC: si hay una actividad en uso y admite esa banda y ese modo, el contacto entra en ella; si no, va solo a Mi LOG
        int act = prefs.getInt("actividad", 0);
        String nomAct = act > 0 ? db.nombreActividad(act) : null, aviso = "";
        if (nomAct != null) {
            q.actividadNumeral = act; q.actividad = nomAct;
            String no = noEntra(q);
            if (!no.isEmpty()) { q.actividadNumeral = 0; q.actividad = ""; aviso = "\n" + no + " Va solo a Mi LOG."; }
            else aviso = "\nY en la actividad «" + nomAct + "».";
        }
        String uuid = db.guardar(q);
        String op = operador();
        apuntarEnElClub(q, uuid);
        hiloServicios.execute(() -> {
            String[] subida = servicios.subir(q, prefs.getString("miLocator", "").isEmpty() ? prefs.getString("gridCuenta", "") : prefs.getString("miLocator", ""));
            nube.encolarQso(q, uuid, op, subida[0]);
            ui.post(() -> sincronizar(false));
        });
        Toast.makeText(this, "Guardado en Mi LOG: " + q.indicativo + " · " + q.modo + " · " + q.hora + " UTC" + aviso, Toast.LENGTH_LONG).show();
    }

    /** Antes de la primera transmisión de cada vez que se abre la app, se pregunta (como el PC). */
    private void conConfirmacion(Runnable hacer) {
        if (QsoMovil.confirmadoEnEstaSesion) { hacer.run(); return; }
        long dial = CatMovil.frecuencia();
        new AlertDialog.Builder(this).setTitle("Transmitir")
                .setMessage("Bitácora 26 va a poner la emisora en TRANSMISIÓN (PTT por CAT)\nen " + frecCat(dial) + " ("
                        + modoDig().name() + ", sonido a " + QsoMovil.txHz + " Hz).\n\nComprueba antes la antena y la potencia.\n"
                        + "Para cortar en cualquier momento: botón PARAR.\n\n¿Transmitir?")
                .setPositiveButton("Transmitir", (d, w) -> { QsoMovil.confirmadoEnEstaSesion = true; hacer.run(); })
                .setNegativeButton("Cancelar", null).show();
    }

    private void avisoTx(String t) { if (t != null) Toast.makeText(this, t, Toast.LENGTH_LONG).show(); pintarTx(); }

    /** Fila de tres: − valor + (tocar el valor = escribirlo). */
    private LinearLayout filaMasMenos(String rotulo, String valor, Runnable menos, Runnable mas, Runnable escribir) {
        LinearLayout f = new LinearLayout(this);
        f.setOrientation(LinearLayout.HORIZONTAL);
        f.setGravity(Gravity.CENTER_VERTICAL);
        TextView r = texto(rotulo, 13, GRIS, true);
        f.addView(r, new LinearLayout.LayoutParams(dp(92), -2));
        Button bm = ficha("−", false), bp = ficha("+", false);
        TextView v = texto(valor, 15, TEXTO, true);
        v.setGravity(Gravity.CENTER);
        v.setOnClickListener(x -> escribir.run());
        bm.setOnClickListener(x -> menos.run());
        bp.setOnClickListener(x -> mas.run());
        f.addView(bm, new LinearLayout.LayoutParams(dp(48), dp(42)));
        f.addView(v, new LinearLayout.LayoutParams(0, -2, 1));
        f.addView(bp, new LinearLayout.LayoutParams(dp(48), dp(42)));
        return f;
    }

    private void escribirNumero(String titulo, int actual, int min, int max, java.util.function.IntConsumer poner) {
        EditText e = campo(String.valueOf(actual), false, 22);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4)});
        e.setText(String.valueOf(actual));
        FrameLayout f = new FrameLayout(this);
        f.setPadding(dp(20), dp(8), dp(20), 0);
        f.addView(e);
        new AlertDialog.Builder(this).setTitle(titulo + " (" + min + " a " + max + ")").setView(f)
                .setPositiveButton("Poner", (d, w) -> {
                    int n;
                    try { n = Integer.parseInt(e.getText().toString().trim()); } catch (Exception x) { n = Integer.MIN_VALUE; }
                    if (n < min || n > max) { Toast.makeText(this, "Escribe un número de " + min + " a " + max + ".", Toast.LENGTH_LONG).show(); return; }
                    poner.accept(n);
                })
                .setNegativeButton("Cancelar", null).show();
    }

    /** La tarjeta TRANSMITIR. */
    private void pintarTx() {
        LinearLayout t = digTx;
        if (t == null) return;
        t.removeAllViews();
        LinearLayout aj = digTxAjustes;
        if (aj != null) aj.removeAllViews();
        if (!CatMovil.abierta()) {
            LinearLayout c = tarjeta();
            c.addView(texto("Para transmitir, conecta la emisora en Contacto → Emisora.", 13, TEXTO, false));
            t.addView(c);
            if (aj != null) aj.addView(texto("Con la emisora conectada.", 12, GRIS, false));
            pintarRegistro(t);
            return;
        }
        boolean tx = QsoMovil.emisor().transmitiendo();
        // CONTACTO CON y Tx1..Tx6
        String dx = QsoMovil.dx;
        LinearLayout c = tarjeta();
        LinearLayout cab = new LinearLayout(this);
        cab.setOrientation(LinearLayout.HORIZONTAL);
        cab.addView(texto("CONTACTO CON", 12, GRIS, true), new LinearLayout.LayoutParams(0, -2, 1));
        cab.addView(texto(dx.isEmpty() ? "—" : dx, 13, NARANJA, true));
        c.addView(cab);
        c.addView(texto(dx.isEmpty() ? "Toca una línea de la lista para llamarle, o LLAMAR CQ."
                : (QsoMovil.dxGrid.isEmpty() ? "" : QsoMovil.dxGrid + " · ") + (QsoMovil.dxSnr > -99 ? String.format(Locale.ROOT, "%+d dB · ", QsoMovil.dxSnr) : "")
                + QsoMovil.dxHz + " Hz", 12, GRIS, false), separado(2));
        for (int i = 0; i < 6; i++) {
            int n = i;
            String m = QsoMovil.txMsg[i];
            Button b = ficha("Tx" + (i + 1) + "  " + (m.isEmpty() ? "—" : m), i == QsoMovil.sel);
            b.setTextSize(12);
            b.setTypeface(Typeface.MONOSPACE);
            b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            b.setAllCaps(false);
            b.setPadding(dp(10), 0, dp(6), 0);
            b.setOnClickListener(v -> { QsoMovil.elegirMensaje(n); pintarTx(); });
            c.addView(b, new LinearLayout.LayoutParams(-1, dp(34)) {{ topMargin = dp(3); }});
        }
        t.addView(c);
        // AFINAR · LLAMAR CQ · ACTIVAR TX / PARAR
        LinearLayout fb = new LinearLayout(this);
        fb.setOrientation(LinearLayout.HORIZONTAL);
        boolean afinando = QsoMovil.emisor().afinando();
        Button af = boton(afinando ? "AFINANDO" : "AFINAR", TARJETA, afinando ? NARANJA : TEXTO);
        af.setTextSize(14);
        af.setBackground(fondo(TARJETA, afinando ? NARANJA : BORDE, 12));
        af.setOnClickListener(v -> {
            if (QsoMovil.emisor().afinando()) avisoTx(QsoMovil.afinar(false));
            else conConfirmacion(() -> avisoTx(QsoMovil.afinar(true)));
        });
        Button cq = boton("LLAMAR CQ", NARANJA, FONDO);   // 0.39: ámbar con letra azul oscuro
        cq.setTextSize(14);
        cq.setBackground(fondo(NARANJA, 0, 12));
        cq.setOnClickListener(v -> conConfirmacion(() -> avisoTx(QsoMovil.llamarCq())));
        boolean enMarcha = QsoMovil.txActivo || tx || afinando;
        Button act = boton(enMarcha ? "■ PARAR" : "ACTIVAR TX", enMarcha ? ROJO : VERDE, enMarcha ? Color.WHITE : OSCURO);
        act.setTextSize(15);
        act.setOnClickListener(v -> {
            if (QsoMovil.txActivo || QsoMovil.emisor().transmitiendo() || QsoMovil.emisor().afinando()) { QsoMovil.parar("Parado."); pintarTx(); }
            else conConfirmacion(() -> avisoTx(QsoMovil.activarTx(true)));
        });
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, dp(52), 1);
        l1.rightMargin = dp(6);
        fb.addView(af, l1);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(0, dp(52), 1);
        l2.rightMargin = dp(6);
        fb.addView(cq, l2);
        fb.addView(act, new LinearLayout.LayoutParams(0, dp(52), 1.3f));
        t.addView(fb, separado(10));
        // El volumen multimedia del móvil también baja el sonido que va por la tarjeta USB a la emisora
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        int vm = am.getStreamVolume(AudioManager.STREAM_MUSIC), vmax = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        if (vm < vmax) {
            TextView av = texto("Volumen multimedia del móvil al " + (vmax > 0 ? vm * 100 / vmax : 0) + " %: el sonido hacia la emisora sale más bajo"
                    + (vm == 0 ? " (a 0 NO sale nada)" : "") + ". Súbelo al máximo con los botones de volumen.", 12, vm == 0 ? ROJO : NARANJA, vm == 0);
            t.addView(av, separado(6));
        }
        if (!QsoMovil.estado.isEmpty()) t.addView(texto(QsoMovil.estado, 13, tx ? ROJO : NARANJA, tx), separado(6));
        pintarRegistro(t);

        if (aj == null) return;
        // --- Ajustes de TRANSMITIR (dentro de «Ajustes») ---
        LinearLayout ft = new LinearLayout(this);
        ft.setOrientation(LinearLayout.HORIZONTAL);
        ft.setGravity(Gravity.CENTER_VERTICAL);
        ft.addView(texto("Turno", 13, GRIS, true), new LinearLayout.LayoutParams(dp(60), -2));
        for (boolean p : new boolean[]{true, false}) {
            Button b = ficha(p ? "1º" : "2º", QsoMovil.primerTurno == p);
            b.setOnClickListener(v -> { QsoMovil.ponerTurno(p); pintarTx(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(54), dp(42));
            lp.rightMargin = dp(6);
            ft.addView(b, lp);
        }
        TextView hz = texto("TX " + QsoMovil.txHz + " Hz", 15, TEXTO, true);
        hz.setGravity(Gravity.CENTER);
        hz.setOnClickListener(v -> escribirNumero("Frecuencia de TX (Hz)", QsoMovil.txHz, 100, 2950, n -> { QsoMovil.ponerTxHz(n); pintarTx(); }));
        ft.addView(hz, new LinearLayout.LayoutParams(0, -2, 1));
        aj.addView(ft, separado(6));
        int[] rango = CatMovil.potenciaRango(CatMovil.modelo);
        if (rango != null) {
            java.util.function.IntConsumer pon = w -> {
                int ww = Math.max(rango[0], Math.min(rango[1], w));
                hiloCat.execute(() -> CatMovil.ponerPotencia(ww));
                CatMovil.potencia = ww;
                pintarTx();
            };
            int pw = CatMovil.potencia;
            aj.addView(filaMasMenos("Potencia", pw >= 0 ? pw + " W" : "? W",
                    () -> pon.accept((pw >= 0 ? pw : rango[0]) - 1), () -> pon.accept((pw >= 0 ? pw : rango[0]) + 1),
                    () -> escribirNumero("Potencia (W)", Math.max(pw, rango[0]), rango[0], rango[1], pon)), separado(6));
            if (pw < 0) hiloCat.execute(() -> {
                try { int w = CatMovil.leerPotencia(); if (w >= 0) ui.post(this::pintarTx); } catch (InterruptedException ignored) { }
            });
        }
        java.util.function.IntConsumer nivel = n -> { QsoMovil.ponerNivel(n); prefs.edit().putInt("digNivelTx", QsoMovil.nivel).apply(); pintarTx(); };
        aj.addView(filaMasMenos("Nivel TX", QsoMovil.nivel + "",
                () -> nivel.accept(QsoMovil.nivel - 1), () -> nivel.accept(QsoMovil.nivel + 1),
                () -> escribirNumero("Nivel del sonido hacia la emisora", QsoMovil.nivel, 0, 100, nivel)), separado(4));
        aj.addView(texto("Nivel TX: sube hasta que la emisora dé la potencia, sin que el ALC suba mucho (como «Nivel TX» del PC).", 11, GRIS, false));
        LinearLayout fo = new LinearLayout(this);
        fo.setOrientation(LinearLayout.HORIZONTAL);
        Button sa = ficha(QsoMovil.auto ? "Secuencia auto ●" : "Secuencia auto", QsoMovil.auto);
        Button rp = ficha(QsoMovil.primero ? "Responder al 1º ●" : "Responder al 1º", QsoMovil.primero);
        for (Button b : new Button[]{sa, rp}) { b.setTextSize(12); b.setMinWidth(0); b.setPadding(dp(4), 0, dp(4), 0); }
        sa.setOnClickListener(v -> { QsoMovil.auto = !QsoMovil.auto; prefs.edit().putBoolean("digAuto", QsoMovil.auto).apply(); pintarTx(); });
        rp.setOnClickListener(v -> { QsoMovil.primero = !QsoMovil.primero; prefs.edit().putBoolean("digPrimero", QsoMovil.primero).apply(); pintarTx(); });
        LinearLayout.LayoutParams lo = new LinearLayout.LayoutParams(0, dp(42), 1);
        lo.rightMargin = dp(6);
        fo.addView(sa, lo);
        fo.addView(rp, new LinearLayout.LayoutParams(0, dp(42), 1));
        aj.addView(fo, separado(8));
        aj.addView(texto("Se corta solo: a los 6 minutos sin tocar nada, tras 5 CQ sin respuesta y si se pierde la emisora. "
                + "Al terminar el contacto se guarda solo en Mi LOG.", 11, GRIS, false), separado(6));
    }

    /**
     * 0.38 (Javier): registro de la sesión. Solo mis TX (rojo) y los RX que me manda la estación (verde), agrupado por
     * estación (el contacto más reciente arriba; dentro, por orden de hora). No se borra hasta cerrar la app.
     */
    @SuppressWarnings("unchecked")
    private static int regScrollY = 0;
    private static final java.util.Set<String> regAbiertos = new java.util.HashSet<>();   // contactos terminados abiertos

    /** 0.39: tocar un contacto a medias en el registro: se vuelve a elegir esa estación para seguir. */
    private void seguirContacto(String quien, List<Object[]> ls) {
        Object[] rx = null, tx = null;
        for (Object[] e : ls) { if ("RX".equals(e[2])) rx = e; else tx = e; }
        String r;
        if (rx != null && rx.length > 5 && rx[5] != null) {
            r = QsoMovil.elegir((Long) rx[0], (String) rx[1], (Integer) rx[3], (Double) rx[4], (digitales.GeneradorFtx.Modo) rx[5]);
        } else if (tx != null && tx.length > 5 && tx[5] != null) {
            // Solo le he llamado yo: su turno es el contrario al mío
            digitales.GeneradorFtx.Modo md = (digitales.GeneradorFtx.Modo) tx[5];
            long per = md == digitales.GeneradorFtx.Modo.FT4 ? 7500 : 15000;
            r = QsoMovil.elegir((Long) tx[0] + per, "CQ " + quien, -99, (Double) tx[4], md);
        } else r = "No tengo datos de " + quien + " para seguir el contacto.";
        Toast.makeText(this, r, Toast.LENGTH_SHORT).show();
        pintarTx();
        pintarDig();
    }

    private void pintarRegistro(LinearLayout t) {
        SimpleDateFormat hms = new SimpleDateFormat("HH:mm:ss", Locale.ROOT);
        hms.setTimeZone(TimeZone.getTimeZone("UTC"));
        List<Object[]> grupos = new ArrayList<>();   // {indicativo, líneas, última, guardado}
        synchronized (QsoMovil.registro) {
            for (Map.Entry<String, Object[]> e : QsoMovil.registro.entrySet()) {
                Object[] g = e.getValue();
                List<Object[]> l = new ArrayList<>((List<Object[]>) g[0]);
                if (l.isEmpty()) continue;
                grupos.add(new Object[]{e.getKey(), l, ((long[]) g[1])[0], ((boolean[]) g[2])[0]});
            }
        }
        grupos.removeIf(g -> "CQ".equals(g[0]));   // 0.39: mis CQ no se ven
        grupos.sort((a, b) -> Long.compare((Long) b[2], (Long) a[2]));
        t.addView(texto("REGISTRO DE LA SESIÓN (TX y RX de mis contactos)", 11, GRIS, true), separado(12));
        LinearLayout caja = new LinearLayout(this);
        caja.setOrientation(LinearLayout.VERTICAL);
        caja.setPadding(dp(10), dp(6), dp(10), dp(6));
        SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.ROOT);
        hm.setTimeZone(TimeZone.getTimeZone("UTC"));
        int lineas = 0;
        for (Object[] g : grupos) {
            String quien = (String) g[0];
            boolean guardado = (Boolean) g[3];
            List<Object[]> ls = (List<Object[]>) g[1];
            // 0.39 (Javier): terminado = plegado (se abre al tocarlo); a medias = tocarlo sigue el contacto
            boolean abierto = !guardado || regAbiertos.contains(quien);
            LinearLayout cab = new LinearLayout(this);
            cab.setOrientation(LinearLayout.HORIZONTAL);
            cab.setGravity(Gravity.CENTER_VERTICAL);
            cab.setMinimumHeight(dp(36));
            boolean esDx = quien.equals(QsoMovil.dx);
            cab.addView(texto(quien + (guardado ? "  " + hm.format(new Date((Long) ls.get(0)[0])) + " UTC" : ""), 13, esDx ? NARANJA : TEXTO, true), new LinearLayout.LayoutParams(0, -2, 1));
            cab.addView(texto(guardado ? "Terminado · en Mi LOG " + (abierto ? "▲" : "▼") : esDx ? "En curso" : "A medias · tocar para seguir",
                    12, guardado ? VERDE : NARANJA, true));
            cab.setOnClickListener(v -> {
                if (guardado) { if (!regAbiertos.remove(quien)) regAbiertos.add(quien); pintarTx(); }
                else seguirContacto(quien, ls);
            });
            caja.addView(cab, separado(lineas == 0 ? 0 : 6));
            if (abierto) for (Object[] e : ls) {
                boolean rx = "RX".equals(e[2]);
                TextView l = texto((rx ? "RX " : "TX ") + hms.format(new Date((Long) e[0])) + "  " + e[1], 12, rx ? VERDE : ROJO_CLARO, false);
                l.setTypeface(Typeface.MONOSPACE);
                caja.addView(l, separado(2));
                lineas++;
            }
            lineas++;
        }
        if (grupos.isEmpty()) caja.addView(texto("Aquí se apunta lo que envías y lo que te contestan, agrupado por contacto. Toca un contacto a medias para seguirlo.", 12, GRIS, false));
        // 0.42/0.43 (Javier): unas 15 líneas a la vista; lo anterior, deslizando dentro del recuadro
        CajaDeslizante cr = cajaDeslizante(caja, dp(15 * 21));
        cr.setOnScrollChangeListener((v, x, y, ox, oy) -> regScrollY = y);   // al repintar, se queda donde estaba
        int volver = regScrollY;
        cr.post(() -> cr.scrollTo(0, volver));
        t.addView(cr, separado(4));
    }

    // ------------------------------------------------------------------ EN EL AIRE: Clúster (como la ventana Cluster del PC)

    private ClusterDx clusterDx;
    private final List<ClusterDx.Aviso> avisosInternet = new ArrayList<>();
    private volatile Parques parques;      // 0.52: POTA y SOTA
    private final Map<String, String> estadosCluster = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, Boolean> conectadosCluster = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile List<ClusterDx.Aviso> avisosB26 = new ArrayList<>(), avisosCb = new ArrayList<>(), avisosDxB26 = new ArrayList<>();
    private volatile String motivoB26 = "";
    private volatile boolean cbConectado = false, cambiosCluster = true, aireEnMarcha = false;
    private LinearLayout listaCluster, pestanasCluster;
    private TextView estadoCluster, pieCluster;
    private boolean filtrosCluster = false;
    private int segundosAire = 0;
    private static Map<String, String> continentes;

    static final String[] CL_BANDAS = {"160m", "80m", "60m", "40m", "30m", "20m", "17m", "15m", "12m", "10m", "6m", "2m", "70cm", "CB"};
    static final String[] CL_MODOS = {"Fonía", "CW", "FT8", "FT4", "RTTY", "Otros digitales"};
    static final String[][] CL_CONTS = {{"EU", "Europa"}, {"AF", "África"}, {"AS", "Asia"}, {"NA", "N. América"}, {"SA", "S. América"}, {"OC", "Oceanía"}, {"AN", "Antártida"}};
    static final String[] CL_PESTANAS = {"", "B26", "CBB", "URE", "DXFUN", "RBN", "POTA", "SOTA"};
    static final String[] CL_ULTIMOS = {"15 min", "30 min", "60 min", "2 horas", "Todo"};

    /** Continente de una entidad DXCC (la misma lista que el PC: continentes_dxcc.txt). */
    private String continente(String entidad) {
        synchronized (MainActivity.class) {
            if (continentes == null) {
                continentes = new HashMap<>();
                try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(getAssets().open("continentes_dxcc.txt"), StandardCharsets.UTF_8))) {
                    for (String l; (l = br.readLine()) != null; ) {
                        if (l.startsWith("#")) continue;
                        int i = l.lastIndexOf('|');
                        if (i > 0) continentes.put(l.substring(0, i), l.substring(i + 1).trim());
                    }
                } catch (Exception ignored) { }
            }
        }
        String c = entidad == null ? null : continentes.get(entidad);
        return c == null ? "" : c;
    }

    private final ClusterDx.Paises paisesCluster = new ClusterDx.Paises() {
        @Override public String[] de(String indicativo, String banda) { return Paises.de(MainActivity.this, indicativo, banda); }
        @Override public String continente(String entidad) { return MainActivity.this.continente(entidad); }
    };

    /** Conecta lo que hace falta mientras se está en «En el aire» (como el PC: solo con la ventana abierta). */
    private void arrancarAire() {
        if (clusterDx == null) {
            ClusterDx.Oyente oyente = new ClusterDx.Oyente() {
            @Override public void aviso(ClusterDx.Aviso a) {
                synchronized (avisosInternet) {
                    // El mismo aviso repetido (p. ej. el historial al volver a conectar) no se apunta dos veces
                    for (ClusterDx.Aviso x : avisosInternet)
                        if (x.ms == a.ms && x.hz == a.hz && x.dx.equals(a.dx) && x.avisa.equals(a.avisa) && x.fuente.equals(a.fuente)) return;
                    avisosInternet.add(0, a);
                    // Límite POR clúster (como el PC): RBN manda muchísimos
                    int deEste = 0;
                    for (ClusterDx.Aviso x : avisosInternet) if (x.fuente.equals(a.fuente)) deEste++;
                    for (int i = avisosInternet.size() - 1; i >= 0 && deEste > 1500; i--)
                        if (avisosInternet.get(i).fuente.equals(a.fuente)) { avisosInternet.remove(i); deEste--; }
                }
                cambiosCluster = true;
            }
            @Override public void estado(String id, boolean ok, String texto) {
                estadosCluster.put(id, texto);
                conectadosCluster.put(id, ok);
                cambiosCluster = true;
            }
            };
            parques = new Parques(oyente, paisesCluster);      // antes que el otro: lo mira el reloj
            clusterDx = new ClusterDx(oyente, paisesCluster);
        }
        String op = operador();
        String pest = prefs.getString("clPest", "");
        boolean cluster = !"PROPAGACION".equals(prefs.getString("aireVista", "CLUSTER"));
        // URE y DXFun siempre (también cuentan los anuncios de fonía para Propagación); RBN solo mirando su pestaña (manda muchísimos)
        for (ClusterDx.Fuente f : ClusterDx.FUENTES) {
            if (!"RBN".equals(f.id) || (cluster && "RBN".equals(pest))) {
                String propio = servicios.s("CLUSTER_" + f.id + "_CALL").toUpperCase(Locale.ROOT);
                clusterDx.conectar(f, propio.isEmpty() ? op : propio, servicios.datos().optString("CLUSTER_" + f.id + "_PWD", ""));
            } else clusterDx.parar(f.id);
        }
        if ("PROPAGACION".equals(prefs.getString("aireVista", "CLUSTER"))) arrancarPsk(); else pararPsk();
        cambiosCluster = true;
        if (!aireEnMarcha) {
            aireEnMarcha = true;
            segundosAire = 0;
            ui.removeCallbacks(relojAire);
            ui.post(relojAire);
        }
    }

    /** Al salir de «En el aire» (o al dejar la app) se cierra todo: no se gastan datos ni batería. */
    private void pararAire() {
        aireEnMarcha = false;
        ui.removeCallbacks(relojAire);
        if (clusterDx != null) clusterDx.pararTodo();
        pararPsk();
        listaCluster = null; pestanasCluster = null; estadoCluster = null; pieCluster = null;
        tablaProp = null; mapaProp = null; lPsk = null; lClu = null; lPrev = null;
    }

    /** Cada segundo mientras se ve «En el aire»: cada 15 s se pide la lista de Bitácora 26; la pantalla se repinta si hay cambios. */
    private final Runnable relojAire = new Runnable() {
        @Override public void run() {
            if (!aireEnMarcha) return;
            if (segundosAire % 15 == 0) hiloCluster.execute(MainActivity.this::leerListasB26);
            if (segundosAire % 5 == 0 && listaCluster != null) mirarParques();      // 0.52
            segundosAire++;
            if (listaCluster != null && cambiosCluster && segundosAire % 2 == 0) { cambiosCluster = false; pintarCluster(); }
            if (tablaProp != null && segundosAire % 3 == 1) pintarPropagacion();
            ui.postDelayed(this, 1000);
        }
    };

    /** 0.52: POTA y SOTA, solo con el Clúster a la vista en «Todos» o en su pestaña (cada una, como mucho, una vez por minuto). */
    private void mirarParques() {
        Parques p = parques;
        String pest = prefs.getString("clPest", "");
        if (p == null || !pest.isEmpty() && !Parques.es(pest)) return;
        for (String id : Parques.IDS) if (pest.isEmpty() || pest.equals(id)) hiloParques.execute(() -> p.mirar(id));
    }
    private final java.util.concurrent.ExecutorService hiloParques = java.util.concurrent.Executors.newSingleThreadExecutor();

    /** Bitácora 26: operadores con ON AIR, anuncios DX de los usuarios y Cluster CB (lo mismo que pide el PC). */
    private void leerListasB26() {
        if (!nube.conectada()) {
            motivoB26 = "necesitas conectar tu cuenta de Bitácora 26 (Más → Cluster)";
            avisosB26 = new ArrayList<>(); avisosCb = new ArrayList<>(); avisosDxB26 = new ArrayList<>();
            cbConectado = false;
            cambiosCluster = true;
            return;
        }
        org.json.JSONObject r = nube.verCluster("cluster_ver");
        if (r != null && r.optInt("_codigo") == 200) {
            List<ClusterDx.Aviso> l = new ArrayList<>();
            org.json.JSONArray a = r.optJSONArray("operadores");
            for (int i = 0; a != null && i < a.length(); i++) {
                org.json.JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                String op = o.optString("op", "").toUpperCase(Locale.ROOT);
                long tx = o.optLong("tx", 0);
                String banda = tx > 0 ? ClusterDx.banda(tx) : o.optString("banda", "");
                if (banda.isEmpty()) banda = o.optString("banda", "");
                String m = o.optString("modo", "");
                String modo = m.trim().isEmpty() ? (tx > 0 ? ClusterDx.modo(tx, "") : "") : m.toUpperCase(Locale.ROOT);
                String[] p = Paises.de(this, op, banda);
                String entidad = p == null ? "" : p[1];
                long desde = o.optLong("desde", 0);
                ClusterDx.Aviso av = new ClusterDx.Aviso(desde > 0 ? desde * 1000 : System.currentTimeMillis(), tx, op, modo,
                        o.optString("info", ""), "", "Bitácora 26", p == null ? "" : p[0], entidad, continente(entidad), banda);
                av.nombre = o.optString("nombre", ""); av.qth = o.optString("qth", ""); av.grid = o.optString("grid", "");
                l.add(av);
            }
            avisosB26 = l;
            motivoB26 = "";
        } else {
            motivoB26 = r == null ? "sin conexión con Bitácora 26" : Nube.error(r);
        }
        org.json.JSONObject rc = nube.verCluster("cb_ver");
        cbConectado = rc != null && rc.optInt("_codigo") == 200;
        if (cbConectado) avisosCb = anunciosB26(rc, "Cluster CB", true);
        org.json.JSONObject rd = nube.verCluster("dx_ver");
        if (rd != null && rd.optInt("_codigo") == 200) avisosDxB26 = anunciosB26(rd, "Bitácora 26", false);
        cambiosCluster = true;
    }

    private List<ClusterDx.Aviso> anunciosB26(org.json.JSONObject r, String fuente, boolean cb) {
        List<ClusterDx.Aviso> l = new ArrayList<>();
        org.json.JSONArray a = r.optJSONArray("anuncios");
        for (int i = 0; a != null && i < a.length(); i++) {
            org.json.JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            String dx = o.optString("dx", "").toUpperCase(Locale.ROOT);
            long hz = o.optLong("hz", 0);
            String banda = cb ? "CB" : ClusterDx.banda(hz);
            String[] p = Paises.de(this, dx, banda);
            String entidad = p == null ? "" : p[1];
            String iso = cb && !o.optString("pais", "").isEmpty() ? o.optString("pais", "").toLowerCase(Locale.ROOT) : (p == null ? "" : p[0]);
            l.add(new ClusterDx.Aviso(o.optLong("t", 0) * 1000, hz, dx, o.optString("modo", ""), o.optString("info", ""),
                    o.optString("anuncia", ""), fuente, iso, entidad, continente(entidad), banda));
        }
        return l;
    }

    private List<ClusterDx.Aviso> todosLosAvisos() {
        List<ClusterDx.Aviso> l = new ArrayList<>(avisosB26);
        l.addAll(avisosCb);
        l.addAll(avisosDxB26);
        synchronized (avisosInternet) { l.addAll(avisosInternet); }
        if (parques != null) l.addAll(parques.avisos());      // 0.52
        return l;
    }

    private java.util.Set<String> conjunto(String clave) {
        java.util.Set<String> s = new java.util.LinkedHashSet<>();
        for (String x : prefs.getString(clave, "").split(",")) if (!x.isEmpty()) s.add(x);
        return s;
    }

    /** Fila de botones para elegir varios a la vez (como los filtros del PC): «Todas» quita lo demás. */
    private LinearLayout fichasVarias(String[] ids, String[] textos, String clave, String textoTodas) {
        java.util.Set<String> sel = conjunto(clave);
        List<String> todosIds = new ArrayList<>(), todosTextos = new ArrayList<>();
        todosIds.add("*"); todosTextos.add(textoTodas);
        for (int i = 0; i < ids.length; i++) { todosIds.add(ids[i]); todosTextos.add(textos == null ? (ids[i].equals("CB") ? "CB (11m)" : ids[i]) : textos[i]); }
        LinearLayout todo = new LinearLayout(this);
        todo.setOrientation(LinearLayout.VERTICAL);
        LinearLayout fila = null;
        int porFila = 4;
        for (int i = 0; i < todosIds.size(); i++) {
            if (i % porFila == 0) {
                fila = new LinearLayout(this);
                fila.setOrientation(LinearLayout.HORIZONTAL);
                fila.setBaselineAligned(false);
                todo.addView(fila, separado(i == 0 ? 0 : 6));
            }
            String id = todosIds.get(i);
            boolean si = id.equals("*") ? sel.isEmpty() : sel.contains(id);
            Button b = ficha(todosTextos.get(i), si);
            b.setTextSize(12);
            b.setPadding(dp(2), 0, dp(2), 0);
            b.setMinWidth(0);
            b.setOnClickListener(v -> {
                java.util.Set<String> s = conjunto(clave);
                if (id.equals("*")) s.clear();
                else if (!s.remove(id)) s.add(id);
                prefs.edit().putString(clave, String.join(",", s)).apply();
                mostrar("AIRE");
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(42), 1);
            p.rightMargin = dp(6);
            fila.addView(b, p);
        }
        int resto = todosIds.size() % porFila;
        if (resto != 0 && fila != null)
            for (int i = resto; i < porFila; i++) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(42), 1); p.rightMargin = dp(6); fila.addView(new View(this), p); }
        return todo;
    }

    private void pantallaCluster() {
        // Pestañas: Todos, Bitácora 26, Cluster CB, URE, DXFun, RBN, POTA y SOTA (como en el PC)
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        pestanasCluster = new LinearLayout(this);
        pestanasCluster.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(pestanasCluster);
        contenido.addView(hs, separado(12));
        estadoCluster = texto("", 12, GRIS, false);
        estadoCluster.setPadding(0, dp(6), 0, 0);
        contenido.addView(estadoCluster);

        // Filtros: banda, modo, continente y «Últimos» (los del PC)
        LinearLayout fila = new LinearLayout(this);
        fila.setOrientation(LinearLayout.HORIZONTAL);
        fila.setBaselineAligned(false);
        fila.setGravity(Gravity.CENTER_VERTICAL);
        Button bf = ficha(filtrosCluster ? "Ocultar filtros" : "Filtros", false);
        if (filtrosCluster) bf.setBackground(fondo(TARJETA, NARANJA, 10));
        bf.setOnClickListener(v -> { filtrosCluster = !filtrosCluster; mostrar("AIRE"); });
        fila.addView(bf, new LinearLayout.LayoutParams(-2, dp(44)));
        java.util.Set<String> fb = conjunto("clF_BANDA"), fm = conjunto("clF_MODO"), fc = conjunto("clF_CONT");
        String res = (fb.isEmpty() ? "Todas las bandas" : String.join(", ", fb)) + " · " + (fm.isEmpty() ? "todos los modos" : String.join(", ", fm))
                + (fc.isEmpty() ? "" : " · " + String.join(", ", fc)) + " · " + prefs.getString("clUltimos", "30 min");
        TextView resumen = texto("  " + res, 12, GRIS, false);
        resumen.setMaxLines(2);
        fila.addView(resumen, new LinearLayout.LayoutParams(0, -2, 1));
        contenido.addView(fila, separado(10));
        if (filtrosCluster) {
            LinearLayout panel = tarjeta();
            panel.addView(rotulo("BANDA"));
            panel.addView(fichasVarias(CL_BANDAS, null, "clF_BANDA", "Todas"));
            panel.addView(rotulo("MODO"));
            panel.addView(fichasVarias(CL_MODOS, null, "clF_MODO", "Todos"));
            String[] ids = new String[CL_CONTS.length], nombres = new String[CL_CONTS.length];
            for (int i = 0; i < CL_CONTS.length; i++) { ids[i] = CL_CONTS[i][0]; nombres[i] = CL_CONTS[i][1]; }
            panel.addView(rotulo("CONTINENTE"));
            panel.addView(fichasVarias(ids, nombres, "clF_CONT", "Todos"));
            panel.addView(rotulo("ÚLTIMOS"));
            panel.addView(fichas(CL_ULTIMOS, prefs.getString("clUltimos", "30 min"), x -> { prefs.edit().putString("clUltimos", x).apply(); mostrar("AIRE"); }));
            Button quitar = ficha("Quitar filtros", false);
            quitar.setOnClickListener(v -> {
                prefs.edit().remove("clF_BANDA").remove("clF_MODO").remove("clF_CONT").apply();
                mostrar("AIRE");
            });
            panel.addView(quitar, separado(12));
            contenido.addView(panel, separado(8));
        }

        TextView ayuda = texto("Toca un aviso: se prepara el contacto con su indicativo, frecuencia, banda y modo.", 11, GRIS, false);
        ayuda.setPadding(0, dp(8), 0, dp(4));
        contenido.addView(ayuda);
        listaCluster = new LinearLayout(this);
        listaCluster.setOrientation(LinearLayout.VERTICAL);
        contenido.addView(listaCluster);
        pieCluster = texto("", 11, GRIS, false);
        pieCluster.setPadding(0, dp(6), 0, 0);
        contenido.addView(pieCluster);
        // Tocar fuera de los avisos quita la marca ámbar del elegido
        View.OnClickListener quitarMarca = v -> { if (clusterElegido != null) { clusterElegido = null; pintarCluster(); } };
        contenido.setOnClickListener(quitarMarca);
        listaCluster.setOnClickListener(quitarMarca);
        pintarCluster();
        // 0.52: con dos pestañas más, la elegida puede quedar fuera de la vista: se lleva la tira hasta ella
        int cual = java.util.Arrays.asList(CL_PESTANAS).indexOf(prefs.getString("clPest", ""));
        LinearLayout tira = pestanasCluster;
        if (cual > 0) hs.post(() -> { if (cual < tira.getChildCount()) hs.scrollTo(Math.max(0, tira.getChildAt(cual).getLeft() - dp(70)), 0); });
    }

    private static String nombrePestana(String id) {
        if (id.isEmpty()) return "Todos";
        if (id.equals("B26")) return "Bitácora 26";
        if (id.equals("CBB")) return "Cluster CB";
        ClusterDx.Fuente f = ClusterDx.fuente(id);
        return f == null ? id : f.nombre;
    }

    /** La lista, como rellenar() de la ventana Cluster del PC. */
    private void pintarCluster() {
        if (listaCluster == null) return;
        String pest = prefs.getString("clPest", "");
        String fuentePest = pest.isEmpty() ? null : nombrePestana(pest);
        java.util.Set<String> bandas = conjunto("clF_BANDA"), modos = conjunto("clF_MODO"), conts = conjunto("clF_CONT");
        String u = prefs.getString("clUltimos", "30 min");
        long limite = "15 min".equals(u) ? 15 : "60 min".equals(u) ? 60 : "2 horas".equals(u) ? 120 : "Todo".equals(u) ? 100_000 : 30;
        long desde = System.currentTimeMillis() - limite * 60_000;
        List<ClusterDx.Aviso> todos = todosLosAvisos();
        // Los operadores con ON AIR están en el aire AHORA: no les afecta «Últimos»
        java.util.Set<ClusterDx.Aviso> enElAire = new java.util.HashSet<>(avisosB26);
        // Los clústeres repiten los mismos avisos: en «Todos» cada estación sale una vez, con todos los clústeres que la avisan
        Map<String, java.util.TreeSet<String>> quienAvisa = new HashMap<>();
        for (ClusterDx.Aviso a : todos) if (a.ms >= desde || enElAire.contains(a)) {
            java.util.TreeSet<String> s = quienAvisa.get(a.dx + "|" + a.banda);
            if (s == null) { s = new java.util.TreeSet<>(); quienAvisa.put(a.dx + "|" + a.banda, s); }
            s.add(a.fuente);
        }
        // Lo más nuevo arriba
        java.util.Collections.sort(todos, (x, y) -> Long.compare(y.ms, x.ms));
        List<ClusterDx.Aviso> visibles = new ArrayList<>();
        java.util.Set<String> vistos = new java.util.HashSet<>(), contados = new java.util.HashSet<>();
        Map<String, Integer> cuenta = new HashMap<>();
        int total = 0;
        for (ClusterDx.Aviso a : todos) {
            Integer n = cuenta.get(a.fuente);
            cuenta.put(a.fuente, n == null ? 1 : n + 1);
            if (contados.add(a.dx + "|" + a.banda)) { Integer t = cuenta.get(""); cuenta.put("", t == null ? 1 : t + 1); }
            if (fuentePest != null && !a.fuente.equals(fuentePest) && !(pest.equals("B26") && a.fuente.equals("Cluster CB"))) continue;      // 0.52: Bitácora 26 es para radioaficionados y para CB (como el PC)
            total++;
            if (a.ms < desde && !enElAire.contains(a)) continue;
            if (!bandas.isEmpty() && !bandas.contains(a.banda)) continue;
            if (!modos.isEmpty() && !(modos.contains(a.modo) || modos.contains("Fonía") && ClusterDx.esFonia(a.modo))) continue;
            if (!conts.isEmpty() && !conts.contains(a.continente)) continue;
            if (fuentePest == null && !vistos.add(a.dx + "|" + a.banda)) continue;
            visibles.add(a);
        }
        if (fuentePest == null) total = contados.size();

        // Pestañas con su punto (verde = conectado) y el número de avisos
        pestanasCluster.removeAllViews();
        for (String id : CL_PESTANAS) {
            String nom = nombrePestana(id);
            Integer n = cuenta.get(id.isEmpty() ? "" : nom);
            if (id.equals("B26")) n = (n == null ? 0 : n) + (cuenta.get("Cluster CB") == null ? 0 : cuenta.get("Cluster CB"));
            boolean ok = id.isEmpty() || (id.equals("B26") ? motivoB26.isEmpty() && nube.conectada() : id.equals("CBB") ? cbConectado : Boolean.TRUE.equals(conectadosCluster.get(id)));
            Button b = ficha((id.isEmpty() ? "" : (ok ? "● " : "○ ")) + nom + "  " + (n == null ? 0 : n), id.equals(pest));
            b.setTextSize(13);
            if (!id.equals(pest) && !id.isEmpty()) b.setTextColor(ok ? TEXTO : GRIS);
            b.setOnClickListener(v -> { prefs.edit().putString("clPest", id).apply(); mostrar("AIRE"); });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(44));
            p.rightMargin = dp(6);
            pestanasCluster.addView(b, p);
        }
        // Cómo está la conexión de la pestaña elegida
        String est;
        if (pest.isEmpty()) {
            StringBuilder s = new StringBuilder();
            for (String id : new String[]{"URE", "DXFUN"}) s.append(s.length() > 0 ? " · " : "").append(nombrePestana(id)).append(": ").append(estadosCluster.containsKey(id) ? estadosCluster.get(id) : "conectando…");
            s.append(" · Bitácora 26: ").append(motivoB26.isEmpty() ? (nube.conectada() ? "conectado" : "sin cuenta") : motivoB26);
            est = s.toString();
        } else if (pest.equals("B26") || pest.equals("CBB")) {
            est = !motivoB26.isEmpty() ? motivoB26 : pest.equals("CBB") && !cbConectado ? "conectando…" : "conectado a Bitácora 26";
        } else est = estadosCluster.containsKey(pest) ? estadosCluster.get(pest) : "conectando…";
        if (estadoCluster != null) estadoCluster.setText(est);

        listaCluster.removeAllViews();
        int max = Math.min(visibles.size(), 200);
        for (int i = 0; i < max; i++) {
            ClusterDx.Aviso a = visibles.get(i);
            listaCluster.addView(filaAviso(a, quienAvisa.get(a.dx + "|" + a.banda)), separado(i == 0 ? 0 : 6));
        }
        if (visibles.isEmpty()) listaCluster.addView(texto(todos.isEmpty() ? "Esperando avisos…" : "No hay avisos con estos filtros.", 14, GRIS, false));
        if (pieCluster != null) pieCluster.setText("Mostrando " + max + " de " + total + " avisos");
    }

    private static final Map<String, Integer> COLOR_MODO = new HashMap<>();
    static {
        COLOR_MODO.put("CW", Color.rgb(230, 110, 96)); COLOR_MODO.put("SSB", Color.rgb(108, 180, 255)); COLOR_MODO.put("FT8", Color.rgb(95, 211, 138));
        COLOR_MODO.put("FT4", Color.rgb(77, 208, 190)); COLOR_MODO.put("RTTY", Color.rgb(199, 155, 255)); COLOR_MODO.put("FM", Color.rgb(255, 176, 46));
        COLOR_MODO.put("AM", Color.rgb(255, 176, 46)); COLOR_MODO.put("USB", Color.rgb(108, 180, 255)); COLOR_MODO.put("LSB", Color.rgb(108, 180, 255));
    }

    /** El aviso elegido (indicativo|banda): se ve en ámbar hasta elegir otro o tocar fuera de los avisos (como el PC 2.19). */
    private String clusterElegido = null;

    private View filaAviso(ClusterDx.Aviso a, java.util.TreeSet<String> clusteres) {
        LinearLayout f = new LinearLayout(this);
        f.setOrientation(LinearLayout.VERTICAL);
        boolean elegido = (a.dx + "|" + a.banda).equals(clusterElegido);
        f.setBackground(elegido ? fondo(Color.rgb(74, 58, 24), Color.rgb(255, 190, 60), 10) : fondo(TARJETA, BORDE, 10));
        f.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout l1 = new LinearLayout(this);
        l1.setOrientation(LinearLayout.HORIZONTAL);
        l1.setGravity(Gravity.CENTER_VERTICAL);
        TextView ind = texto(a.dx, 16, NARANJA, true);
        ind.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        l1.addView(ind);
        l1.addView(texto("  " + ClusterDx.frecuencia(a.hz) + "  ", 14, TEXTO, true));
        Integer cm = COLOR_MODO.get(a.modo);
        l1.addView(texto(a.modo, 13, cm == null ? GRIS : cm, true));
        l1.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        SimpleDateFormat hhmm = new SimpleDateFormat("HH:mm", Locale.ROOT);
        hhmm.setTimeZone(TimeZone.getTimeZone("UTC"));
        l1.addView(texto(hhmm.format(new Date(a.ms)) + " UTC", 12, GRIS, false));
        f.addView(l1);
        LinearLayout l2 = new LinearLayout(this);
        l2.setOrientation(LinearLayout.HORIZONTAL);
        l2.setGravity(Gravity.CENTER_VERTICAL);
        Bitmap bm = a.iso.isEmpty() ? null : Paises.bandera(this, a.iso);
        if (bm != null) {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(bm);
            iv.setScaleType(ImageView.ScaleType.FIT_XY);
            LinearLayout.LayoutParams pb = new LinearLayout.LayoutParams(dp(21), dp(14));
            pb.rightMargin = dp(6);
            l2.addView(iv, pb);
        }
        String pais = a.iso.isEmpty() && a.pais.isEmpty() ? "" : Paises.nombre(new String[]{a.iso.toUpperCase(Locale.ROOT), a.pais.isEmpty() ? a.iso.toUpperCase(Locale.ROOT) : a.pais});
        StringBuilder s = new StringBuilder(pais);
        if (!a.avisa.isEmpty()) s.append(s.length() > 0 ? " · " : "").append("avisa ").append(a.avisa);
        String cl = clusteres == null ? a.fuente : String.join(" · ", clusteres);
        s.append(s.length() > 0 ? " · " : "").append(cl);
        TextView t2 = texto(s.toString(), 12, GRIS, false);
        l2.addView(t2, new LinearLayout.LayoutParams(0, -2, 1));
        f.addView(l2, separado(3));
        if (!a.ref.isEmpty()) f.addView(texto(a.ref + (a.lugar.isEmpty() ? "" : " · " + a.lugar), 13, VERDE, false), separado(2));      // 0.52: el parque o la cima
        if (!a.comentario.trim().isEmpty()) f.addView(texto(a.comentario.trim(), 12, Color.rgb(200, 212, 230), false), separado(2));
        f.setOnClickListener(v -> irAAviso(a));
        return f;
    }

    /** Lo que se pasa a la pestaña Contacto al tocar un aviso: indicativo, frecuencia y, de Bitácora 26, nombre, QTH y locator. */
    private String[] preparado;

    /**
     * Como «Ir» del Cluster del PC: el contacto se prepara con su indicativo, frecuencia, banda y modo, y sus datos se buscan
     * como al escribirlo (los propios, la lista BANDA CIUDADANA en CB y QRZ.com fuera de CB). Sin CAT, la emisora no se mueve.
     */
    private void irAAviso(ClusterDx.Aviso a) {
        boolean cb = "CB".equals(a.banda);
        viaDirecta(true);
        tipoSel = cb ? "CB" : "HF";
        if (!cb && java.util.Arrays.asList(BANDAS_HF).contains(a.banda)) bandaSel = a.banda;
        String modo = a.modo == null ? "" : a.modo.toUpperCase(Locale.ROOT);
        if (cb ? java.util.Arrays.asList(MODOS_CB).contains(modo) : java.util.Arrays.asList(MODOS_HF).contains(modo)) modoSel = modo;
        prefs.edit().putString("tipo", tipoSel).putString("banda", bandaSel).putString("modo", modoSel).apply();
        String frec = a.hz > 0 ? Frecuencia.adif(Frecuencia.texto(a.hz / 1_000_000.0)) : "";
        // 0.52, como el PC (2.64): en POTA y SOTA está en ese parque o en esa cima, no en su casa: el QTH y el locator son esos, y la referencia va al comentario
        preparado = a.ref.isEmpty() ? new String[]{a.dx, frec, a.nombre, a.qth, a.grid, "", "", ""} : new String[]{a.dx, frec, "", "", "", a.fuente + " " + a.ref, a.lugar, a.grid};
        clusterElegido = a.dx + "|" + a.banda;   // se queda marcado en ámbar al volver, como en el PC
        if (CatMovil.abierta() && a.hz > 0) {   // 0.35: con la emisora conectada, se va a la frecuencia del aviso
            long hz = (long) a.hz;
            String mo = a.modo == null ? "" : a.modo.toUpperCase(Locale.ROOT);
            boolean seManda = mo.equals("CW") || mo.equals("AM") || mo.equals("FM") || mo.equals("USB") || mo.equals("LSB");
            String modoCat = mo.equals("SSB") ? (hz < 10_000_000 ? "LSB" : "USB") : seManda ? mo : null;      // 0.52, como el PC: la fonía, en LSB por debajo de 10 MHz y en USB por encima
            catOrden(() -> CatMovil.irA(hz, modoCat));
        }
        if (onAir) enviarOnAir();
        mostrar("CONTACTO");
    }

    // ------------------------------------------------------------------ EN EL AIRE: Propagación (como Utilidades → Propagación del PC)

    private Propaga.Mqtt mqtt;
    private final List<Propaga.Senal> senales = java.util.Collections.synchronizedList(new ArrayList<>());
    private final java.util.Set<String> vistasPsk = java.util.Collections.synchronizedSet(new java.util.LinkedHashSet<>());
    private volatile int recibidasPsk = 0;
    private volatile String estadoPsk = "";
    private String bandaProp = null;
    private LinearLayout tablaProp;
    private MapaMundo mapaProp;
    private TextView lPsk, lClu, lPrev;
    private Thread hiloPrevision;

    /** {número DXCC, entidad} del país del operador (por su indicativo), o null. */
    private Object[] miPais() {
        String op = operador();
        String[] p = op.isEmpty() ? null : Paises.de(this, op, "20m");
        if (p == null) return null;
        try { return new Object[]{Propaga.numeroDxcc(getAssets().open("dxcc_adif.txt"), p[1]), p[1]}; } catch (Exception e) { return null; }
    }

    private void arrancarPsk() {
        if (mqtt != null) return;
        Object[] mp = miPais();
        if (mp == null || (Integer) mp[0] == 0) { estadoPsk = "pon tu indicativo en Más → Mi indicativo"; return; }
        int pais = (Integer) mp[0];
        String id = "Bitacora26-" + operador().replaceAll("[^A-Z0-9]", "") + "-" + Integer.toHexString(new java.util.Random().nextInt(0x10000));
        List<String> temas = java.util.Arrays.asList("pskr/filter/v2/+/+/+/+/+/+/" + pais + "/+", "pskr/filter/v2/+/+/+/+/+/+/+/" + pais);
        mqtt = new Propaga.Mqtt("mqtt.pskreporter.info", 1883, 1884, id, temas, (tema, json) -> {
            String sq = Propaga.campo(json, "sq");
            if (!sq.isEmpty() && !vistasPsk.add(sq)) return;   // repetida (si encaja en los dos temas)
            if (vistasPsk.size() > 100_000) synchronized (vistasPsk) { java.util.Iterator<String> it = vistasPsk.iterator(); for (int i = 0; i < 30_000 && it.hasNext(); i++) { it.next(); it.remove(); } }
            Propaga.Senal s = Propaga.senalDe(tema, json, pais);
            if (s == null) return;
            synchronized (senales) {
                senales.add(s);
                recibidasPsk++;
                if (senales.size() > 80_000) senales.subList(0, 20_000).clear();
            }
        }, txt -> estadoPsk = txt);
        mqtt.start();
    }

    private void pararPsk() {
        if (mqtt != null) { mqtt.parar(); mqtt = null; }
    }

    private void pantallaPropagacion() {
        Object[] mp = miPais();
        String nomPais = mp == null ? "mi país" : Propaga.nombrePais((String) mp[1]);
        lPsk = texto("○ PSK Reporter", 12, GRIS, true);
        lClu = texto(" ", 12, GRIS, true);
        contenido.addView(lPsk, separado(12));
        contenido.addView(lClu, separado(2));

        contenido.addView(rotulo("SEÑALES"));
        contenido.addView(fichasN(new String[]{"Salen de " + nomPais, "Se oyen aquí"}, prefs.getInt("prVer", 0), 2, i -> { prefs.edit().putInt("prVer", i).apply(); mostrar("AIRE"); }));
        contenido.addView(rotulo("TIEMPO"));
        contenido.addView(fichasN(new String[]{"5 min", "15 min", "30 min", "1 hora"}, prefs.getInt("prTiempo", 1), 4, i -> { prefs.edit().putInt("prTiempo", i).apply(); mostrar("AIRE"); }));
        contenido.addView(rotulo("MODO"));
        contenido.addView(fichasN(new String[]{"Todos", "FT8", "FT4", "CW", "WSPR"}, prefs.getInt("prModo", 0), 5, i -> { prefs.edit().putInt("prModo", i).apply(); mostrar("AIRE"); }));
        Button muf = ficha("Mapa MUF (KC2G) ↗", false);
        muf.setOnClickListener(v -> { try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://prop.kc2g.com/"))); } catch (Exception ignored) { } });
        contenido.addView(muf, separado(10));

        mapaProp = new MapaMundo(this);
        LinearLayout.LayoutParams pmp = new LinearLayout.LayoutParams(-1, dp(190));
        pmp.topMargin = dp(12);
        contenido.addView(mapaProp, pmp);
        lPrev = texto(" ", 12, GRIS, false);
        lPrev.setPadding(0, dp(6), 0, 0);
        contenido.addView(lPrev);

        tablaProp = new LinearLayout(this);
        tablaProp.setOrientation(LinearLayout.VERTICAL);
        contenido.addView(tablaProp, separado(10));
        TextView ayuda = texto("Toca una banda para verla sola en el mapa. El número es cuántas señales hay.\n"
                + "Fonía: los anuncios en SSB del clúster y un cálculo con la fuerza de las señales de FT8 (si llegan fuertes, la voz también pasa). Es orientativo.", 11, GRIS, false);
        ayuda.setPadding(0, dp(8), 0, 0);
        contenido.addView(ayuda);
        TextView creditos = texto("Datos de PSK Reporter, de Philip Gladstone · previsión de N0NBH (hamqsl.com) · anuncios de los clústeres · mapa MUF de KC2G en su web.", 11, GRIS, false);
        creditos.setPadding(0, dp(6), 0, 0);
        contenido.addView(creditos);
        pintarPropagacion();
    }

    /** Botones para elegir uno, con el número que quieras por fila. */
    private LinearLayout fichasN(String[] opciones, int elegido, int porFila, java.util.function.IntConsumer alElegir) {
        LinearLayout todo = new LinearLayout(this);
        todo.setOrientation(LinearLayout.VERTICAL);
        LinearLayout fila = null;
        for (int i = 0; i < opciones.length; i++) {
            if (i % porFila == 0) {
                fila = new LinearLayout(this);
                fila.setOrientation(LinearLayout.HORIZONTAL);
                fila.setBaselineAligned(false);
                todo.addView(fila, separado(i == 0 ? 0 : 6));
            }
            Button b = ficha(opciones[i], i == elegido);
            b.setTextSize(13);
            b.setPadding(dp(2), 0, dp(2), 0);
            b.setMinWidth(0);
            int k = i;
            b.setOnClickListener(v -> alElegir.accept(k));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(44), 1);
            p.rightMargin = dp(6);
            fila.addView(b, p);
        }
        return todo;
    }

    private final Propaga.Ayuda ayudaProp = new Propaga.Ayuda() {
        @Override public double[] grid(String locator) { return Geo.grid(locator); }
        @Override public int km(double[] a, double[] b) { return Geo.km(a, b); }
        @Override public String pais(String indicativo, String banda) { String[] p = Paises.de(MainActivity.this, indicativo, banda); return p == null ? null : p[1]; }
    };

    private static int colorEstado(String txt) {
        if (txt.contains("Muy abierta") || txt.startsWith("Posible") || txt.startsWith("Buena") || txt.startsWith("Esporádica")) return Color.rgb(95, 211, 138);
        if (txt.contains("Abierta") || txt.startsWith("Regular")) return Color.rgb(255, 213, 79);
        if (txt.contains("Floja") || txt.startsWith("Difícil") || txt.startsWith("Mala")) return Color.rgb(255, 138, 101);
        if (txt.startsWith("Solo digitales")) return Color.rgb(127, 176, 255);
        return Color.rgb(122, 134, 152);
    }

    /** Cada 3 segundos, como el PC: la tabla por banda y el mapa. */
    private void pintarPropagacion() {
        if (tablaProp == null) return;
        long ahora = System.currentTimeMillis();
        int[] mins = {5, 15, 30, 60};
        String[] modos = {"TODOS", "FT8", "FT4", "CW", "WSPR"};
        int minutos = mins[Math.max(0, Math.min(3, prefs.getInt("prTiempo", 1)))];
        String modo = modos[Math.max(0, Math.min(4, prefs.getInt("prModo", 0)))];
        boolean salen = prefs.getInt("prVer", 0) == 0;
        double[] casa = miPosicion();
        Object[] mp = miPais();
        String miCont = mp == null ? "" : continente((String) mp[1]);

        // Anuncios de los clústeres (los que ya llegan a «En el aire»), oídos desde mi continente
        Map<String, Integer> ssb = new HashMap<>(), cw = new HashMap<>();
        List<ClusterDx.Aviso> avisos;
        synchronized (avisosInternet) { avisos = new ArrayList<>(avisosInternet); }
        int recientes = 0;
        for (ClusterDx.Aviso a : avisos) {
            if (a.ms < ahora - 30 * 60_000L) continue;
            recientes++;
            if (a.ms < ahora - minutos * 60_000L || a.banda == null) continue;
            String[] pa = Paises.de(this, a.avisa, a.banda);
            if (!miCont.isEmpty() && (pa == null || !miCont.equals(continente(pa[1])))) continue;
            String md = a.modo == null ? "" : a.modo.toUpperCase(Locale.ROOT);
            if (md.equals("SSB") || md.equals("LSB") || md.equals("USB")) ssb.put(a.banda, ssb.containsKey(a.banda) ? ssb.get(a.banda) + 1 : 1);
            else if (md.equals("CW") && (modo.equals("TODOS") || modo.equals("CW"))) cw.put(a.banda, cw.containsKey(a.banda) ? cw.get(a.banda) + 1 : 1);
        }
        if (lClu != null) {
            lClu.setText(recientes == 0 ? "○ Clúster: esperando anuncios (URE y DXFun)" : "● Clúster: " + recientes + " anuncios en los últimos 30 min");
            lClu.setTextColor(recientes == 0 ? GRIS : Color.rgb(95, 211, 138));
        }
        if (lPsk != null) {
            boolean ok = mqtt != null && mqtt.conectado;
            lPsk.setText((ok ? "● PSK Reporter: conectado · " + recibidasPsk + " señales recibidas" : "○ PSK Reporter: " + (estadoPsk.isEmpty() ? "conectando…" : estadoPsk)));
            lPsk.setTextColor(ok ? Color.rgb(95, 211, 138) : Color.rgb(255, 138, 101));
        }
        List<Propaga.Senal> copia;
        synchronized (senales) { copia = new ArrayList<>(senales); }
        List<Propaga.Fila> filas = Propaga.calcular(copia, ahora, minutos, salen, modo, casa, ssb, cw, Propaga.previsionCache, ayudaProp);

        tablaProp.removeAllViews();
        LinearLayout cab = new LinearLayout(this);
        cab.setOrientation(LinearLayout.HORIZONTAL);
        String[] titulos = {"Banda", "Digital", "CW", "Fonía (SSB)", "Previsión"};
        float[] pesos = {0.8f, 1.2f, 1.2f, 1.2f, 1.1f};
        for (int i = 0; i < titulos.length; i++) cab.addView(texto(titulos[i], 11, GRIS, true), new LinearLayout.LayoutParams(0, -2, pesos[i]));
        tablaProp.addView(cab);
        for (Propaga.Fila f : filas) {
            LinearLayout fila = new LinearLayout(this);
            fila.setOrientation(LinearLayout.VERTICAL);
            boolean el = f.banda.equals(bandaProp);
            fila.setBackground(fondo(el ? Color.rgb(58, 47, 18) : TARJETA, el ? NARANJA : BORDE, 8));
            fila.setPadding(dp(8), dp(6), dp(8), dp(6));
            LinearLayout l1 = new LinearLayout(this);
            l1.setOrientation(LinearLayout.HORIZONTAL);
            int k = java.util.Arrays.asList(Propaga.BANDAS).indexOf(f.banda);
            l1.addView(texto(f.banda, 13, k >= 0 ? Propaga.COLORES[k] : TEXTO, true), new LinearLayout.LayoutParams(0, -2, pesos[0]));
            String dig = f.estadoDigital + (f.digital > 0 ? " " + f.digital : ""), cwt = f.estadoCw + (f.cw > 0 ? " " + f.cw : "");
            for (String[] c : new String[][]{{dig, "1"}, {cwt, "2"}, {f.fonia, "3"}, {f.prevision, "4"}}) {
                TextView tv = texto(c[0], 12, colorEstado(c[0]), false);
                l1.addView(tv, new LinearLayout.LayoutParams(0, -2, pesos[Integer.parseInt(c[1])]));
            }
            fila.addView(l1);
            String extra = (f.notaFonia.isEmpty() ? "" : "Fonía: " + f.notaFonia) + (f.masLejos.equals("—") ? "" : (f.notaFonia.isEmpty() ? "" : " · ") + "Más lejos: " + f.masLejos);
            if (!extra.isEmpty()) fila.addView(texto(extra, 11, GRIS, false), separado(2));
            String b = f.banda;
            fila.setOnClickListener(v -> { bandaProp = b.equals(bandaProp) ? null : b; pintarPropagacion(); });
            tablaProp.addView(fila, separado(4));
        }

        // Mapa: líneas de las señales del tiempo elegido
        List<double[]> lineas = new ArrayList<>();
        List<Integer> colores = new ArrayList<>();
        for (int i = copia.size() - 1; i >= 0 && lineas.size() < 1500; i--) {
            Propaga.Senal s = copia.get(i);
            if (s.ms < ahora - minutos * 60_000L) break;
            if (!(salen ? s.salen : s.oyen)) continue;
            if (!modo.equals("TODOS") && !modo.equals(s.modo)) continue;
            if (bandaProp != null && !bandaProp.equals(s.banda)) continue;
            double[] a = Geo.grid(s.txLoc), b = Geo.grid(s.rxLoc);
            if (a == null || b == null) continue;
            int k = java.util.Arrays.asList(Propaga.BANDAS).indexOf(s.banda);
            lineas.add(new double[]{a[0], a[1], b[0], b[1]});
            colores.add(k >= 0 ? Propaga.COLORES[k] : Color.LTGRAY);
        }
        if (mapaProp != null) mapaProp.poner(casa, lineas, colores, bandaProp);
        if (lPrev != null) {
            if (casa == null) lPrev.setText("Pon tu locator en Más → Mi locator para ver las distancias y tu sitio en el mapa.");
            else {
                String r = Propaga.previsionResumen;
                lPrev.setText(r.isEmpty() ? "Previsión de N0NBH: cargando…" : "Previsión de N0NBH (" + (Propaga.esDeDia(casa) ? "de día" : "de noche") + "): " + r);
            }
        }
        if ((hiloPrevision == null || !hiloPrevision.isAlive()) && (Propaga.previsionCache == null || ahora - Propaga.previsionMs > 60 * 60_000L)) {
            boolean dia = Propaga.esDeDia(casa);
            hiloPrevision = new Thread(() -> Propaga.leerPrevision(dia, VERSION), "PrevisionN0NBH");
            hiloPrevision.setDaemon(true);
            hiloPrevision.start();
        }
    }

    private void pantallaRadioclub() {
        String est = radioclub.estado();
        if (!nube.conectada()) est = RadioclubMovil.SIN_CUENTA;
        if (!RadioclubMovil.LISTO.equals(est) || "INICIO".equals(rcVista)) contenido.addView(titulo("Radioclub"));
        // Al entrar, se mira solo si hay algo nuevo (como mucho una vez cada 2 minutos)
        // Al entrar, se mira solo si hay algo nuevo, como mucho una vez cada 2 minutos (nunca en bucle)
        if (nube.conectada() && !actualizandoRc && System.currentTimeMillis() - ultimoIntentoRc > 120_000) {
            ultimoIntentoRc = System.currentTimeMillis();
            ui.post(() -> actualizarRadioclub(false));
        }

        if (RadioclubMovil.SIN_CUENTA.equals(est)) {
            LinearLayout t = tarjeta();
            t.addView(texto("Conecta tu cuenta de Bitácora 26", 16, TEXTO, true));
            t.addView(texto("Con tu cuenta, el móvil ve el radioclub en el que eres socio.", 13, GRIS, false));
            t.setOnClickListener(v -> conectarCuenta());
            contenido.addView(t, separado(8));
            return;
        }
        barraRc = null; textoBarraRc = null;
        if (actualizandoRc && (!RadioclubMovil.LISTO.equals(est) || "INICIO".equals(rcVista))) tarjetaProgresoRc();
        if (!informeRc.isEmpty()) contenido.addView(texto(informeRc, 12, GRIS, false), separado(6));
        if (actualizandoRc && radioclub.ultimaVez() == 0) return;
        if (RadioclubMovil.QUITADO.equals(est)) {
            contenido.addView(texto("El radioclub te ha quitado de socio.", 14, GRIS, false), separado(8));
            return;
        }
        if (RadioclubMovil.SIN_RADIOCLUB.equals(est)) {
            contenido.addView(texto(avisoRc.isEmpty() ? "Tu radioclub todavía no te ha añadido como socio." : avisoRc, 14, GRIS, false), separado(8));
            botonActualizarRc();
            return;
        }
        if (RadioclubMovil.OTRO.equals(est)) {
            LinearLayout t = tarjeta();
            t.addView(texto(radioclub.nombre(), 16, TEXTO, true));
            t.addView(texto("Tu radioclub comparte sus datos con una carpeta de Google Drive, y Google no deja que el móvil la lea. Se hace desde el PC.", 13, GRIS, false));
            contenido.addView(t, separado(8));
            return;
        }

        // LISTO
        String vista = rcVista;
        if ("INICIO".equals(vista)) { inicioRadioclub(); return; }
        TextView volver = texto("‹ Radioclub", 15, AZUL, true);
        volver.setPadding(0, dp(4), 0, dp(4));
        volver.setOnClickListener(x -> { rcVista = "INICIO"; rcAct = null; buscaRc = ""; mostrar("RADIOCLUB"); });
        contenido.addView(volver);
        if ("DATOS".equals(vista)) { datosRadioclub(); return; }
        if ("SOCIOS".equals(vista)) { sociosRadioclub(); return; }
        if ("PERMISOS".equals(vista)) { permisosRadioclub(); return; }
        if ("CUOTAS".equals(vista)) { cuotasRadioclub(); return; }
        if ("REGISTRO".equals(vista)) { registroRadioclub(); return; }
        if ("DIPLOMAS".equals(vista)) { diplomasRadioclub(); return; }
        if ("CONEXION".equals(vista)) {
            contenido.addView(titulo("Cómo se conecta"));
            LinearLayout t = tarjeta();
            t.addView(texto("● Conectado con tu cuenta", 16, VERDE_RC, true));
            t.addView(texto("El móvil usa los mismos datos que los ordenadores de los socios. Vienen con tu cuenta de Bitácora 26: no tienes que poner nada.", 13, GRIS, false));
            t.addView(texto("De momento el móvil solo lee del radioclub: no cambia nada.", 13, GRIS, false));
            contenido.addView(t, separado(8));
            return;
        }
        contenido.addView(titulo("ACT".equals(vista) ? "Actividades del radioclub" : "LOG Radioclub"));
        if (actualizandoRc) tarjetaProgresoRc();

        if ("ACT".equals(vista) && rcAct == null) {
            List<RadioclubMovil.Actividad> acts = radioclub.actividades();
            Button nueva = boton("+ Nueva actividad", NARANJA, OSCURO);
            nueva.setTextSize(15);
            nueva.setOnClickListener(x -> nuevaActividadRc());
            contenido.addView(nueva, separado(6));
            if (acts.isEmpty()) contenido.addView(texto("El radioclub no tiene actividades todavía.", 14, GRIS, false), separado(10));
            for (int i = 0; i < acts.size(); i++) {
                RadioclubMovil.Actividad a = acts.get(i);
                LinearLayout t = tarjeta();
                t.addView(texto(a.nombre, 16, NARANJA, true));
                List<String> d = new ArrayList<>();
                d.add("PUNTOS".equalsIgnoreCase(a.tipo) ? "Puntos" : "Simple");
                if (!a.indrc.isEmpty()) d.add(a.indrc);
                if (!a.banda.isEmpty()) d.add(a.banda);
                if (!a.modo.isEmpty()) d.add(a.modo);
                d.add(a.contactos + (a.contactos == 1 ? " contacto" : " contactos"));
                t.addView(texto(String.join(" · ", d), 13, GRIS, false));
                t.setOnClickListener(x -> { rcAct = a.uuid; buscaRc = ""; mostrar("RADIOCLUB"); });
                contenido.addView(t, separado(i == 0 ? 10 : 6));
            }
            return;
        }

        if (rcAct != null) {
            LinearLayout t = tarjeta();
            t.addView(texto("← Todas las actividades", 14, AZUL, true));
            t.setOnClickListener(x -> { rcAct = null; mostrar("RADIOCLUB"); });
            contenido.addView(t, separado(4));
            contenido.addView(texto(radioclub.nombreActividad(rcAct) + ": " + radioclub.numContactos(rcAct) + " contactos", 16, TEXTO, true), separado(10));
            String actSel = rcAct;
            LinearLayout fb = new LinearLayout(this);
            fb.setOrientation(LinearLayout.HORIZONTAL);
            Button apuntar = boton("Apuntar en esta actividad", NARANJA, OSCURO);
            apuntar.setTextSize(13);
            apuntar.setOnClickListener(x -> {
                int num = db.numeralDeUuid(actSel);
                if (num <= 0) {
                    Toast.makeText(this, "Esta actividad aún no está en tu móvil: en el PC, en las actividades del radioclub, actívala para ti y sincroniza el móvil.", Toast.LENGTH_LONG).show();
                    return;
                }
                prefs.edit().putInt("actividad", num).apply();
                mostrar("CONTACTO");
            });
            fb.addView(apuntar, new LinearLayout.LayoutParams(0, dp(48), 1));
            contenido.addView(fb, separado(4));
            LinearLayout fb2 = new LinearLayout(this);
            fb2.setOrientation(LinearLayout.HORIZONTAL);
            Button dip = boton("Diplomas", NARANJA, OSCURO);
            dip.setTextSize(13);
            dip.setOnClickListener(x -> { rcVista = "DIPLOMAS"; dipAct = actSel; dipDiseno = null; dipEstado = ""; mostrar("RADIOCLUB"); });
            contenido.addView(dip, separado(6));
            Button rk = boton("Ranking", CAMPO, TEXTO), ex = boton("Exportar y compartir", CAMPO, TEXTO);
            rk.setTextSize(13); ex.setTextSize(13);
            rk.setOnClickListener(x -> rankingRc(actSel));
            ex.setOnClickListener(x -> exportarActividadRc(actSel));
            LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0, dp(46), 1);
            p1.rightMargin = dp(6);
            fb2.addView(rk, p1);
            fb2.addView(ex, new LinearLayout.LayoutParams(0, dp(46), 1));
            contenido.addView(fb2, separado(6));
        }
        LinearLayout fila = new LinearLayout(this);
        fila.setOrientation(LinearLayout.HORIZONTAL);
        fila.setBaselineAligned(false);
        EditText busca = campo("Buscar indicativo, operador, banda…", false, 15);
        busca.setText(buscaRc);
        fila.addView(busca, new LinearLayout.LayoutParams(0, -2, 1));
        Button bb = boton("Buscar", NARANJA, OSCURO);
        bb.setTextSize(14);
        LinearLayout.LayoutParams pb = new LinearLayout.LayoutParams(dp(96), dp(48));
        pb.leftMargin = dp(8);
        fila.addView(bb, pb);
        contenido.addView(fila, separado(10));
        Runnable buscar = () -> { buscaRc = busca.getText().toString().trim(); mostrar("RADIOCLUB"); };
        bb.setOnClickListener(v -> buscar.run());
        busca.setOnEditorActionListener((v, a, e) -> { buscar.run(); return true; });

        List<RadioclubMovil.Contacto> l = radioclub.contactos(buscaRc, rcAct, 300);
        if (l.isEmpty()) contenido.addView(texto(buscaRc.isEmpty() ? "No hay contactos todavía." : "No hay ninguno con ese texto.", 14, GRIS, false), separado(10));
        String horas = prefs.getBoolean("verLocal", false) ? "local" : "UTC";
        for (int i = 0; i < l.size(); i++) {
            RadioclubMovil.Contacto q = l.get(i);
            LinearLayout t = tarjeta();
            TextView ind = texto(q.ind, 16, NARANJA, true);
            ind.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            t.addView(ind);
            t.addView(texto(fechaParaVer(q.fecha, q.hora) + " " + horaParaVer(q.fecha, q.hora) + " " + horas + " · " + q.banda + " · " + q.modo
                    + (q.rsts.isEmpty() && q.rstr.isEmpty() ? "" : " · " + q.rsts + "/" + q.rstr), 13, TEXTO, false));
            List<String> d = new ArrayList<>();
            if (!q.op.isEmpty()) d.add("Operador " + q.op);
            if (!q.est.isEmpty() && !q.est.equalsIgnoreCase(q.op)) d.add("Estación " + q.est);
            if (rcAct == null && !q.act.isEmpty()) { String na = radioclub.nombreActividad(q.act); if (!na.isEmpty()) d.add(na); }
            String nq = q.nom + (q.nom.isEmpty() || q.qth.isEmpty() ? "" : ", ") + q.qth;
            if (!nq.isEmpty()) d.add(nq);
            if (!d.isEmpty()) t.addView(texto(String.join(" · ", d), 12, GRIS, false));
            contenido.addView(t, separado(i == 0 ? 6 : 6));
        }
        if (l.size() >= 300) contenido.addView(texto("Salen los 300 más nuevos: escribe algo para buscar.", 12, GRIS, false), separado(8));
    }

    private static final int VERDE_RC = Color.rgb(110, 210, 140);

    /** Inicio del radioclub (como la visual): tarjeta con nombre, indicativos, estado y logo; y las entradas. */
    private void inicioRadioclub() {
        java.util.SortedMap<String, String> d = radioclub.datosRc();
        LinearLayout t = tarjeta();
        t.setOrientation(LinearLayout.HORIZONTAL);
        t.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout izq = new LinearLayout(this);
        izq.setOrientation(LinearLayout.VERTICAL);
        izq.addView(texto(radioclub.nombre(), 18, TEXTO, true));
        List<String> inds = new ArrayList<>();
        if (!v(d, "RADIOCLUB_IND_HF").isEmpty()) inds.add(v(d, "RADIOCLUB_IND_HF"));
        if (!v(d, "RADIOCLUB_IND_CB").isEmpty()) inds.add(v(d, "RADIOCLUB_IND_CB"));
        if (!inds.isEmpty()) izq.addView(texto(String.join(" · ", inds), 14, NARANJA, true));
        long ult = radioclub.ultimaVez();
        String cuando = ult == 0 ? "" : new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date(ult));
        izq.addView(texto(actualizandoRc ? "● Conectado · actualizando…" : "● Conectado" + (cuando.isEmpty() ? "" : " · actualizado a las " + cuando), 13, VERDE_RC, false));
        izq.addView(texto("Tu papel: " + nombrePapel(radioclub.miPapel()), 13, GRIS, false));
        if (!avisoRc.isEmpty()) izq.addView(texto(avisoRc, 12, ROJO, false));
        t.addView(izq, new LinearLayout.LayoutParams(0, -2, 1));
        View logo = logoRadioclub(76);
        logo.setOnClickListener(x -> { rcVista = "DATOS"; mostrar("RADIOCLUB"); });
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(dp(76), dp(76));
        pl.leftMargin = dp(10);
        t.addView(logo, pl);
        contenido.addView(t, separado(8));
        // Radioclubs sin servidor: el papel (Admin, Super Admin) sale de la llave personal, que sale de la contraseña de la cuenta
        if (radioclub.porCarpeta() && !radioclub.tienePersonal()) {
            LinearLayout av = tarjeta();
            av.addView(texto("Tu papel también desde el móvil", 15, TEXTO, true));
            av.addView(texto("Si en el radioclub eres Admin o Super Admin, escribe una vez la contraseña de tu cuenta de Bitácora 26 "
                    + "(la misma que en tus PC). Así el móvil tiene tu mismo papel. La contraseña no se guarda.", 13, GRIS, false));
            Button bc = boton("Escribir mi contraseña", CAMPO, NARANJA);
            bc.setTextSize(14);
            bc.setBackground(fondo(CAMPO, NARANJA, 10));
            bc.setOnClickListener(x -> pedirContrasenaRc());
            av.addView(bc, separado(8));
            contenido.addView(av, separado(8));
        }

        int nq = radioclub.numContactos(null), na = radioclub.numActividades();
        entradaRc("LOG Radioclub", "Los contactos de todos los socios · " + nq, "LOG");
        entradaRc("Actividades del radioclub", na + (na == 1 ? " actividad" : " actividades") + " · sus contactos", "ACT");
        int ns = radioclub.socios(null).size();
        entradaRc("Socios", ns + (ns == 1 ? " socio" : " socios") + " · ficha, alta y baja", "SOCIOS");
        int anioHoy = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR);
        entradaRc("Cuotas", radioclub.cuotas(anioHoy).size() + " de " + ns + " pagadas en " + anioHoy, "CUOTAS");
        entradaRc("Permisos", "Papel de cada socio y qué puede hacer cada papel", "PERMISOS");
        LinearLayout fila = new LinearLayout(this);
        fila.setOrientation(LinearLayout.HORIZONTAL);
        fila.setBaselineAligned(false);
        fila.addView(cajaRc("Datos y logo", "Del radioclub", "DATOS"), new LinearLayout.LayoutParams(0, -1, 1));
        View reg = cajaRc("Registro", "Cambios y deshacer", "REGISTRO");
        LinearLayout.LayoutParams pr = new LinearLayout.LayoutParams(0, -1, 1);
        pr.leftMargin = dp(8);
        fila.addView(reg, pr);
        contenido.addView(fila, separado(8));
        botonActualizarRc();
        Button con = boton("Cómo se conecta el móvil al radioclub", CAMPO, TEXTO);
        con.setTextSize(14);
        con.setOnClickListener(x -> { rcVista = "CONEXION"; mostrar("RADIOCLUB"); });
        contenido.addView(con, separado(8));
    }

    private void entradaRc(String nombre, String detalle, String destino) {
        contenido.addView(cajaRc(nombre, detalle, destino), separado(8));
    }

    /** Una entrada del inicio del radioclub. Sin destino = todavía no está (se ve más apagada). */
    private LinearLayout cajaRc(String nombre, String detalle, String destino) {
        LinearLayout t = tarjeta();
        t.addView(texto(nombre, 15, destino == null ? GRIS : TEXTO, true));
        t.addView(texto(detalle, 12, GRIS, false));
        if (destino == null) t.setAlpha(0.55f);
        else t.setOnClickListener(x -> { rcVista = destino; rcAct = null; buscaRc = ""; mostrar("RADIOCLUB"); });
        return t;
    }

    /** El logo del radioclub en un círculo (o sus iniciales si no tiene logo). */
    private View logoRadioclub(int tam) {
        android.graphics.Bitmap b = radioclub.logo();
        if (b != null) {
            // El logo entero, sin estirarlo ni recortarlo: se centra en un cuadrado del lado mayor (lo que sobra, transparente)
            // y luego va en el círculo. Un logo redondo u ovalado cabe entero dentro del círculo.
            int lado = Math.max(b.getWidth(), b.getHeight());
            if (b.getWidth() != b.getHeight()) {
                android.graphics.Bitmap cuadrado = android.graphics.Bitmap.createBitmap(lado, lado, android.graphics.Bitmap.Config.ARGB_8888);
                new android.graphics.Canvas(cuadrado).drawBitmap(b, (lado - b.getWidth()) / 2f, (lado - b.getHeight()) / 2f, new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
                b = cuadrado;
            }
            ImageView iv = new ImageView(this);
            androidx.core.graphics.drawable.RoundedBitmapDrawable r = androidx.core.graphics.drawable.RoundedBitmapDrawableFactory.create(getResources(), b);
            r.setCircular(true);
            iv.setImageDrawable(r);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);

            iv.setContentDescription("Logo del radioclub");
            return iv;
        }
        StringBuilder ini = new StringBuilder();
        for (String w : radioclub.nombre().split("\\s+")) if (!w.isEmpty() && ini.length() < 4) ini.append(Character.isDigit(w.charAt(0)) ? w : w.substring(0, 1));
        TextView tv = texto(ini.toString(), 18, OSCURO, true);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(fondo(NARANJA, NARANJA, tam / 2));
        tv.setContentDescription("Logo del radioclub");
        return tv;
    }

    /** Datos y logo del radioclub (de momento, solo para ver). */
    private void datosRadioclub() {
        contenido.addView(titulo("Datos del radioclub"));
        boolean puedo = radioclub.tengoPermiso("DATOS");
        View logo = logoRadioclub(120);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(dp(120), dp(120));
        pl.gravity = Gravity.CENTER_HORIZONTAL;
        pl.topMargin = dp(8);
        contenido.addView(logo, pl);
        if (puedo) {
            logo.setOnClickListener(x -> {
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.setType("image/*");
                startActivityForResult(Intent.createChooser(i, "Elige el logo del radioclub"), PEDIR_LOGO);
            });
            TextView ayuda = texto("Logo del radioclub · toca para cambiarlo", 12, GRIS, false);
            ayuda.setGravity(Gravity.CENTER);
            contenido.addView(ayuda, separado(4));
            if (radioclub.logo() != null) {
                TextView quitar = texto("Quitar el logo", 13, AZUL, true);
                quitar.setGravity(Gravity.CENTER);
                quitar.setOnClickListener(x -> new AlertDialog.Builder(this).setTitle("Quitar el logo")
                        .setMessage("¿Quitar el logo del radioclub, para todos?")
                        .setPositiveButton("Quitar", (d, w) -> escribirRc("LOGO", "LOGO", new java.util.TreeMap<>(), true, "Logo quitado"))
                        .setNegativeButton("Cancelar", null).show());
                contenido.addView(quitar, separado(4));
            }
        }
        java.util.SortedMap<String, String> d = radioclub.datosRc();
        String[][] campos = {{"RADIOCLUB_NOMBRE", "Nombre"}, {"RADIOCLUB_IND_HF", "Indicativo HF"}, {"RADIOCLUB_IND_CB", "Indicativo CB"},
                {"RADIOCLUB_IND_ESP", "Indicativos especiales"}, {"RADIOCLUB_QTH", "QTH"}, {"RADIOCLUB_GRID", "Locator"}, {"RADIOCLUB_WEB", "Web"}};
        LinearLayout t = tarjeta();
        EditText[] e = new EditText[campos.length];
        for (int i = 0; i < campos.length; i++) {
            t.addView(texto(campos[i][1], 12, GRIS, false));
            String val = v(d, campos[i][0]);
            if (puedo) {
                e[i] = campo("", false, 16);
                if (campos[i][0].equals("RADIOCLUB_WEB")) e[i].setFilters(new InputFilter[0]);   // la web, tal cual (sin mayúsculas)
                e[i].setText(val);
                t.addView(e[i], separado(2));
            } else {
                t.addView(texto(val.isEmpty() ? "—" : val, 16, TEXTO, true));
            }
        }
        contenido.addView(t, separado(12));
        if (!puedo) {
            contenido.addView(texto("Solo para ver: cambiar los datos y el logo pide el permiso «Datos».", 12, GRIS, false), separado(8));
            return;
        }
        Button g = boton("Guardar", NARANJA, OSCURO);
        g.setOnClickListener(x -> {
            // Se mandan TODOS los datos del radioclub (también los que no salen aquí, como las carpetas de diplomas), igual que el PC
            java.util.SortedMap<String, String> m = new java.util.TreeMap<>(radioclub.datosRc());
            for (int i = 0; i < campos.length; i++) {
                String val = e[i].getText().toString().trim();
                m.put(campos[i][0], campos[i][0].equals("RADIOCLUB_WEB") ? val : val.toUpperCase(Locale.ROOT));
            }
            if (m.get("RADIOCLUB_NOMBRE").isEmpty()) { Toast.makeText(this, "El nombre del radioclub no puede quedar vacío", Toast.LENGTH_LONG).show(); return; }
            escribirRc("RC", "RC", m, false, "Datos del radioclub guardados");
        });
        contenido.addView(g, separado(10));
    }

    /** El logo elegido: se reduce a 300 píxeles como mucho (lo que admiten los PC) y va en PNG, como el del PC. */
    private void logoElegido(Uri uri) {
        new Thread(() -> {
            String r;
            try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                Bitmap b = android.graphics.BitmapFactory.decodeStream(in);
                if (b == null) throw new Exception("no es una imagen");
                int max = Math.max(b.getWidth(), b.getHeight());
                if (max > 300) b = Bitmap.createScaledBitmap(b, Math.max(1, b.getWidth() * 300 / max), Math.max(1, b.getHeight() * 300 / max), true);
                java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
                b.compress(Bitmap.CompressFormat.PNG, 100, o);
                java.util.SortedMap<String, String> m = new java.util.TreeMap<>();
                m.put("png", android.util.Base64.encodeToString(o.toByteArray(), android.util.Base64.URL_SAFE | android.util.Base64.NO_PADDING | android.util.Base64.NO_WRAP));
                r = radioclub.escribir("LOGO", "LOGO", m, false);
            } catch (Exception ex) {
                r = ex.getMessage() == null ? "no se ha podido leer la imagen" : ex.getMessage();
            }
            String fin = r;
            ui.post(() -> {
                Toast.makeText(this, fin.isEmpty() ? "Logo cambiado. Los PC del radioclub lo verán en su próxima sincronización." : "No se ha podido: " + fin, Toast.LENGTH_LONG).show();
                if ("RADIOCLUB".equals(pantalla)) mostrar("RADIOCLUB");
            });
        }, "Logo").start();
    }

    private static String nombrePapel(String p) {
        return "SUPER".equals(p) ? "Super Admin" : "ADMIN".equals(p) ? "Admin" : "Socio";
    }

    private static final String[][] PERMISOS_RC = {{"SOCIOS", "Socios"}, {"CUOTAS", "Cuotas"}, {"DATOS", "Datos y logo"}, {"ACTIVIDADES", "Actividades"},
            {"CONTACTOS", "Contactos de otros"}, {"LISTACB", "Lista BANDA CIUDADANA"}, {"INVITAR", "Invitar"}, {"ADMINS", "Poner y quitar Admins"},
            {"EXPULSAR", "Expulsar"}, {"CLAVETEMP", "Contraseña temporal"}, {"REGISTRO", "Registro"}};

    /** Socios del radioclub: lista, ficha, alta y baja (según tu papel). */
    private void sociosRadioclub() {
        contenido.addView(titulo("Socios"));
        boolean puedo = radioclub.tengoPermiso("SOCIOS");
        if (puedo) {
            Button alta = boton("+ Alta de socio", NARANJA, OSCURO);
            alta.setTextSize(15);
            alta.setOnClickListener(x -> fichaSocio(null));
            contenido.addView(alta, separado(6));
        } else {
            contenido.addView(texto("Solo para ver: dar de alta, cambiar o dar de baja socios pide el permiso «Socios».", 12, GRIS, false), separado(6));
        }
        LinearLayout fila = new LinearLayout(this);
        fila.setOrientation(LinearLayout.HORIZONTAL);
        EditText busca = campo("Buscar indicativo o nombre", false, 15);
        busca.setText(buscaRc);
        fila.addView(busca, new LinearLayout.LayoutParams(0, -2, 1));
        Button bb = boton("Buscar", NARANJA, OSCURO);
        bb.setTextSize(14);
        LinearLayout.LayoutParams pb = new LinearLayout.LayoutParams(dp(96), dp(48));
        pb.leftMargin = dp(8);
        fila.addView(bb, pb);
        contenido.addView(fila, separado(10));
        Runnable buscar = () -> { buscaRc = busca.getText().toString().trim(); mostrar("RADIOCLUB"); };
        bb.setOnClickListener(x -> buscar.run());
        busca.setOnEditorActionListener((w, a, e) -> { buscar.run(); return true; });
        List<RadioclubMovil.Socio> l = radioclub.socios(buscaRc);
        if (l.isEmpty()) contenido.addView(texto(buscaRc.isEmpty() ? "No hay socios todavía." : "No hay ninguno con ese texto.", 14, GRIS, false), separado(10));
        for (RadioclubMovil.Socio so : l) {
            LinearLayout t = tarjeta();
            String inds = so.hf + (so.hf.isEmpty() || so.cb.isEmpty() ? "" : " · ") + so.cb;
            t.addView(texto((so.num.isEmpty() ? "" : "Nº " + so.num + "  ") + inds, 16, NARANJA, true));
            String nq = so.nom + (so.nom.isEmpty() || so.qth.isEmpty() ? "" : ", ") + so.qth;
            if (!nq.isEmpty()) t.addView(texto(nq, 13, TEXTO, false));
            t.addView(texto(nombrePapel(radioclub.papelDe(so.cuenta())) + (so.haEntrado ? "" : " · aún no ha entrado en la aplicación"), 12, GRIS, false));
            t.setOnClickListener(x -> fichaSocio(so));
            contenido.addView(t, separado(6));
        }
    }

    /** Ficha de un socio (null = alta de uno nuevo). Con permiso «Socios» se puede cambiar y dar de baja. */
    private void fichaSocio(RadioclubMovil.Socio so) {
        boolean puedo = radioclub.tengoPermiso("SOCIOS");
        LinearLayout f = new LinearLayout(this);
        f.setOrientation(LinearLayout.VERTICAL);
        f.setPadding(dp(18), dp(8), dp(18), 0);
        String[][] campos = {{"Número de socio", so == null ? String.valueOf(radioclub.siguienteNumero()) : so.num, "n"},
                {"Indicativo HF", so == null ? "" : so.hf, ""}, {"Indicativo CB", so == null ? "" : so.cb, ""},
                {"Nombre", so == null ? "" : so.nom, ""}, {"QTH", so == null ? "" : so.qth, ""}};
        EditText[] e = new EditText[campos.length];
        for (int i = 0; i < campos.length; i++) {
            f.addView(texto(campos[i][0], 12, GRIS, false));
            e[i] = campo("", "n".equals(campos[i][2]), 16);
            e[i].setText(campos[i][1]);
            e[i].setEnabled(puedo);
            f.addView(e[i], separado(2));
        }
        if (so != null) f.addView(texto(so.haEntrado ? "Ya ha entrado en la aplicación." : "Aún no ha entrado en la aplicación.", 12, GRIS, false), separado(8));
        if (so != null) {
            boolean exp = radioclub.expulsado(so);
            if (exp) f.addView(texto("EXPULSADO: nadie acepta sus cambios.", 13, ROJO, true), separado(4));
            if (radioclub.tengoPermiso("EXPULSAR") && so.haEntrado) {
                TextView te = texto(exp ? "Readmitir" : "Expulsar…", 15, exp ? AZUL : ROJO, true);
                te.setPadding(0, dp(10), 0, dp(4));
                te.setOnClickListener(x -> expulsarSocio(so, !exp));
                f.addView(te);
            }
            if (radioclub.tengoPermiso("CLAVETEMP") && !so.ind().isEmpty()) {
                TextView tc = texto("Contraseña temporal…", 15, AZUL, true);
                tc.setPadding(0, dp(10), 0, dp(4));
                tc.setOnClickListener(x -> claveTemporal(so));
                f.addView(tc);
            }
        }
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(so == null ? "Alta de socio" : "Ficha del socio").setView(f);
        if (!puedo) {
            b.setPositiveButton("Cerrar", null).show();
            return;
        }
        b.setPositiveButton("Guardar", (dlg, w) -> {
            java.util.SortedMap<String, String> m = new java.util.TreeMap<>();
            m.put("num", e[0].getText().toString().replaceAll("[^0-9]", ""));
            m.put("hf", e[1].getText().toString().trim().toUpperCase(Locale.ROOT));
            m.put("cb", e[2].getText().toString().trim().toUpperCase(Locale.ROOT));
            m.put("nom", e[3].getText().toString().trim().toUpperCase(Locale.ROOT));
            m.put("qth", e[4].getText().toString().trim().toUpperCase(Locale.ROOT));
            if (so != null && !so.cta.isEmpty()) m.put("cta", so.cta);
            if (m.get("hf").isEmpty() && m.get("cb").isEmpty()) { Toast.makeText(this, "Pon el indicativo HF o el de CB", Toast.LENGTH_LONG).show(); return; }
            escribirRc("SOCIO", so == null ? java.util.UUID.randomUUID().toString() : so.uuid, m, false, so == null ? "Socio dado de alta" : "Ficha guardada");
        });
        b.setNegativeButton("Cancelar", null);
        if (so != null) b.setNeutralButton("Dar de baja", (dlg, w) -> new AlertDialog.Builder(this)
                .setTitle("Dar de baja")
                .setMessage("¿Dar de baja a " + (so.ind().isEmpty() ? "este socio" : so.ind()) + "?\n\nSe quita de la lista de socios del radioclub, con sus cuotas, para todos.")
                .setPositiveButton("Dar de baja", (d2, w2) -> {
                    java.util.SortedMap<String, String> m = new java.util.TreeMap<>();
                    m.put("num", so.num); m.put("hf", so.hf); m.put("cb", so.cb); m.put("nom", so.nom); m.put("qth", so.qth);
                    if (!so.cta.isEmpty()) m.put("cta", so.cta);
                    escribirRc("SOCIO", so.uuid, m, true, "Socio dado de baja");
                })
                .setNegativeButton("Cancelar", null).show());
        b.show();
    }

    private void expulsarSocio(RadioclubMovil.Socio so, boolean expulsar) {
        Runnable hacer = () -> {
            Toast.makeText(this, expulsar ? "Expulsando…" : "Readmitiendo…", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                String r = radioclub.expulsar(so, expulsar);
                ui.post(() -> {
                    Toast.makeText(this, r.isEmpty() ? (expulsar ? so.ind() + " expulsado" : so.ind() + " readmitido") + ". Los PC del radioclub lo verán en su próxima sincronización."
                            : "No se ha podido: " + r, Toast.LENGTH_LONG).show();
                    if ("RADIOCLUB".equals(pantalla)) mostrar("RADIOCLUB");
                });
            }, "Expulsar").start();
        };
        if (!expulsar) { hacer.run(); return; }
        new AlertDialog.Builder(this).setTitle("Expulsar")
                .setMessage("¿Expulsar a " + so.ind() + " (" + radioclub.aparatosDe(so).size() + " aparatos)?\n\nDesde ahora nadie aceptará sus cambios. Lo que ya hizo se queda.\n"
                        + "Si lo hacéis por seguridad, cambiad también la contraseña del FTP y pasad una clave nueva.")
                .setPositiveButton("Expulsar", (d, w) -> hacer.run())
                .setNegativeButton("Cancelar", null).show();
    }

    private void claveTemporal(RadioclubMovil.Socio so) {
        new AlertDialog.Builder(this).setTitle("Contraseña temporal")
                .setMessage("¿Poner una contraseña temporal a " + so.ind() + "? Es para cuando ha olvidado la suya: al entrar con ella tendrá que poner una nueva. Solo vale una vez.")
                .setPositiveButton("Poner", (d, w) -> new Thread(() -> {
                    String t, err = null;
                    try { t = radioclub.claveTemporal(so.ind()); } catch (Exception e) { t = null; err = e.getMessage(); }
                    String clave = t, error = err;
                    ui.post(() -> {
                        if (clave == null) { Toast.makeText(this, "No se ha podido: " + error, Toast.LENGTH_LONG).show(); return; }
                        TextView tv = texto(clave, 26, NARANJA, true);
                        tv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
                        tv.setTextIsSelectable(true);
                        tv.setGravity(Gravity.CENTER);
                        tv.setPadding(dp(16), dp(16), dp(16), dp(8));
                        new AlertDialog.Builder(this).setTitle("Contraseña temporal de " + so.ind()).setView(tv)
                                .setMessage("Dásela a " + so.ind() + ". Le llegará a su ordenador al sincronizar.")
                                .setPositiveButton("Compartir", (d2, w2) -> {
                                    Intent i = new Intent(Intent.ACTION_SEND);
                                    i.setType("text/plain");
                                    i.putExtra(Intent.EXTRA_TEXT, "Contraseña temporal de Bitácora 26 para " + so.ind() + ": " + clave + "\nAl entrar tendrás que poner una nueva. Solo vale una vez.");
                                    startActivity(Intent.createChooser(i, "Compartir"));
                                })
                                .setNegativeButton("Cerrar", null).show();
                    });
                }, "ClaveTemp").start())
                .setNegativeButton("Cancelar", null).show();
    }

    /** Escribe un cambio en el radioclub en un hilo aparte y avisa de cómo ha ido. */
    private void escribirRc(String tipo, String clave, java.util.SortedMap<String, String> datos, boolean borrar, String hecho) {
        Toast.makeText(this, "Guardando en el radioclub…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String r = radioclub.escribir(tipo, clave, datos, borrar);
            ui.post(() -> {
                Toast.makeText(this, r.isEmpty() ? hecho + ". Los PC del radioclub lo verán en su próxima sincronización." : "No se ha podido guardar: " + r, Toast.LENGTH_LONG).show();
                if ("RADIOCLUB".equals(pantalla)) mostrar("RADIOCLUB");
            });
        }, "EscribirRc").start();
    }

    /** Nueva actividad del radioclub (Simple o Puntos). La tabla de puntos se pone en el PC. */
    private void nuevaActividadRc() {
        LinearLayout f = new LinearLayout(this);
        f.setOrientation(LinearLayout.VERTICAL);
        f.setPadding(dp(18), dp(8), dp(18), 0);
        f.addView(texto("Nombre", 12, GRIS, false));
        EditText nom = campo("", false, 16);
        f.addView(nom, separado(2));
        android.widget.RadioGroup tipo = new android.widget.RadioGroup(this);
        android.widget.RadioButton rs = new android.widget.RadioButton(this), rp = new android.widget.RadioButton(this);
        rs.setText("Simple"); rp.setText("Por puntos (la tabla de puntos, en el PC)");
        rs.setTextColor(TEXTO); rp.setTextColor(TEXTO);
        tipo.addView(rs); tipo.addView(rp);
        rs.setChecked(true);
        f.addView(tipo, separado(8));
        f.addView(texto("Banda (vacío = todas)", 12, GRIS, false));
        EditText banda = campo("", false, 16);
        f.addView(banda, separado(2));
        f.addView(texto("Modo (vacío = todos)", 12, GRIS, false));
        EditText modo = campo("", false, 16);
        f.addView(modo, separado(2));
        java.util.SortedMap<String, String> d = radioclub.datosRc();
        List<String> inds = new ArrayList<>();
        for (String k : new String[]{"RADIOCLUB_IND_HF", "RADIOCLUB_IND_CB"}) if (!v(d, k).isEmpty()) inds.add(v(d, k));
        for (String x : v(d, "RADIOCLUB_IND_ESP").split("[,;\\s]+")) if (!x.trim().isEmpty()) inds.add(x.trim());
        inds.add(0, "(sin indicativo del radioclub)");
        f.addView(texto("Indicativo del radioclub", 12, GRIS, false));
        android.widget.Spinner ind = new android.widget.Spinner(this);
        ind.setAdapter(new android.widget.ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, inds));
        f.addView(ind, separado(2));
        new AlertDialog.Builder(this).setTitle("Nueva actividad del radioclub").setView(f)
                .setPositiveButton("Crear", (dl, w) -> {
                    String n = nom.getText().toString().trim();
                    if (n.isEmpty()) { Toast.makeText(this, "Pon el nombre de la actividad", Toast.LENGTH_LONG).show(); return; }
                    String ir = ind.getSelectedItemPosition() == 0 ? "" : String.valueOf(ind.getSelectedItem());
                    String creador = operador();
                    new Thread(() -> {
                        String r = radioclub.crearActividad(n, rp.isChecked(), banda.getText().toString().trim().toUpperCase(Locale.ROOT),
                                modo.getText().toString().trim().toUpperCase(Locale.ROOT), ir, creador);
                        ui.post(() -> {
                            Toast.makeText(this, r.isEmpty() ? "Actividad creada. Los PC del radioclub la verán en su próxima sincronización (allí le ponen su número)." : "No se ha podido: " + r, Toast.LENGTH_LONG).show();
                            if ("RADIOCLUB".equals(pantalla)) mostrar("RADIOCLUB");
                        });
                    }, "NuevaAct").start();
                })
                .setNegativeButton("Cancelar", null).show();
    }

    private void rankingRc(String actUuid) {
        List<String[]> l = radioclub.ranking(actUuid);
        java.util.SortedMap<String, String> a = radioclub.datosActividad(actUuid);
        boolean puntos = "PUNTOS".equalsIgnoreCase(v(a, "tipo"));
        StringBuilder sb = new StringBuilder();
        int pos = 0;
        for (String[] x : l) {
            pos++;
            sb.append(pos).append(". ").append(x[0]).append(" · ").append(x[1]).append(" contactos");
            if (puntos) sb.append(" · ").append(x[2]).append(" puntos");
            sb.append('\n');
            if (pos >= 200) break;
        }
        TextView tv = texto(l.isEmpty() ? "Todavía no hay contactos en esta actividad." : sb.toString(), 14, TEXTO, false);
        tv.setPadding(dp(18), dp(8), dp(18), dp(8));
        tv.setTextIsSelectable(true);
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        String texto = radioclub.nombreActividad(actUuid) + " · Ranking\n\n" + sb;
        new AlertDialog.Builder(this).setTitle("Ranking · " + radioclub.nombreActividad(actUuid)).setView(sv)
                .setPositiveButton("Compartir", (d, w) -> {
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType("text/plain");
                    i.putExtra(Intent.EXTRA_TEXT, texto);
                    startActivity(Intent.createChooser(i, "Compartir el ranking"));
                })
                .setNegativeButton("Cerrar", null).show();
    }

    /** Los contactos de una actividad del radioclub en un archivo ADI, para mandarlo por WhatsApp, correo… */
    private void exportarActividadRc(String actUuid) {
        List<Db.Qso> qs = new ArrayList<>();
        for (RadioclubMovil.Contacto c : radioclub.contactos(null, actUuid, 100000)) {
            Db.Qso q = new Db.Qso();
            q.uuid = c.uuid; q.indicativo = c.ind; q.fecha = c.fecha; q.hora = c.hora; q.banda = c.banda; q.modo = c.modo;
            q.rstS = c.rsts; q.rstR = c.rstr; q.nombre = c.nom; q.qth = c.qth; q.grid = ""; q.comentario = c.com;
            q.operador = c.op; q.actividad = radioclub.nombreActividad(actUuid); q.freq = c.freq;
            qs.add(q);
        }
        if (qs.isEmpty()) { Toast.makeText(this, "Esta actividad no tiene contactos", Toast.LENGTH_SHORT).show(); return; }
        String nombre = radioclub.nombreActividad(actUuid).replaceAll("[^A-Za-z0-9 _-]", "").trim();
        elegirYExportar(qs, new ExportarMovil.Que(radioclub.nombreActividad(actUuid), nombre.isEmpty() ? "actividad" : nombre,
                radioclub.nombre() + " · " + radioclub.nombreActividad(actUuid), "Compartir la actividad", false, false));
    }

    // ------------------------------------------------------------------ diplomas del radioclub (solo generar)

    private String dipAct = null, dipEstado = "", dipEnlace = null;
    private DiplomaMovil dipDiseno = null;
    private volatile boolean dipTrabajando = false;
    private static boolean pdfboxListo = false;

    private File carpetaDiplomas(String actUuid) {
        File d = new File(getFilesDir(), "diplomas/" + RadioclubMovil.subcarpetaWeb(radioclub.nombreActividad(actUuid)));
        d.mkdirs();
        return d;
    }

    /** Diplomas de una actividad del radioclub: con el diseño que sube el PC, generar los PDF, compartirlos y el enlace del buscador. */
    private void diplomasRadioclub() {
        String act = dipAct;
        contenido.addView(titulo("Diplomas"));
        contenido.addView(texto(radioclub.nombreActividad(act), 16, NARANJA, true), separado(2));
        if (!radioclub.diplomasEnFtp()) {
            contenido.addView(texto("Este radioclub guarda los diplomas solo en Google Drive, y el móvil no puede usar Drive: los diplomas se hacen desde el PC.", 14, GRIS, false), separado(10));
            return;
        }
        contenido.addView(texto("En el móvil los diplomas no se editan: se generan con el diseño que el PC sube al radioclub.", 12, GRIS, false), separado(4));
        if (dipDiseno == null && dipEstado.isEmpty() && !dipTrabajando) cargarDisenoDiploma(act);
        LinearLayout t = tarjeta();
        if (dipDiseno != null) {
            t.addView(texto("✓ Diseño del PC", 15, VERDE_RC, true));
            t.addView(texto("Activación: " + dipDiseno.activacion, 13, GRIS, false));
        } else {
            t.addView(texto(dipTrabajando ? "Mirando el diseño del radioclub…" : dipEstado, 14, dipTrabajando ? GRIS : ROJO, false));
        }
        contenido.addView(t, separado(8));
        if (dipDiseno != null) {
            int n = radioclub.contactosParaDiploma(act, null).size();
            Button todos = boton("Generar los diplomas (" + n + (n == 1 ? " indicativo)" : " indicativos)"), NARANJA, OSCURO);
            todos.setEnabled(!dipTrabajando && n > 0);
            todos.setOnClickListener(x -> generarDiplomas(act, null));
            contenido.addView(todos, separado(8));
            Button uno = boton("Generar el de un indicativo", CAMPO, TEXTO);
            uno.setEnabled(!dipTrabajando);
            uno.setOnClickListener(x -> {
                EditText e = campo("Indicativo", false, 18);
                e.setPadding(dp(18), dp(10), dp(18), dp(10));
                new AlertDialog.Builder(this).setTitle("Diploma de un indicativo").setView(e)
                        .setPositiveButton("Generar", (d, w) -> {
                            String ind = e.getText().toString().trim().toUpperCase(Locale.ROOT);
                            if (radioclub.contactosParaDiploma(act, ind).isEmpty()) { Toast.makeText(this, ind + " no tiene contactos en esta actividad", Toast.LENGTH_LONG).show(); return; }
                            generarDiplomas(act, ind);
                        })
                        .setNegativeButton("Cancelar", null).show();
            });
            contenido.addView(uno, separado(6));
        }
        // Enlace del buscador de la web
        LinearLayout tb = tarjeta();
        tb.addView(texto("Buscador de diplomas de la web", 15, TEXTO, true));
        if (dipEnlace == null) {
            tb.addView(texto("Mirando…", 13, GRIS, false));
            buscarEnlaceDiplomas(act);
        } else if (dipEnlace.isEmpty() || dipEnlace.startsWith("!")) {
            tb.addView(texto(dipEnlace.isEmpty() ? "Esta actividad aún no tiene buscador: se crea en el PC (Generador de Buscador de Diplomas)." : dipEnlace.substring(1), 13, GRIS, false));
        } else {
            TextView en = texto(dipEnlace, 14, AZUL, false);
            en.setTextIsSelectable(true);
            tb.addView(en);
            LinearLayout fe = new LinearLayout(this);
            fe.setOrientation(LinearLayout.HORIZONTAL);
            Button copiar = boton("Copiar enlace", CAMPO, TEXTO), comp = boton("Compartir", CAMPO, TEXTO);
            copiar.setTextSize(13); comp.setTextSize(13);
            copiar.setOnClickListener(x -> {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(android.content.ClipData.newPlainText("Buscador de diplomas", dipEnlace));
                Toast.makeText(this, "Enlace copiado", Toast.LENGTH_SHORT).show();
            });
            comp.setOnClickListener(x -> {
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_TEXT, "Busca tu diploma de " + radioclub.nombreActividad(act) + ": " + dipEnlace);
                startActivity(Intent.createChooser(i, "Compartir el buscador"));
            });
            LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0, dp(44), 1);
            p1.rightMargin = dp(6);
            fe.addView(copiar, p1);
            fe.addView(comp, new LinearLayout.LayoutParams(0, dp(44), 1));
            tb.addView(fe, separado(6));
        }
        contenido.addView(tb, separado(10));
        // Los PDF ya generados en este móvil
        File[] pdfs = carpetaDiplomas(act).listFiles((d, nn) -> nn.toLowerCase(Locale.ROOT).endsWith(".pdf"));
        if (pdfs != null && pdfs.length > 0) {
            java.util.Arrays.sort(pdfs, (a, b) -> a.getName().compareTo(b.getName()));
            contenido.addView(texto("Diplomas generados en este móvil (" + pdfs.length + ")", 15, TEXTO, true), separado(12));
            for (File f : pdfs) {
                LinearLayout fila = tarjeta();
                fila.addView(texto(f.getName().replaceAll("\\.pdf$", ""), 14, NARANJA, true));
                fila.addView(texto("Toca para compartir (WhatsApp, correo…)", 12, GRIS, false));
                fila.setOnClickListener(x -> compartirPdf(f));
                contenido.addView(fila, separado(6));
            }
        }
    }

    private void cargarDisenoDiploma(String act) {
        dipTrabajando = true;
        new Thread(() -> {
            String estado = "";
            DiplomaMovil dis = null;
            try {
                String sub = "diseno_" + act;
                byte[] cfg = radioclub.leerArchivoDiploma(sub, "diseno.cfg");
                if (cfg == null) estado = "Esta actividad aún no tiene diseño en el radioclub: en el PC, en el generador de diplomas de la actividad, pulsa «Subir configuración al radioclub».";
                else {
                    String txt = new String(cfg, StandardCharsets.UTF_8);
                    String nombreFondo = txt.split("\n", 2)[0].trim();
                    byte[] fondo = radioclub.leerArchivoDiploma(sub, nombreFondo);
                    if (fondo == null) estado = "Falta la imagen de fondo del diploma en el radioclub: vuelve a subir la configuración desde el PC.";
                    else {
                        byte[] letras = radioclub.leerArchivoDiploma(sub, "letras.pdf");
                        dis = new DiplomaMovil(txt, fondo, letras, radioclub.nombreActividad(act));
                        for (String ni : dis.archivosImagenes()) {   // las imágenes del diseño (las sube el PC desde la 2.10)
                            byte[] bi = radioclub.leerArchivoDiploma(sub, ni);
                            if (bi != null) dis.imagenes.put(ni, bi);
                        }
                    }
                }
            } catch (Exception e) {
                estado = "No se ha podido leer el diseño: " + e.getMessage();
            }
            DiplomaMovil fin = dis;
            String est = estado;
            ui.post(() -> {
                dipTrabajando = false;
                if (!act.equals(dipAct)) return;
                dipDiseno = fin;
                dipEstado = est.isEmpty() && fin == null ? "No hay diseño" : est;
                if ("RADIOCLUB".equals(pantalla) && "DIPLOMAS".equals(rcVista)) mostrar("RADIOCLUB");
            });
        }, "DisenoDiploma").start();
    }

    private void buscarEnlaceDiplomas(String act) {
        dipEnlace = null;
        new Thread(() -> {
            String r;
            try { r = radioclub.enlaceBuscador(act); } catch (Exception e) { r = "!No se ha podido mirar el buscador: " + e.getMessage(); }
            String fin = r;
            ui.post(() -> {
                if (!act.equals(dipAct)) return;
                dipEnlace = fin;
                if ("RADIOCLUB".equals(pantalla) && "DIPLOMAS".equals(rcVista)) mostrar("RADIOCLUB");
            });
        }, "Buscador").start();
    }

    /** Genera los diplomas (todos o el de un indicativo), los deja en el móvil y los sube a la carpeta de diplomas del radioclub. */
    private void generarDiplomas(String act, String soloIndicativo) {
        DiplomaMovil dis = dipDiseno;
        if (dis == null) return;
        dipTrabajando = true;
        mostrar("RADIOCLUB");
        Toast.makeText(this, "Generando diplomas…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            int hechos = 0, subidos = 0;
            String error = null, errorSubir = null;
            File ultimo = null;
            try {
                if (!pdfboxListo) { com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(getApplicationContext()); pdfboxListo = true; }
                File carpeta = carpetaDiplomas(act);
                String sub = RadioclubMovil.subcarpetaWeb(radioclub.nombreActividad(act));
                for (RadioclubMovil.Contacto c : radioclub.contactosParaDiploma(act, soloIndicativo)) {
                    File f = dis.generar(RadioclubMovil.qsoParaDiploma(c), carpeta);
                    ultimo = f;
                    hechos++;
                    try {
                        radioclub.subirArchivoDiploma(sub, f.getName(), leerArchivo(f));
                        subidos++;
                    } catch (Exception e) { errorSubir = e.getMessage(); }
                }
            } catch (Throwable e) {
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            int h = hechos, s = subidos;
            String err = error, errS = errorSubir;
            File unico = soloIndicativo != null ? ultimo : null;
            ui.post(() -> {
                dipTrabajando = false;
                StringBuilder m = new StringBuilder();
                m.append(h).append(h == 1 ? " diploma generado" : " diplomas generados").append(" y ").append(s).append(" subidos a la carpeta de diplomas del radioclub.");
                if (err != null) m.append("\n\nSe ha parado por un error: ").append(err);
                if (errS != null) m.append("\n\nNo se han podido subir todos: ").append(errS);
                List<String> letrasF = new ArrayList<>(), imgs = new ArrayList<>();
                for (String a : dis.avisos) { if (a.startsWith("letra ")) letrasF.add(a.substring(6)); else imgs.add(a.substring(7)); }
                if (!letrasF.isEmpty()) m.append("\n\nLas letras ").append(String.join(", ", letrasF)).append(" no han llegado del PC: se ha usado Helvetica. En el PC, vuelve a pulsar «Subir configuración al radioclub».");
                if (!imgs.isEmpty()) m.append("\n\nLas imágenes del diseño (").append(String.join(", ", imgs)).append(") no han llegado del PC y no salen: en el PC (versión 2.10 o más nueva), vuelve a pulsar «Subir configuración al radioclub».");
                AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Diplomas").setMessage(m.toString()).setNegativeButton("Cerrar", null);
                if (unico != null) b.setPositiveButton("Compartir", (d, w) -> compartirPdf(unico));
                b.show();
                if ("RADIOCLUB".equals(pantalla)) mostrar("RADIOCLUB");
            });
        }, "Diplomas").start();
    }

    private static byte[] leerArchivo(File f) throws Exception {
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[65536];
            int n;
            while ((n = in.read(b)) > 0) o.write(b, 0, n);
            return o.toByteArray();
        }
    }

    private void compartirPdf(File f) {
        try {
            File dir = new File(getCacheDir(), "exportar");
            dir.mkdirs();
            File copia = new File(dir, f.getName());
            try (FileOutputStream o = new FileOutputStream(copia)) { o.write(leerArchivo(f)); }
            Uri uri = FileProvider.getUriForFile(this, "es.bitacora26.movil.archivos", copia);
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("application/pdf");
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.putExtra(Intent.EXTRA_SUBJECT, f.getName().replaceAll("\\.pdf$", ""));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "Compartir el diploma"));
        } catch (Exception e) {
            Toast.makeText(this, "No se ha podido compartir: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private boolean registroTodo = false;

    /** Registro de cambios: quién cambió qué y cuándo; «Deshacer» en socios y cuotas (permiso «Registro»). */
    private void registroRadioclub() {
        contenido.addView(titulo("Registro de cambios"));
        if (!radioclub.tengoPermiso("REGISTRO")) {
            contenido.addView(texto("Ver el registro de cambios y deshacerlos pide el permiso «Registro».", 14, GRIS, false), separado(8));
            return;
        }
        contenido.addView(texto("Quién cambió qué y cuándo. «Deshacer» lo deja como estaba, para todos (en socios y cuotas).", 13, GRIS, false), separado(4));
        LinearLayout fila = new LinearLayout(this);
        fila.setOrientation(LinearLayout.HORIZONTAL);
        EditText busca = campo("Buscar", false, 15);
        busca.setText(buscaRc);
        fila.addView(busca, new LinearLayout.LayoutParams(0, -2, 1));
        Button bb = boton("Buscar", NARANJA, OSCURO);
        bb.setTextSize(14);
        LinearLayout.LayoutParams pb = new LinearLayout.LayoutParams(dp(96), dp(48));
        pb.leftMargin = dp(8);
        fila.addView(bb, pb);
        contenido.addView(fila, separado(10));
        Runnable buscar = () -> { buscaRc = busca.getText().toString().trim(); mostrar("RADIOCLUB"); };
        bb.setOnClickListener(x -> buscar.run());
        busca.setOnEditorActionListener((w, a, e) -> { buscar.run(); return true; });
        Button todo = ficha(registroTodo ? "Ocultar actividades y conexiones" : "Ver también actividades y conexiones", registroTodo);
        todo.setOnClickListener(x -> { registroTodo = !registroTodo; mostrar("RADIOCLUB"); });
        contenido.addView(todo, separado(8));
        boolean hora = prefs.getBoolean("verLocal", false);
        SimpleDateFormat fmt = new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ROOT);
        if (!hora) fmt.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        List<RadioclubMovil.Cambio> l = radioclub.registro(registroTodo, buscaRc, 300);
        if (l.isEmpty()) contenido.addView(texto("No hay cambios con ese texto.", 14, GRIS, false), separado(10));
        for (RadioclubMovil.Cambio x : l) {
            LinearLayout t = tarjeta();
            t.addView(texto(fmt.format(new Date(x.f)) + (hora ? " local" : " UTC") + " · " + x.quien, 12, GRIS, false));
            t.addView(texto(x.que, 14, TEXTO, false));
            boolean puede = x.deshacible && radioclub.tengoPermiso("SOCIO".equals(x.tipo) ? "SOCIOS" : "CUOTAS");
            if (puede) {
                TextView des = texto("Deshacer", 14, AZUL, true);
                des.setPadding(0, dp(6), 0, 0);
                des.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Deshacer")
                        .setMessage("«" + x.que + "»\n\nSe deja como estaba antes de este cambio, para todos." + ("SOCIO".equals(x.tipo) ? " Si era un socio nuevo, se quita (con sus cuotas)." : ""))
                        .setPositiveButton("Deshacer", (d, w) -> {
                            Toast.makeText(this, "Deshaciendo…", Toast.LENGTH_SHORT).show();
                            new Thread(() -> {
                                String r = radioclub.deshacer(x);
                                ui.post(() -> {
                                    Toast.makeText(this, r.isEmpty() ? "Hecho. Los PC del radioclub lo verán en su próxima sincronización." : "No se ha podido: " + r, Toast.LENGTH_LONG).show();
                                    if ("RADIOCLUB".equals(pantalla)) mostrar("RADIOCLUB");
                                });
                            }, "Deshacer").start();
                        })
                        .setNegativeButton("Cancelar", null).show());
                t.addView(des);
            }
            contenido.addView(t, separado(6));
        }
        if (l.size() >= 300) contenido.addView(texto("Salen los 300 más nuevos: escribe algo para buscar.", 12, GRIS, false), separado(8));
    }

    private int anioCuotas = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR);
    private String filtroCuotas = "TODAS";

    /** Cuotas: año, filtro, «N de M pagadas», marcar o quitar el pago (permiso «Cuotas»); sin permiso, solo la tuya. */
    private void cuotasRadioclub() {
        contenido.addView(titulo("Cuotas"));
        boolean puedo = radioclub.tengoPermiso("CUOTAS");
        // Año
        LinearLayout fa = new LinearLayout(this);
        fa.setOrientation(LinearLayout.HORIZONTAL);
        fa.setGravity(Gravity.CENTER_VERTICAL);
        Button menos = boton("‹", CAMPO, TEXTO), mas = boton("›", CAMPO, TEXTO);
        menos.setOnClickListener(x -> { anioCuotas--; mostrar("RADIOCLUB"); });
        mas.setOnClickListener(x -> { anioCuotas++; mostrar("RADIOCLUB"); });
        TextView ta = texto("Año " + anioCuotas, 18, TEXTO, true);
        ta.setGravity(Gravity.CENTER);
        fa.addView(menos, new LinearLayout.LayoutParams(dp(56), dp(46)));
        fa.addView(ta, new LinearLayout.LayoutParams(0, -2, 1));
        fa.addView(mas, new LinearLayout.LayoutParams(dp(56), dp(46)));
        contenido.addView(fa, separado(6));

        List<RadioclubMovil.Socio> socios = radioclub.socios(null);
        java.util.Map<String, String> pagadas = radioclub.cuotas(anioCuotas);
        if (!puedo) {
            // Sin permiso: solo la cuota propia
            String yo = nube.cuenta().toUpperCase(Locale.ROOT).replaceAll("-\\d+$", "");
            RadioclubMovil.Socio mio = null;
            for (RadioclubMovil.Socio so : socios) if (yo.equals(so.hf) || yo.equals(so.cb) || yo.equals(so.cta.replaceAll("-\\d+$", ""))) mio = so;
            LinearLayout t = tarjeta();
            if (mio == null) t.addView(texto("No te encuentro en la lista de socios del radioclub.", 14, GRIS, false));
            else {
                String fp = pagadas.get(mio.uuid);
                t.addView(texto("Tu cuota de " + anioCuotas, 15, TEXTO, true));
                t.addView(texto(fp == null ? "Sin pagar" : "Pagada" + (fp.isEmpty() ? "" : " el " + fp), 16, fp == null ? ROJO : VERDE_RC, true));
            }
            contenido.addView(t, separado(10));
            contenido.addView(texto("Ver y marcar las cuotas de los demás pide el permiso «Cuotas».", 12, GRIS, false), separado(8));
            return;
        }
        int pag = 0;
        for (RadioclubMovil.Socio so : socios) if (pagadas.containsKey(so.uuid)) pag++;
        contenido.addView(texto(pag + " de " + socios.size() + " pagadas", 16, NARANJA, true), separado(8));
        // Filtro
        LinearLayout ff = new LinearLayout(this);
        ff.setOrientation(LinearLayout.HORIZONTAL);
        for (String[] fl : new String[][]{{"TODAS", "Todas"}, {"PAGADAS", "Pagadas"}, {"SIN", "Sin pagar"}}) {
            Button b = ficha(fl[1], fl[0].equals(filtroCuotas));
            b.setOnClickListener(x -> { filtroCuotas = fl[0]; mostrar("RADIOCLUB"); });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(44), 1);
            p.rightMargin = dp(6);
            ff.addView(b, p);
        }
        contenido.addView(ff, separado(8));
        Button exp = boton("Exportar y compartir", CAMPO, TEXTO);
        exp.setTextSize(14);
        exp.setOnClickListener(x -> compartirCuotas(socios, pagadas));
        contenido.addView(exp, separado(8));
        for (RadioclubMovil.Socio so : socios) {
            String fp = pagadas.get(so.uuid);
            if ("PAGADAS".equals(filtroCuotas) && fp == null) continue;
            if ("SIN".equals(filtroCuotas) && fp != null) continue;
            LinearLayout t = tarjeta();
            t.setOrientation(LinearLayout.HORIZONTAL);
            t.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout izq = new LinearLayout(this);
            izq.setOrientation(LinearLayout.VERTICAL);
            izq.addView(texto((so.num.isEmpty() ? "" : "Nº " + so.num + "  ") + so.ind(), 15, NARANJA, true));
            if (!so.nom.isEmpty()) izq.addView(texto(so.nom, 12, GRIS, false));
            t.addView(izq, new LinearLayout.LayoutParams(0, -2, 1));
            t.addView(texto(fp == null ? "Sin pagar" : "✓ " + (fp.isEmpty() ? "Pagada" : fp), 14, fp == null ? ROJO : VERDE_RC, true));
            t.setOnClickListener(x -> cambiarCuota(so, fp));
            contenido.addView(t, separado(6));
        }
    }

    private void cambiarCuota(RadioclubMovil.Socio so, String fechaPago) {
        String clave = so.uuid + "/" + anioCuotas;
        if (fechaPago == null) {
            String hoy = new SimpleDateFormat("dd/MM/yyyy", Locale.ROOT).format(new Date());
            new AlertDialog.Builder(this).setTitle("Cuota " + anioCuotas)
                    .setMessage("¿Marcar pagada la cuota de " + so.ind() + " (" + hoy + ")?")
                    .setPositiveButton("Marcar pagada", (d, w) -> {
                        java.util.SortedMap<String, String> m = new java.util.TreeMap<>();
                        m.put("fecha", hoy);
                        escribirRc("CUOTA", clave, m, false, "Cuota marcada como pagada");
                    })
                    .setNegativeButton("Cancelar", null).show();
        } else {
            new AlertDialog.Builder(this).setTitle("Cuota " + anioCuotas)
                    .setMessage("La cuota de " + so.ind() + " está pagada" + (fechaPago.isEmpty() ? "" : " (" + fechaPago + ")") + ". ¿Quitar el pago?")
                    .setPositiveButton("Quitar el pago", (d, w) -> {
                        java.util.SortedMap<String, String> m = new java.util.TreeMap<>();
                        m.put("fecha", fechaPago);
                        escribirRc("CUOTA", clave, m, true, "Pago quitado");
                    })
                    .setNegativeButton("Cancelar", null).show();
        }
    }

    /** La lista de cuotas del año, en texto, para mandarla por WhatsApp, correo… */
    private void compartirCuotas(List<RadioclubMovil.Socio> socios, java.util.Map<String, String> pagadas) {
        StringBuilder sb = new StringBuilder(radioclub.nombre() + " · Cuotas " + anioCuotas + "\n\n");
        int pag = 0;
        for (RadioclubMovil.Socio so : socios) {
            String fp = pagadas.get(so.uuid);
            if (fp != null) pag++;
            sb.append(so.num.isEmpty() ? "" : so.num + ". ").append(so.ind()).append(so.nom.isEmpty() ? "" : " (" + so.nom + ")")
                    .append(": ").append(fp == null ? "SIN PAGAR" : "PAGADA" + (fp.isEmpty() ? "" : " " + fp)).append('\n');
        }
        sb.append("\n").append(pag).append(" de ").append(socios.size()).append(" pagadas");
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, "Cuotas " + anioCuotas);
        i.putExtra(Intent.EXTRA_TEXT, sb.toString());
        startActivity(Intent.createChooser(i, "Compartir las cuotas"));
    }

    /** Permisos: el papel de cada socio que ya ha entrado, los que aún no, y qué puede hacer cada papel. */
    private void permisosRadioclub() {
        contenido.addView(titulo("Permisos"));
        contenido.addView(texto("Tu papel: " + nombrePapel(radioclub.miPapel()) + ". El papel va con la cuenta de cada persona, no con el aparato.", 13, GRIS, false), separado(4));
        List<RadioclubMovil.Socio> todos = radioclub.socios(null);
        contenido.addView(texto("Papel de cada socio", 16, TEXTO, true), separado(14));
        int n = 0;
        for (RadioclubMovil.Socio so : todos) {
            if (!so.haEntrado) continue;
            n++;
            String papel = radioclub.papelDe(so.cuenta());
            LinearLayout t = tarjeta();
            t.setOrientation(LinearLayout.HORIZONTAL);
            t.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout izq = new LinearLayout(this);
            izq.setOrientation(LinearLayout.VERTICAL);
            izq.addView(texto(so.ind(), 15, NARANJA, true));
            if (!so.nom.isEmpty()) izq.addView(texto(so.nom, 12, GRIS, false));
            t.addView(izq, new LinearLayout.LayoutParams(0, -2, 1));
            t.addView(texto(nombrePapel(papel), 14, "SOCIO".equals(papel) ? GRIS : VERDE_RC, true));
            t.setOnClickListener(x -> cambiarPapel(so, papel));
            contenido.addView(t, separado(6));
        }
        if (n == 0) contenido.addView(texto("Todavía no ha entrado ningún socio.", 13, GRIS, false), separado(6));
        StringBuilder faltan = new StringBuilder();
        for (RadioclubMovil.Socio so : todos) if (!so.haEntrado) faltan.append(faltan.length() == 0 ? "" : " · ").append(so.ind());
        if (faltan.length() > 0) {
            contenido.addView(texto("Todavía no han entrado", 16, TEXTO, true), separado(14));
            contenido.addView(texto(faltan + "\nCada uno aparece arriba solo, como Socio, en cuanto entra en la aplicación con su cuenta.", 13, GRIS, false), separado(4));
        }
        contenido.addView(texto("Qué puede cada papel", 16, TEXTO, true), separado(14));
        for (String pp : new String[]{"SUPER", "ADMIN", "SOCIO"}) {
            String lista = radioclub.permisosPapel.optString(pp, "");
            List<String> nombres = new ArrayList<>();
            for (String[] pr : PERMISOS_RC) for (String x : lista.split(",")) if (x.trim().equals(pr[0])) nombres.add(pr[1]);
            LinearLayout t = tarjeta();
            t.addView(texto(nombrePapel(pp), 15, TEXTO, true));
            t.addView(texto(nombres.isEmpty() ? "Apuntar sus contactos y ver lo del radioclub" : String.join(" · ", nombres), 12, GRIS, false));
            contenido.addView(t, separado(6));
        }
        contenido.addView(texto("Lo que puede cada papel se cambia en el PC Radioclub.", 12, GRIS, false), separado(8));
    }

    /** Contraseña de la cuenta, una vez, para la llave personal en los radioclubs sin servidor (no se guarda la contraseña). */
    private void pedirContrasenaRc() {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        e.setHint("Contraseña de tu cuenta de Bitácora 26");
        LinearLayout l = new LinearLayout(this);
        l.setPadding(dp(20), dp(8), dp(20), 0);
        l.addView(e, new LinearLayout.LayoutParams(-1, -2));
        new AlertDialog.Builder(this).setTitle("Tu contraseña").setView(l)
                .setPositiveButton("Aceptar", (d, w) -> {
                    String clave = e.getText().toString();
                    Toast.makeText(this, "Comprobando…", Toast.LENGTH_SHORT).show();
                    new Thread(() -> {
                        String r = radioclub.guardarContrasena(clave, operador());
                        ui.post(() -> {
                            if (r.isEmpty()) {
                                Toast.makeText(this, "Hecho. Ahora se actualiza el radioclub.", Toast.LENGTH_LONG).show();
                                actualizarRadioclub(true);
                            } else Toast.makeText(this, r, Toast.LENGTH_LONG).show();
                            if ("RADIOCLUB".equals(pantalla)) mostrar("RADIOCLUB");
                        });
                    }, "ContrasenaRc").start();
                })
                .setNegativeButton("Cancelar", null).show();
    }

    private void cambiarPapel(RadioclubMovil.Socio so, String actual) {
        String cuenta = so.cuenta();
        if (cuenta.isEmpty()) { Toast.makeText(this, so.ind() + " no tiene cuenta de Bitácora 26", Toast.LENGTH_LONG).show(); return; }
        String[] papeles = {"SUPER", "ADMIN", "SOCIO"};
        String[] nombres = {"Super Admin", "Admin", "Socio"};
        int marcado = "SUPER".equals(actual) ? 0 : "ADMIN".equals(actual) ? 1 : 2;
        int[] elegido = {marcado};
        new AlertDialog.Builder(this).setTitle("Papel de " + so.ind())
                .setSingleChoiceItems(nombres, marcado, (d, w) -> elegido[0] = w)
                .setPositiveButton("Guardar", (d, w) -> {
                    if (elegido[0] == marcado) return;
                    Toast.makeText(this, "Guardando…", Toast.LENGTH_SHORT).show();
                    new Thread(() -> {
                        String r = radioclub.ponerPapel(cuenta, papeles[elegido[0]]);
                        ui.post(() -> {
                            Toast.makeText(this, r.isEmpty() ? so.ind() + " ya es " + nombres[elegido[0]] : "No se ha podido: " + r, Toast.LENGTH_LONG).show();
                            if ("RADIOCLUB".equals(pantalla)) mostrar("RADIOCLUB");
                        });
                    }, "Papel").start();
                })
                .setNegativeButton("Cancelar", null).show();
    }

    private static String v(java.util.SortedMap<String, String> m, String k) { String s = m.get(k); return s == null ? "" : s.trim(); }

    private void botonActualizarRc() {
        Button b = boton(actualizandoRc ? "Actualizando…" : "Actualizar", CAMPO, TEXTO);
        b.setTextSize(14);
        b.setOnClickListener(v -> actualizarRadioclub(true));
        contenido.addView(b, separado(8));
    }

    /** La barra de progreso mientras trae los datos del radioclub, con el botón para mandar el informe. */
    private void tarjetaProgresoRc() {
        LinearLayout t = tarjeta();
        textoBarraRc = texto("Mirando tu radioclub…", 14, TEXTO, true);
        t.addView(textoBarraRc);
        barraRc = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barraRc.setMax(1000);
        barraRc.setIndeterminate(true);
        t.addView(barraRc, separado(8));
        Button inf = boton("Enviar informe ahora", CAMPO, TEXTO);
        inf.setTextSize(13);
        inf.setOnClickListener(v -> enviarInformeRc("Enviado a mano mientras trabajaba"));
        t.addView(inf, separado(8));
        contenido.addView(t, separado(8));
        int vuelta = ++vueltaBarraRc;
        refrescarBarraRc(vuelta);
    }

    /** Pone al día la barra cada medio segundo, sin rehacer la pantalla. */
    private void refrescarBarraRc(int vuelta) {
        if (vuelta != vueltaBarraRc || barraRc == null || textoBarraRc == null || !actualizandoRc) return;
        long total = radioclub.porBajar, hecho = radioclub.bajado;
        String fase = radioclub.fase;
        if (total > 0) {
            barraRc.setIndeterminate(false);
            barraRc.setProgress((int) Math.min(1000, hecho * 1000 / total));
            textoBarraRc.setText(String.format(Locale.ROOT, "%s: %.1f MB de %.1f MB (archivo %d de %d) · %d cambios",
                    fase.isEmpty() ? "Bajando" : fase, hecho / 1048576.0, total / 1048576.0, radioclub.archivoN, radioclub.archivos, radioclub.cambios));
        } else {
            barraRc.setIndeterminate(true);
            textoBarraRc.setText(fase.isEmpty() ? "Mirando tu radioclub…" : fase);
        }
        ui.postDelayed(() -> refrescarBarraRc(vuelta), 500);
    }

    /** Manda al servidor el informe de lo que ha hecho (o está haciendo) el radioclub del móvil. */
    private void enviarInformeRc(String nota) {
        String texto = radioclub.informe();
        new Thread(() -> {
            String r;
            try { r = "Informe enviado. Número: " + Nube.enviarInforme(texto, nota); }
            catch (Exception e) { r = "No se ha podido enviar el informe: " + e.getMessage(); }
            String fin = r;
            ui.post(() -> {
                informeRc = fin;
                if ("RADIOCLUB".equals(pantalla) && !actualizandoRc) mostrar("RADIOCLUB");
                else Toast.makeText(this, fin, Toast.LENGTH_LONG).show();
            });
        }, "Informe").start();
    }

    /** Trae lo nuevo del radioclub en un hilo aparte (puede tardar la primera vez). */
    private void actualizarRadioclub(boolean avisar) {
        if (actualizandoRc) return;
        if (!hayRed) { if (avisar) Toast.makeText(this, "Sin conexión", Toast.LENGTH_SHORT).show(); return; }
        actualizandoRc = true;
        informeRc = "";
        if ("RADIOCLUB".equals(pantalla)) mostrar("RADIOCLUB");
        new Thread(() -> {
            String r = radioclub.actualizar();
            ui.post(() -> {
                actualizandoRc = false;
                avisoRc = r.startsWith("No se ha podido") || RadioclubMovil.SIN_RADIOCLUB.equals(radioclub.estado()) ? r : "";
                if ("RADIOCLUB".equals(pantalla)) mostrar("RADIOCLUB");
                if (avisar && !r.isEmpty()) Toast.makeText(this, r, Toast.LENGTH_SHORT).show();
                // Al terminar, el informe va solo al servidor (para ver si funciona)
                if (r.startsWith("No se ha podido") || radioclub.cambios > 0) enviarInformeRc("Al terminar: " + r);
            });
        }, "Radioclub").start();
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
        if (ncb > 0) opcionMas("Lista BANDA CIUDADANA: " + ncb + " indicativos", "Llega del PC: en CB pone solos el nombre y el QTH · toca para verla", () -> { buscaListaCb = ""; mostrar("LISTACB"); });
        opcionMas("Confirmaciones", "Llegan del PC, o bájalas aquí de eQSL, LoTW y QRZ.com", () -> mostrar("CONFIRMACIONES"));
        // 0.38 (Javier): Clúster y Propagación están aquí (antes en «En el aire»)
        contenido.addView(rotulo("CLÚSTER, PROPAGACIÓN Y SATÉLITES"));
        opcionMas("Clúster", "Estaciones de Bitácora 26 y avisos de los clústeres DX", () -> abrirAire("CLUSTER"));
        opcionMas("Propagación", "Quién te oye y a quién oyes (PSK Reporter)", () -> abrirAire("PROPAGACION"));
        opcionMas("Satélites", "Cuáles pasan por encima de ti, hacia dónde apuntar y en qué frecuencias", () -> abrirAire("SATELITES"));      // 0.54
        contenido.addView(rotulo("RADIO Y AVIONES"));      // 0.55
        opcionMas("Radio", "Emisoras por internet y quién emite en onda corta", () -> { irArriba(); abrirAire("RADIO"); });
        opcionMas("Aviones", "Los que hay ahora en el mapa, y la ficha de cada uno", () -> abrirAire("AVIONES"));
        contenido.addView(rotulo("CLUSTER (ON AIR)"));
        if (nube.conectada()) opcionMas("Cuenta de Bitácora 26: " + nube.cuenta(), "Para salir en el Cluster con ON AIR · pulsa para desconectar", this::desconectarCuenta);
        else opcionMas("Conectar mi cuenta de Bitácora 26", "Solo hace falta para salir en el Cluster con ON AIR", this::conectarCuenta);

        contenido.addView(rotulo("MI LOG"));
        int act = prefs.getInt("actividad", 0);
        String nomAct = act > 0 ? db.nombreActividad(act) : null;
        opcionMas("Mis actividades", nomAct == null ? "Apuntando en el LOG principal" : "En uso: " + nomAct, () -> mostrar("ACTIVIDADES"));
        opcionMas("Exportar contactos (ADI)", "Todos, por días o los que marques · WhatsApp, correo o Drive", this::exportarAdi);

        contenido.addView(rotulo("AJUSTES"));
        opcionMas("Mi indicativo: " + (operador().isEmpty() ? "sin poner" : operador()), "Va como operador en cada contacto", () -> pedirIndicativo(false));
        String loc = prefs.getString("miLocator", "");
        String locCuenta = prefs.getString("gridCuenta", "");
        opcionMas("Mi locator: " + (!loc.isEmpty() ? loc : !locCuenta.isEmpty() ? locCuenta + " (de tu cuenta)" : "sin poner"),
                "Tu QTH en el mapa y las distancias", this::pedirLocator);
        opcionMas(prefs.getBoolean("verLocal", false) ? "Horas en hora local" : "Horas en UTC",
                "Pulsa para cambiar. Se guardan siempre en UTC.", () -> { prefs.edit().putBoolean("verLocal", !prefs.getBoolean("verLocal", false)).apply(); mostrar("MAS"); });
        opcionMas("Buscar actualización", "Versión " + VERSION + ". Se mira sola al abrir la app.", () -> mirarActualizacion(true));
        contenido.addView(rotulo("AYUDA"));      // 0.52
        opcionMas("Guía de Bitácora 26", "En bitacora26.es: cómo se usa cada cosa", () -> abrirWeb("https://bitacora26.es/guia.html"));
        opcionMas("Vídeos en YouTube", "Paso a paso, en el canal de Bitácora 26", () -> abrirWeb("https://www.youtube.com/@bitacora26es"));
        // 0.41 (Javier): registro de fallos
        opcionMas(RegistroMovil.autoActivado() ? "Enviar los fallos automáticamente: Sí" : "Enviar los fallos automáticamente: No",
                "Si la app tiene un fallo, manda lo último de su registro a Bitácora 26 para arreglarlo. Pulsa para cambiar.",
                () -> { RegistroMovil.ponerAuto(!RegistroMovil.autoActivado()); mostrar("MAS"); });
        opcionMas("Enviar el registro de fallos", "Si algo no funciona como esperas, manda lo que ha hecho la app", this::enviarRegistro);
        opcionMas("Acerca de Bitácora 26 móvil " + VERSION, "bitacora26.es · EA4IXR", () ->
                new AlertDialog.Builder(this).setTitle("Bitácora 26 móvil " + VERSION)
                        .setMessage("Acompañante de Bitácora 26 para PC.\n\nLa hora se guarda siempre en UTC.\n\nMapa: © colaboradores de OpenStreetMap.\nSatélites: órbitas y quién se oye, AMSAT; frecuencias, SatNOGS DB (CC BY-SA 4.0).\nImágenes SSTV: descodificador de Robot36, de Ahmet Inan (0BSD).\nRadio: radio-browser.info; onda corta, lista EiBi de Eike Bierwirth.\nAviones: adsb.lol (ODbL) y adsb.fi; rutas, adsbdb.com; fotos, airport-data.com; aeropuertos, OurAirports; compañías y modelos, Virtual Radar Server.\n\nbitacora26.es · EA4IXR")
                        .setPositiveButton("Vale", null)
                        .setNeutralButton("Abrir la web", (x, y) -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://bitacora26.es"))))
                        .show());
    }

    private void abrirWeb(String direccion) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(direccion))); }
        catch (Exception e) { Toast.makeText(this, "No se puede abrir " + direccion, Toast.LENGTH_LONG).show(); }
    }

    /** 0.41: Más → Enviar el registro de fallos (con una nota opcional). */
    private void enviarRegistro() {
        EditText nota = new EditText(this);
        nota.setHint("¿Qué ha pasado? (opcional)");
        new AlertDialog.Builder(this).setTitle("Enviar el registro de fallos")
                .setMessage("Se envía lo que ha hecho la app hoy (y ayer), la versión, el móvil y tu indicativo. Las contraseñas y claves nunca se apuntan.")
                .setView(nota)
                .setPositiveButton("Enviar", (d, w) -> {
                    String n = "A mano: " + nota.getText().toString().trim();
                    new Thread(() -> {
                        int c = RegistroMovil.enviar(n);
                        ui.post(() -> Toast.makeText(this, c == 200 ? "Registro enviado. ¡Gracias! (equipo " + RegistroMovil.idEquipo().toUpperCase(Locale.ROOT) + ")"
                                : c == 429 ? "Ya se han enviado muchos: prueba dentro de un rato." : c < 0 ? "No se ha podido enviar: ¿hay Internet?" : "No se ha podido enviar (" + c + ").",
                                Toast.LENGTH_LONG).show());
                    }).start();
                })
                .setNegativeButton("Cancelar", null).show();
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
        // LoTW: solo para BAJAR confirmaciones (usuario y contraseña de la web de LoTW). Se queda en este aparato:
        // el PC no pasa la cuenta de LoTW y los contactos a LoTW los sigue firmando y subiendo el PC con TQSL.
        LinearLayout tl = tarjeta();
        tl.addView(texto("LoTW: bajar confirmaciones", 16, NARANJA, true));
        tl.addView(texto("Usuario y contraseña de la web de LoTW. Se guardan solo en este aparato. Subir contactos a LoTW lo sigue haciendo el PC con TQSL.", 12, GRIS, false));
        EditText lotwU = campo("Usuario de LoTW", false, 15), lotwP = campo("Contraseña de la web de LoTW", false, 15);
        for (EditText e : new EditText[]{lotwU, lotwP}) e.setFilters(new InputFilter[0]);
        lotwU.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        lotwP.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        lotwU.setText(prefs.getString("lotwUsuario", ""));
        lotwP.setText(prefs.getString("lotwClave", ""));
        tl.addView(rotulo("USUARIO"));
        tl.addView(lotwU);
        tl.addView(rotulo("CONTRASEÑA"));
        tl.addView(lotwP);
        Button bpl = ficha("Probar", false);
        bpl.setOnClickListener(v -> { String u = lotwU.getText().toString().trim(), c = lotwP.getText().toString(); probar("LoTW", () -> Confirmar.probarLotw(u, c)); });
        tl.addView(bpl, separado(6));
        contenido.addView(tl, separado(10));

        Button g = boton("Guardar", NARANJA, OSCURO);
        g.setOnClickListener(v -> {
            prefs.edit().putString("lotwUsuario", lotwU.getText().toString().trim()).putString("lotwClave", lotwP.getText().toString()).apply();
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
            t.setOrientation(LinearLayout.HORIZONTAL);
            t.setGravity(Gravity.CENTER_VERTICAL);
            boolean si = a.numeral == activa;
            LinearLayout izq = new LinearLayout(this);
            izq.setOrientation(LinearLayout.VERTICAL);
            izq.addView(texto(a.numeral + " - " + a.nombre, 16, si ? NARANJA : TEXTO, true));
            izq.addView(texto(a.contactos + " contactos" + (si ? " · EN USO" : ""), 12, GRIS, false));
            t.addView(izq, new LinearLayout.LayoutParams(0, -2, 1));
            t.addView(texto("⋮", 22, GRIS, true));
            if (si) t.setBackground(fondo(TARJETA, NARANJA, 14));
            t.setOnClickListener(v -> menuActividad(a));
            t.setOnLongClickListener(v -> { preguntarBorrarActividad(a); return true; });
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
                        String datos = Nube.datosNueva(n, operador());
                        Object[] na = db.crearActividad(n, datos);
                        int num = (Integer) na[0];
                        nube.encolarActividadDatos((String) na[1], datos, operador());
                        sincronizar(false);
                        prefs.edit().putInt("actividad", num).apply();
                        mostrar("ACTIVIDADES");
                    })
                    .setNegativeButton("Cancelar", null)
                    .show();
        });
        contenido.addView(nueva, separado(16));
        TextView ayuda = texto("Toca una actividad para ver sus opciones: apuntar en ella, exportarla y compartirla, cambiarle el nombre o borrarla "
                + "(sus contactos se quedan en el LOG). Las actividades del radioclub se gestionan en el PC.", 12, GRIS, false);
        ayuda.setPadding(0, dp(10), 0, 0);
        contenido.addView(ayuda);
    }

    /** Menú de una actividad (opción A elegida por Javier): sube desde abajo al tocarla. */
    private void menuActividad(Db.Actividad a) {
        android.app.Dialog dlg = new android.app.Dialog(this);
        LinearLayout hoja = new LinearLayout(this);
        hoja.setOrientation(LinearLayout.VERTICAL);
        hoja.setPadding(dp(16), dp(16), dp(16), dp(20));
        GradientDrawable fh = new GradientDrawable();
        fh.setColor(TARJETA);
        fh.setCornerRadii(new float[]{dp(18), dp(18), dp(18), dp(18), 0, 0, 0, 0});
        hoja.setBackground(fh);
        hoja.addView(texto(a.nombre, 18, NARANJA, true));
        TextView sub = texto(a.contactos + " contactos", 12, GRIS, false);
        sub.setPadding(0, dp(2), 0, dp(8));
        hoja.addView(sub);
        Button usar = boton("Apuntar en esta actividad", NARANJA, OSCURO);
        usar.setOnClickListener(v -> {
            dlg.dismiss();
            prefs.edit().putInt("actividad", a.numeral).apply();
            Toast.makeText(this, "Actividad en uso: " + a.nombre, Toast.LENGTH_SHORT).show();
            mostrar("CONTACTO");   // directamente a apuntar
        });
        hoja.addView(usar, separado(0));
        Button exp = boton("Exportar ADI y compartir", FONDO, TEXTO);
        exp.setBackground(fondo(FONDO, BORDE, 12));
        exp.setOnClickListener(v -> { dlg.dismiss(); exportarActividad(a); });
        hoja.addView(exp, separado(8));
        Button nom = boton("Cambiar el nombre", FONDO, TEXTO);
        nom.setBackground(fondo(FONDO, BORDE, 12));
        nom.setOnClickListener(v -> { dlg.dismiss(); renombrarActividad(a); });
        hoja.addView(nom, separado(8));
        Button bor = boton("Borrar actividad…", FONDO, Color.rgb(255, 138, 128));
        bor.setBackground(fondo(FONDO, Color.rgb(107, 52, 52), 12));
        bor.setOnClickListener(v -> { dlg.dismiss(); preguntarBorrarActividad(a); });
        hoja.addView(bor, separado(8));
        Button can = boton("Cancelar", TARJETA, GRIS);
        can.setOnClickListener(v -> dlg.dismiss());
        hoja.addView(can, separado(4));
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dlg.setContentView(hoja);
        android.view.Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
        }
        dlg.show();
    }

    private void preguntarBorrarActividad(Db.Actividad a) {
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
    }

    /** Cambiar el nombre: se manda al PC con todos sus demás datos tal cual (tipo, puntos, umbrales...). */
    private void renombrarActividad(Db.Actividad a) {
        String datos = db.datosActividad(a.numeral);
        if (datos.isEmpty()) {
            new AlertDialog.Builder(this).setTitle("Cambiar el nombre")
                    .setMessage("Esta actividad llegó del PC antes de esta versión y el móvil aún no tiene todos sus datos (tipo, puntos...). "
                            + "Sincroniza con el PC (Más → Sincronizar ahora con el PC) y vuelve a probar.")
                    .setPositiveButton("Vale", null).show();
            return;
        }
        EditText e = campo("Nombre de la actividad", false, 16);
        e.setText(a.nombre);
        e.setSelection(e.getText().length());
        TextView nota = texto("Se cambia también en el PC al sincronizar. Los contactos siguen en la actividad.", 12, Color.GRAY, false);
        new AlertDialog.Builder(this).setTitle("Cambiar el nombre").setView(caja(e, nota))
                .setPositiveButton("Guardar", (d, w) -> {
                    String n = e.getText().toString().trim().toUpperCase(Locale.ROOT);
                    if (n.isEmpty() || n.equals(a.nombre)) return;
                    String nuevos = Nube.conNombre(datos, n);
                    if (nuevos.isEmpty()) return;
                    db.renombrarActividad(a.numeral, n, nuevos);
                    if (a.uuid != null && !a.uuid.isEmpty()) { nube.encolarActividadDatos(a.uuid, nuevos, operador()); sincronizar(false); }
                    Toast.makeText(this, "Nombre cambiado", Toast.LENGTH_SHORT).show();
                    mostrar("ACTIVIDADES");
                })
                .setNegativeButton("Cancelar", null).show();
    }

    /** Exportar la actividad a ADI y compartirla: toda, por días, solo un operador o los contactos que se marquen (0.50). */
    private void exportarActividad(Db.Actividad a) {
        List<Db.Qso> todos = new ArrayList<>();
        for (Db.Qso q : db.buscarLog("TODOS", "ACT", "", a.numeral, "", 1_000_000)) if (q.actividadNumeral == a.numeral) todos.add(q);
        if (todos.isEmpty()) { Toast.makeText(this, "Esta actividad no tiene contactos", Toast.LENGTH_SHORT).show(); return; }
        elegirYExportar(todos, new ExportarMovil.Que("Actividad " + a.nombre, "actividad_" + a.nombre.replaceAll("[^A-Za-z0-9]+", "_"),
                "Actividad " + a.nombre, "Enviar la actividad (ADI)", true, true));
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
        String casa = Portable.casa(call);      // 0.52: la página de un portable es la del indicativo de casa
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.qrz.com/db/" + Uri.encode(casa.isEmpty() ? call : casa)))); } catch (Exception ignored) { }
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
        elegirYExportar(qs, new ExportarMovil.Que("Mi LOG", "bitacora26_movil", "LOG Bitácora 26 móvil", "Enviar el LOG (ADI)", true, true));
    }

    // 0.50 (Javier, 25-dic-2026): exportar por días o marcando los contactos, como en el PC
    private ExportarMovil exportando;

    private void elegirYExportar(List<Db.Qso> qs, ExportarMovil.Que que) {
        if (exportando != null) return;
        SeleccionExportar<Db.Qso> s = new SeleccionExportar<>(prefs.getBoolean("verLocal", false) ? TimeZone.getDefault() : null);
        for (Db.Qso q : qs) s.anadir(q, q.fecha, q.hora, q.indicativo, q.banda, q.modo, q.nombre, q.qth, q.operador);
        exportando = new ExportarMovil(this, new ExportarMovil.Estado(que, s));
    }

    void exportacionCerrada(ExportarMovil x) { if (exportando == x) exportando = null; }

    /** Al girar el móvil, Android vuelve a hacer la pantalla: lo que se había marcado para exportar no se pierde. */
    @SuppressWarnings("deprecation") @Override public Object onRetainNonConfigurationInstance() { return exportando == null ? null : exportando.estado(); }

    /** Hace el ADI y abre la ventana de Android para compartirlo (WhatsApp, correo, Drive...). */
    void compartirAdi(List<Db.Qso> qs, String archivo, String asunto, String tituloVentana) {
        try {
            File dir = new File(getCacheDir(), "exportar");
            dir.mkdirs();
            File f = new File(dir, archivo);
            try (FileOutputStream o = new FileOutputStream(f)) { o.write(Adi.exportar(qs, VERSION).getBytes(StandardCharsets.UTF_8)); }
            Uri uri = FileProvider.getUriForFile(this, "es.bitacora26.movil.archivos", f);
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("application/octet-stream");
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.putExtra(Intent.EXTRA_SUBJECT, asunto);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, tituloVentana));
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo exportar: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }
}
