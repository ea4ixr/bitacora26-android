package es.bitacora26.movil;

import java.math.BigInteger;
import java.security.MessageDigest;
import java.util.Arrays;

/**
 * Firma Ed25519 (RFC 8032) hecha a mano, porque los Android antiguos (versión 7 y 8) no la traen. Es la misma firma que usan
 * los PC del radioclub (java.security «Ed25519»), así sus PC aceptan lo que firma el móvil.
 * Solo se firma de vez en cuando (un socio nuevo, un cambio…), así que va bien aunque no sea la más rápida.
 */
final class Ed25519Movil {

    private Ed25519Movil() { }

    private static final BigInteger P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19));
    private static final BigInteger L = BigInteger.ONE.shiftLeft(252).add(new BigInteger("27742317777372353535851937790883648493"));
    private static final BigInteger D = BigInteger.valueOf(-121665).multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P);
    private static final BigInteger I = BigInteger.valueOf(2).modPow(P.subtract(BigInteger.ONE).shiftRight(2), P);
    private static final BigInteger[] B;
    /** Lo que va delante de la llave pública en el formato X.509 (el mismo que getEncoded() en el PC). */
    private static final byte[] PREFIJO_X509 = {0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00};

    static {
        BigInteger by = BigInteger.valueOf(4).multiply(BigInteger.valueOf(5).modInverse(P)).mod(P);
        BigInteger bx = xDeY(by, false);
        B = new BigInteger[]{bx, by, BigInteger.ONE, bx.multiply(by).mod(P)};
    }

    private static BigInteger xDeY(BigInteger y, boolean impar) {
        BigInteger yy = y.multiply(y);
        BigInteger xx = yy.subtract(BigInteger.ONE).multiply(D.multiply(yy).add(BigInteger.ONE).modInverse(P)).mod(P);
        BigInteger x = xx.modPow(P.add(BigInteger.valueOf(3)).shiftRight(3), P);
        if (!x.multiply(x).subtract(xx).mod(P).equals(BigInteger.ZERO)) x = x.multiply(I).mod(P);
        if (x.testBit(0) != impar) x = P.subtract(x);
        return x;
    }

    // Puntos en coordenadas extendidas (X, Y, Z, T)
    private static BigInteger[] sumar(BigInteger[] p, BigInteger[] q) {
        BigInteger a = p[1].subtract(p[0]).multiply(q[1].subtract(q[0])).mod(P);
        BigInteger b = p[1].add(p[0]).multiply(q[1].add(q[0])).mod(P);
        BigInteger c = BigInteger.valueOf(2).multiply(p[3]).multiply(q[3]).multiply(D).mod(P);
        BigInteger d = BigInteger.valueOf(2).multiply(p[2]).multiply(q[2]).mod(P);
        BigInteger e = b.subtract(a), f = d.subtract(c), g = d.add(c), h = b.add(a);
        return new BigInteger[]{e.multiply(f).mod(P), g.multiply(h).mod(P), f.multiply(g).mod(P), e.multiply(h).mod(P)};
    }

    private static BigInteger[] multiplicar(BigInteger[] p, BigInteger n) {
        BigInteger[] r = {BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO};
        BigInteger[] q = p;
        for (int i = 0; i < n.bitLength(); i++) {
            if (n.testBit(i)) r = sumar(r, q);
            q = sumar(q, q);
        }
        return r;
    }

    private static byte[] codificar(BigInteger[] p) {
        BigInteger zi = p[2].modInverse(P);
        BigInteger x = p[0].multiply(zi).mod(P), y = p[1].multiply(zi).mod(P);
        byte[] b = aLittle(y);
        if (x.testBit(0)) b[31] |= (byte) 0x80;
        return b;
    }

    private static byte[] aLittle(BigInteger n) {
        byte[] big = n.toByteArray(), r = new byte[32];
        for (int i = 0; i < 32 && i < big.length; i++) r[i] = big[big.length - 1 - i];
        return r;
    }

    private static BigInteger deLittle(byte[] b) {
        byte[] big = new byte[b.length + 1];
        for (int i = 0; i < b.length; i++) big[b.length - i] = b[i];
        return new BigInteger(big);
    }

    private static byte[] sha512(byte[]... partes) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-512");
        for (byte[] p : partes) md.update(p);
        return md.digest();
    }

    private static BigInteger escalar(byte[] semilla) throws Exception {
        byte[] h = Arrays.copyOf(sha512(semilla), 32);
        h[0] &= (byte) 248;
        h[31] &= 127;
        h[31] |= 64;
        return deLittle(h);
    }

    /** Llave pública (32 bytes) de una semilla de 32 bytes. */
    static byte[] publica(byte[] semilla) throws Exception {
        return codificar(multiplicar(B, escalar(semilla)));
    }

    /** La llave pública en base64, en el mismo formato que la de los PC (X.509). */
    static String publicaX509Base64(byte[] semilla) throws Exception {
        byte[] pub = publica(semilla), r = new byte[44];
        System.arraycopy(PREFIJO_X509, 0, r, 0, 12);
        System.arraycopy(pub, 0, r, 12, 32);
        return base64(r);
    }

    /** Base64 normal (con «=»), como java.util.Base64 del PC (que no está en Android 7). */
    static String base64(byte[] b) {
        final String abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < b.length; i += 3) {
            int n = (b[i] & 0xff) << 16 | (i + 1 < b.length ? (b[i + 1] & 0xff) << 8 : 0) | (i + 2 < b.length ? b[i + 2] & 0xff : 0);
            sb.append(abc.charAt(n >> 18 & 63)).append(abc.charAt(n >> 12 & 63));
            sb.append(i + 1 < b.length ? abc.charAt(n >> 6 & 63) : '=');
            sb.append(i + 2 < b.length ? abc.charAt(n & 63) : '=');
        }
        return sb.toString();
    }

    /** Base64 normal (con o sin «=») a bytes. null si no vale. */
    static byte[] deBase64(String t) {
        if (t == null) return null;
        final String abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        int buf = 0, bits = 0;
        for (char c : t.trim().toCharArray()) {
            if (c == '=') break;
            int v = abc.indexOf(c);
            if (v < 0) return null;
            buf = buf << 6 | v;
            bits += 6;
            if (bits >= 8) { bits -= 8; o.write(buf >> bits & 0xff); }
        }
        return o.toByteArray();
    }

    /** Un punto a partir de sus 32 bytes, o null si no es un punto de la curva. */
    private static BigInteger[] punto(byte[] b) {
        if (b == null || b.length != 32) return null;
        boolean impar = (b[31] & 0x80) != 0;
        byte[] c = b.clone();
        c[31] &= 0x7f;
        BigInteger y = deLittle(c);
        if (y.compareTo(P) >= 0) return null;
        BigInteger x = xDeY(y, impar);
        BigInteger xx = x.multiply(x).mod(P), yy = y.multiply(y).mod(P);
        // -x² + y² = 1 + d·x²·y²
        if (!yy.subtract(xx).mod(P).equals(BigInteger.ONE.add(D.multiply(xx).multiply(yy)).mod(P))) return null;
        if (x.signum() == 0 && impar) return null;
        return new BigInteger[]{x, y, BigInteger.ONE, x.multiply(y).mod(P)};
    }

    /**
     * Comprueba una firma como Radioclub.verificar del PC: llave pública X.509 en base64, mensaje en UTF-8 y firma en base64.
     */
    static boolean verificar(String pubX509B64, String msg, String firmaB64) {
        try {
            byte[] pk = deBase64(pubX509B64), sig = deBase64(firmaB64);
            if (pk == null || sig == null || pk.length != 44 || sig.length != 64) return false;
            for (int i = 0; i < 12; i++) if (pk[i] != PREFIJO_X509[i]) return false;
            byte[] a = Arrays.copyOfRange(pk, 12, 44), r = Arrays.copyOfRange(sig, 0, 32);
            BigInteger s = deLittle(Arrays.copyOfRange(sig, 32, 64));
            if (s.compareTo(L) >= 0) return false;
            BigInteger[] pa = punto(a), pr = punto(r);
            if (pa == null || pr == null) return false;
            byte[] m = msg.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            BigInteger h = deLittle(sha512(r, a, m)).mod(L);
            return Arrays.equals(codificar(multiplicar(B, s)), codificar(sumar(pr, multiplicar(pa, h))));
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * La llave personal de una persona en el radioclub (semilla de 32 bytes), igual que Radioclub.llavePersonal del PC:
     * llave de su contraseña (PBKDF2-HMAC-SHA256, sal «B26-SERVICIOS-1», 120.000 vueltas, como ClavesServicios.derivar)
     * y de ahí HMAC-SHA256(llave, «B26-LLAVE-PERSONAL-1\n» + operador). Así es la misma en el móvil y en sus PC.
     */
    static byte[] semillaPersonal(String clave, String operador) throws Exception {
        byte[] k = pbkdf2(clave.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                "B26-SERVICIOS-1".getBytes(java.nio.charset.StandardCharsets.UTF_8), 120_000);
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(k, "HmacSHA256"));
        return mac.doFinal(("B26-LLAVE-PERSONAL-1\n" + operador.trim().toUpperCase(java.util.Locale.ROOT)).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /** PBKDF2 con HMAC-SHA256 y 32 bytes de salida, hecho a mano (los Android 7 no traen «PBKDF2WithHmacSHA256»). */
    static byte[] pbkdf2(byte[] clave, byte[] sal, int vueltas) throws Exception {
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(clave.length == 0 ? new byte[1] : clave, "HmacSHA256"));
        if (clave.length == 0) throw new Exception("contraseña vacía");
        mac.update(sal);
        mac.update(new byte[]{0, 0, 0, 1});
        byte[] u = mac.doFinal(), t = u.clone();
        for (int i = 1; i < vueltas; i++) {
            u = mac.doFinal(u);
            for (int j = 0; j < t.length; j++) t[j] ^= u[j];
        }
        return t;
    }

    /** Firma (64 bytes) del mensaje. */
    static byte[] firmar(byte[] semilla, byte[] msg) throws Exception {
        byte[] h = sha512(semilla);
        BigInteger a = escalar(semilla);
        byte[] pub = codificar(multiplicar(B, a));
        BigInteger r = deLittle(sha512(Arrays.copyOfRange(h, 32, 64), msg)).mod(L);
        byte[] rr = codificar(multiplicar(B, r));
        BigInteger k = deLittle(sha512(rr, pub, msg)).mod(L);
        BigInteger s = r.add(k.multiply(a)).mod(L);
        byte[] firma = new byte[64];
        System.arraycopy(rr, 0, firma, 0, 32);
        System.arraycopy(aLittle(s), 0, firma, 32, 32);
        return firma;
    }
}
