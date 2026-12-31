package es.bitacora26.movil;

/**
 * 0.54, copiada del PC (2.67), sin java.time (que no está en los Android antiguos): dónde está un satélite en cada momento, visto desde un sitio de la Tierra.
 * Se calcula con el modelo de siempre para esto, SGP4 (informe n.º 3 del NORAD, 1980, y su revisión: Vallado, Crawford, Hujsak y Kelso, 2006,
 * AIAA 2006-6753). Solo la parte de órbitas bajas, las de menos de 225 minutos por vuelta, que son las de los satélites de radioaficionado que pasan.
 */
final class Orbita {
    private static final double R = 6378.135, MU = 398600.8, KE = 60 / Math.sqrt(R * R * R / MU);      // las constantes con las que se hacen estos datos (WGS-72)
    private static final double J2 = 0.001082616, J3 = -0.00000253881, J4 = -0.00000165597, J3J2 = J3 / J2, DOS_PI = 2 * Math.PI;
    /** Lo que gira la Tierra, en radianes por segundo, y la velocidad de la luz en km/s. */
    private static final double GIRA = 7.292115146706979e-5, LUZ = 299792.458;

    /** Cuándo se midieron estos datos (milisegundos desde 1970). */
    final double epocaMs;
    /** Minutos que tarda en dar una vuelta. */
    final double vueltaMin;
    private final double ecc, inc, nodo0, arg0, m0, n, bstar;
    private boolean simple;
    private double eta, cc1, cc4, cc5, d2, d3, d4, delmo, con41, x1mth2, x7thm1, mdot, argdot, nododot, omgcof, xmcof, nodecf, t2, t3, t4, t5, xlcof, aycof, senm0;

    /** 2.68: de las dos líneas de siempre (TLE). */
    static Orbita deTle(String l1, String l2) {
        if (l1.length() < 61 || l2.length() < 63 || l1.charAt(0) != '1' || l2.charAt(0) != '2') throw new IllegalArgumentException("no son las dos líneas de una órbita");
        int a = Integer.parseInt(l1.substring(18, 20).trim());
        double dia = Double.parseDouble(l1.substring(20, 32).trim());
        double ms = (primeroDe(a < 57 ? 2000 + a : 1900 + a) + dia - 1) * 86_400_000.0;
        String b = l1.substring(53, 61);      // « 98354-5» = 0,98354 por 10 elevado a -5
        double bstar = Double.parseDouble(b.charAt(0) + "0." + b.substring(1, 6).trim() + "e" + b.substring(6).trim().replace(" ", ""));
        return new Orbita(ms, Double.parseDouble(l2.substring(52, 63).trim()), Double.parseDouble("0." + l2.substring(26, 33).trim()), Double.parseDouble(l2.substring(8, 16).trim()),
                Double.parseDouble(l2.substring(17, 25).trim()), Double.parseDouble(l2.substring(34, 42).trim()), Double.parseDouble(l2.substring(43, 51).trim()), bstar);
    }

    /** Los días que hay desde el 1 de enero de 1970 hasta el 1 de enero de ese año. */
    static long primeroDe(int anio) { return 365L * (anio - 1970) + Math.floorDiv(anio - 1969, 4) - Math.floorDiv(anio - 1901, 100) + Math.floorDiv(anio - 1601, 400); }

