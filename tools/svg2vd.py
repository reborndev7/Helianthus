"""Convert the dash turn-icon SVGs (docs/dash-reference) to Android vector drawables.

Handles what those files use: <path d>, <circle>, nested <g transform="translate/rotate/scale ...">,
fill-rule evenodd. Usage: python3 tools/svg2vd.py <svg dir> app/src/main/res/drawable
"""
import re, sys, pathlib
import xml.etree.ElementTree as ET

NS = '{http://www.w3.org/2000/svg}'

def groups(transform):
    """'translate(a b) scale(s) ...' -> one VD group attr string per op, outermost first."""
    out = []
    for op, args in re.findall(r'(\w+)\(([^)]*)\)', transform or ''):
        v = [float(x) for x in re.split(r'[\s,]+', args.strip()) if x]
        if op == 'translate': out.append(f'android:translateX="{v[0]}" android:translateY="{v[1] if len(v) > 1 else 0}"')
        elif op == 'scale': out.append(f'android:scaleX="{v[0]}" android:scaleY="{v[1] if len(v) > 1 else v[0]}"')
        elif op == 'rotate':
            px, py = (v[1], v[2]) if len(v) == 3 else (0, 0)
            out.append(f'android:rotation="{v[0]}" android:pivotX="{px}" android:pivotY="{py}"')
        else: raise ValueError(op)
    return out

def node(e, rule, ind):
    tag = e.tag.replace(NS, '')
    rule = e.get('fill-rule', rule)
    if tag == 'g':
        gs = groups(e.get('transform'))
        inner = ''.join(node(c, rule, ind + '  ' * (len(gs) + 1)) for c in e)
        for i, g in reversed(list(enumerate(gs))):
            pad = ind + '  ' * i
            inner = f'{pad}<group {g}>\n{inner}{pad}</group>\n'
        return inner
    if tag == 'circle':
        cx, cy, r = (float(e.get(k)) for k in ('cx', 'cy', 'r'))
        d = f'M{cx - r},{cy}a{r},{r} 0 1,0 {2 * r},0a{r},{r} 0 1,0 {-2 * r},0z'
    elif tag == 'path':
        d = e.get('d')
    else:
        raise ValueError(tag)
    fill = ' android:fillType="evenOdd"' if rule == 'evenodd' else ''
    return f'{ind}<path android:fillColor="#FFFFFFFF"{fill} android:pathData="{d}"/>\n'

src, dst = map(pathlib.Path, sys.argv[1:3])
for f in sorted(src.glob('*.svg')):
    root = ET.parse(f).getroot()
    body = ''.join(node(c, root.get('fill-rule', 'nonzero'), '  ') for c in root)
    out = dst / f'turn_{f.stem.lower()}.xml'
    out.write_text('<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
                   '  android:width="100dp" android:height="100dp" android:viewportWidth="100" android:viewportHeight="100">\n'
                   + body + '</vector>\n')
    print(out.name)
