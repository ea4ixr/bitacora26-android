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
    for _ in range(3):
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
echadas = set()
def vuelca():
    try:
        from PIL import Image
        import base64, io
        for n in sorted(os.listdir(OUT)):
            if not n.endswith('.png') or n in echadas: continue
            echadas.add(n); i = Image.open(f'{OUT}/{n}').convert('RGB'); g = n[0] == 'w'; i.thumbnail((720, 1560) if g else (430, 930)); s = io.BytesIO(); i.save(s, 'JPEG', quality=92 if g else 62); x = base64.b64encode(s.getvalue()).decode()
            for k in range(0, len(x), 6000): dice(f'F|{n}|{k//6000}|{x[k:k+6000]}')
    except Exception as e: dice('sin fotos:', e)
def prueba(nombre, fn):
    dice('=====', nombre)
    try: fn()
    except Exception as e: ok(f'{nombre}: {e}', False); traceback.print_exc(); dice(' | '.join(x.t or x.d for x in ve() if x.t or x.d)[:900])
    vuelca()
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
    toca('Más'); n = en_pantalla(lambda n: n.t == 'Vídeos en YouTube', 14); foto('13_ayuda'); ok('la guía y los vídeos', n is not None and busca(lambda n: n.t == 'Guía de Bitácora 26') is not None); n = en_pantalla(con('Acerca de Bitácora 26 móvil'), 10); ok('versión: ' + (n.t if n else ''), n is not None and '0.54' in n.t)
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

# ================================================================ 0.54: la vía, los satélites y las imágenes
import math
SITIO = (38.5, -9.0)      # el centro de IM58MM, inventado
ANDROID = int(sys.argv[2]) if len(sys.argv) > 2 else 34
def gmst(ms):
    t = (ms / 86400000 + 2440587.5 - 2451545.0) / 36525
    return math.radians((-6.2e-6 * t**3 + 0.093104 * t * t + (876600 * 3600 + 8640184.812866) * t + 67310.54841) / 240) % (2 * math.pi)
def orbita(nombre, norad, inc, vueltas, minutos, lon=0.0, sube=True):      # pasa casi por encima del sitio dentro de esos minutos
    ms = time.time() * 1000 + minutos * 60000; la, i = math.radians(SITIO[0]), math.radians(inc); u = math.asin(math.sin(la) / math.sin(i)); u = u if sube else math.pi - u
    nodo = gmst(ms) + math.radians(SITIO[1] + lon) - math.atan2(math.cos(i) * math.sin(u), math.cos(u))
    return dict(OBJECT_NAME=nombre, AMSAT_NAME=nombre, NORAD_CAT_ID=norad, EPOCH=datetime.datetime.fromtimestamp(ms / 1000, datetime.timezone.utc).strftime('%Y-%m-%dT%H:%M:%S.%f'), MEAN_MOTION=vueltas, ECCENTRICITY=0.0002, INCLINATION=inc,
                RA_OF_ASC_NODE=math.degrees(nodo) % 360, ARG_OF_PERICENTER=0, MEAN_ANOMALY=math.degrees(u) % 360, BSTAR=0.00001)
def canal(n, s1, s2, b1, b2, modo, inv, d): return dict(norad_cat_id=n, alive=True, type='Transponder', uplink_low=s1, uplink_high=s2, downlink_low=b1, downlink_high=b2, mode=modo, invert=inv, baud=None, description=d)
def manda(n, hz): return dict(norad_cat_id=n, alive=True, type='Transmitter', downlink_low=hz, mode='SSTV', updated='2026-12-30T10:00:00Z', description='SSTV')
SAT = {'orbitas': lambda: [orbita('ISS', 25544, 51.64, 15.5, 4, 2), orbita('RS-44', 44909, 82.5, 12.8, 45, -4), orbita('SO-50', 27607, 64.55, 14.8, 150, 6, False), orbita('UMKA-1 (RS40S)', 57172, 97.6, 15.2, 25, 3)],
       'transponder': lambda: [canal(25544, 145990000, None, 437800000, None, 'FM', False, 'Mode V/U FM Voice Repeater (PL 67.0)'), canal(44909, 145935000, 145995000, 435610000, 435670000, 'USB', True, 'Mode V/U linear'), canal(27607, 145850000, None, 436795000, None, 'FM', False, 'Mode V/U FM (CTCSS 67.0 Hz)')],
       'transceiver': lambda: [canal(99999, 145850000, None, 436795000, None, 'FM', False, 'no existe, solo para que haya algo')],
       'sstv': lambda: [manda(25544, 437550000), manda(57172, 437625000)], 'cw': lambda: [dict(manda(44909, 435605000), mode='CW')],
       'oidos': lambda: dict(data=[dict(name='ISS_[FM]', report='Heard', report_count=12), dict(name='RS-44_[V/u]', report='Heard', report_count=7), dict(name='UMKA-1_[SSTV]', report='Heard', report_count=3), dict(name='SO-50_[FM]', report='Not Heard', report_count=2)])}
