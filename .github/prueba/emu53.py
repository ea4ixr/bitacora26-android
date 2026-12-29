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


# Móvil 0.52 en un Android virtual, sin conexión a internet, con contactos inventados y un QRZ.com y unas listas de POTA y SOTA de mentira (en este ordenador).
import http.server, threading, json, urllib.parse
HOY = datetime.datetime.utcnow().date()
def f(dias): return (HOY - datetime.timedelta(days=dias)).strftime('%d/%m/%Y')
pedidos = []
FICHAS = {'HB0QRU': ('URS', 'DEMO', 'VADUZ', 'JN47SC'), 'EA1QAB': ('PEPE', 'PRUEBA', 'LUGO', 'IN73AA'), 'DL0QRP': ('HANS', 'TEST', 'BERLIN', 'JO62AA')}
def iso(s): return (datetime.datetime.utcnow() - datetime.timedelta(seconds=s)).strftime('%Y-%m-%dT%H:%M:%S')
class H(http.server.BaseHTTPRequestHandler):
    def log_message(s, *a): pass
    def do_GET(s):
        u = urllib.parse.unquote(s.path); pedidos.append(u); c = 200; r = ''
        if u.startswith('/xml/current/?username'): r = '<QRZDatabase><Session><Key>k1</Key></Session></QRZDatabase>'
        elif u.startswith('/xml/current/'):
            q = u.split('callsign=')[1]; x = FICHAS.get(q)
            r = f'<QRZDatabase><Callsign><call>{q}</call><fname>{x[0]}</fname><name>{x[1]}</name><addr2>{x[2]}</addr2><grid>{x[3]}</grid></Callsign><Session><Key>k1</Key></Session></QRZDatabase>' if x else f'<QRZDatabase><Session><Key>k1</Key><Error>Not found: {q}</Error></Session></QRZDatabase>'
        elif u == '/pota': r = json.dumps([dict(spotId=1, activator='HB0QRU/P', frequency='7154', mode='SSB', reference='CH-0014', parkName=None, spotTime=iso(90), spotter='EA0DEM', comments='5-9 en Lugo', name='Región de Prueba', grid4='JN36', grid6='JN36xn'), dict(spotId=2, activator='EA5QAC', frequency='14044', mode='CW', reference='ES-0002', spotTime=iso(200), spotter='X1X', comments='', name='Parque Dos con un nombre bien largo para ver cómo queda', grid4='IM98', grid6='IM98aa')])
        elif u == '/sota_epoch': r = '"m1"'
        elif u == '/sota': r = json.dumps([dict(id=1, timeStamp=iso(100), comments='de prueba', callsign='EA0DEM', associationCode='HB', summitCode='BE-123', activatorCallsign='HB0QRU/P', frequency='14.285', mode='SSB', summitDetails='Monte Prueba, 2000m, 6 points')])
        elif u == '/cima/HB/BE-123': r = json.dumps(dict(summitCode='BE-123', latitude=46.55, longitude=7.98, locator='JN36XN'))
        else: c = 404
        b = r.encode(); s.send_response(c); s.send_header('Content-Length', str(len(b))); s.end_headers(); s.wfile.write(b)
threading.Thread(target=http.server.ThreadingHTTPServer(('127.0.0.1', 8099), H).serve_forever, daemon=True).start()

ACT = [(1, 'CONCURSO #1', 'a1', dict(tipo='SIMPLE', banda='40m', modo='SSB')), (2, 'PUNTOS #2', 'a2', dict(tipo='PUNTOS', puntos='BANDA\t20m\t2\nMODO\tFT8\t1\n')), (3, 'VERTICAL CB #3', 'a3', dict(tipo='SIMPLE', banda='CB', modo=''))]
def q(ind, dias, hora, banda, modo, **m):
    return dict(dict(indicativo=ind, fecha=f(dias), hora=hora, banda=banda, modo=modo, rst_s='59', rst_r='57', nombre='', qth='', grid='', comentario='', freq='', actividad_numeral=0, actividad='', act_uuid='', operador='EA4DEMO', qsl=0, conf='', creado=1, f=1), **m)
