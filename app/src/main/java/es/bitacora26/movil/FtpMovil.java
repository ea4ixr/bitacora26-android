package es.bitacora26.movil;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * FTP del radioclub en el móvil: lo mismo que FtpSimple del PC (modo pasivo, FTPS opcional), pero SOLO PARA LEER:
 * entra, va a la carpeta (sin crear nada), lista los archivos y baja la parte nueva de un archivo.
 */
final class FtpMovil implements AutoCloseable {

    /** Para recordar el certificado del FTP seguro (como el PC: vale el de la primera vez). */
    interface Huellas {
        String leer(String host);
        void guardar(String host, String huella);
    }

    /** Lo que se va bajando, a trozos. */
    interface Recibir {
        void trozo(byte[] b, int n) throws Exception;
    }

    private final String host;
    private final int puerto;
    private final boolean seguro;
    private final Huellas huellas;
    private Socket control;
    private BufferedReader entrada;
    private Writer salida;
    private SSLSocketFactory fabricaTls;
    private String ultimaRespuesta = "";

    FtpMovil(String host, int puerto, boolean seguro, Huellas huellas) {
        this.host = host == null ? "" : host.trim();
        this.puerto = puerto <= 0 ? 21 : puerto;
        this.seguro = seguro;
        this.huellas = huellas;
    }