    /** Ángulos en grados y vueltas por día, como vienen en los datos. */
    Orbita(double epocaMs, double vueltasDia, double excentricidad, double inclinacion, double nodo, double perigeo, double anomalia, double bstar) {
        this.epocaMs = epocaMs;
        ecc = excentricidad;
        inc = Math.toRadians(inclinacion);
        nodo0 = Math.toRadians(nodo);
        arg0 = Math.toRadians(perigeo);
        m0 = Math.toRadians(anomalia);
        this.bstar = bstar;
        double n0 = vueltasDia * DOS_PI / 1440;
        if (!(n0 > 0) || ecc < 0 || ecc >= 1) throw new IllegalArgumentException("los datos de la órbita no valen");
        double cosi = Math.cos(inc), cosi2 = cosi * cosi, seni = Math.sin(inc), ome2 = 1 - ecc * ecc, raiz = Math.sqrt(ome2);
        double ak = Math.pow(KE / n0, 2.0 / 3), d1 = 0.75 * J2 * (3 * cosi2 - 1) / (raiz * ome2), del = d1 / (ak * ak);
        double adel = ak * (1 - del * del - del * (1.0 / 3 + 134 * del * del / 81));
        del = d1 / (adel * adel);
        n = n0 / (1 + del);
        vueltaMin = DOS_PI / n;
        if (vueltaMin >= 225) throw new IllegalArgumentException("es una órbita alta");
        double ao = Math.pow(KE / n, 2.0 / 3), po = ao * ome2, con42 = 1 - 5 * cosi2, posq = po * po, rp = ao * (1 - ecc);
        con41 = -con42 - cosi2 - cosi2;
        simple = rp < 220 / R + 1;
        double s4 = 78 / R + 1, qoms = Math.pow((120 - 78) / R, 4), perigeoKm = (rp - 1) * R;
        if (perigeoKm < 156) {
            double s = perigeoKm < 98 ? 20 : perigeoKm - 78;
            qoms = Math.pow((120 - s) / R, 4);
            s4 = s / R + 1;
        }
        double pinv = 1 / posq, tsi = 1 / (ao - s4);
        eta = ao * ecc * tsi;
        double eta2 = eta * eta, eeta = ecc * eta, psi = Math.abs(1 - eta2), coef = qoms * Math.pow(tsi, 4), coef1 = coef / Math.pow(psi, 3.5);
        double cc2 = coef1 * n * (ao * (1 + 1.5 * eta2 + eeta * (4 + eta2)) + 0.375 * J2 * tsi / psi * con41 * (8 + 3 * eta2 * (8 + eta2)));
        cc1 = bstar * cc2;
        double cc3 = ecc > 1e-4 ? -2 * coef * tsi * J3J2 * n * seni / ecc : 0;
        x1mth2 = 1 - cosi2;
        cc4 = 2 * n * coef1 * ao * ome2 * (eta * (2 + 0.5 * eta2) + ecc * (0.5 + 2 * eta2) - J2 * tsi / (ao * psi)
                * (-3 * con41 * (1 - 2 * eeta + eta2 * (1.5 - 0.5 * eeta)) + 0.75 * x1mth2 * (2 * eta2 - eeta * (1 + eta2)) * Math.cos(2 * arg0)));
        cc5 = 2 * coef1 * ao * ome2 * (1 + 2.75 * (eta2 + eeta) + eeta * eta2);
        double cosi4 = cosi2 * cosi2, t1 = 1.5 * J2 * pinv * n, tt2 = 0.5 * t1 * J2 * pinv, tt3 = -0.46875 * J4 * pinv * pinv * n;
        mdot = n + 0.5 * t1 * raiz * con41 + 0.0625 * tt2 * raiz * (13 - 78 * cosi2 + 137 * cosi4);
        argdot = -0.5 * t1 * con42 + 0.0625 * tt2 * (7 - 114 * cosi2 + 395 * cosi4) + tt3 * (3 - 36 * cosi2 + 49 * cosi4);
        double xh = -t1 * cosi;
        nododot = xh + (0.5 * tt2 * (4 - 19 * cosi2) + 2 * tt3 * (3 - 7 * cosi2)) * cosi;
        omgcof = bstar * cc3 * Math.cos(arg0);
        xmcof = ecc > 1e-4 ? -2.0 / 3 * coef * bstar / eeta : 0;
        nodecf = 3.5 * ome2 * xh * cc1;
        t2 = 1.5 * cc1;
        xlcof = -0.25 * J3J2 * seni * (3 + 5 * cosi) / (Math.abs(cosi + 1) > 1.5e-12 ? 1 + cosi : 1.5e-12);
        aycof = -0.5 * J3J2 * seni;
        double dm = 1 + eta * Math.cos(m0);
        delmo = dm * dm * dm;
        senm0 = Math.sin(m0);
        x7thm1 = 7 * cosi2 - 1;
        if (!simple) {
            double c2 = cc1 * cc1;
            d2 = 4 * ao * tsi * c2;
            double t = d2 * tsi * cc1 / 3;
            d3 = (17 * ao + s4) * t;
            d4 = 0.5 * t * ao * tsi * (221 * ao + 31 * s4) * cc1;
            t3 = d2 + 2 * c2;
            t4 = 0.25 * (3 * d3 + cc1 * (12 * d2 + 10 * c2));
            t5 = 0.2 * (3 * d4 + 12 * cc1 * d3 + 6 * d2 * d2 + 15 * c2 * (2 * d2 + c2));
        }
    }

    private static double vuelta(double a) { a %= DOS_PI; return a < 0 ? a + DOS_PI : a; }

