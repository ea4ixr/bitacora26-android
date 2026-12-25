# Prueba de «Exportar contactos» en un Android virtual, con contactos inventados y sin conexión (nada sale del Android virtual).
import subprocess, re, time, sys, os, sqlite3, random, datetime, traceback, xml.etree.ElementTree as ET
PK = 'es.bitacora26.movil'; D = '/data/data/' + PK; OUT = 'salida'; os.makedirs(OUT, exist_ok=True)
bien = mal = 0

def corre(*a, t=120):
    return subprocess.run(a, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=t).stdout
def adb(*a, t=120): return corre('adb', *a, t=t).decode('utf-8', 'replace')
def sh(c, t=120): return adb('shell', c, t=t)
def dice(*a): print(*a, flush=True)
def ok(q, b):
    global bien, mal
    if b: bien += 1; dice('BIEN ', q)
    else: mal += 1; dice('MAL  ', q); foto('MAL_%02d' % mal)
    return b
def foto(n):
    b = subprocess.run(['adb', 'exec-out', 'screencap', '-p'], stdout=subprocess.PIPE, timeout=60).stdout
    open(f'{OUT}/{n}.png', 'wb').write(b)

class Nodo:
    def __init__(s, n):
        s.t = n.get('text') or ''; s.d = n.get('content-desc') or ''; s.c = (n.get('class') or '').split('.')[-1]; s.en = n.get('enabled') == 'true'
        x = list(map(int, re.findall(r'-?\d+', n.get('bounds') or '[0,0][0,0]'))); s.b = x; s.x = (x[0] + x[2]) // 2; s.y = (x[1] + x[3]) // 2
    def __repr__(s): return f'{s.c}«{s.t or s.d}»{s.b}'
def ve():
    for _ in range(6):
        sh('rm -f /sdcard/u.xml'); r = sh('uiautomator dump /sdcard/u.xml')
        x = subprocess.run(['adb', 'exec-out', 'cat', '/sdcard/u.xml'], stdout=subprocess.PIPE, timeout=60).stdout.decode('utf-8', 'replace')
        if x.startswith('<?xml'):
            try: return [Nodo(n) for n in ET.fromstring(x).iter('node')]
            except ET.ParseError: pass
        time.sleep(0.7)
    dice('   no se ve la pantalla:', r.strip()[:200]); return []
def busca(p, l=None):
    f = p if callable(p) else (lambda n: n.t == p or n.d == p)
    for n in (l if l is not None else ve()):
        if f(n): return n
    return None
def con(t): return lambda n: t in n.t or t in n.d
def espera(p, t=15):
    fin = time.time() + t
    while time.time() < fin:
        n = busca(p)
        if n: return n
        time.sleep(0.4)
    return None
def toca(p, t=15, q=None):
    n = p if isinstance(p, Nodo) else espera(p, t)
    if not n:
        ok(f'no se encuentra «{q or p}»: ' + ' | '.join(x.t or x.d for x in ve() if x.t or x.d)[:600], False); raise RuntimeError('no está')
    sh(f'input tap {n.x} {n.y}'); time.sleep(0.6); return n
def atras(): sh('input keyevent 4'); time.sleep(0.7)
def baja():
    w, h = tam(); sh(f'input swipe {w//2} {int(h*.75)} {w//2} {int(h*.35)} 300'); time.sleep(0.6)
def sube():
    w, h = tam()
    if boton_exportar_rapido(): sh(f'input swipe {w//2} {int(h*.35)} {w//2} {int(h*.85)} 200'); time.sleep(0.6)
def tam():
    m = re.findall(r'(\d+)x(\d+)', sh('wm size')); w, h = map(int, m[-1])
    return (h, w) if 'land' in sh("dumpsys window displays | grep -o 'land\\|port' | head -1") else (w, h)

