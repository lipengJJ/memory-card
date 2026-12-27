"""Generate Android vector assets and an editable SVG from the same icon geometry."""
from pathlib import Path
from xml.sax.saxutils import escape

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / 'app/src/main/res'
BRAND = ROOT / 'docs/branding'

# Coordinates use Android's 108dp adaptive-icon canvas; the artwork stays inside
# its central safe region. Leave the background unmasked for launcher shapes.
background = [('M0,0H108V108H0Z', 'background')]
rear = [
    ('M36,30H69Q73,30 73,34V73Q73,77 69,77H36Q32,77 32,73V34Q32,30 36,30Z', '#AF613D'),
    ('M35,28H68Q72,28 72,32V71Q72,75 68,75H35Q31,75 31,71V32Q31,28 35,28Z', '#E8CB98'),
    ('M36,33H67V62H36Z', '#D5AE74'),
]
front = [
    ('M38,29H72Q76,29 76,33V77Q76,81 72,81H38Q34,81 34,77V33Q34,29 38,29Z', '#AF613D'),
    ('M37,27H71Q75,27 75,31V75Q75,79 71,79H37Q33,79 33,75V31Q33,27 37,27Z', 'paper'),
    ('M40,33H68Q69,33 69,34V62Q69,63 68,63H40Q39,63 39,62V34Q39,33 40,33Z', 'sky'),
    ('M60,38A5,5 0 1,1 60,48A5,5 0 1,1 60,38Z', '#F8CE7D'),
    ('M39,55C45,47 48,47 54,54C60,61 64,49 69,50V63H39Z', '#8D9A70'),
    ('M39,59C46,57 48,52 53,54C59,56 62,61 69,57V62Q69,63 68,63H40Q39,63 39,62Z', '#3F5145'),
    ('M50,70C48,67 44,68 44,71C44,73 47,75 50,77C53,75 56,73 56,71C56,68 52,67 50,70Z', '#C76A48'),
]
spark = [('M77,28C77.6,32.4 79.6,34.4 84,35C79.6,35.6 77.6,37.6 77,42C76.4,37.6 74.4,35.6 70,35C74.4,34.4 76.4,32.4 77,28Z', '#FFF4D6')]
groups = [(None, background), ('-13 52 53', rear), ('8 54 53', front), (None, spark)]
gradients = {
    'background': ('#EDB57E', '#D88A5E', (12, 0, 94, 108)),
    'paper': ('#FFFEF3', '#F5E9CE', (33, 27, 75, 79)),
    'sky': ('#354C45', '#657765', (39, 33, 69, 63)),
}
svg = ['<svg xmlns="http://www.w3.org/2000/svg" width="1024" height="1024" viewBox="0 0 108 108">', '<title>Memory Card — a little window into yesterday</title>', '<defs>']
for name, (a, b, (x1, y1, x2, y2)) in gradients.items():
    svg.append(f'<linearGradient id="{name}" gradientUnits="userSpaceOnUse" x1="{x1}" y1="{y1}" x2="{x2}" y2="{y2}"><stop stop-color="{a}"/><stop offset="1" stop-color="{b}"/></linearGradient>')
svg.append('</defs>')
for rotation, shapes in groups:
    svg.append(f'<g transform="rotate({rotation})">' if rotation else '<g>')
    for path, color in shapes:
        svg.append(f'<path d="{path}" fill="{color if color.startswith("#") else "url(#" + color + ")"}"/>')
    svg.append('</g>')
svg.append('</svg>')
BRAND.mkdir(parents=True, exist_ok=True)
(BRAND / 'memory-card.svg').write_text('\n'.join(svg) + '\n')

def vector(name, selected):
    out = ['<?xml version="1.0" encoding="utf-8"?>', '<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt" android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">']
    for rotation, shapes in selected:
        if rotation:
            angle, x, y = rotation.split()
            out.append(f'<group android:rotation="{angle}" android:pivotX="{x}" android:pivotY="{y}">')
        for path, color in shapes:
            if color.startswith('#'):
                out.append(f'<path android:fillColor="{color}" android:pathData="{escape(path)}"/>')
            else:
                a, b, (x1, y1, x2, y2) = gradients[color]
                out.append(f'<path android:pathData="{escape(path)}"><aapt:attr name="android:fillColor"><gradient android:type="linear" android:startX="{x1}" android:startY="{y1}" android:endX="{x2}" android:endY="{y2}" android:startColor="{a}" android:endColor="{b}"/></aapt:attr></path>')
        if rotation:
            out.append('</group>')
    out.append('</vector>')
    (RES / 'drawable' / name).write_text('\n'.join(out) + '\n')

vector('ic_launcher_background.xml', groups[:1])
vector('ic_launcher_foreground.xml', groups[1:])
# A cutout photo window remains legible when Android applies a single tint.
mono = front[1][0] + ' M39,33H69V63H39Z ' + front[6][0]
(RES / 'drawable/ic_launcher_monochrome.xml').write_text(f'''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">
    <group android:rotation="-13" android:pivotX="52" android:pivotY="53">
        <path android:fillColor="#000000" android:fillType="evenOdd" android:pathData="{rear[1][0]} M34,31H69V72H34Z"/>
    </group>
    <group android:rotation="8" android:pivotX="54" android:pivotY="53">
        <path android:fillColor="#000000" android:fillType="evenOdd" android:pathData="{mono}"/>
        <path android:fillColor="#000000" android:pathData="{front[3][0]}"/>
        <path android:fillColor="#000000" android:pathData="{front[5][0]}"/>
    </group>
    <path android:fillColor="#000000" android:pathData="{spark[0][0]}"/>
</vector>
''')
for folder, monochrome in [('mipmap-anydpi-v26', False), ('mipmap-anydpi-v33', True)]:
    (RES / folder / 'ic_launcher.xml').write_text('''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
''' + ('    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />\n' if monochrome else '') + '</adaptive-icon>\n')