QS = [q('EA1QAB', d, h, b, m, nombre='PEPE', qth='LUGO', grid='IN73AA') for d, h, b, m in ((0, '08:15', '40m', 'SSB'), (3, '19:40', '20m', 'FT8'), (12, '10:05', '40m', 'CW'), (40, '21:30', '15m', 'SSB'), (90, '07:55', '20m', 'FT8'), (200, '18:20', '10m', 'SSB'), (400, '12:00', '80m', 'SSB'))]
QS += [q('EA7PAP', 5, '10:00', '20m', 'SSB', qsl=128 | 256), q('EA3ENV', 6, '10:00', '20m', 'SSB', qsl=64 | 256), q('EA2LOT', 7, '10:00', '20m', 'SSB', qsl=8), q('EA9NOC', 1, '23:30', '40m', 'SSB')]
def trae():
    for x in ('', '-wal', '-shm', '-journal'):
        if os.path.exists('x.db' + x): os.remove('x.db' + x)
    for x in ('', '-wal', '-shm'): adb('pull', f'{D}/databases/bitacora26_movil.db{x}', f'x.db{x}')
def bd(sql):
    for _ in range(5):
        trae()
        try: c = sqlite3.connect('x.db'); r = c.execute(sql).fetchall(); c.close(); return r
        except sqlite3.Error as e: dice('   base de datos:', e); time.sleep(1)
    return []
def pon(l, **mas):
    sh(f'am force-stop {PK}'); c = None
    for _ in range(6):
        trae()
        try:
            c = sqlite3.connect('x.db')
            for t in ('qsos', 'actividades', 'lista_cb', 'pendientes'): c.execute('DELETE FROM ' + t)
            c.commit(); c.execute('PRAGMA wal_checkpoint(TRUNCATE)'); break
        except sqlite3.Error as e: dice('   ', e); c = None
        sh(f'am start -n {PK}/.MainActivity'); time.sleep(8); sh(f'am force-stop {PK}'); time.sleep(1)
    if c is None: raise RuntimeError('la app no ha hecho su base de datos')
    for n, nom, u, d in ACT: c.execute('INSERT INTO actividades (numeral,nombre,uuid,creado,datos) VALUES (?,?,?,1,?)', (n, nom, u, urllib.parse.urlencode(d)))
    for i, x in enumerate(l): x = dict(x, uuid=f'{i:032x}'); c.execute(f"INSERT INTO qsos ({','.join(x)}) VALUES ({','.join('?'*len(x))})", list(x.values()))
    c.execute("INSERT INTO lista_cb VALUES ('30QAB001','ANA','SORIA')")
    c.commit(); c.execute('PRAGMA journal_mode=DELETE'); c.close()
    adb('push', 'x.db', '/data/local/tmp/x.db'); sh(f'cat /data/local/tmp/x.db > {D}/databases/bitacora26_movil.db; rm -f {D}/databases/*-wal {D}/databases/*-shm {D}/databases/*-journal')
    p = {'operador': 'EA4DEMO', 'tipo': 'HF', 'banda': '40m', 'modo': 'SSB', 'actDatosPedidos': True, 'qrzUsuario': 'demo', 'qrzClave': 'demo', **mas}
    def una(k, v): return f'<boolean name="{k}" value="{str(v).lower()}" />\n' if isinstance(v, bool) else f'<int name="{k}" value="{v}" />\n' if isinstance(v, int) else f'<string name="{k}">{v}</string>\n'
    open('p.xml', 'w').write("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n" + ''.join(una(k, v) for k, v in p.items()) + '</map>\n')
    adb('push', 'p.xml', '/data/local/tmp/p.xml'); sh(f'cat /data/local/tmp/p.xml > {D}/shared_prefs/bitacora26.xml; rm -f {D}/shared_prefs/*.bak')
def abre():
    sh('cmd statusbar collapse'); sh(f'am start -n {PK}/.MainActivity')
    if not ok('la app se abre', espera('Más', 25) is not None): dice('CIERRE:\n' + '\n'.join(x[-260:] for x in sh('logcat -d -b crash').split('\n')[:45]))
    for _ in range(3):
        n = busca(lambda n: n.t in ('No permitir', "Don't allow", 'Don’t allow', 'Ahora no'))
        if n: toca(n)