# ---------------------------------------------------------------- contactos inventados
HOY = datetime.datetime.utcnow().date()
def f(dias): return (HOY - datetime.timedelta(days=dias)).strftime('%d/%m/%Y')
NOMB = ['ANA', 'LUIS', 'MARÍA', 'PEDRO', 'ÍÑIGO', 'ROSA', 'JOSÉ', 'BEGOÑA', 'PAUL', 'JEAN']; QTH = ['ÁVILA', 'LUGO', 'CÁDIZ', 'LOGROÑO', 'TERUEL', 'PARIS', 'BREST', 'PORTO', 'SORIA', 'CUENCA']
def contactos(n=None):
    r = random.Random(7); l = []
    if n:
        for i in range(n):
            t = datetime.datetime(2012, 1, 1) + datetime.timedelta(minutes=r.randrange(7_800_000))
            l.append(dict(indicativo=f'EA{r.randrange(1,10)}{"ABCDEFGHJK"[i%10]}{i:05d}', fecha=t.strftime('%d/%m/%Y'), hora=t.strftime('%H:%M'), banda=['40m', '20m', 'CB', '2m'][i % 4], modo='SSB'))
    else:
        for dia, cuantos in ((0, 12), (1, 3), (2, 7), (5, 4), (20, 9), (60, 5), (400, 6)):
            for i in range(cuantos):
                cb = i % 5 == 3
                l.append(dict(indicativo=(f'30DX{dia%90+10}{i}' if cb else f'{["EA1","EA5","F4","EA7","CT1"][i%5]}{"ABCDEFGHJKLM"[i%12]}{"XYZ"[dia%3]}{"PQRS"[i%4]}'), fecha=f(dia), hora=f'{23 if i == 0 else 8+i:02d}:{(i*7+3)%60:02d}', banda='CB' if cb else ['40m', '20m', '40m', '', '2m'][i % 5], modo='AM' if cb else ['SSB', 'FT8', 'CW', '', 'FM'][i % 5]))
        for i in range(30): l.append(dict(indicativo=f'EA{i%9+1}NAV{"ABCDEFGHJKLMNPQRSTUVWXYZABCDEF"[i]}', fecha=f(3 + i % 3), hora=f'{9+i%12:02d}:{i:02d}', banda='40m', modo='SSB', actividad_numeral=1, actividad='NAVIDAD ÑU 1', operador='EA0OTR' if i % 3 == 0 else 'EA4DEMO'))
    for i, q in enumerate(l):
        q.setdefault('operador', 'EA4DEMO'); q.setdefault('actividad_numeral', 0); q.setdefault('actividad', '')
        q.update(uuid=f'{i:032x}', rst_s='59', rst_r='57', nombre=NOMB[i % 10], qth=QTH[i % 10], grid='IN80', comentario='', freq={'40m': '7,110,000', '20m': '14,210,000', 'CB': '27,185,000', '2m': '145,500,000'}.get(q['banda'], ''), act_uuid='a1' if q['actividad_numeral'] else '')
    return l
def pon_datos(l, **mas):
    sh(f'am force-stop {PK}')
    c = None
    for _ in range(6):      # lo último que ha escrito Android puede estar aún en el archivo «-wal»: se traen los tres
        for x in ('', '-wal', '-shm', '-journal'):
            if os.path.exists('x.db' + x): os.remove('x.db' + x)
        for x in ('', '-wal', '-shm'): adb('pull', f'{D}/databases/bitacora26_movil.db{x}', f'x.db{x}')
        try: c = sqlite3.connect('x.db'); c.execute('DELETE FROM qsos'); c.execute('DELETE FROM actividades'); c.commit(); c.execute('PRAGMA wal_checkpoint(TRUNCATE)'); break
        except sqlite3.Error: c = None
        sh(f'am start -n {PK}/.MainActivity'); time.sleep(8); sh(f'am force-stop {PK}'); time.sleep(1)
    if c is None: raise RuntimeError('la app no ha hecho su base de datos')
    c.execute("INSERT INTO actividades (numeral,nombre,uuid,creado,datos) VALUES (1,'NAVIDAD ÑU 1','a1',1,'')")
    for q in l: c.execute(f"INSERT INTO qsos ({','.join(q)}) VALUES ({','.join('?'*len(q))})", list(q.values()))
    c.commit(); c.execute('PRAGMA journal_mode=DELETE'); c.close()
    # se escribe dentro de los archivos que ha hecho la app: así conservan su dueño y sus permisos
    adb('push', 'x.db', '/data/local/tmp/x.db'); sh(f'cat /data/local/tmp/x.db > {D}/databases/bitacora26_movil.db; rm -f {D}/databases/*-wal {D}/databases/*-shm {D}/databases/*-journal')
    p = {'operador': 'EA4DEMO', 'tipo': 'HF', 'banda': '40m', 'modo': 'SSB', 'actDatosPedidos': True, **mas}
    x = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n" + ''.join(f'<boolean name="{k}" value="{str(v).lower()}" />\n' if isinstance(v, bool) else f'<string name="{k}">{v}</string>\n' for k, v in p.items()) + '</map>\n'
    open('p.xml', 'w').write(x); adb('push', 'p.xml', '/data/local/tmp/p.xml'); sh(f'cat /data/local/tmp/p.xml > {D}/shared_prefs/bitacora26.xml; rm -f {D}/shared_prefs/*.bak'); sh(f'rm -rf {D}/cache/exportar')
