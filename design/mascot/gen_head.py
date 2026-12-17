"""Builds static head-only icons of the mascot from the same geometry as the animated mascot.

python gen_head.py [OUT_DIR]      (next to this script without OUT_DIR)
Writes mascot-head.svg (eyes open) and mascot-head-wink.svg (the right eye winks), and their -small versions for
16-24 px: bolder ears, eye rings and smile, no blush and no rim light, which only blur at that size.
All are square, transparent, without styles or animation. The head is turned level, as an icon is.
"""
import sys, math, os
sys.stdout.reconfigure(encoding="utf-8")
here = os.path.dirname(os.path.abspath(__file__))
out_dir = sys.argv[1] if len(sys.argv) > 1 else here

# The geometry and helpers of the full mascot, without building it
src = open(os.path.join(here, 'gen_mascot.py'), encoding='utf-8').read()
src = src[:src.index("ARM_SHAPES, ARM_BALLS, ARM_KEYS = arm_animation()")]
g = {}
sys_argv, sys.argv = sys.argv, ['gen', os.devnull, 'wink']
exec(compile(src, 'gen_mascot', 'exec'), g)
sys.argv = sys_argv
p, f, pt, path, HEAD, PLATE, VISOR, EYE_L, EYE_R, PUPIL = (g[k] for k in
    ('p', 'f', 'pt', 'path', 'HEAD', 'PLATE', 'VISOR', 'EYE_L', 'EYE_R', 'PUPIL'))

# The head is drawn tilted, as the mascot leans; the icon is level: turn it so the ears stand straight
EAR_L, EAR_R, EAR_R_ = (440, 269), (993, 323), 81
TILT = -math.degrees(math.atan2(EAR_R[1] - EAR_L[1], EAR_R[0] - EAR_L[0]))
CX, CY = p((EAR_L[0] + EAR_R[0]) / 2, 590)

def rotated(q):
    a = math.radians(TILT); x, y = q[0] - CX, q[1] - CY
    return (CX + x * math.cos(a) - y * math.sin(a), CY + x * math.sin(a) + y * math.cos(a))

# The square box around the turned head: its outline, and the ears with their stroke
pts = [rotated(p(*q[:2])) for q in HEAD]
for e in (EAR_L, EAR_R):
    c = rotated(p(*e))
    pts += [(c[0] + (EAR_R_ + 10) * math.cos(t), c[1] + (EAR_R_ + 10) * math.sin(t)) for t in [k * math.pi / 18 for k in range(36)]]
x0, x1 = min(q[0] for q in pts), max(q[0] for q in pts)
y0, y1 = min(q[1] for q in pts), max(q[1] for q in pts)
PAD = 12
side = max(x1 - x0, y1 - y0) + 2 * PAD
vx, vy = (x0 + x1) / 2 - side / 2, (y0 + y1) / 2 - side / 2

def defs(k):
    return f'''
    <linearGradient id="{k}-ear" gradientUnits="userSpaceOnUse" x1="0" y1="{f(p(0,178)[1])}" x2="0" y2="{f(p(0,360)[1])}">
      <stop offset="0" stop-color="#5DB8F9"/><stop offset="1" stop-color="#3A8AF5"/>
    </linearGradient>
    <linearGradient id="{k}-shell" gradientUnits="userSpaceOnUse" x1="{f(p(430,260)[0])}" y1="{f(p(430,260)[1])}" x2="{f(p(960,930)[0])}" y2="{f(p(960,930)[1])}">
      <stop offset="0" stop-color="#40A4FB"/><stop offset="0.45" stop-color="#3C86F7"/><stop offset="1" stop-color="#3933E9"/>
    </linearGradient>
    <linearGradient id="{k}-plate" gradientUnits="userSpaceOnUse" x1="0" y1="{f(p(0,300)[1])}" x2="0" y2="{f(p(0,860)[1])}">
      <stop offset="0" stop-color="#4CF0FD"/><stop offset="0.22" stop-color="#50E1FB"/><stop offset="0.5" stop-color="#53BCFC"/>
      <stop offset="0.76" stop-color="#5597FA"/><stop offset="1" stop-color="#577EF6"/>
    </linearGradient>
    <linearGradient id="{k}-rim-light" gradientUnits="userSpaceOnUse" x1="{f(p(196,0)[0])}" y1="0" x2="{f(p(330,0)[0])}" y2="0">
      <stop offset="0" stop-color="#FFFFFF" stop-opacity="0.85"/><stop offset="1" stop-color="#FFFFFF" stop-opacity="0"/>
    </linearGradient>
    <linearGradient id="{k}-eye-ring" gradientUnits="userSpaceOnUse" x1="-55" y1="-55" x2="55" y2="55">
      <stop offset="0" stop-color="#C4F4FB"/><stop offset="0.45" stop-color="#62D7F7"/><stop offset="1" stop-color="#3CC3F5"/>
    </linearGradient>
    <clipPath id="{k}-visor-clip"><path d="{path(VISOR)}"/></clipPath>'''