    /** Posición (km) y velocidad (km/s) respecto a las estrellas, a los «t» minutos de la época. null = ya no está en órbita. */
    double[] posicion(double t) {
        double xmdf = m0 + mdot * t, argdf = arg0 + argdot * t, nododf = nodo0 + nododot * t, argm = argdf, mm = xmdf, c2 = t * t;
        double nodo = nododf + nodecf * c2, ta = 1 - cc1 * t, te = bstar * cc4 * t, tl = t2 * c2;
        if (!simple) {
            double dl = omgcof * t, dm = 1 + eta * Math.cos(xmdf), q = dl + xmcof * (dm * dm * dm - delmo), c3 = c2 * t, c4 = c3 * t;
            mm = xmdf + q;
            argm = argdf - q;
            ta = ta - d2 * c2 - d3 * c3 - d4 * c4;
            te += bstar * cc5 * (Math.sin(mm) - senm0);
            tl += t3 * c3 + c4 * (t4 + t * t5);
        }
        double am = Math.pow(KE / n, 2.0 / 3) * ta * ta, nm = KE / Math.pow(am, 1.5), em = ecc - te;
        if (em >= 1 || em < -0.001) return null;
        if (em < 1e-6) em = 1e-6;
        mm += n * tl;
        double xlm = mm + argm + nodo;
        nodo = nodo % DOS_PI;
        argm = vuelta(argm);
        mm = vuelta(vuelta(xlm) - argm - nodo);
        double seni = Math.sin(inc), cosi = Math.cos(inc);
        double axn = em * Math.cos(argm), tq = 1 / (am * (1 - em * em)), ayn = em * Math.sin(argm) + tq * aycof, xl = mm + argm + nodo + tq * xlcof * axn;
        double u = vuelta(xl - nodo), eo = u, paso = 9999.9, se = 0, ce = 0;
        for (int k = 0; k < 10 && Math.abs(paso) >= 1e-12; k++) {
            se = Math.sin(eo);
            ce = Math.cos(eo);
            paso = (u - ayn * ce + axn * se - eo) / (1 - ce * axn - se * ayn);
            if (Math.abs(paso) >= 0.95) paso = paso > 0 ? 0.95 : -0.95;
            eo += paso;
        }
        double ec = axn * ce + ayn * se, es = axn * se - ayn * ce, el2 = axn * axn + ayn * ayn, pl = am * (1 - el2);
        if (pl < 0) return null;
        double rl = am * (1 - ec), rdot = Math.sqrt(am) * es / rl, rvdot = Math.sqrt(pl) / rl, be = Math.sqrt(1 - el2), tm = es / (1 + be);
        double su = am / rl * (se - ayn - axn * tm), cu = am / rl * (ce - axn + ayn * tm), s = Math.atan2(su, cu), s2 = (cu + cu) * su, cc = 1 - 2 * su * su;
        double p1 = 0.5 * J2 / pl, p2 = p1 / pl;
        double mr = rl * (1 - 1.5 * p2 * be * con41) + 0.5 * p1 * x1mth2 * cc;
        s -= 0.25 * p2 * x7thm1 * s2;
        double xn = nodo + 1.5 * p2 * cosi * s2, xi = inc + 1.5 * p2 * cosi * seni * cc;
        double mv = rdot - nm * p1 * x1mth2 * s2 / KE, rv = rvdot + nm * p1 * (x1mth2 * cc + 1.5 * con41) / KE;
        if (mr < 1) return null;
        double ss = Math.sin(s), cs = Math.cos(s), sn = Math.sin(xn), cn = Math.cos(xn), si = Math.sin(xi), ci = Math.cos(xi), mx = -sn * ci, my = cn * ci;
        double ux = mx * ss + cn * cs, uy = my * ss + sn * cs, uz = si * ss, vx = mx * cs - cn * ss, vy = my * cs - sn * ss, vz = si * cs, kv = R * KE / 60;
        return new double[]{mr * R * ux, mr * R * uy, mr * R * uz, (mv * ux + rv * vx) * kv, (mv * uy + rv * vy) * kv, (mv * uz + rv * vz) * kv};
    }

    /** Lo que ha girado la Tierra (hora sidérea de Greenwich), en radianes. */
    static double giro(double ms) {
        double t = (ms / 86_400_000.0 + 2440587.5 - 2451545.0) / 36525;
        double s = -6.2e-6 * t * t * t + 0.093104 * t * t + (876600.0 * 3600 + 8640184.812866) * t + 67310.54841;
        return vuelta(Math.toRadians(s / 240));
    }

