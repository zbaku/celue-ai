"""把原型里的厂商 Logo SVG 转成 Android VectorDrawable：python3 gen_logos.py logos.json out_dir"""
import json, re, sys, os

NUM = re.compile(r'[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?')
ARGS = {'M':2,'L':2,'H':1,'V':1,'C':6,'S':4,'Q':4,'T':2,'A':7,'Z':0}

def normalize(d):
    out = []; i = 0; cmd = None
    def skip():
        nonlocal i
        while i < len(d) and d[i] in ' ,\t\n\r': i += 1
    def num():
        nonlocal i
        skip(); m = NUM.match(d, i)
        if not m: raise ValueError(f'number expected at {i}: {d[i:i+20]!r}')
        i = m.end(); return m.group()
    def flag():
        nonlocal i
        skip()
        if d[i] not in '01': raise ValueError(f'flag expected at {i}')
        i += 1; return d[i-1]
    while True:
        skip()
        if i >= len(d): break
        if d[i].isalpha():
            cmd = d[i]; i += 1
            if cmd.upper() == 'Z': out.append(cmd); continue
        elif cmd is None: raise ValueError('path must start with command')
        n = ARGS[cmd.upper()]
        if cmd.upper() == 'A':
            vals = [num(), num(), num(), flag(), flag(), num(), num()]
        else:
            vals = [num() for _ in range(n)]
        out.append(cmd + ' ' + ' '.join(vals))
        if cmd == 'M': cmd = 'L'
        elif cmd == 'm': cmd = 'l'
    return ' '.join(out)

def color(fill, grads):
    if fill is None or fill == 'currentColor': return '#FF191919', None
    m = re.match(r'url\(#([^)]+)\)', fill)
    if m: return None, grads[m.group(1)]
    if re.match(r'#[0-9a-fA-F]{6}$', fill): return '#FF' + fill[1:].upper(), None
    raise ValueError(fill)

def pct(v, size=24.0):
    return float(v.rstrip('%')) / 100 * size if v.endswith('%') else float(v)

def convert(body):
    grads = {}
    for g in re.finditer(r'<linearGradient id="([^"]+)"([^>]*)>(.*?)</linearGradient>', body, re.S):
        attrs = dict(re.findall(r'(\w+)="([^"]+)"', g.group(2)))
        stops = [(float(o.rstrip('%'))/100, '#FF' + c[1:].upper()) for o, c in re.findall(r'<stop offset="([^"]+)" stop-color="([^"]+)"', g.group(3))]
        grads[g.group(1)] = (pct(attrs.get('x1','0%')), pct(attrs.get('y1','0%')), pct(attrs.get('x2','100%')), pct(attrs.get('y2','0%')), stops)
    paths = []
    for p in re.finditer(r'<path([^>]*)>', body):
        a = dict(re.findall(r'([\w-]+)="([^"]*)"', p.group(1)))
        fc, grad = color(a.get('fill'), grads)
        rule = ' android:fillType="evenOdd"' if a.get('fill-rule') == 'evenodd' else ''
        pd = normalize(a['d'])
        if grad:
            x1, y1, x2, y2, stops = grad
            items = ''.join(f'<item android:offset="{o}" android:color="{c}"/>' for o, c in stops)
            paths.append(f'  <path android:pathData="{pd}"{rule}>\n    <aapt:attr name="android:fillColor"><gradient android:type="linear" android:startX="{x1}" android:startY="{y1}" android:endX="{x2}" android:endY="{y2}">{items}</gradient></aapt:attr>\n  </path>')
        else:
            paths.append(f'  <path android:pathData="{pd}" android:fillColor="{fc}"{rule}/>')
    return ('<?xml version="1.0" encoding="utf-8"?>\n<!-- 厂商 Logo（来自样稿，lobe-icons），由 gen_logos.py 生成 -->\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt"\n'
            '  android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24">\n' + '\n'.join(paths) + '\n</vector>\n')

logos = json.load(open(sys.argv[1]))
for k, v in logos.items():
    open(os.path.join(sys.argv[2], f'logo_{k}.xml'), 'w').write(convert(v['body']))
    print(k, 'ok')