def abre():
    sh('cmd statusbar collapse'); sh(f'am start -n {PK}/.MainActivity')
    if not ok('la app se abre', espera('Más', 25) is not None): dice('CIERRE:\n' + '\n'.join(x[-260:] for x in sh('logcat -d -b crash').split('\n')[:45])); dice(sh(f'dumpsys activity activities | grep -i resumed | head -3; ls -laZ {D}/databases {D}/shared_prefs'))
    for _ in range(3):
        n = busca(lambda n: n.t in ('No permitir', "Don't allow", 'Don’t allow', 'Ahora no'))
        if n: toca(n)
def exportar_todo():
    toca('Más'); time.sleep(0.5)
    for _ in range(8):
        n = busca(lambda n: n.t.startswith('Exportar '))
        if n and n.b[3] < tam()[1] * 0.86: toca(n); return
        baja()
    raise RuntimeError('no está Exportar en Más')
def archivos(): return [x for x in sh(f'ls -t {D}/cache/exportar 2>/dev/null').split('\n') if x.strip().endswith('.adi')]
def el_adi(n):
    a = archivos(); adb('pull', f'{D}/cache/exportar/{a[0].strip()}', f'{OUT}/{n}.adi') if a else None
    return (a[0].strip(), open(f'{OUT}/{n}.adi', encoding='utf-8').read()) if a else ('', '')
def llamadas(t): return re.findall(r'<CALL:\d+>(\S+)', t)
def boton_exportar(): return espera(lambda n: n.c == 'Button' and (n.t.startswith('Exportar ') or n.t == 'Marca algún contacto'))
def exporta(n):
    sh(f'rm -rf {D}/cache/exportar'); toca(boton_exportar()); time.sleep(2.5); foto(n + '_compartir'); r = el_adi(n)
    for _ in range(3):
        if boton_exportar_rapido(): break
        atras()
    return r
def boton_exportar_rapido(): return busca(lambda n: n.t == 'Exportar contactos')
def elige_dias(q):
    sube(); toca(lambda n: n.c == 'Button' and any(n.t.startswith(x) for x in ('Todos los días', 'Hoy', 'Ayer', 'Últimos', 'Este ', 'Entre', 'Los que yo')), q='botón de los días'); toca(q); time.sleep(0.5)
def cuantos(): return boton_exportar().t
def prueba(nombre, fn):
    dice('=====', nombre)
    try: fn()
    except Exception as e:
        ok(f'{nombre}: {e}', False); traceback.print_exc(); dice(' | '.join(x.t or x.d for x in ve() if x.t or x.d)[:900])

# ---------------------------------------------------------------- las pruebas
TODOS = contactos(); viejo = {}
def orden(l): return sorted(l, key=lambda q: (q['fecha'][6:], q['fecha'][3:5], q['fecha'][:2], q['hora'], q['uuid']))
def como_la_049():
    pon_datos(TODOS); abre(); exportar_todo(); time.sleep(2.5); viejo['todo'] = el_adi('v049_todo')[1]; atras()
    toca('Más'); toca(con('Mis actividades')); toca(con('NAVIDAD')); toca('Exportar ADI y compartir'); toca('Exportar' if busca('Exportar') else 'EXPORTAR'); time.sleep(2.5); viejo['act'] = el_adi('v049_act')[1]
    ok(f'la 0.49 exporta {len(llamadas(viejo["todo"]))} y {len(llamadas(viejo["act"]))}', len(llamadas(viejo['todo'])) == len(TODOS) and len(llamadas(viejo['act'])) == 30)
def igual(a, b): return re.sub(r'<PROGRAMVERSION:4>\S+', '', a) == re.sub(r'<PROGRAMVERSION:4>\S+', '', b)
def todo_igual():
    pon_datos(TODOS); abre(); exportar_todo(); ok('sale «Exportar contactos»', espera('Exportar contactos') is not None); foto('01_al_abrir')
    ok('van todos: ' + cuantos(), cuantos() == f'Exportar {len(TODOS)} contactos'); n, t = exporta('02_todo'); ok('el nombre de siempre: ' + n, re.fullmatch(r'bitacora26_movil_\d{8}_\d{4}\.adi', n)); ok('el archivo es igual que el de la 0.49, letra por letra', igual(t, viejo['todo']) and len(llamadas(t)) == len(TODOS))
    ok('al volver sigue abierta', boton_exportar_rapido() is not None)