def eye_open(k, c, small):
    cx, cy = p(*c)
    # The same eye in both: dark, with a cyan ring and a white glint; the small icon's ring and glint are bolder, as a
    # ring of the full icon's width would be under a pixel at 16 px
    r, ring, glint, k_off = (58, 24, 20, 1.15) if small else (54, 16, 15, 1.0)
    return (f'<g transform="translate({f(cx)} {f(cy)})">'
            f'<circle r="{r}" fill="#020204" stroke="url(#{k}-eye-ring)" stroke-width="{ring}"/>'
            f'<circle cx="{f(PUPIL[0] * k_off)}" cy="{f(PUPIL[1] * k_off)}" r="{glint}" fill="#FFFFFF"/></g>')

def head_svg(wink, small):
    k = 'hs-head' + ('-small' if small else '') + ('-wink' if wink else '')   # ids of their own, so the icons can share a page
    title = 'Hyperskill mascot winking' if wink else 'Hyperskill mascot'
    line = 30 if small else 17
    right = (f'<path d="M{pt(p(870,556))}L{pt(p(776,592))}L{pt(p(857,648))}" fill="none" stroke="#FFFFFF" stroke-width="{line}" '
             f'stroke-linecap="round" stroke-linejoin="round"/>') if wink else eye_open(k, EYE_R, small)
    rim = '' if small else f'\n    <path d="{path(HEAD)}" fill="none" stroke="url(#{k}-rim-light)" stroke-width="5"/>'
    blush = '' if small else f'''
    <g clip-path="url(#{k}-visor-clip)" fill="#FFFFFF" fill-opacity="0.155">
      <circle cx="{f(p(331,656)[0])}" cy="{f(p(331,656)[1])}" r="68"/>
      <circle cx="{f(p(917,746)[0])}" cy="{f(p(917,746)[1])}" r="70"/>
    </g>'''
    return f'''<svg xmlns="http://www.w3.org/2000/svg" viewBox="{f(vx)} {f(vy)} {f(side)} {f(side)}" role="img" aria-labelledby="{k}-title">
  <title id="{k}-title">{title}</title>
  <defs>{defs(k)}
  </defs>
  <g id="head" transform="rotate({TILT:.2f} {f(CX)} {f(CY)})">
    <g fill="none" stroke="url(#{k}-ear)" stroke-width="{34 if small else 20}">
      <circle cx="{f(p(*EAR_L)[0])}" cy="{f(p(*EAR_L)[1])}" r="{EAR_R_}"/>
      <circle cx="{f(p(*EAR_R)[0])}" cy="{f(p(*EAR_R)[1])}" r="{EAR_R_}"/>
    </g>
    <path d="{path(HEAD)}" fill="url(#{k}-shell)"/>
    <path d="{path(PLATE)}" fill="url(#{k}-plate)"/>{rim}
    <path d="{path(VISOR)}" fill="#020204"/>{blush}
    <path d="M{pt(p(590,601))}Q{pt(p(631,653))} {pt(p(673,605))}" fill="none" stroke="#FFFFFF" stroke-width="{line}" stroke-linecap="round"/>
    <g id="eye-left">{eye_open(k, EYE_L, small)}</g>
    <g id="{'eye-right-wink' if wink else 'eye-right'}">{right}</g>
  </g>
</svg>
'''

for small in (False, True):
  for wink in (False, True):
    name = 'mascot-head' + ('-small' if small else '') + ('-wink' if wink else '') + '.svg'
    file = os.path.join(out_dir, name)
    open(file, 'w', encoding='utf-8', newline='\n').write(head_svg(wink, small))
    print('written', file, os.path.getsize(file), 'bytes; tilt %.2f deg' % TILT)