def prueba(nombre, fn):
    dice('=====', nombre)
    try: fn()
    except Exception as e: ok(f'{nombre}: {e}', False); traceback.print_exc(); dice(' | '.join(x.t or x.d for x in ve() if x.t or x.d)[:900])
def campos(): return [n for n in ve() if n.c == 'EditText']
def escribe(t):      # el indicativo es el primer campo; se borra lo que haya
    n = campos()[0]; toca(n); sh('input keyevent KEYCODE_MOVE_END'); sh('input keyevent ' + ' '.join(['67'] * 14)); sh('input text ' + t); time.sleep(2.2); sin_teclado()
def sin_teclado():
    if 'mInputShown=true' in sh('dumpsys input_method | grep mInputShown'): atras()
def en_pantalla(p, n=8):
    for _ in range(n):
        x = busca(p)
        if x and x.b[3] < tam()[1] * 0.9: return x
        baja()
    return busca(p)
def guarda(): toca(en_pantalla('Guardar contacto'), q='Guardar contacto'); time.sleep(1.2)
def elige(t):      # las bandas y los modos van en una fila que se desliza con el dedo
    p = lambda n: n.c == 'Button' and n.t == t
    if t[0].isdigit() and not busca(p):
        x = en_pantalla(lambda n: n.c == 'Button' and re.fullmatch(r'\d+m', n.t))
        for a, b in ((0.25, 0.85), (0.25, 0.85), (0.85, 0.25), (0.85, 0.25), (0.85, 0.25)):
            if not x or busca(p): break
            sh(f'input swipe {int(tam()[0]*a)} {x.y} {int(tam()[0]*b)} {x.y} 300'); time.sleep(0.6)
    toca(en_pantalla(p), q=t)
def txt(): return ' ¦ '.join(x.t for x in ve() if x.t)
def nuevo(**m): pon(QS, **m); abre(); toca('Contacto'); time.sleep(0.6)

def veces():
    nuevo(); escribe('EA1QAB'); t = txt(); foto('01_ya_trabajado'); ok('dice cuántas veces', '7 contactos anteriores:' in t); n = busca(con('… y 2 más')); ok('con fecha, hora, banda y modo de las 5 últimas: ' + (n.t.replace('\n', ' / ') if n else ''), n is not None and n.t.split('\n')[0].split() == [f(0), '08:15', 'UTC', '·', '40m', '·', 'SSB'] and len(n.t.split('\n')) == 6)
    escribe('EA8ZZZ'); ok('uno nuevo: ' + str('Nuevo: no lo tienes en el LOG' in txt()), 'Nuevo: no lo tienes en el LOG' in txt() and busca(con('más antiguo')) is None)
def portables():
    nuevo(); escribe('EA1QAB/P'); c = campos(); ok('EA1QAB/P: sus datos de casa: ' + str([x.t for x in c[1:4]]), [x.t for x in c[1:4]] == ['PEPE', 'LUGO', 'IN73AA']); foto('02_portable')
    escribe('HB0QRU/P'); time.sleep(1.5); c = campos(); ok('HB0QRU/P, de QRZ.com: ' + str([x.t for x in c[1:4]]), [x.t for x in c[1:4]] == ['URS DEMO', 'VADUZ', 'JN47SC'])
    escribe('EA8/DL0QRP'); time.sleep(1.5); c = campos(); ok('EA8/DL0QRP: solo el nombre: ' + str([x.t for x in c[1:3]]), c[1].t == 'HANS TEST' and 'BERLIN' not in c[2].t)
def otra_banda():      # hasta la 0.51 se guardaba con la banda que había al abrir la pantalla
    nuevo(); escribe('EA5QAC'); elige('20m'); foto('16_otra_banda'); guarda(); r = bd("SELECT banda,modo FROM qsos WHERE indicativo='EA5QAC'"); ok('se cambia de banda con su botón: ' + str(r), r == [('20m', 'SSB')])
    escribe('EA5QAD'); elige('40m'); elige('CW'); guarda(); r = bd("SELECT banda,modo FROM qsos WHERE indicativo='EA5QAD'"); ok('otra vez a 40 m, en CW: ' + str(r), r == [('40m', 'CW')])
    escribe('EA5QAE'); toca(en_pantalla(lambda n: n.c == 'EditText' and n.t == '7.105'), q='Frecuencia'); sh('input text 21.250'); time.sleep(0.8); sin_teclado(); guarda(); t = txt(); r = bd("SELECT banda,freq FROM qsos WHERE indicativo='EA5QAE'"); ok('se escribe una frecuencia de otra banda: ' + str(r) + ('' if r else ' ' + t[:400]), len(r) == 1 and r[0][0] == '15m' and r[0][1].startswith('21')); foto('17_frecuencia')