    void entrar(String usuario, String clave) throws Exception {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(host, puerto), 15000);
        } catch (UnknownHostException e) {
            throw new Exception("no encuentro el servidor del FTP");
        } catch (java.io.IOException e) {
            throw new Exception("no se puede conectar con el FTP del radioclub (" + e.getMessage() + ")");
        }
        s.setSoTimeout(30000);
        usarControl(s);
        if (respuesta() != 220) throw new Exception("el servidor no responde como un FTP");
        if (seguro) {
            if (orden("AUTH TLS") != 234) throw new Exception("el FTP no admite conexión segura (FTPS): " + ultimaRespuesta);
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[]{new Confianza()}, null);
            fabricaTls = ctx.getSocketFactory();
            SSLSocket t = (SSLSocket) fabricaTls.createSocket(s, host, puerto, true);
            t.setUseClientMode(true);
            try {
                t.startHandshake();
            } catch (SSLException e) {
                throw new Exception("fallo en la conexión segura: " + e.getMessage());
            }
            usarControl(t);
        }
        int c = orden("USER " + usuario);
        if (c == 331) c = orden("PASS " + clave);
        if (c != 230 && c != 202) throw new Exception("el FTP no acepta el usuario o la contraseña del radioclub (" + ultimaRespuesta + ")");
        if (seguro) {
            orden("PBSZ 0");
            if (orden("PROT P") != 200) throw new Exception("el FTP no deja cifrar los datos: " + ultimaRespuesta);
        }
        if (orden("TYPE I") != 200) throw new Exception("respuesta rara del FTP: " + ultimaRespuesta);
    }

    private void usarControl(Socket s) throws java.io.IOException {
        control = s;
        entrada = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
        salida = new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8);
    }

    /** Va a la carpeta (sin crearla: el móvil solo lee). */
    void irACarpeta(String ruta) throws Exception {
        String r = ruta == null ? "" : ruta.trim().replace('\\', '/');
        if (r.startsWith("/")) orden("CWD /");
        for (String parte : r.split("/")) {
            if (parte.trim().isEmpty()) continue;
            if (orden("CWD " + parte) != 250) throw new Exception("no encuentro la carpeta «" + parte + "» en el FTP del radioclub (" + ultimaRespuesta + ")");
        }
    }

    /** Va a la carpeta creando las que falten (solo para la carpeta de diplomas de una actividad, como el PC). */
    void irACarpetaCreando(String ruta) throws Exception {
        String r = ruta == null ? "" : ruta.trim().replace('\\', '/');
        if (r.startsWith("/")) orden("CWD /");
        for (String parte : r.split("/")) {
            if (parte.trim().isEmpty()) continue;
            if (orden("CWD " + parte) == 250) continue;
            orden("MKD " + parte);
            if (orden("CWD " + parte) != 250) throw new Exception("no se puede entrar ni crear la carpeta «" + parte + "» en el FTP (" + ultimaRespuesta + ")");
        }
    }

    /** Sube un archivo entero (lo sustituye). Solo para los diplomas. */
    void subir(String nombre, byte[] datos) throws Exception {
        if (!transferirSubida("STOR " + nombre, datos)) throw new Exception("no se ha podido subir " + nombre + " al FTP (" + ultimaRespuesta + ")");
    }

    /** Baja un archivo entero (o null si no está). */
    byte[] bajarEntero(String nombre) throws Exception {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        if (!transferir("RETR " + nombre, (b, n) -> o.write(b, 0, n))) return null;
        return o.toByteArray();
    }

    /** Archivos de la carpeta con su tamaño (nombre → bytes; -1 si no se sabe). */
    Map<String, Long> archivos() throws Exception {
        Map<String, Long> r = new LinkedHashMap<>();
        java.io.ByteArrayOutputStream lista = new java.io.ByteArrayOutputStream();
        boolean mlsd = false;
        try {
            mlsd = transferir("MLSD", (b, n) -> lista.write(b, 0, n));
        } catch (Exception ignored) { }
        if (mlsd) {
            for (String l : new String(lista.toByteArray(), StandardCharsets.UTF_8).split("\r?\n")) {
                int sp = l.indexOf(' ');
                if (sp < 0) continue;
                String datos = l.substring(0, sp).toLowerCase(java.util.Locale.ROOT), nombre = l.substring(sp + 1);
                if (!datos.contains("type=file")) continue;
                long tam = -1;
                for (String d : datos.split(";")) if (d.startsWith("size=")) try { tam = Long.parseLong(d.substring(5)); } catch (Exception ignored) { }
                r.put(nombre, tam);
            }
            return r;
        }
        lista.reset();
        transferir("NLST", (b, n) -> lista.write(b, 0, n));
        for (String l : new String(lista.toByteArray(), StandardCharsets.UTF_8).split("\r?\n")) {
            String n = l.trim();
            if (n.contains("/")) n = n.substring(n.lastIndexOf('/') + 1);
            if (!n.isEmpty()) r.put(n, tamano(n));
        }
        return r;
    }

    long tamano(String nombre) throws Exception {
        if (orden("SIZE " + nombre) != 213) return -1;
        try { return Long.parseLong(ultimaRespuesta.substring(4).trim()); } catch (Exception e) { return -1; }
    }

    /** Baja un archivo desde la posición dada, entregándolo a trozos (no hace falta tenerlo entero en memoria). */
    void bajar(String nombre, long desde, Recibir r) throws Exception {
        if (desde > 0 && orden("REST " + desde) != 350) throw new Exception("el FTP no permite seguir una descarga (" + ultimaRespuesta + ")");
        if (!transferir("RETR " + nombre, r)) throw new Exception("no se ha podido bajar " + nombre + " (" + ultimaRespuesta + ")");
    }

    /** Añade al final del archivo (lo crea si no existe). Solo se usa para el archivo propio del móvil (disp_…). */
    void anadir(String nombre, byte[] datos) throws Exception {
        if (!transferirSubida("APPE " + nombre, datos)) throw new Exception("no se ha podido escribir en el FTP del radioclub (" + ultimaRespuesta + ")");
    }

    private int abrirPuertoDatos() throws Exception {
        if (orden("EPSV") == 229) {
            Matcher m = Pattern.compile("\\(\\|\\|\\|(\\d+)\\|\\)").matcher(ultimaRespuesta);
            if (!m.find()) throw new Exception("respuesta EPSV rara: " + ultimaRespuesta);
            return Integer.parseInt(m.group(1));
        }
        if (orden("PASV") != 227) throw new Exception("el FTP no admite el modo pasivo (" + ultimaRespuesta + ")");
        Matcher m = Pattern.compile("(\\d+),(\\d+),(\\d+),(\\d+),(\\d+),(\\d+)").matcher(ultimaRespuesta);
        if (!m.find()) throw new Exception("respuesta PASV rara: " + ultimaRespuesta);
        return Integer.parseInt(m.group(5)) * 256 + Integer.parseInt(m.group(6));
    }

    private boolean transferirSubida(String ordenFtp, byte[] datos) throws Exception {
        int puertoDatos = abrirPuertoDatos();
        Socket s = new Socket();
        s.connect(new InetSocketAddress(control.getInetAddress(), puertoDatos), 15000);
        s.setSoTimeout(30000);
        try {
            int c = orden(ordenFtp);
            if (c != 150 && c != 125) return false;
            Socket d = s;
            if (seguro) {
                SSLSocket t = (SSLSocket) fabricaTls.createSocket(s, host, puerto, true);
                t.setUseClientMode(true);
                t.startHandshake();
                d = t;
            }
            java.io.OutputStream os = d.getOutputStream();
            os.write(datos);
            os.flush();
            d.close();
            int fin = respuesta();
            return fin == 226 || fin == 250;
        } finally {
            try { s.close(); } catch (Exception ignored) { }
        }
    }

    private boolean transferir(String ordenFtp, Recibir r) throws Exception {
        int puertoDatos;
        if (orden("EPSV") == 229) {
            Matcher m = Pattern.compile("\\(\\|\\|\\|(\\d+)\\|\\)").matcher(ultimaRespuesta);
            if (!m.find()) throw new Exception("respuesta EPSV rara: " + ultimaRespuesta);
            puertoDatos = Integer.parseInt(m.group(1));
        } else {
            if (orden("PASV") != 227) throw new Exception("el FTP no admite el modo pasivo (" + ultimaRespuesta + ")");
            Matcher m = Pattern.compile("(\\d+),(\\d+),(\\d+),(\\d+),(\\d+),(\\d+)").matcher(ultimaRespuesta);
            if (!m.find()) throw new Exception("respuesta PASV rara: " + ultimaRespuesta);
            puertoDatos = Integer.parseInt(m.group(5)) * 256 + Integer.parseInt(m.group(6));
        }
        Socket datos = new Socket();
        datos.connect(new InetSocketAddress(control.getInetAddress(), puertoDatos), 15000);
        datos.setSoTimeout(30000);
        try {
            int c = orden(ordenFtp);
            if (c != 150 && c != 125) return false;
            Socket d = datos;
            if (seguro) {
                SSLSocket t = (SSLSocket) fabricaTls.createSocket(datos, host, puerto, true);
                t.setUseClientMode(true);
                t.startHandshake();
                d = t;
            }
            InputStream in = d.getInputStream();
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) r.trozo(buf, n);
            d.close();
            int fin = respuesta();
            return fin == 226 || fin == 250;
        } finally {
            try { datos.close(); } catch (Exception ignored) { }
        }
    }

    private int orden(String o) throws Exception {
        salida.write(o + "\r\n");
        salida.flush();
        return respuesta();
    }

    private int respuesta() throws Exception {
        String l = entrada.readLine();
        if (l == null) throw new Exception("el FTP ha cortado la conexión");
        StringBuilder sb = new StringBuilder(l);
        if (l.length() >= 4 && l.charAt(3) == '-') {
            String fin = l.substring(0, 3) + " ";
            while ((l = entrada.readLine()) != null) {
                if (l.startsWith(fin)) break;
            }
            if (l != null) sb = new StringBuilder(l);
        }
        ultimaRespuesta = sb.toString();
        try { return Integer.parseInt(ultimaRespuesta.substring(0, 3)); } catch (Exception e) { return 0; }
    }

    @Override public void close() {
        try { if (salida != null) { salida.write("QUIT\r\n"); salida.flush(); } } catch (Exception ignored) { }
        try { if (control != null) control.close(); } catch (Exception ignored) { }
    }

    /** Como el PC: vale el certificado de la primera vez con este servidor; si cambia, se avisa. */
    private final class Confianza implements X509TrustManager {
        @Override public void checkClientTrusted(X509Certificate[] c, String a) { }

        @Override public void checkServerTrusted(X509Certificate[] cadena, String tipo) throws CertificateException {
            if (cadena == null || cadena.length == 0) throw new CertificateException("el FTP no presenta certificado");
            String huella;
            try {
                byte[] h = MessageDigest.getInstance("SHA-256").digest(cadena[0].getEncoded());
                StringBuilder sb = new StringBuilder();
                for (byte x : h) sb.append(String.format("%02x", x & 0xff));
                huella = sb.toString();
            } catch (Exception e) {
                throw new CertificateException(e);
            }
            String guardada = huellas == null ? "" : huellas.leer(host);
            if (!guardada.isEmpty()) {
                if (guardada.equals(huella)) return;
                throw new CertificateException("el certificado del FTP ha cambiado: puede que no sea el servidor del radioclub");
            }
            if (huellas != null) huellas.guardar(host, huella);
        }

        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    }
}
