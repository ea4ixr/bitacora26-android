exec(open('.github/prueba/parche53.py', encoding='utf-8').read())
# 0.54: los datos de los satélites, de este ordenador; y el sonido de las imágenes, de un archivo (al doble de velocidad)
cambia('Satelites.java', 'System.getProperty("b26.satelites", "")', '"http://127.0.0.1:8099/sat"')
cambia('ImagenesMovil.java', '''            FuenteAndroid fa = FuenteAndroid.abrir(c, e.id);
            MotorDigitales.Fuente f = fa;
''', '''            java.io.InputStream cinta = new java.io.BufferedInputStream(new java.io.FileInputStream("/data/local/tmp/sstv.raw"), 1 << 16);
            MotorDigitales.Fuente f = new MotorDigitales.Fuente() {
                @Override public int leer(float[] b) throws Exception {
                    byte[] x = new byte[4800];
                    int n = 0;
                    for (int k; n < x.length && (k = cinta.read(x, n, x.length - n)) > 0; ) n += k;
                    Thread.sleep(100);
                    for (int k = 0; k < 2400; k++) b[k] = 2 * k + 1 < n ? (short) (x[2 * k] & 255 | x[2 * k + 1] << 8) : (float) (40 * Math.random());
                    return 2400;
                }
                @Override public void close() { }
            };
''')
cambia('ImagenesMovil.java', '(" + fa.como + ")', '(prueba)')
print('parche 0.54 puesto')
# 0.54, segunda vuelta: el que mira la pantalla en la prueba necesita un segundo quieto; y sin el aviso naranja en las capturas para la web
cambia('SatelitesMovil.java', 'ui.postDelayed(this, m != null ? 150 : 1000);', 'ui.postDelayed(this, 3000);')
cambia('ImagenesMovil.java', 'ui.postDelayed(this, r ? 300 : 700);', 'ui.postDelayed(this, 3000);')
cambia('MainActivity.java', '        if (hayRed) { avisoRed.setVisibility(View.GONE); return; }', '        if (hayRed || "1".equals(prefs.getString("b26sinAviso", ""))) { avisoRed.setVisibility(View.GONE); return; }')
print('segunda parte del parche puesta')
# la pantalla de FT8 no se está quieta y la prueba no puede leerla: a SSTV se va también por aquí
cambia('MainActivity.java', '        if (p == null) return;\n', '        if (p == null) return;\n        if (p.equals("SSTV")) { elegirSstv(); return; }\n')
