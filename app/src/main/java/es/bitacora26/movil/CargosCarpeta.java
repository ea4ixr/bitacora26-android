package es.bitacora26.movil;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;

/**
 * Cargos del radioclub en su carpeta (los radioclubs que NO van por el servidor de Bitácora 26), con las mismas reglas
 * que el PC (Radioclub.java: aplicarNotaCargos, aplicarLineaCargos, papelEnCarpeta, rolTiene, permisosDeRol):
 *  - PERS: «este aparato es de la persona con la llave personal P» (firmado con P).
 *  - LLAVE: «la llave P1 pasa a ser P2» (firmado con P1): P2 sigue con los cargos de P1.
 *  - PAPEL: «la llave P es SUPER / ADMIN / SOCIO desde ahora», de un aparato con derecho (PC Radioclub, Super Admin, o un
 *    Admin con permiso ADMINS para los Admins).
 *  - NOTARIO: los cargos que tenía el servidor, firmados por él.
 *  - PERM: lo que puede cada papel (lo cambian el PC Radioclub y los Super Admin).
 * Las notas se repasan de la más antigua a la más nueva, así da igual en qué orden se hayan leído los archivos.
 * No usa nada de Android, para poder probarla en el PC.
 */
final class CargosCarpeta {

    static final String NOTARIO_PUB = "MCowBQYDK2VwAyEAUyG7dzCOMNBuXKcwdBuwI3UbX9n1yY/v/XU5/gDqatE=";
    static final String PERM_DEF_SUPER = "SOCIOS,CUOTAS,DATOS,ACTIVIDADES,CONTACTOS,LISTACB,INVITAR,ADMINS,EXPULSAR,CLAVETEMP,REGISTRO";
    static final String PERM_DEF_ADMIN = "SOCIOS,CUOTAS,DATOS,ACTIVIDADES,INVITAR,EXPULSAR,REGISTRO";
    static final String PERM_DEF_SOCIO = "";
    static final Set<String> TIPOS = new java.util.HashSet<>(java.util.Arrays.asList("PERS", "LLAVE", "PAPEL", "NOTARIO", "PERM"));

    /** Una nota leída de la carpeta (la firma de la línea ya comprobada). */
    static final class Nota {
        String tipo, clave, dev;
        long f;
        SortedMap<String, String> d;
        Nota(String tipo, String clave, String dev, long f, SortedMap<String, String> d) {
            this.tipo = tipo; this.clave = clave; this.dev = dev; this.f = f; this.d = d;
        }
    }

    private static final class Pers { String dev, llave, id; long desde; }
    private static final class Fila { String llave, papel, cuenta; long desde, hasta; }

    private final String club;   // llave del PC Radioclub (la raíz)
    private final List<Pers> pers = new ArrayList<>();
    private final List<Fila> filas = new ArrayList<>();
    private final Map<String, String> perm = new HashMap<>();

    /**
     * ¿La nota vale por sí misma? (las firmas de dentro: PERS con la llave personal, LLAVE con la anterior, NOTARIO con el
     * servidor). PAPEL y PERM valen por quién las firmó: eso se mira al repasarlas.
     */
    static boolean firmaPropiaBuena(String tipo, String clave, String dev, SortedMap<String, String> x) {
        switch (tipo) {
            case "PERS": {
                String k = v(x, "k"), id = v(x, "id");
                return clave.equals(dev) && Ed25519Movil.verificar(k, "B26-PERS\n" + dev + "\n" + k + "\n" + id, x.get("ps"));
            }
            case "LLAVE": {
                String nueva = v(x, "nueva");
                return !nueva.isEmpty() && Ed25519Movil.verificar(clave, "B26-LLAVE\n" + clave + "\n" + nueva, x.get("ps"));
            }
            case "NOTARIO": {
                byte[] b = Ed25519Movil.deBase64(v(x, "texto"));
                if (b == null) return false;
                String texto = new String(b, java.nio.charset.StandardCharsets.UTF_8);
                return Ed25519Movil.verificar(NOTARIO_PUB, texto, x.get("s")) && texto.startsWith("B26-NOTARIO-1\n");
            }
            case "PAPEL": case "PERM": return true;
            default: return false;
        }
    }