    /** Un sitio de la Tierra: latitud y longitud en grados (sur y oeste, en negativo). */
    record Sitio(double lat, double lon, double x, double y, double z) {
        static Sitio de(double lat, double lon) {
            double f = Math.toRadians(lat), l = Math.toRadians(lon), e2 = 0.00669437999014, c = 6378.137 / Math.sqrt(1 - e2 * Math.sin(f) * Math.sin(f));
            return new Sitio(lat, lon, c * Math.cos(f) * Math.cos(l), c * Math.cos(f) * Math.sin(l), c * (1 - e2) * Math.sin(f));
        }
    }

    /** Cómo se ve desde un sitio: rumbo y altura en grados, distancia en km y a cuántos km/s se aleja (en negativo, se acerca). */
    record Vista(double rumbo, double altura, double km, double kms) {
        /** Lo que se oye aquí de algo que el satélite transmite en «hz». */
        long seOye(double hz) { return Math.round(hz * (1 - kms / LUZ)); }
        /** Dónde hay que transmitir para que al satélite le llegue en «hz». */
        long hayQueTransmitir(double hz) { return Math.round(hz / (1 - kms / LUZ)); }
    }

    Vista desde(Sitio q, double ms) {
        double[] p = posicion((ms - epocaMs) / 60_000);
        if (p == null) return null;
        double g = giro(ms), cg = Math.cos(g), sg = Math.sin(g), x = cg * p[0] + sg * p[1], y = -sg * p[0] + cg * p[1], z = p[2];
        double vx = cg * p[3] + sg * p[4] + GIRA * y, vy = -sg * p[3] + cg * p[4] - GIRA * x, vz = p[5];
        double dx = x - q.x, dy = y - q.y, dz = z - q.z, km = Math.sqrt(dx * dx + dy * dy + dz * dz), f = Math.toRadians(q.lat), l = Math.toRadians(q.lon);
        double sf = Math.sin(f), cf = Math.cos(f), sl = Math.sin(l), cl = Math.cos(l);
        double sur = sf * cl * dx + sf * sl * dy - cf * dz, este = -sl * dx + cl * dy, arriba = cf * cl * dx + cf * sl * dy + sf * dz;
        return new Vista(Math.toDegrees(vuelta(Math.atan2(este, -sur))), Math.toDegrees(Math.asin(arriba / km)), km, (dx * vx + dy * vy + dz * vz) / km);
    }

    /** Un pase por encima: cuándo sale y se pone, cuándo está más alto, a qué altura y por dónde. */
    record Pase(long sale, long alto, long pone, double altura, double rumboSale, double rumboAlto, double rumboPone) {
        long duraMs() { return pone - sale; }
    }

    /** Los pases que acaban después de «desde» y empiezan antes de «hasta». */
    java.util.List<Pase> pases(Sitio q, long desde, long hasta) {
        java.util.List<Pase> l = new java.util.ArrayList<>();
        final long paso = 30_000;
        long t = desde;
        Vista v = desde(q, t);
        if (v == null) return l;
        if (v.altura > 0) for (int k = 0; k < 120 && v != null && v.altura > 0; k++) v = desde(q, t -= paso);      // ya está encima: se busca cuándo ha salido
        boolean encima = false;
        long sale = 0;
        for (; t < hasta || encima; t += paso) {
            Vista w = desde(q, t + paso);
            if (w == null) break;
            if (!encima && w.altura > 0) { sale = cruce(q, t, t + paso, true); encima = true; }
            else if (encima && w.altura <= 0) {
                long pone = cruce(q, t, t + paso, false), a = sale, b = pone;
                encima = false;
                while (b - a > 200) {      // la altura sube y luego baja: se va cerrando por los lados
                    long x = a + (b - a) / 3, y = b - (b - a) / 3;
                    if (desde(q, x).altura < desde(q, y).altura) a = x; else b = y;
                }
                long alto = (a + b) / 2;
                Vista s = desde(q, sale), m = desde(q, alto), f = desde(q, pone);
                if (pone > desde && sale < hasta) l.add(new Pase(sale, alto, pone, m.altura, s.rumbo, m.rumbo, f.rumbo));
            }
            if (encima && t - sale > 3 * 3600_000L) break;
        }
        return l;
    }

    private long cruce(Sitio q, long a, long b, boolean saliendo) {
        while (b - a > 100) {
            long m = (a + b) / 2;
            if (desde(q, m).altura > 0 == saliendo) b = m; else a = m;
        }
        return (a + b) / 2;
    }

    private static final String[] ROSA = {"N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSO", "SO", "OSO", "O", "ONO", "NO", "NNO"};
    static String hacia(double grados) { return ROSA[(int) Math.round(grados / 22.5) % 16]; }
}