de_antes = H.do_GET
def do_GET(s):
    u = s.path
    if not u.startswith('/sat/'): return de_antes(s)
    pedidos.append(u); x = SAT.get(u[5:]) or ((lambda: []) if u[5:].startswith('tle-') else None); b = json.dumps(x()).encode() if x else b''
    s.send_response(200 if x else 404); s.send_header('Content-Length', str(len(b))); s.end_headers(); s.wfile.write(b)
H.do_GET = do_GET

def fila(p, n):      # un botón de una fila que se desliza: se busca la fila por otro de sus botones
    for a, b in ((0.85, 0.25),) * n + ((0.25, 0.85),) * (2 * n):
        x = busca(p)
        if x and x.b[0] >= 0 and x.b[2] <= tam()[0]: return x
        yield (a, b)
def desliza(p, otro, q):
    en_pantalla(lambda n: otro(n) or p(n))
    for a, b in ((0.85, 0.25),) * 7 + ((0.2, 0.85),) * 14:
        x = busca(p)
        if x and x.b[0] >= 0 and x.b[2] <= tam()[0]: toca(x, q=q); return
        y = busca(otro) or x
        if not y: break
        sh(f'input swipe {int(tam()[0]*a)} {y.y} {int(tam()[0]*b)} {y.y} 300'); time.sleep(0.5)
    toca(p, 1, q)
VIAS = ('DIRECTO', 'REPETIDOR', 'WIRES-X', 'SATÉLITE')
def pon_via(t): desliza(lambda n: n.c == 'Button' and n.t == t, lambda n: n.c == 'Button' and n.t in VIAS, t)
def campo_con(t):      # un campo, por lo que pone dentro cuando está vacío (o por lo que tiene escrito)
    return en_pantalla(lambda n: n.c == 'EditText' and t in n.t)
def teclea(t, que): toca(campo_con(t), q=t); sh("input text '" + que + "'"); time.sleep(0.5); sin_teclado()
def via():
    nuevo(); escribe('EA5QAF'); pon_via('REPETIDOR'); teclea('Qué repetidor', 'ed4zab'); foto('20_via'); guarda()
    r = bd("SELECT banda,modo,via FROM qsos WHERE indicativo='EA5QAF'"); ok('por un repetidor: ' + str(r), r == [('40m', 'SSB', 'REPETIDOR ED4ZAB')])
    escribe('EA5QAG'); ok('la vía se queda puesta para el siguiente', campo_con('ED4ZAB') is not None); guarda()
    escribe('EA5QAH'); elige('20m'); ok('al cambiar de banda, directo', en_pantalla(con('Comentario')) is not None and busca(con('ED4ZAB')) is None); guarda()
    r = bd("SELECT indicativo,banda,via FROM qsos WHERE indicativo LIKE 'EA5QA%' ORDER BY id"); ok('guardados: ' + str(r), r == [('EA5QAF', '40m', 'REPETIDOR ED4ZAB'), ('EA5QAG', '40m', 'REPETIDOR ED4ZAB'), ('EA5QAH', '20m', '')])
    # elegirla y escribir después la frecuencia de otra banda: se queda
    escribe('EA5QAJ'); pon_via('SATÉLITE'); teclea('Qué satélite', 'so-50'); teclea('Donde escuchas', '436.795')
    for _ in range(6):
        if busca('FRECUENCIA (MHZ)'): break
        sube_ya()
    teclea('7.105', '145.850'); ok('y la vía sigue', en_pantalla(con('SO-50')) is not None); foto('21_via_satelite'); guarda()
    r = bd("SELECT banda,freq,freq_rx,via FROM qsos WHERE indicativo='EA5QAJ'"); ok('por un satélite, a mano: ' + str(r), r == [('2m', '145,850,000', '436,795,000', 'SATÉLITE SO-50')])
    toca('Mi LOG'); time.sleep(1.5); t = txt(); foto('22_log_via'); ok('se ven en Mi LOG', 'SAT. SO-50' in t and 'REP. ED4ZAB' in t)