def actividad():
    nuevo(actividad=1); escribe('EA5QAC'); elige('20m'); guarda(); t = txt(); foto('03_no_entra'); ok('avisa: ' + t[:230], 'solo admite 40m en SSB, y este contacto es de 20m en SSB' in t); toca('VOLVER' if busca('VOLVER') else 'Volver'); ok('volver: no guarda nada', bd("SELECT COUNT(*) FROM qsos WHERE indicativo='EA5QAC'")[0][0] == 0)
    guarda(); toca('SOLO EN EL LOG' if busca('SOLO EN EL LOG') else 'Solo en el LOG'); time.sleep(1.5); r = bd("SELECT banda,modo,actividad_numeral,COALESCE(act_uuid,'') FROM qsos WHERE indicativo='EA5QAC'"); ok('solo en el LOG: ' + str(r), r == [('20m', 'SSB', 0, '')])
    escribe('EA5QAC'); elige('40m'); guarda(); r = bd("SELECT banda,actividad_numeral,act_uuid FROM qsos WHERE indicativo='EA5QAC' ORDER BY id"); ok('en 40 m entra: ' + str(r), r[-1] == ('40m', 1, 'a1') and len(r) == 2)
    escribe('EA5QAC'); guarda(); t = txt(); foto('04_repetido'); ok('repetido: ' + t[:200], 'Hoy ya has apuntado a EA5QAC en 40m en SSB' in t and 'No cuenta dos veces' in t); toca('VOLVER' if busca('VOLVER') else 'Volver'); ok('no se ha guardado', len(bd("SELECT 1 FROM qsos WHERE indicativo='EA5QAC'")) == 2)
def cb():
    nuevo(actividad=3, tipo='CB', modo='AM'); escribe('30QAB999'); guarda(); escribe('30QAB001'); time.sleep(0.5); foto('05_cb'); guarda(); r = dict(bd("SELECT indicativo, comentario FROM qsos WHERE banda='CB'")); ok('el que no está en la lista, «CONTACTO SIN REGISTRAR»: ' + str(r), r == {'30QAB999': 'CONTACTO SIN REGISTRAR', '30QAB001': ''}); ok('los dos en la actividad', [x[0] for x in bd("SELECT actividad_numeral FROM qsos WHERE banda='CB'")] == [3, 3])
def ft8():
    nuevo(actividad=2)
    for ind, hz in (('EA6FTA', 14075500), ('EA6FTB', 7075500), ('EA6FTA', 14075500)): sh(f"am start --activity-single-top -n {PK}/.MainActivity --es prueba '{ind};IN80;-05;-07;{hz};FT8'"); time.sleep(3.2); foto('06_ft8_' + ind)
    r = bd("SELECT indicativo,banda,modo,actividad_numeral FROM qsos WHERE indicativo LIKE 'EA6FT%' ORDER BY id"); ok('FT8 con una actividad de 20 m: entra el de 20 m, y ni el de 40 m ni el repetido: ' + str(r), r == [('EA6FTA', '20m', 'FT8', 2), ('EA6FTB', '40m', 'FT8', 0), ('EA6FTA', '20m', 'FT8', 0)])
    nuevo(); sh(f"am start --activity-single-top -n {PK}/.MainActivity --es prueba 'EA1QAB/P;IN73;-05;-07;14075500;FT8'"); time.sleep(3); r = bd("SELECT nombre,qth,grid,actividad_numeral FROM qsos WHERE indicativo='EA1QAB/P'"); ok('FT8 con un portable y sin actividad: ' + str(r), r == [('PEPE', 'LUGO', 'IN73AA', 0)])
def papel():
    pon(QS); abre(); toca('Más'); toca(en_pantalla(lambda n: n.t == 'Confirmaciones'), q='Confirmaciones'); time.sleep(0.6); t = txt(); foto('07_confirmaciones'); ok('confirmaciones: ' + t[:170], '2 contactos confirmados' in t and 'en papel 1' in t and 'EA7PAP' in t and 'EA3ENV' not in t)