    /** Repasa todas las notas (de la más antigua a la más nueva). club = llave del PC Radioclub. */
    CargosCarpeta(String club, List<Nota> notas) {
        this.club = club == null ? "" : club;
        List<Nota> l = new ArrayList<>(notas);
        l.sort((a, b) -> Long.compare(a.f, b.f));
        for (Nota n : l) {
            try { aplicar(n); } catch (Exception ignored) { }
        }
    }

    private void aplicar(Nota n) {
        SortedMap<String, String> x = n.d;
        switch (n.tipo) {
            case "PERS": {
                Pers p = new Pers();
                p.dev = n.dev; p.llave = v(x, "k"); p.id = v(x, "id").trim().toUpperCase(Locale.ROOT); p.desde = n.f;
                pers.removeIf(o -> o.dev.equals(p.dev) && o.desde == p.desde);
                pers.add(p);
                break;
            }
            case "LLAVE": {
                String nueva = v(x, "nueva");
                List<Fila> tenia = new ArrayList<>();
                for (Fila fi : filas) if (fi.llave.equals(n.clave) && fi.desde <= n.f && (fi.hasta == 0 || fi.hasta >= n.f)) tenia.add(fi);
                for (Fila t : tenia) anadir(nueva, t.papel, n.f, 0, t.cuenta);
                break;
            }
            case "PAPEL": {
                if (club.isEmpty()) return;
                String papel = v(x, "papel");
                if (!papel.equals("SUPER") && !papel.equals("ADMIN") && !papel.equals("SOCIO")) return;
                boolean tocaSuper = "SUPER".equals(papel) || "SUPER".equals(papelDeLlave(n.clave, 0));
                if (!rolTiene(rolDe(n.dev, n.f), tocaSuper ? "PERMISOS" : "ADMINS")) return;   // quien lo mandó no podía
                for (Fila fi : filas) if (fi.llave.equals(n.clave) && fi.hasta == 0 && fi.desde <= n.f) fi.hasta = Math.max(n.f, 1);
                if (!papel.equals("SOCIO")) anadir(n.clave, papel, n.f, 0, v(x, "id").trim().toUpperCase(Locale.ROOT));
                break;
            }
            case "NOTARIO": {
                byte[] b = Ed25519Movil.deBase64(v(x, "texto"));
                String[] p = new String(b, java.nio.charset.StandardCharsets.UTF_8).split("\n", -1);
                if (p.length < 4 || !p[0].equals("B26-NOTARIO-1") || !p[1].equals(club)) return;   // de otro radioclub
                for (String fila : p[3].split(";")) {
                    String[] c = fila.split(",", -1);
                    if (c.length != 5 || c[0].isEmpty() || !(c[1].equals("SUPER") || c[1].equals("ADMIN"))) continue;
                    try { anadir(c[0], c[1], Long.parseLong(c[2]), Long.parseLong(c[3]), c[4].trim().toUpperCase(Locale.ROOT)); } catch (Exception ignored) { }
                }
                break;
            }
            case "PERM": {
                if (!rolTiene(rolDe(n.dev, n.f), "PERMISOS")) return;
                for (String rol : new String[]{"SUPER", "ADMIN", "SOCIO"}) if (x.containsKey(rol)) perm.put(rol, x.get(rol));
                break;
            }
            default:
        }
    }

    private void anadir(String llave, String papel, long desde, long hasta, String cuenta) {
        for (Fila fi : filas) if (fi.llave.equals(llave) && fi.papel.equals(papel) && fi.desde == desde) return;   // ya estaba (INSERT OR IGNORE)
        Fila fi = new Fila();
        fi.llave = llave; fi.papel = papel; fi.desde = desde; fi.hasta = hasta; fi.cuenta = cuenta == null ? "" : cuenta;
        filas.add(fi);
    }