def sube_ya(): w, h = tam(); sh(f'input swipe {w//2} {int(h*.35)} {w//2} {int(h*.8)} 250'); time.sleep(0.5)
def de_antes_db():      # los contactos de la 0.53, al actualizar
    pon(QS); sh(f'am force-stop {PK}'); trae(); c = sqlite3.connect('x.db')
    for x in ('via', 'freq_rx'): c.execute(f'ALTER TABLE qsos DROP COLUMN {x}')
    c.execute('PRAGMA user_version=7'); c.commit(); c.execute('PRAGMA journal_mode=DELETE'); n = c.execute('SELECT COUNT(*) FROM qsos').fetchone()[0]; c.close()
    adb('push', 'x.db', '/data/local/tmp/x.db'); sh(f'cat /data/local/tmp/x.db > {D}/databases/bitacora26_movil.db; rm -f {D}/databases/*-wal {D}/databases/*-shm {D}/databases/*-journal'); abre(); toca('Mi LOG'); time.sleep(1.5)
    r = bd("SELECT COUNT(*), SUM(via=''), SUM(freq_rx='') FROM qsos"); ok(f'al actualizar desde la 0.53, los {n} contactos siguen: ' + str(r), r == [(n, n, n)] and 'EA1QAB' in txt())
def a_satelites(**m):
    pon(QS, miLocator='IM58MM', **m); sh(f'rm -rf {D}/files/satelites'); abre(); toca('Más'); toca(en_pantalla(lambda n: n.t == 'Satélites', 12), q='Satélites'); time.sleep(5)
def numeros(t): return [float(x) for x in re.findall(r'\b\d{3}\.\d{4}\b', t)]
def satelites():
    a_satelites(); t = txt(); foto('30_satelites'); dice('   ' + t[:700])
    ok('los que sirven para hablar, por orden', re.search(r'ISS ¦.*AHORA.*RS-44.*SO-50', t) is not None and 'UMKA' not in t); ok('desde el locator, y sin fallos', 'Desde tu locator: IM58MM' in t and 'No se han podido' not in t and 'pases en 24 horas · hora UTC' in t)
    toca(lambda n: n.t == 'ISS'); time.sleep(2.5); t = txt(); foto('31_pase'); dice('   ' + t[:900]); ok('el pase: pasando ahora, con el rumbo y la altura', 'Pasando ahora: quedan' in t and re.search(r'APUNTA A ¦ \d+° [NSEO]+ ¦ ALTURA ¦ \d+°', t) is not None)
    en_pantalla('TRANSMITES EN'); time.sleep(0.8); t = txt(); foto('32_frecuencias'); n = numeros(t); dice('   ' + t[:900]); ok('las frecuencias, corregidas: ' + str(n), any(437.788 < x < 437.812 for x in n) and any(145.985 < x < 145.995 for x in n) and 'subtono 67,0 Hz' in t and 'En un walkie: 437.' in t)
    toca(en_pantalla('Apuntar contacto'), q='Apuntar contacto'); time.sleep(1); escribe('EA7QAB'); foto('33_contacto_satelite'); guarda()
    r = bd("SELECT banda,modo,freq,freq_rx,via FROM qsos WHERE indicativo='EA7QAB'"); ok('el contacto, con sus dos frecuencias y su vía: ' + str(r), r == [('2m', 'FM', '145,990,000', '437,800,000', 'SATÉLITE ISS')])
    escribe('EA7QAC'); guarda(); r = bd("SELECT banda,modo,freq,freq_rx,via FROM qsos WHERE indicativo='EA7QAC'"); ok('y el siguiente, igual', r == [('2m', 'FM', '145,990,000', '437,800,000', 'SATÉLITE ISS')])
    # la lista, otra vez: vuelve al pase; atrás, a la lista; atrás, a Más
    toca('Más'); toca(en_pantalla(lambda n: n.t == 'Satélites', 12), q='Satélites'); time.sleep(2); ok('vuelve al mismo pase', 'APUNTA A' in txt()); atras(); time.sleep(1.5); ok('atrás: a la lista', 'APUNTA A' not in txt() and busca(con('pases en 24 horas')) is not None)
    toca(lambda n: n.t == 'RS-44'); time.sleep(2); t = txt(); foto('34_lineal'); ok('el que falta: ' + (re.search(r'Empieza en [^¦]*', t) or [''])[0], 'Empieza en' in t); toca(en_pantalla(con('+ 5 kHz')), q='+ 5 kHz'); time.sleep(1.2); t = txt(); foto('35_lineal_2'); n = numeros(t); ok('banda lateral, 5 kHz más arriba: ' + str(n), any(435.633 < x < 435.660 for x in n) and 'va al revés que la bajada' in t)
    ok('la alarma', en_pantalla(con('Poner una alarma')) is not None); atras(); atras(); ok('atrás: a Más', espera('Clúster', 5) is not None or busca(con('CLÚSTER, PROPAGACIÓN')) is not None)
