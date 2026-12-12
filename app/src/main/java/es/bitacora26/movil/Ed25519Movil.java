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