    /** La llave personal del dueño de un aparato en ese momento (o la de su primera nota, si firmó antes de ella). */
    String llaveDeAparato(String dev, long f) {
        Pers mejor = null, primera = null;
        for (Pers p : pers) {
            if (!p.dev.equals(dev)) continue;
            if (p.desde <= f && (mejor == null || p.desde > mejor.desde)) mejor = p;
            if (primera == null || p.desde < primera.desde) primera = p;
        }
        return mejor != null ? mejor.llave : primera != null ? primera.llave : null;
    }

    /** Papel de una llave personal (SUPER, ADMIN o SOCIO). f = 0: el de ahora. */
    String papelDeLlave(String llave, long f) {
        if (llave == null || llave.isEmpty()) return "SOCIO";
        String r = "SOCIO";
        for (Fila fi : filas) {
            if (!fi.llave.equals(llave)) continue;
            boolean vale = f == 0 ? fi.hasta == 0 : fi.desde <= f && (fi.hasta == 0 || fi.hasta >= f);
            if (!vale) continue;
            if ("SUPER".equals(fi.papel)) return "SUPER";
            if ("ADMIN".equals(fi.papel)) r = "ADMIN";
        }
        return r;
    }

    /** Papel de un aparato en un momento: RC (el PC Radioclub), SUPER, ADMIN o SOCIO. */
    String rolDe(String dev, long f) {
        if (!club.isEmpty() && club.equals(dev)) return "RC";
        return papelDeLlave(llaveDeAparato(dev, f), f);
    }

    String permisosDe(String rol) {
        if ("SUPER".equals(rol)) return PERM_DEF_SUPER;   // el Super Admin lo puede todo (como el PC)
        String def = "ADMIN".equals(rol) ? PERM_DEF_ADMIN : PERM_DEF_SOCIO;
        String p = perm.get(rol);
        return p == null ? def : p;
    }

    boolean rolTiene(String rol, String permiso) {
        if ("RC".equals(rol)) return true;
        if (permiso == null) return true;
        if (permiso.equals("RC")) return false;
        if ("SUPER".equals(rol)) return true;
        if (permiso.equals("PERMISOS")) return false;
        for (String p : permisosDe(rol).split(",")) if (p.trim().equals(permiso)) return true;
        return false;
    }

    private static String sinNumero(String s) { return s == null ? "" : s.trim().toUpperCase(Locale.ROOT).replaceAll("-\\d+$", ""); }

    /** Papel actual de cada persona: indicativo o cuenta (sin el «-número» de CB) → SUPER / ADMIN. */
    Map<String, String> papelesPorPersona() {
        Map<String, String> r = new HashMap<>();
        for (Fila fi : filas) {
            if (fi.hasta != 0) continue;
            List<String> nombres = new ArrayList<>();
            nombres.add(fi.cuenta);
            for (Pers p : pers) if (p.llave.equals(fi.llave)) nombres.add(p.id);
            for (String n : nombres) {
                String ind = sinNumero(n);
                if (!ind.isEmpty() && !"SUPER".equals(r.get(ind))) r.put(ind, fi.papel);
            }
        }
        return r;
    }

    /** Las llaves personales de una persona (las de sus aparatos y las que ya tienen cargo a su nombre). */
    Set<String> llavesDe(String... nombres) {
        Set<String> ns = new java.util.HashSet<>();
        for (String n : nombres) if (!sinNumero(n).isEmpty()) ns.add(sinNumero(n));
        Set<String> r = new LinkedHashSet<>();
        for (Pers p : pers) if (ns.contains(sinNumero(p.id))) r.add(p.llave);
        for (Fila fi : filas) if (ns.contains(sinNumero(fi.cuenta))) r.add(fi.llave);
        return r;
    }

    private static String v(SortedMap<String, String> x, String k) { String s = x == null ? null : x.get(k); return s == null ? "" : s; }
}