def hora():
    sh('setprop persist.sys.timezone Europe/Madrid; am broadcast -a android.intent.action.TIMEZONE_CHANGED --es time-zone Europe/Madrid'); pon(QS, verLocal=True); abre(); toca('Mi LOG'); time.sleep(1.5); foto('08_hora_local'); n = busca(con('00:30')); ok('las 23:30 UTC de ayer son las 00:30 de hoy: ' + (n.t if n else ''), n is not None and f(0)[:5] + ' 00:30' in n.t)
def cluster():
    pon(QS, aireVista='CLUSTER', clPest=''); abre(); toca('Más'); toca(en_pantalla(lambda n: n.t == 'Clúster'), q='Clúster'); time.sleep(6); t = txt(); foto('09_cluster_todos'); ok('en «Todos» salen los parques y las cimas', 'CH-0014 · Región de Prueba' in t and 'HB/BE-123' in t)
    for _ in range(4):
        n = busca(lambda n: n.c == 'Button' and 'POTA' in n.t)
        if n and n.b[2] <= tam()[0]: break
        b = busca(lambda n: n.c == 'Button' and 'URE' in n.t) or busca(lambda n: n.c == 'Button' and 'RBN' in n.t); sh(f'input swipe {tam()[0]-60} {b.y} 80 {b.y} 300'); time.sleep(0.8)
    for _ in range(3):
        toca(lambda n: n.c == 'Button' and 'POTA' in n.t, q='POTA'); time.sleep(2.5); t = txt()
        if 'parques en el aire' in t: break
        dice('   (se ha perdido el toque: se estaba repintando)')
    foto('10_pota'); b = busca(lambda n: n.c == 'Button' and 'POTA' in n.t); ok('la pestaña elegida se ve: ' + str(b and b.b), b is not None and b.b[0] >= 0 and b.b[2] <= tam()[0]); ok('pestaña POTA: ' + t[:200], '2 parques en el aire' in t and 'CH-0014 · Región de Prueba' in t and 'HB/BE-123' not in t); toca(lambda n: n.t == 'HB0QRU/P'); time.sleep(3.8); c = campos(); foto('11_contacto_pota'); v = [x.t for x in c[:4]]; ok('al tocarlo: ' + str(v), v == ['HB0QRU/P', 'URS DEMO', 'REGIÓN DE PRUEBA', 'JN36XN']); n = en_pantalla(lambda n: n.t == 'POTA CH-0014'); ok('y la referencia, en el comentario', n is not None); guarda(); r = bd("SELECT banda,modo,qth,grid,comentario,freq FROM qsos WHERE indicativo='HB0QRU/P'"); ok('guardado: ' + str(r), r and r[0][:5] == ('40m', 'SSB', 'REGIÓN DE PRUEBA', 'JN36XN', 'POTA CH-0014'))
    pon(QS, aireVista='CLUSTER', clPest='SOTA'); abre(); toca('Más'); toca(en_pantalla(lambda n: n.t == 'Clúster'), q='Clúster'); time.sleep(5); foto('12_sota'); ok('pestaña SOTA', '1 cima en la última hora' in txt()); toca(lambda n: n.t == 'HB0QRU/P'); time.sleep(3.8); v = [x.t for x in campos()[:4]]; ok('la cima, con su locator: ' + str(v), v == ['HB0QRU/P', 'URS DEMO', 'MONTE PRUEBA, 2000M, 6 POINTS', 'JN36XN']); ok('ninguna petición de más ' + str(len([x for x in pedidos if x == '/pota'])), len([x for x in pedidos if x == '/pota']) <= 3)
def ayuda():
    toca('Más'); n = en_pantalla(lambda n: n.t == 'Vídeos en YouTube', 14); foto('13_ayuda'); ok('la guía y los vídeos', n is not None and busca(lambda n: n.t == 'Guía de Bitácora 26') is not None); n = en_pantalla(con('Acerca de Bitácora 26 móvil'), 10); ok('versión: ' + (n.t if n else ''), n is not None and '0.52' in n.t)