def por_dias():
    elige_dias('Hoy'); foto('03_hoy'); suyos = [q for q in TODOS if q['fecha'] == f(0)]; ok('hoy: ' + cuantos(), cuantos() == f'Exportar {len(suyos)} contactos')
    n, t = exporta('04_hoy'); ok('nombre con el día: ' + n, n == f'bitacora26_movil_{HOY.isoformat()}.adi'); ok('los de hoy', sorted(llamadas(t)) == sorted(q['indicativo'] for q in suyos)); ok('con su operador', t.count('<OPERATOR:7>EA4DEMO') == len(suyos))
    fila = espera(lambda n: n.d.endswith(', marcado')); quien = fila.d.split(',')[0]; toca(fila); foto('05_quitado_uno'); ok('se quita uno: ' + cuantos(), cuantos() == f'Exportar {len(suyos)-1} contactos'); ok('el día lo dice', busca(con(f'{len(suyos)-1} de {len(suyos)} contactos')) is not None)
    n, t = exporta('06_menos_uno'); ok(f'no va {quien}', quien not in llamadas(t) and len(llamadas(t)) == len(suyos) - 1)
    elige_dias('Ayer'); ok('ayer: ' + cuantos(), cuantos() == 'Exportar 3 contactos'); elige_dias('Últimos 7 días'); ok('7 días: ' + cuantos(), cuantos() == f"Exportar {sum(1 for q in TODOS if q['fecha'] in [f(i) for i in range(7)])} contactos"); foto('07_siete')
    d = espera(lambda n: n.d.startswith('Ver los contactos del ')); toca(d); foto('08_un_dia_abierto'); ok('se abre un día', busca(lambda n: n.d.startswith('Ocultar los contactos')) is not None); toca(lambda n: n.d.startswith('Ocultar los contactos'), q='Ocultar')
def los_que_marque():
    elige_dias('Los que yo marque'); b = boton_exportar(); ok('ninguno: ' + b.t, b.t == 'Marca algún contacto' and not b.en); foto('09_yo_marco')
    dias = [n for n in ve() if ', ninguno marcado de ' in n.d]; toca(dias[0]); toca(dias[1]); ok('dos días: ' + cuantos(), cuantos() == 'Exportar 15 contactos'); foto('10_dos_dias')
    n, t = exporta('11_dos_dias'); ok('nombre con los dos: ' + n, n == f'bitacora26_movil_{(HOY-datetime.timedelta(days=1)).isoformat()}_a_{HOY.isoformat()}.adi' and len(llamadas(t)) == 15)
    toca('Ninguno' if busca('Ninguno') else 'Quitar la marca a todos los que se ven'); ok('ninguno', cuantos() == 'Marca algún contacto'); toca('Todos' if busca('Todos') else 'Marcar todos los que se ven'); ok('todos: ' + cuantos(), cuantos() == f'Exportar {len(TODOS)} contactos')
def entre_fechas():
    elige_dias('Entre dos fechas'); foto('12_entre'); ok('salen las dos fechas', busca(f(400)) is not None and busca(f(0)) is not None); toca(f(400)); time.sleep(1); foto('13_calendario'); atras(); ok('sigue', boton_exportar_rapido() is not None)
def bandas():
    elige_dias('Todos los días'); toca(con('Todas las bandas')); time.sleep(0.5); foto('14_bandas'); toca('CB'); toca(lambda n: n.t.lower() == 'aceptar', q='Aceptar'); sin = [q for q in TODOS if q['banda'] and q['banda'] != 'CB']; ok(f'sin la CB: {cuantos()} ({len(sin)})', cuantos() == f'Exportar {len(sin)} contactos'); foto('15_sin_cb')
    toca(lambda n: n.c == 'Button' and ('m, ' in n.t or 'bandas' in n.t), q='bandas'); toca(lambda n: n.t.lower() == 'todas', q='Todas'); ok('todas otra vez', cuantos() == f'Exportar {len(TODOS)} contactos')