def brujula():
    a_satelites(); toca(lambda n: n.t == 'ISS'); time.sleep(2); t = txt()
    if 'no tiene brújula' in t: ok('sin brújula, se guía por los grados', 'El norte está arriba' in t); return
    vistas = set()
    for m, a in (('0:22:-40', '0:0:9.8'), ('22:0:-40', '0:0:9.8'), ('0:-22:-40', '0:0:9.8'), ('0:22:-40', '0:9.8:0')):
        adb('emu', 'sensor', 'set', 'magnetic-field', m); adb('emu', 'sensor', 'set', 'acceleration', a); time.sleep(3); n = busca(lambda n: re.search(r'Gira |Levanta|Baja |Ahí lo|sin ajustar', n.t)); dice('   ', m, a, '→', repr(n.t if n else None)); vistas.add(n.t if n else None)
    foto('36_brujula'); ok('la brújula dice hacia dónde girar, y cambia al mover el móvil: ' + str(len(vistas)), len(vistas) >= 3 and None not in vistas)
def apunta(rumbo, alt):      # pone el móvil virtual apuntando ahí: lo que marcarían el imán y la gravedad
    A, E = math.radians(rumbo), math.radians(alt); s, c, S, C = math.sin(A), math.cos(A), math.sin(E), math.cos(E)
    adb('emu', 'sensor', 'set', 'magnetic-field', f'{-22*s:.2f}:{22*C*c-40*S:.2f}:{-22*c*S-40*C:.2f}'); adb('emu', 'sensor', 'set', 'acceleration', f'0:{9.81*S:.2f}:{9.81*C:.2f}')
def capturas():      # para la guía de la web, con datos inventados
    g = SAT['orbitas']; SAT['orbitas'] = lambda: [orbita('ISS', 25544, 51.64, 15.5, 1.8, 2), orbita('RS-44', 44909, 82.5, 12.8, 45, -4), orbita('SO-50', 27607, 64.55, 14.8, 150, 6, False), orbita('AO-7', 7530, 101.9, 12.5, 210, 5), orbita('JO-97', 43803, 97.6, 15.1, 290, -3)]
    a_satelites(b26sinAviso='1'); foto('w0_lista'); toca(lambda n: n.t == 'ISS'); time.sleep(1.5); m = re.search(r'APUNTA A ¦ (\d+)° .*?ALTURA ¦ (\d+)°', txt()); apunta(int(m[1]) - 30, int(m[2]) - 14); time.sleep(7); foto('w1_pase'); t = txt(); dice('   ' + t[:400]); ok('capturas', 'Gira ' in t); SAT['orbitas'] = g