def c4fm():
    nuevo(); escribe('EA5QAF'); p = lambda n: n.c == 'Button' and n.t == 'C4FM'
    x = en_pantalla(lambda n: n.c == 'Button' and n.t in ('SSB', 'LSB', 'USB')); 
    for _ in range(6):
        b = busca(p)
        if b and b.b[2] <= tam()[0] - 4: break
        sh(f'input swipe {int(tam()[0]*0.85)} {x.y} {int(tam()[0]*0.25)} {x.y} 300'); time.sleep(0.7)
    toca(p, q='C4FM'); foto('17_c4fm'); guarda(); r = bd("SELECT banda,modo FROM qsos WHERE indicativo='EA5QAF'"); ok('un contacto en C4FM: ' + str(r), r == [('40m', 'C4FM')])
    toca('Mi LOG'); time.sleep(1.5); t = txt(); foto('18_log_c4fm'); ok('se ve en Mi LOG', 'EA5QAF' in t and 'C4FM' in t)
def pequena():
    for n, w, h, dens, letra in (('14_pequena_letra', 720, 1280, 320, 1.3), ('15_tablet', 1600, 2560, 320, 1.0)):
        sh(f'am force-stop {PK}; wm size {w}x{h}; wm density {dens}; settings put system font_scale {letra}'); time.sleep(3); nuevo(); escribe('EA1QAB'); foto(n); ok(n, en_pantalla(con('7 contactos anteriores:')) is not None)
        sh(f'am force-stop {PK}'); pon(QS, aireVista='CLUSTER', clPest='POTA'); abre(); toca('Más'); toca(en_pantalla(lambda x: x.t == 'Clúster', 12), q='Clúster'); time.sleep(5); foto(n + '_pota'); ok(n + ' POTA', 'CH-0014 · Región de Prueba' in txt())
    sh('wm size reset; wm density reset; settings put system font_scale 1.0'); time.sleep(3)

adb('root'); time.sleep(3); adb('wait-for-device'); sh('svc wifi disable; svc data disable; settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0; settings put secure show_ime_with_hard_keyboard 1')
sh('setprop persist.sys.locale es-ES; setprop ctl.restart zygote'); time.sleep(12)
for _ in range(60):
    if sh('getprop sys.boot_completed').strip() == '1' and 'package' in sh('service check package'): break
    time.sleep(2)
time.sleep(12); adb('root'); time.sleep(2); adb('wait-for-device')
for _ in range(10):      # sin conexión de verdad: nada puede llegar al servidor de Bitácora 26, ni a QRZ.com, POTA o SOTA
    sh('cmd connectivity airplane-mode enable; svc wifi disable; svc data disable'); time.sleep(3)
    red = sh('ping -c 1 -W 2 bitacora26.es'); dice('red:', red.strip()[:100])
    if 'unknown host' in red: break
else: dice('sigue habiendo conexión: no se prueba'); sys.exit(1)
dice('sin conexión'); sh('setenforce 0'); sh('input keyevent 82; wm dismiss-keyguard'); dice(adb('reverse', 'tcp:8099', 'tcp:8099'))
sh('logcat -c'); dice(adb('install', '-r', '-g', sys.argv[1], t=300))
for n, fn in (('cuántas veces', veces), ('C4FM', c4fm), ('otra banda', otra_banda), ('CB', cb), ('ayuda', ayuda)): prueba(n, fn)
g = sh('logcat -d', t=200); ok('ningún cierre de la app', 'FATAL EXCEPTION' not in g); ok('ni parada', f'ANR in {PK}' not in g)
if 'FATAL EXCEPTION' in g: i = g.index('FATAL EXCEPTION'); dice(g[i:i+2500])
dice(f'   {bien} BIEN, {mal} MAL')
try:
    from PIL import Image
    import base64, io
    for n in sorted(os.listdir(OUT)):
        if not n.endswith('.png'): continue
        i = Image.open(f'{OUT}/{n}').convert('RGB'); i.thumbnail((430, 930)); s = io.BytesIO(); i.save(s, 'JPEG', quality=62); x = base64.b64encode(s.getvalue()).decode()
        for k in range(0, len(x), 6000): dice(f'F|{n}|{k//6000}|{x[k:k+6000]}')
except Exception as e: dice('sin fotos:', e)
dice('FIN')