def buscar():
    toca(lambda n: n.c == 'EditText', q='Buscar'); sh('input text LUGO'); time.sleep(1.2); foto('16_buscando'); ok('las marcas se quedan: ' + cuantos(), cuantos() == f'Exportar {len(TODOS)} contactos'); toca(con('Marcar solo los que ves')); v = [q for q in TODOS if q['qth'] == 'LUGO']; ok(f'solo esos: {cuantos()} ({len(v)})', cuantos() == f'Exportar {len(v)} contactos'); foto('17_solo_estos')
    n, t = exporta('18_lugo'); ok('van esos', sorted(llamadas(t)) == sorted(q['indicativo'] for q in v))
def girar():
    antes = cuantos(); sh('settings put system accelerometer_rotation 0; settings put system user_rotation 1'); time.sleep(4); foto('19_girado'); ok('al girar no se pierde lo marcado: ' + cuantos(), cuantos() == antes and busca('LUGO') is not None)
    sh('settings put system user_rotation 0'); time.sleep(4); ok('y al volver tampoco: ' + cuantos(), cuantos() == antes); toca(lambda n: n.d == 'Borrar lo que se busca', q='✕'); ok('borrar lo buscado', cuantos() == antes); toca(lambda n: n.d == 'Volver', q='‹'); ok('se cierra', espera('Más') is not None and not boton_exportar_rapido())
def desde_mi_log():
    toca('Mi LOG'); time.sleep(1); foto('20_mi_log'); m = busca(lambda n: n.t.strip() == '⋮'); toca(m) if m else ok('no está ⋮', False); time.sleep(0.5); foto('21_menu'); toca(con('Exportar contactos'), q='Exportar contactos'); ok('desde Mi LOG', espera('Exportar contactos') is not None and cuantos() == f'Exportar {len(TODOS)} contactos'); atras(); ok('atrás la cierra', not boton_exportar_rapido())
def actividad():
    toca('Más'); toca(con('Mis actividades')); toca(con('NAVIDAD')); toca('Exportar ADI y compartir'); time.sleep(1); foto('22_actividad'); ok('actividad: ' + cuantos(), cuantos() == 'Exportar 30 contactos')
    n, t = exporta('23_act'); ok('nombre: ' + n, re.fullmatch(r'actividad_NAVIDAD_U_1_\d{8}_\d{4}\.adi', n)); ok('igual que la 0.49, letra por letra', igual(t, viejo['act']))
    toca(con('Todos los operadores')); foto('24_operadores'); toca('EA0OTR'); ok('un operador: ' + cuantos(), cuantos() == 'Exportar 10 contactos'); n, t = exporta('25_otr'); ok('nombre con el operador: ' + n, re.fullmatch(r'actividad_NAVIDAD_U_1_EA0OTR_\d{8}_\d{4}\.adi', n) and t.count('<OPERATOR:6>EA0OTR') == 10); atras()
def pantallas():
    for n, w, h, dens, letra in (('26_pequena', 720, 1280, 320, 1.0), ('27_letra_grande', 1080, 2340, 420, 1.3), ('28_pequena_letra', 720, 1280, 320, 1.3), ('29_tablet', 1600, 2560, 320, 1.0)):
        sh(f'am force-stop {PK}; wm size {w}x{h}; wm density {dens}; settings put system font_scale {letra}'); time.sleep(3); abre(); exportar_todo(); time.sleep(0.8); foto(n); b = boton_exportar(); ok(f'{n}: el botón se ve entero {b.b}', b.b[3] <= h and b.t == f'Exportar {len(TODOS)} contactos')
        elige_dias('Entre dos fechas'); foto(n + '_entre'); toca(lambda x: x.c == 'EditText', q='Buscar'); sh('input text EA1'); time.sleep(1.5); foto(n + '_teclado'); b = boton_exportar(); ok(f'{n}: con el teclado, el botón sigue a la vista {b.b}', b.b[3] - b.b[1] > 40)
    sh('wm size reset; wm density reset; settings put system font_scale 1.0'); time.sleep(3)
def hora_local():
    sh('setprop persist.sys.timezone Europe/Madrid; am broadcast -a android.intent.action.TIMEZONE_CHANGED --es time-zone Europe/Madrid'); pon_datos(TODOS, verLocal=True); abre(); exportar_todo(); time.sleep(0.6); foto('30_hora_local'); ok('dice que es hora local', busca(con('hora local')) is not None)
    elige_dias('Los que yo marque'); fecha = HOY + datetime.timedelta(days=1); n = busca(con(fecha.strftime('%d/%m/%Y'))); ok('el de las 23 UTC de hoy sale mañana', n is not None)
    if n: toca(n); a, t = exporta('31_local'); ok('y en el archivo va en UTC: ' + a, len(llamadas(t)) == 1 and f'<QSO_DATE:8>{HOY.strftime("%Y%m%d")}' in t and '<TIME_ON:6>23' in t)
