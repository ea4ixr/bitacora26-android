# Solo en la rama de prueba: nada de esto va en la app que se publica
import re
J = 'app/src/main/java/es/bitacora26/movil/'
def cambia(f, v, n):
    s = open(J + f, encoding='utf-8').read(); assert s.count(v) == 1, (f, v, s.count(v)); open(J + f, 'w', encoding='utf-8').write(s.replace(v, n))
cambia('Parques.java', 'static String pruebas = "";', 'static String pruebas = "http://127.0.0.1:8099";')
cambia('Qrz.java', 'static String servidorQrz = "https://xmldata.qrz.com", servidorHamQth = "https://www.hamqth.com";', 'static String servidorQrz = "http://127.0.0.1:8099", servidorHamQth = "http://127.0.0.1:8099";')
cambia('MainActivity.java', '    /** Un contacto FT8/FT4 terminado: a Mi LOG', '''    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        String p = i.getStringExtra("prueba");
        if (p == null) return;
        String[] x = p.split(";");
        guardarQsoDigital(new Object[]{x[0], x[1], x[2], x[3], System.currentTimeMillis(), Long.parseLong(x[4]), digitales.GeneradorFtx.Modo.valueOf(x[5])});
    }

    /** Un contacto FT8/FT4 terminado: a Mi LOG''')
print('parche puesto')