def filtros():
    a_satelites(satTipo=3); t = txt(); foto('37_imagenes'); ok('los que mandan imágenes', 'UMKA-1 (RS40S)' in t and 'Imágenes' in t and 'RS-44' not in t); toca(lambda n: n.t.startswith('UMKA-1')); time.sleep(1.5)
    toca(en_pantalla(con('Ver las imágenes')), q='Ver las imágenes'); time.sleep(1.5); t = txt(); foto('38_a_sstv'); ok('de ahí, a verlas', 'ESCUCHAR' in t); ok('dice dónde poner el walkie', en_pantalla(con('Esperando a UMKA-1 en 437.625 MHz')) is not None)
    a_satelites(verLocal=True, satTipo=6); t = txt(); ok('todos, y en hora local', 'hora local' in t and 'UMKA-1' in t and 'RS-44' in t)
    pon(QS); sh(f'rm -rf {D}/files/satelites'); abre(); toca('Más'); toca(en_pantalla(lambda n: n.t == 'Satélites', 12), q='Satélites'); time.sleep(4); t = txt(); ok('sin locator: lo pide', 'No sé dónde estás' in t and 'pon tu locator en Más' in t)
    sh(f'pm grant {PK} android.permission.ACCESS_FINE_LOCATION; pm grant {PK} android.permission.ACCESS_COARSE_LOCATION; settings put secure location_mode 3; settings put secure location_providers_allowed +gps'); adb('emu', 'geo', 'fix', '-9.0', '38.5')
    toca(con('Usar dónde estoy')); 
    for _ in range(20):
        adb('emu', 'geo', 'fix', '-9.0', '38.5'); time.sleep(1)
        if busca(con('Desde donde estás')): break
    t = txt(); foto('39_gps'); ok('con el GPS: ' + (re.search(r'Desde donde estás[^¦]*', t) or [t[:200]])[0], 'Desde donde estás: IM58' in t and 'pases en 24 horas' in t)
def sonido():      # una imagen inventada en Robot 36, a 12000 muestras por segundo
    from PIL import Image, ImageDraw
    from pysstv.color import Robot36
    im = Image.open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'imagen.png')).convert('RGB'); s = Robot36(im, 12000, 16); s.vox_enabled = False
    import struct
    m = [0] * 12000 + [int(x * 0.5) for x in s.gen_samples()] + [0] * 6000; open('sstv.raw', 'wb').write(struct.pack('<%dh' % len(m), *m)); dice(f'   sonido: {len(m)/12000:.1f} s'); return im