def muchos():
    l = contactos(15000); pon_datos(l); abre(); toca('Más'); time.sleep(0.5)
    for _ in range(8):
        n = busca(lambda n: n.t.startswith('Exportar '))
        if n and n.b[3] < tam()[1] * 0.86: break
        baja()
    t0 = time.time(); sh(f'input tap {n.x} {n.y}'); b = espera(lambda n: n.t == 'Exportar 15.000 contactos', 40); s = time.time() - t0; foto('32_15000'); ok(f'15.000 contactos: sale en {s:.1f} s (en el Android virtual, con la búsqueda de la pantalla incluida)', b is not None and s < 15)
    toca(lambda n: ', marcados los ' in n.d, q='un día'); ok('marcar responde: ' + cuantos(), cuantos() != 'Exportar 15.000 contactos'); t0 = time.time(); n, t = exporta('33_15000'); ok(f'exporta {len(llamadas(t))}', len(llamadas(t)) > 14900); os.remove(f'{OUT}/33_15000.adi')

adb('root'); time.sleep(3); adb('wait-for-device'); sh('svc wifi disable; svc data disable; settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0; settings put secure show_ime_with_hard_keyboard 1')
sh('setprop persist.sys.locale es-ES; setprop ctl.restart zygote'); time.sleep(12)
for _ in range(60):
    if sh('getprop sys.boot_completed').strip() == '1' and 'package' in sh('service check package'): break
    time.sleep(2)
time.sleep(12); adb('root'); time.sleep(2); adb('wait-for-device')
for _ in range(10):      # sin conexión de verdad: nada puede llegar al servidor de Bitácora 26
    sh('cmd connectivity airplane-mode enable; svc wifi disable; svc data disable'); time.sleep(3)
    red = sh('ping -c 1 -W 2 bitacora26.es'); dice('red:', red.strip()[:100], '·', sh('dumpsys connectivity | grep -i "default network" | head -2').strip()[:120])
    if 'unknown host' in red: break      # el Android virtual no tiene ni los nombres de internet (-dns-server)
else: dice('sigue habiendo conexión: no se prueba'); sys.exit(1)
dice('sin conexión'); sh('setenforce 0'); sh('input keyevent 82; wm dismiss-keyguard'); dice(sh('getprop ro.build.version.release; getprop persist.sys.locale; wm size; wm density'))
nuevo = [x for x in sys.argv[1:] if x.endswith('.apk')]
dice(adb('install', '-r', '-g', nuevo[0], t=300)); prueba('como la 0.49', como_la_049); adb('uninstall', PK); sh('logcat -c')
dice(adb('install', '-r', '-g', nuevo[1], t=300))
for n, fn in (('todo igual', todo_igual), ('por días', por_dias), ('los que yo marque', los_que_marque), ('entre fechas', entre_fechas), ('bandas', bandas), ('buscar', buscar), ('girar', girar), ('desde Mi LOG', desde_mi_log), ('actividad', actividad), ('pantallas', pantallas), ('hora local', hora_local), ('muchos', muchos)): prueba(n, fn)
g = sh('logcat -d', t=200); open(f'{OUT}/logcat.txt', 'w').write('\n'.join(x for x in g.split('\n') if PK in x or 'AndroidRuntime' in x or 'WindowLeaked' in x or 'ANR' in x)[-400000:])
ok('ningún cierre de la app', 'FATAL EXCEPTION' not in g); ok('ni parada', f'ANR in {PK}' not in g); dice('   ventanas sin cerrar:', g.count('WindowLeaked'))
dice(f'   {bien} BIEN, {mal} MAL')
try:      # unas cuantas fotos, pequeñas, en el registro (desde fuera no se pueden bajar de otra forma)
    from PIL import Image
    import base64, io
    for n in sorted(os.listdir(OUT)):
        if not n.endswith('.png') or not (n.startswith('MAL') or n[:2] in ('01', '16', '17', '19', '20', '21', '26', '27', '28')): continue
        i = Image.open(f'{OUT}/{n}').convert('RGB'); i.thumbnail((430, 930)); s = io.BytesIO(); i.save(s, 'JPEG', quality=62); x = base64.b64encode(s.getvalue()).decode()
        for k in range(0, len(x), 6000): dice(f'F|{n}|{k//6000}|{x[k:k+6000]}')
except Exception as e: dice('sin fotos:', e)
dice('FIN')
