package es.bitacora26.movil;

import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbManager;

import com.hoho.android.usbserial.driver.UsbSerialDriver;
import com.hoho.android.usbserial.driver.UsbSerialPort;
import com.hoho.android.usbserial.driver.UsbSerialProber;
import com.hoho.android.usbserial.util.SerialInputOutputManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Consumer;

/**
 * El puerto serie de la emisora en el móvil: el cable USB de la emisora (o su interfaz) enchufado al móvil (OTG).
 * Tiene las mismas funciones que el PuertoSerie del PC, así RigDirecto (copiado del PC) habla igual con la emisora.
 * El «puerto» es "USB0", "USB1"…: el número de puerto dentro del cable (la FT-891 trae dos: Enhanced y Standard).
 * Usa la librería libre usb-serial-for-android (Silicon Labs CP210x, FTDI, Prolific, CH340 y CDC).
 */
final class PuertoSerie implements AutoCloseable {

    /** El cable elegido (lo pone CatMovil antes de abrir). */
    static volatile UsbManager usb;
    static volatile UsbDevice dispositivo;

    private UsbSerialPort puertoUsb;
    private UsbDeviceConnection conexion;
    private SerialInputOutputManager lector;
    private volatile Consumer<byte[]> alRecibir = b -> { };
    private volatile boolean cerrado = false;

    PuertoSerie() { }

    void alRecibir(Consumer<byte[]> c) { alRecibir = c == null ? b -> { } : c; }

    /** El controlador del cable enchufado, o null si no es un cable serie que se conozca. */
    static UsbSerialDriver controlador(UsbManager m, UsbDevice d) {
        if (m == null || d == null) return null;
        UsbSerialDriver dr = UsbSerialProber.getDefaultProber().probeDevice(d);
        if (dr != null) return dr;
        for (UsbSerialDriver x : UsbSerialProber.getDefaultProber().findAllDrivers(m)) if (x.getDevice().getDeviceId() == d.getDeviceId()) return x;
        return null;
    }

    synchronized void abrir(String puerto, int baudios, int bitsParada, boolean rtsCts, boolean dtr) throws Exception {
        abrir(puerto, baudios, bitsParada, rtsCts ? 1 : 0, dtr);
    }

    /** Abre (o vuelve a abrir con otros ajustes) el puerto. RTS: 1 = control de flujo RTS/CTS, 0 = RTS encendida, 2 = apagada. */
    synchronized void abrir(String puerto, int baudios, int bitsParada, int rts, boolean dtr) throws Exception {
        cerrarPuerto();
        cerrado = false;
        UsbManager m = usb;
        UsbDevice d = dispositivo;
        if (m == null || d == null) throw new Exception("no hay ningún cable de emisora enchufado al móvil");
        if (!m.hasPermission(d)) throw new Exception("falta el permiso para usar el cable USB (acéptalo en el aviso de Android)");
        UsbSerialDriver dr = controlador(m, d);
        if (dr == null) throw new Exception("el cable enchufado no es un cable de emisora que se conozca");
        int n = 0;
        try { n = Integer.parseInt(puerto.replaceAll("[^0-9]", "")); } catch (Exception ignored) { }
        List<UsbSerialPort> ps = dr.getPorts();
        if (ps.isEmpty()) throw new Exception("ese aparato USB no es un cable de emisora (no tiene ningún puerto)");
        if (n < 0 || n >= ps.size()) throw new Exception("el cable no tiene el puerto " + puerto);
        conexion = m.openDevice(d);
        if (conexion == null) throw new Exception("Android no deja abrir el cable USB");
        puertoUsb = ps.get(n);
        puertoUsb.open(conexion);
        puertoUsb.setParameters(baudios, 8, bitsParada == 2 ? UsbSerialPort.STOPBITS_2 : UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE);
        try { puertoUsb.setDTR(dtr); } catch (Exception ignored) { }
        if (rts == 1) {
            try { puertoUsb.setFlowControl(UsbSerialPort.FlowControl.RTS_CTS); }
            catch (Exception noTiene) { try { puertoUsb.setRTS(true); } catch (Exception ignored) { } }
        } else {
            try { puertoUsb.setRTS(rts != 2); } catch (Exception ignored) { }
        }
        lector = new SerialInputOutputManager(puertoUsb, new SerialInputOutputManager.Listener() {
            @Override public void onNewData(byte[] datos) { if (datos != null && datos.length > 0) alRecibir.accept(datos); }
            @Override public void onRunError(Exception e) { CatMovil.registro("USB: se ha cortado la lectura (" + e.getMessage() + ")"); cerrado = true; }
        });
        lector.start();
    }

    synchronized void escribir(byte[] b) throws IOException {
        if (cerrado || puertoUsb == null) throw new IOException("el puerto está cerrado");
        puertoUsb.write(b, 1000);
    }

    void escribir(String ascii) throws IOException { escribir(ascii.getBytes(StandardCharsets.US_ASCII)); }

    boolean vivo() { return !cerrado && puertoUsb != null; }

    private void cerrarPuerto() {
        try { if (lector != null) lector.stop(); } catch (Exception ignored) { }
        lector = null;
        try { if (puertoUsb != null) puertoUsb.close(); } catch (Exception ignored) { }
        puertoUsb = null;
        try { if (conexion != null) conexion.close(); } catch (Exception ignored) { }
        conexion = null;
    }

    @Override public synchronized void close() {
        cerrado = true;
        cerrarPuerto();
    }
}