def a_sstv(): sh(f"am start --activity-single-top -n {PK}/.MainActivity --es prueba SSTV"); time.sleep(1.5)
def pref(c): m = re.search('name="' + c + '">([^<]*)<', sh(f'cat {D}/shared_prefs/bitacora26.xml')); return m[1] if m else None
def imagenes():
    im = sonido(); adb('push', 'sstv.raw', '/data/local/tmp/sstv.raw'); sh('chmod 644 /data/local/tmp/sstv.raw')
    pon(QS, b26sinAviso='1'); sh(f'rm -rf /sdcard/Android/data/{PK}/files/SSTV /data/media/0/Android/data/{PK}/files/SSTV'); abre(); a_sstv(); foto('40_sstv'); t = txt(); ok('la pantalla de SSTV', 'Pulsa ESCUCHAR' in t and 'Micrófono del móvil' in t)
    # los botones: a FT8 y otra vez a SSTV, con el dedo
    b8, bs = busca(lambda n: n.c == 'Button' and n.t == 'FT8'), busca(lambda n: n.c == 'Button' and n.t == 'SSTV'); sh(f'input tap {b8.x} {b8.y}'); time.sleep(2); a1 = pref('digTipo'); foto('40b_ft8'); sh(f'input tap {bs.x} {bs.y}'); time.sleep(2); a2 = pref('digTipo'); ok(f'con sus botones, a {a1} y a {a2}', (a1, a2) == ('FT8', 'SSTV') and 'Pulsa ESCUCHAR' in txt())
    toca('ESCUCHAR'); time.sleep(8); foto('41_llegando'); t = txt(); ok('se va viendo: ' + (re.search(r'Recibiendo[^¦]*', t) or [t[:200]])[0], 'Recibiendo Robot 36' in t); toca('Contacto'); time.sleep(1); a_sstv(); ok('sigue al ir a otra pantalla y volver', 'PARAR' in txt())
    for _ in range(40):
        m = re.search(r'(\d+) % · señal', txt())
        if m and int(m[1]) >= 62: foto('w2_sstv'); dice('   foto al', m[1]); break
        if not m and 'guardada' in txt(): break
    for _ in range(20):
        if busca(con('guardada')): break
        time.sleep(1)
    t = txt(); foto('42_acabada'); ok('acabada y guardada', 'La última: Robot 36 · guardada' in t)
    l = sh(f'ls /data/media/0/Android/data/{PK}/files/SSTV /sdcard/Android/data/{PK}/files/SSTV 2>/dev/null'); f = re.findall(r'\S.*\.jpg', l); dice('   ', f[:2])
    if ok('el archivo: ' + str(f[:1]), len(f) > 0 and re.fullmatch(r'\d{8}-\d{6}___Robot 36\.jpg', f[0].strip()) is not None):
        from PIL import Image, ImageChops, ImageStat
        for b in ('/data/media/0', '/sdcard'):
            sh(f"cp '{b}/Android/data/{PK}/files/SSTV/{f[0].strip()}' /data/local/tmp/r.jpg"); adb('pull', '/data/local/tmp/r.jpg', 'recibida.jpg')
            if os.path.exists('recibida.jpg'): break
        r = Image.open('recibida.jpg').convert('RGB'); m = ImageStat.Stat(ImageChops.difference(r.resize((320, 240)), im)).mean; ok(f'es la que se mandó: {r.size}, diferencia media {[round(x) for x in m]}', max(m) < 22)
    n = en_pantalla(lambda n: n.d.startswith('Imagen 2')); foto('43_recibidas'); toca(n, q='miniatura'); time.sleep(1.2); t = txt(); foto('44_ver'); ok('al tocarla: ' + t[:120], 'Compartir' in t and 'Robot 36' in t and 'Borrar' in t)
    if ANDROID >= 29:
        toca('Guardar en la galería'); time.sleep(2); g = sh("content query --uri content://media/external/images/media --projection _display_name:relative_path"); ok('en la galería: ' + g.strip()[:150], 'Robot 36.jpg' in g and 'Bitácora 26' in g)
    toca('Borrar'); time.sleep(0.8); toca(lambda n: n.c == 'Button' and n.t.lower() == 'borrar', q='Borrar'); time.sleep(1.5); ok('borrada', re.search(r'\.jpg', sh(f'ls /data/media/0/Android/data/{PK}/files/SSTV')) is None)
    for _ in range(6):
        if busca('PARAR'): break
        sube_ya()
    toca('PARAR'); time.sleep(1); ok('parada', 'ESCUCHAR' in txt())
def tamanos():
    for n, w, h, dens, letra in (('50_pequena_letra', 720, 1280, 320, 1.3), ('55_tablet', 1600, 2560, 320, 1.0)):
      try:
        sh(f'am force-stop {PK}; wm size {w}x{h}; wm density {dens}; settings put system font_scale {letra}'); time.sleep(3); a_satelites(); foto(n + '_1lista'); toca(en_pantalla(lambda x: x.t == 'ISS'), q='ISS'); time.sleep(2); foto(n + '_2pase'); en_pantalla('Apuntar contacto'); time.sleep(0.6); foto(n + '_3abajo'); ok(n, 'TRANSMITES EN' in txt() or 'Apuntar contacto' in txt())
        pon(QS); abre(); a_sstv(); foto(n + '_4sstv'); ok(n + ' SSTV', 'ESCUCHAR' in txt())
      except Exception as e: ok(f'{n}: {e}', False)
    sh('wm size reset; wm density reset; settings put system font_scale 1.0'); time.sleep(3)
PARTE = sys.argv[3] if len(sys.argv) > 3 else ''
CASOS = {'a': [('C4FM', c4fm), ('tamaños', tamanos)], 'b': [('imágenes', imagenes)], 'c': [('imágenes', imagenes)]}[PARTE]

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
for n, fn in CASOS: prueba(n, fn)
g = sh('logcat -d', t=200); ok('ningún cierre de la app', 'FATAL EXCEPTION' not in g); ok('ni parada', f'ANR in {PK}' not in g)
if 'FATAL EXCEPTION' in g: i = g.index('FATAL EXCEPTION'); dice(g[i:i+2500])
dice(f'   {bien} BIEN, {mal} MAL')
dice('FIN')
