#!/usr/bin/env python3
"""Opens every Atlas tool through 'Find a tool' on a real (virtual) phone, one shard of the list,
and records for each: whether it opened, a picture, the text on it, and any errors Atlas logged."""
import json, os, re, subprocess, sys, time
SH, N = int(sys.argv[1]), int(sys.argv[2])
OUT = 'tour_out'; os.makedirs(OUT, exist_ok=True)
P = 'com.nizam.app'
def adb(*a, t=30):
    try: return subprocess.run(['adb', *a], capture_output=True, timeout=t).stdout
    except Exception as e: return b''
def sh(cmd, t=30): return adb('shell', cmd, t=t).decode('utf8', 'ignore')
def tap(x, y, w=0.9): sh(f'input tap {x} {y}'); time.sleep(w)
def dump():
    sh('uiautomator dump /sdcard/u.xml >/dev/null 2>&1', t=20)
    x = adb('exec-out', 'cat /sdcard/u.xml').decode('utf8', 'ignore')
    nodes = []
    for m in re.finditer(r'<node ([^>]*)', x):
        a = dict(re.findall(r'(\S+)="([^"]*)"', m.group(1)))
        b = [int(v) for v in re.findall(r'\d+', a.get('bounds', ''))]
        if len(b) < 4: continue
        nodes.append({'t': a.get('text', ''), 'd': a.get('content-desc', ''), 'c': a.get('clickable') == 'true',
                      'x': (b[0] + b[2]) // 2, 'y': (b[1] + b[3]) // 2, 'b': b, 'p': a.get('package', ''), 'k': a.get('class', '')})
    return nodes
def find(nodes, label, exact=True):
    for n in nodes:
        for s in (n['t'], n['d']):
            if s and ((s.strip().lower() == label.lower()) if exact else (label.lower() in s.lower())): return n
    return None
def front(): return P in sh('dumpsys window | grep mCurrentFocus')
def launch():
    sh(f'monkey -p {P} -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1'); time.sleep(5)
def pid(): return sh(f'pidof {P}').strip()
def errors(since):
    p = pid()
    lg = sh(f"logcat -d -v time -T '{since}'", t=30)
    keep = []
    for l in lg.splitlines():
        if ('E/' in l or 'W/System.err' in l or 'FATAL' in l or 'AndroidRuntime' in l) and (p and f'({p.rjust(5)})' in l or 'nizam' in l or 'AndroidRuntime' in l):
            keep.append(l[:300])
    return keep[-25:]
def stamp(): return sh("date '+%m-%d %H:%M:%S.000'").strip()

titles = json.load(open('.github/cloud/titles.json'))
only = '.github/cloud/only.txt'
if os.path.exists(only):
    want = set(l.strip() for l in open(only, encoding='utf8') if l.strip())
    titles = {k: v for k, v in titles.items() if k in want}
items = sorted(titles.items())[SH::N]
sh('settings put system screen_off_timeout 1800000'); sh('svc power stayon true')
sh('cmd alarm set-timezone Asia/Karachi')
def push(tag):
    from PIL import Image
    import glob, shutil
    for f in glob.glob(f'{OUT}/*.png'):
        try: Image.open(f).convert('RGB').resize((270, 600)).save(f[:-4] + '.jpg', quality=70); os.remove(f)
        except Exception: pass
    url = f"https://x-access-token:{os.environ['GH_TOKEN']}@github.com/{os.environ['REPO']}.git"
    subprocess.run(f'rm -rf /tmp/po && cp -a {OUT} /tmp/po && cd /tmp/po && git init -q && git checkout -q -b o && git add -A && '
                   f'git -c user.name=tour -c user.email=tour@users.noreply.github.com commit -qm "{tag}" && git push -q -f {url} o:refs/heads/cloud-phone/tour-out-{SH}',
                   shell=True)
def unblock():
    # system pop-ups (permission asks, "app isn't responding") get a no, so the tour can go on
    for _ in range(3):
        n = dump()
        b = next((x for x in n if x['p'] != P and (x['t'] in ("Don't allow", 'Deny', 'Close app', 'Wait', 'OK', 'Cancel'))), None)
        if not b: return
        tap(b['x'], b['y'], 1)
def menu():
    for k in range(3):
        n = dump(); m = find(n, 'Menu')
        if m: tap(m['x'], m['y'], 1.3); return True
        unblock(); 
        if not front(): launch()
        sh('input keyevent 4') if k == 1 else None
    return False
launch(); unblock()
n = dump(); s = find(n, 'Skip')
if s: tap(s['x'], s['y'], 2)
adb('shell', 'screencap -p /sdcard/s.png'); adb('pull', '/sdcard/s.png', f'{OUT}/start.png')
open(f'{OUT}/start.txt', 'w').write('\n'.join((x['t'] or x['d']) + ' | ' + x['p'] for x in dump() if x['t'] or x['d']))
res = open(f'{OUT}/results.tsv', 'w')
for i, (title, (route, src)) in enumerate(items):
    t0 = time.time(); since = stamp(); status = 'opened'; note = ''
    if os.path.exists('.github/cloud/byroute'):
        sh(f"am start -S -W -n {P}/.MainActivity --es route '{route}'", t=40); time.sleep(5); unblock()
        if not front(): status = 'left-atlas'; note = sh('dumpsys window | grep mCurrentFocus').strip()[-90:]
        adb('shell', 'screencap -p /sdcard/s.png'); adb('pull', '/sdcard/s.png', f'{OUT}/{i:04d}.png')
        n = dump()
        open(f'{OUT}/{i:04d}.txt', 'w').write('\n'.join((x['t'] or x['d']) for x in n if (x['t'] or x['d']) and x['p'] == P))
        c = [x for x in n if x['d'] == 'Close and remove from chat']
        if front() and not c: status = 'no-card'
        if c: tap(c[-1]['x'], c[-1]['y'], 0.8)
        f = True
    else:
        if not front(): launch()
        ok = menu()
        n = dump(); f = find(n, 'Find a tool')
    if f is True: pass
    elif not f:
        status = 'no-find-menu'
        adb('shell', 'screencap -p /sdcard/s.png'); adb('pull', '/sdcard/s.png', f'{OUT}/{i:04d}-nomenu.png')
        open(f'{OUT}/{i:04d}-nomenu.txt', 'w').write('\n'.join((x['t'] or x['d']) + ' | ' + x['p'] for x in n if x['t'] or x['d']))
        sh('input keyevent 4')
    else:
        tap(f['x'], f['y'], 1.2)
        ed = [x for x in dump() if 'EditText' in x['k']]
        if ed: tap(ed[0]['x'], ed[0]['y'], 0.5)
        q = re.sub(r'[^A-Za-z0-9 ]', ' ', title).strip()
        q = re.sub(r' +', ' ', q)
        sh("input text '" + q.replace(' ', '%s').replace("'", '') + "'"); time.sleep(1.5)
        n = dump(); h = [x for x in n if (x['t'].strip().lower() == title.strip().lower()) and x['y'] > 300]
        if not h:
            h2 = [x for x in n if x['t'] and title.lower()[:12] in x['t'].lower() and x['y'] > 300]
            if h2: h = h2; note = 'close match: ' + h2[0]['t'][:40]
        if not h: status = 'not-in-find'; sh('input keyevent 4'); time.sleep(0.6); sh('input keyevent 4')
        else:
            tap(h[0]['x'], h[0]['y'], 3.5)
            if not front(): status = 'left-atlas'; note = sh('dumpsys window | grep mCurrentFocus').strip()[-90:]
            adb('shell', 'screencap -p /sdcard/s.png'); adb('pull', '/sdcard/s.png', f'{OUT}/{i:04d}.png')
            n = dump()
            words = [ (x['t'] or x['d']) for x in n if (x['t'] or x['d']) and x['p'] == P]
            open(f'{OUT}/{i:04d}.txt', 'w').write('\n'.join(words))
            if not front(): sh('input keyevent 4'); time.sleep(1); 
            if not front(): launch()
            else:
                c = [x for x in n if x['d'] == 'Close and remove from chat']
                if c: tap(c[-1]['x'], c[-1]['y'], 0.8)
                else:
                    b = find(n, 'Back') or find(n, 'Close')
                    if b: tap(b['x'], b['y'], 0.8)
    cr = sh('logcat -d -b crash'); 
    if 'com.nizam.app' in cr and ('FATAL' in cr or 'Fatal signal' in cr):
        status = 'CRASH'; open(f'{OUT}/{i:04d}.crash', 'w').write(cr[-20000:])
        kind = 'native (offline AI)' if 'drishti' in cr else 'native' if 'Fatal signal' in cr else 'java'
        m = re.search(r'(\w+(?:\.\w+)*(?:Exception|Error)[^\n]*)', cr)
        note = kind + ': ' + (m.group(1)[:200] if m else '')
        sh('logcat -b crash -c'); launch()
    er = errors(since)
    if er: open(f'{OUT}/{i:04d}.err', 'w').write('\n'.join(er))
    res.write('\t'.join([f'{i:04d}', title, route, src, status, str(len(er)), f'{time.time()-t0:.0f}s', note.replace('\t', ' ')]) + '\n'); res.flush()
    print(i, title, status, len(er), flush=True)
    if i % 10 == 9: push(f'{i}')
res.close(); push('done')
