"""Builds the animated mascot from outlines traced on the reference picture (its pixel coordinates).

python gen_mascot.py                      -> all three versions next to this script: mascot-wave-wink.svg,
                                             mascot-wave.svg and mascot-wink.svg
python gen_mascot.py OUT [VERSION]        -> one version into OUT; VERSION is wave-wink (the default), wave or wink
"""
import sys, math, os, subprocess
sys.stdout.reconfigure(encoding="utf-8")
if len(sys.argv) < 2:
    here = os.path.dirname(os.path.abspath(__file__))
    for version in ('wave-wink', 'wave', 'wink'):
        subprocess.run([sys.executable, '-I', os.path.abspath(__file__), os.path.join(here, f'mascot-{version}.svg'), version],
                       check=True)
    sys.exit()
OUT = sys.argv[1]
VARIANT = sys.argv[2] if len(sys.argv) > 2 else 'wave-wink'   # wave-wink, wave or wink
assert VARIANT in ('wave-wink', 'wave', 'wink'), VARIANT
WAVE_ON, WINK_ON = 'wave' in VARIANT, 'wink' in VARIANT
OX, OY = 160, 150            # the picture's pixel that becomes (0, 0) of the viewBox
VW, VH = 1000, 1320          # the viewBox

def p(x, y): return (x - OX, y - OY)
def f(v): return ('%.1f' % v).rstrip('0').rstrip('.')
def pt(q): return f"{f(q[0])} {f(q[1])}"

def path(points, closed=True):
    """A smooth path through points; a point (x, y, 1) is a corner: straight lines meet there."""
    P = [p(q[0], q[1]) for q in points]
    sharp = [len(q) > 2 and q[2] for q in points]
    n = len(P)
    def tangent(i):
        if sharp[i]: return (0.0, 0.0)
        if not closed and (i == 0 or i == n - 1):
            j, k = (i, i + 1) if i == 0 else (i - 1, i)
            return ((P[k][0] - P[j][0]), (P[k][1] - P[j][1]))
        a, b = P[(i - 1) % n], P[(i + 1) % n]
        return ((b[0] - a[0]) / 2, (b[1] - a[1]) / 2)
    T = [tangent(i) for i in range(n)]
    d = [f"M{pt(P[0])}"]
    for i in range(n if closed else n - 1):
        j = (i + 1) % n
        if sharp[i] and sharp[j]:
            d.append(f"L{pt(P[j])}"); continue
        c1 = (P[i][0] + T[i][0] / 3, P[i][1] + T[i][1] / 3)
        c2 = (P[j][0] - T[j][0] / 3, P[j][1] - T[j][1] / 3)
        d.append(f"C{pt(c1)} {pt(c2)} {pt(P[j])}")
    return ''.join(d) + ('Z' if closed else '')

def scaled(points, sx, sy, frm, to):
    return [(to[0] + (q[0] - frm[0]) * sx, to[1] + (q[1] - frm[1]) * sy) + tuple(q[2:]) for q in points]

HEAD = [(470,258),(560,264),(650,272),(740,282),(830,292),(896,301),(945,312),(990,330),(1030,358),(1068,392),(1097,435),
        (1120,480),(1135,530),(1142,580),(1141,625),(1133,670),(1118,715),(1097,760),(1066,805),(1028,846),(985,878),(935,903),
        (880,915),(820,918),(760,910),(700,901),(620,889),(540,876),(460,862),(400,848),(350,828),(306,800),(266,760),(234,712),
        (212,660),(201,605),(201,550),(212,495),(232,445),(258,397),(290,352),(328,313),(372,284),(418,266)]
PLATE = scaled(HEAD, 0.9406, 0.887, (670.5, 582.5), (662.5, 580.5))
VISOR = [(382,389),(440,386),(500,390),(598,400),(692,410),(786,420),(870,430),(925,441),(962,460),(988,484),(1006,508),
         (1020,535),(1029,563),(1034,592),(1035,620),(1032,650),(1024,680),(1010,710),(990,740),(964,766),(932,788),(900,801),
         (866,807),(830,807),(799,801),(763,789),(727,770),(697,751),(676,740),(648,730),(612,721),(585,717),(560,721),(516,731),
         (489,740),(455,747),(420,748),(377,740),(350,730),(332,720),(306,700),(288,680),(274,660),(264,640),(258,620),(252,600),
         (250,580),(250,560),(252,540),(255,520),(261,500),(270,480),(283,460),(298,440),(320,420),(336,409),(355,399)]
BODY = [(500,850),(470,858),(445,868),(427,880),(410,895),(394,910),(380,927),(366,945),(354,963),(343,982),(334,1000),(325,1020),
        (317,1040),(310,1060),(304,1080),(300,1100),(297,1120),(296,1140),(296,1160),(299,1180),(306,1198),(318,1213),(334,1223),
        (352,1227),(371,1224),(389,1215),(400,1204),(405,1196,1),
        (407,1430,1),(413,1449),(430,1456,1),(532,1456,1),(552,1449),(559,1430,1),(559,1366,1),(563,1352),(576,1347,1),
        (632,1347,1),(645,1352),(649,1366,1),(649,1430,1),(656,1449),(676,1456,1),(778,1456,1),(797,1449),(803,1430,1),
        (803,1190,1),(806,1150),(816,1102),(836,1058),(856,1022),(870,996),(872,978),(862,962),(848,947),(832,931),(815,917),
        (793,899),(768,882),(738,868),(700,857),(650,850),(600,848),(550,848)]
ARM = [(770,1000),(812,962),(850,968),(874,982),(888,1000),(899,1020),(908,1040),(916,1060),(922,1080),(927,1100),(931,1120),
       (933,1140),(934,1160),(934,1180),(932,1200),(928,1220),(919,1240),(906,1254),(889,1262),(872,1265),(854,1260),(838,1250),
       (825,1238),(815,1224),(806,1206),(793,1186),(782,1158),(774,1126),(767,1092),(761,1058),(758,1030)]
SHOULDER = (822, 1008)   # the joint the waving arm turns around
SHOULDER_R = 60
NECK = (622, 884)        # the point the head tilts around
EYE_L, EYE_R = (455, 550), (816, 590)
PUPIL = (19.5, -21)      # the white dot, from the centre of an eye

def L(points): return path(points, closed=False)

# ---- The waving arm: a tube along a centre line that bends; its outline, light line and shadow are recomputed per pose ----
R0 = (830.0, 1007.0)             # the shoulder joint: the arm turns around it
BALL = (824.0, 1008.0, 62.0)     # the round shoulder that covers the joint in every pose
ARM_LEN = 196.0                  # the centre line, the round end not included
W_S = [0, 44, 95, 146, 196] # half widths along the centre line, measured on the picture
W_V = [60, 68, 69, 67, 63]
REST = (11.3, 11.3)              # the angles of the shoulder and the hand: 0 points down, 90 to the right, 180 up
N_SIDE = 9                       # points on each side of the outline
def half_width(s):
    for i in range(len(W_S) - 1):
        if s <= W_S[i + 1]:
            k = (s - W_S[i]) / (W_S[i + 1] - W_S[i]); return W_V[i] + (W_V[i + 1] - W_V[i]) * k
    return W_V[-1]
def smooth(x):
    x = min(1.0, max(0.0, x)); return x * x * (3 - 2 * x)
def angle_at(pose, u):
    """The direction of the arm at a point u of its length (0..1): the upper arm keeps the shoulder's angle a0, the
    elbow turns it to the hand's angle a1"""
    a0, a1 = pose
    return a0 + (a1 - a0) * smooth((u - 0.15) / 0.75)
def centre(pose, steps=200):
    pts = [R0]; x, y = R0; ds = ARM_LEN / steps
    for i in range(steps):
        a = math.radians(angle_at(pose, (i + 0.5) / steps))
        x += math.sin(a) * ds; y += math.cos(a) * ds; pts.append((x, y))
    return pts
def frame_at(pose, cl, s):
    k = min(len(cl) - 1.0, max(0.0, s / ARM_LEN * (len(cl) - 1))); i = min(len(cl) - 2, int(k)); k -= i
    c = (cl[i][0] + (cl[i + 1][0] - cl[i][0]) * k, cl[i][1] + (cl[i + 1][1] - cl[i][1]) * k)
    a = math.radians(angle_at(pose, s / ARM_LEN))
    d = (math.sin(a), math.cos(a)); n = (math.cos(a), -math.sin(a))  # n: the outer side, right of a hanging arm
    return c, d, n

# The arm as traced on the reference, at rest. Every point is bent with the skeleton: its place along the arm and its
# distance from the centre line are kept, so at rest the arm is exactly the reference and its line bends with it
ARM_OUTLINE = [(770,1000),(812,962),(850,968),(874,982),(888,1000),(899,1020),(908,1040),(916,1060),(922,1080),(927,1100),
               (931,1120),(933,1140),(934,1160),(934,1180),(932,1200),(928,1220),(919,1240),(906,1254),(889,1262),(872,1265),
               (854,1260),(838,1250),(825,1238),(815,1224),(806,1206),(793,1186),(782,1158),(774,1126),(767,1092),(761,1058),
               (758,1030)]
ARM_LINE_BODY = [(779,913),(793,922),(806,933),(818,945)]   # the part of the light line on the body's shoulder: it stays
ARM_LINE = [(829,957),(838,970),(846,985),(854,998),(861,1010),(868,1022),(874,1035),(879,1047),(884,1060),(888,1072),
            (892,1085),(895,1098),(897,1112),(898,1126),(898,1142),(897,1158),(895,1174),(891,1190),(885,1205),(877,1220),
            (866,1234),(852,1245)]
LINE_BRIDGE_TO = 5                # the line goes from the shoulder to this point of ARM_LINE along a smooth curve
ARM_SHADOW = [(752,1020),(758,1060),(765,1100),(774,1140),(788,1180),(806,1210)]
def skin(pose, cl, q, lift_o=0.0):
    a = math.radians(REST[0]); dr, nr = (math.sin(a), math.cos(a)), (math.cos(a), -math.sin(a))
    v = (q[0] - R0[0], q[1] - R0[1])
    s, o = v[0] * dr[0] + v[1] * dr[1], v[0] * nr[0] + v[1] * nr[1]
    o += lift_o * (1 - smooth((s - 20) / 140))  # moves the point toward the outer edge near the shoulder
    c, d, n = frame_at(pose, cl, min(ARM_LEN, max(0.0, s)))
    k = s if s < 0 else max(0.0, s - ARM_LEN)   # above the joint and past the hand the arm is rigid
    return (c[0] + d[0] * k + n[0] * o, c[1] + d[1] * k + n[1] * o)
def unit(v):
    l = math.hypot(*v); return (v[0] / l, v[1] / l)
SHOULDER_BALL = ((820.0, 1014.0), (840.0, 1000.0), 56.0)   # where it is at rest and with the arm up, its radius
def raised(pose): return smooth((pose[0] - REST[0]) / (90 - REST[0]))
def ball_at(pose):
    (x0, y0), (x1, y1), r = SHOULDER_BALL; k = raised(pose)
    return (x0 + (x1 - x0) * k, y0 + (y1 - y0) * k)
def arm_points(pose):
    cl = centre(pose)
    outline = [skin(pose, cl, q) for q in ARM_OUTLINE]
    # with the arm up, the line near the shoulder moves closer to the top edge, like the body's line, so it doesn't dip
    arm = [skin(pose, cl, q, 14 * raised(pose)) for q in ARM_LINE[LINE_BRIDGE_TO - 1:]]
    # from the body's shoulder to the arm: a curve that keeps both directions, the traced line at rest
    b0, e = ARM_LINE_BODY[-1], arm[1]
    tb, te = unit((ARM_LINE[0][0] - ARM_LINE_BODY[-2][0], ARM_LINE[0][1] - ARM_LINE_BODY[-2][1])), unit((arm[2][0] - arm[0][0], arm[2][1] - arm[0][1]))
    h = math.dist(b0, e) * 0.36
    c1, c2 = (b0[0] + tb[0] * h, b0[1] + tb[1] * h), (e[0] - te[0] * h, e[1] - te[1] * h)
    def bez(t):
        m = 1 - t
        return tuple(m ** 3 * b0[i] + 3 * m * m * t * c1[i] + 3 * m * t * t * c2[i] + t ** 3 * e[i] for i in range(2))
    line = ARM_LINE_BODY + [bez(k / 5) for k in range(1, 5)] + arm[1:]
    shadow = [skin(pose, cl, q) for q in ARM_SHADOW]
    return outline, line, shadow
def arm_shapes(pose, raw=False):
    outline, line, shadow = arm_points(pose)
    if raw: return outline + line + shadow + [ball_at(pose)]
    return path(outline), path(line, closed=False), path(shadow, closed=False)

# ---- The motion: smooth functions of the loop's time t (0..1), so nothing stops and starts with a jerk ----
def smoother(x):
    x = min(1.0, max(0.0, x)); return x * x * x * (x * (6 * x - 15) + 10)
def ramp(t, a, b): return smoother((t - a) / (b - a))
def bump(t, a, b):
    """0 outside [a, b], a soft hill inside it"""
    if t <= a or t >= b: return 0.0
    return math.sin(math.pi * (t - a) / (b - a)) ** 2
WAVE_PERIOD = 0.22               # one wave there and back: 0.77s
WAVE_PEAK = 0.215                # the hand at its highest for the first time
def lift(t): return ramp(t, 0.06, 0.25) * (1 - ramp(t, 0.6, 0.85))
def wave_env(t): return ramp(t, 0.13, 0.25) * (1 - ramp(t, 0.55, 0.7))
def swing(t, lag=0.0): return math.cos(2 * math.pi * (t - WAVE_PEAK - lag) / WAVE_PERIOD) * wave_env(t)
def antic(t): return bump(t, 0.015, 0.11)
def pose_at(t):
    """(shoulder, hand) angles: up with a dip first, two waves of the forearm with the upper arm a little behind, down"""
    a0 = REST[0] + (90 - REST[0]) * lift(t) - 4 * antic(t) + 3 * swing(t, 0.03)
    a1 = REST[1] + (153 - REST[1]) * lift(t) - 7 * antic(t) + 20 * swing(t)
    return (a0, a1)
def head_tilt(t):
    """Degrees: the head leans in a little after the arm goes up, sways with the waves and settles with a small overshoot"""
    return -3.6 * lift(t - 0.03) - 1.1 * swing(t, 0.05) + 0.9 * bump(t, 0.78, 0.95)
def squash(t):
    """(sx, sy) of the whole mascot: squash before the arm goes up, stretch while it rises, a small settle at the end"""
    return (1 + 0.012 * antic(t) - 0.006 * bump(t, 0.08, 0.26) + 0.006 * bump(t, 0.76, 0.93),
            1 - 0.015 * antic(t) + 0.012 * bump(t, 0.08, 0.26) - 0.007 * bump(t, 0.76, 0.93))
def crease(t): return 1 - ramp(lift(t), 0.0, 0.35)
def head_tilt_wink(t):
    """Without the wave: the head leans in just before the wink, holds through it and settles with a small overshoot"""
    return -3.2 * ramp(t, 0.2, 0.35) * (1 - ramp(t, 0.5, 0.68)) + 0.6 * bump(t, 0.66, 0.84)
def squash_wink(t):
    """Without the wave: a small stretch as the head leans in, a soft settle after the wink"""
    return (1 - 0.005 * bump(t, 0.2, 0.38) + 0.004 * bump(t, 0.46, 0.64),
            1 + 0.010 * bump(t, 0.2, 0.38) - 0.006 * bump(t, 0.46, 0.64))

def css_keyframes(name, value, step=0.02):
    """CSS keyframes sampled from a smooth function; with linear timing between them the motion stays smooth"""
    rows, t = [], 0.0
    while t <= 1.0 + 1e-9:
        rows.append(f"      {f(t * 100)}% {{ {value(t)} }}"); t += step
    return f"    @keyframes {name} {{\n" + "\n".join(rows) + "\n    }"

def arm_animation(eps=1.2, min_step=0.004, max_step=0.03):
    """SMIL values of the arm's paths: the shape of a path can't be animated with CSS in Safari. Poses are taken more often
    where the arm moves fast, so that straight-line blending between them stays within eps units of the real shape"""
    cache = {}
    def cloud(t):
        if t not in cache: cache[t] = arm_shapes(pose_at(t), raw=True)
        return cache[t]
    def error(t0, t1):
        m, a, b = cloud((t0 + t1) / 2), cloud(t0), cloud(t1)
        return max(math.dist(q[:2], ((x[0] + y[0]) / 2, (x[1] + y[1]) / 2)) for q, x, y in zip(m, a, b))
    times = [0.0]
    for k in range(int(1 / max_step) + 1):
        t0, t1 = k * max_step, min(1.0, (k + 1) * max_step)
        if t0 >= 1.0: break
        stack = [(t0, t1)]
        while stack:
            a, b = stack.pop()
            if b - a > min_step and error(a, b) > eps:
                mid = (a + b) / 2; stack += [(mid, b), (a, mid)]
            else:
                times.append(b)
    # drop poses that are the same as both neighbours (the arm at rest)
    keep = [times[0]]
    for i in range(1, len(times) - 1):
        if max(abs(x - y) for x, y in zip(pose_at(times[i]), pose_at(keep[-1]))) > 1e-6 or \
           max(abs(x - y) for x, y in zip(pose_at(times[i]), pose_at(times[i + 1]))) > 1e-6:
            keep.append(times[i])
    keep.append(1.0)
    shapes = [arm_shapes(pose_at(t)) for t in keep]
    balls = [ball_at(pose_at(t)) for t in keep]
    return shapes, balls, ';'.join(('%.4f' % t).rstrip('0').rstrip('.') if t else '0' for t in keep)

defs = f'''
    <linearGradient id="hs-ear" gradientUnits="userSpaceOnUse" x1="0" y1="{f(p(0,178)[1])}" x2="0" y2="{f(p(0,360)[1])}">
      <stop offset="0" stop-color="#5DB8F9"/><stop offset="1" stop-color="#3A8AF5"/>
    </linearGradient>
    <linearGradient id="hs-shell" gradientUnits="userSpaceOnUse" x1="{pt(p(430,260)).replace(' ', '" y1="')}" x2="{pt(p(960,930)).replace(' ', '" y2="')}">
      <stop offset="0" stop-color="#40A4FB"/><stop offset="0.45" stop-color="#3C86F7"/><stop offset="1" stop-color="#3933E9"/>
    </linearGradient>
    <linearGradient id="hs-plate" gradientUnits="userSpaceOnUse" x1="0" y1="{f(p(0,300)[1])}" x2="0" y2="{f(p(0,860)[1])}">
      <stop offset="0" stop-color="#4CF0FD"/><stop offset="0.22" stop-color="#50E1FB"/><stop offset="0.5" stop-color="#53BCFC"/>
      <stop offset="0.76" stop-color="#5597FA"/><stop offset="1" stop-color="#577EF6"/>
    </linearGradient>
    <linearGradient id="hs-rim-light" gradientUnits="userSpaceOnUse" x1="{f(p(196,0)[0])}" y1="0" x2="{f(p(330,0)[0])}" y2="0">
      <stop offset="0" stop-color="#FFFFFF" stop-opacity="0.85"/><stop offset="1" stop-color="#FFFFFF" stop-opacity="0"/>
    </linearGradient>
    <linearGradient id="hs-eye-ring" gradientUnits="userSpaceOnUse" x1="-55" y1="-55" x2="55" y2="55">
      <stop offset="0" stop-color="#C4F4FB"/><stop offset="0.45" stop-color="#62D7F7"/><stop offset="1" stop-color="#3CC3F5"/>
    </linearGradient>
    <linearGradient id="hs-body" gradientUnits="userSpaceOnUse" x1="0" y1="{f(p(0,850)[1])}" x2="0" y2="{f(p(0,1460)[1])}">
      <stop offset="0" stop-color="#43A3F8"/><stop offset="0.18" stop-color="#3F8BF6"/><stop offset="0.38" stop-color="#3B69F0"/>
      <stop offset="0.6" stop-color="#3653EC"/><stop offset="1" stop-color="#3140EA"/>
    </linearGradient>
    <linearGradient id="hs-line" gradientUnits="userSpaceOnUse" x1="0" y1="{f(p(0,870)[1])}" x2="0" y2="{f(p(0,1260)[1])}">
      <stop offset="0" stop-color="#4CF3FF"/><stop offset="1" stop-color="#34C4FA"/>
    </linearGradient>
    <radialGradient id="hs-belly" gradientUnits="userSpaceOnUse" cx="{f(p(520,1040)[0])}" cy="{f(p(520,1040)[1])}" r="330">
      <stop offset="0" stop-color="#5EE3FA"/><stop offset="0.55" stop-color="#4AC3F8"/><stop offset="1" stop-color="#45A0FA"/>
    </radialGradient>
    <clipPath id="hs-visor-clip"><path d="{path(VISOR)}"/></clipPath>'''

def eye_open(c):
    cx, cy = p(*c)
    return (f'<g transform="translate({f(cx)} {f(cy)})">'
            f'<circle r="54" fill="#020204" stroke="url(#hs-eye-ring)" stroke-width="16"/>'
            f'<circle cx="{PUPIL[0]}" cy="{PUPIL[1]}" r="15" fill="#FFFFFF"/></g>')

belly_c = p(565, 1166)
hl_a, hl_b = p(507.5, 1003), p(449, 1255)
sx, sy = p(*SHOULDER)

ARM_SHAPES, ARM_BALLS, ARM_KEYS = arm_animation() if WAVE_ON else ([], [], '')
print(VARIANT, 'arm poses', len(ARM_SHAPES))
def fx(v, d=4): return ('%.*f' % (d, v)).rstrip('0').rstrip('.')
TILT = head_tilt if WAVE_ON else head_tilt_wink
SQUASH = squash if WAVE_ON else squash_wink
TILT_KF = css_keyframes('hs-tilt', lambda t: f"transform: rotate({fx(TILT(t), 2)}deg);")
BREATHE_KF = css_keyframes('hs-breathe', lambda t: f"transform: scale({fx(SQUASH(t)[0])}, {fx(SQUASH(t)[1])});")
rest = arm_shapes(REST)
def anim(i):
    values = ';'.join(sh[i] for sh in ARM_SHAPES)
    return f'<animate attributeName="d" dur="3.5s" repeatCount="indefinite" calcMode="linear" keyTimes="{ARM_KEYS}" values="{values}"/>'

TITLE = {'wave-wink': 'The Hyperskill mascot waves and winks', 'wave': 'The Hyperskill mascot waves',
         'wink': 'The Hyperskill mascot winks'}[VARIANT]
WHAT = {'wave-wink': 'It waves twice, winking in the middle of the wave', 'wave': 'It waves twice',
        'wink': 'It leans its head in and winks'}[VARIANT]
CSS_EYES = """    #eye-right-open, #eye-right-wink { transform-origin: %spx %spx; }
    #eye-right-open { animation-name: hs-eye-open; }
    #eye-right-wink { animation-name: hs-eye-wink; opacity: 0; }""" % (f(p(*EYE_R)[0]), f(p(*EYE_R)[1])) if WINK_ON else \
    "    /* This version doesn't wink: the closed eye stays hidden */\n    #eye-right-wink { opacity: 0; }"
CSS_WINK_KF = """    /* The wink: the open eye closes in 50ms, the wink shows for 0.4s, then the eye opens again */
    @keyframes hs-eye-open {
      0%, 35.5% { opacity: 1; transform: scaleY(1); }
      36.9% { opacity: 1; transform: scaleY(0.15); }
      37%, 47.2% { opacity: 0; transform: scaleY(0.15); }
      47.3% { opacity: 1; transform: scaleY(0.15); }
      48.8%, 100% { opacity: 1; transform: scaleY(1); }
    }
    @keyframes hs-eye-wink {
      0%, 36.9% { opacity: 0; transform: scale(0.7); }
      37% { opacity: 1; transform: scale(0.7); }
      38.6%, 47.2% { opacity: 1; transform: scale(1); }
      47.3%, 100% { opacity: 0; transform: scale(1); }
    }
""" if WINK_ON else ""
CSS_ARM = "    #arm-right-rest { display: none; }\n" if WAVE_ON else ""
REDUCED = ("""      #mascot, #head, #eye-right-open, #eye-right-wink { animation: none; }
      /* The arm bends with SMIL, which this query can't stop: the arm at rest is shown instead */
      #arm-right { display: none; }
      #arm-right-rest { display: inline; }""" if WAVE_ON else
           "      #mascot, #head, #eye-right-open, #eye-right-wink { animation: none; }")
def ball(animated):
    """The round shoulder under the arm: it covers the joint, and moves up a little as the arm goes up"""
    (cx, cy), r = p(*ball_at(REST)), SHOULDER_BALL[2]
    if not animated: return f'      <circle cx="{f(cx)}" cy="{f(cy)}" r="{f(r)}" fill="url(#hs-body)"/>'
    xs = ';'.join(f(p(*b)[0]) for b in ARM_BALLS); ys = ';'.join(f(p(*b)[1]) for b in ARM_BALLS)
    common = f'dur="3.5s" repeatCount="indefinite" calcMode="linear" keyTimes="{ARM_KEYS}"'
    return (f'      <circle cx="{f(cx)}" cy="{f(cy)}" r="{f(r)}" fill="url(#hs-body)">'
            f'<animate attributeName="cx" {common} values="{xs}"/><animate attributeName="cy" {common} values="{ys}"/></circle>')
def arm_layer(gid, suffix, a0='', a2='', a1=''):
    """The arm: its shape is drawn once in defs and used twice, as the fill and as the clip of the shadow inside it"""
    shape = f'<path id="hs-arm-shape{suffix}" d="{rest[0]}">{a0}</path>' if a0 else f'<path id="hs-arm-shape{suffix}" d="{rest[0]}"/>'
    def el(d, attrs, a): return f'<path d="{d}" {attrs}>{a}</path>' if a else f'<path d="{d}" {attrs}/>'
    return '\n'.join([
        f'    <g id="{gid}">',
        f'      <defs>{shape}<clipPath id="hs-arm-clip{suffix}"><use href="#hs-arm-shape{suffix}"/></clipPath></defs>',
        ball(bool(a0)),
        f'      <use href="#hs-arm-shape{suffix}" fill="url(#hs-body)"/>',
        '      ' + el(rest[2], f'clip-path="url(#hs-arm-clip{suffix})" fill="none" stroke="#2A30CD" stroke-opacity="0.85" stroke-width="30" stroke-linecap="round"', a2),
        '      ' + el(rest[1], 'fill="none" stroke="url(#hs-line)" stroke-width="10" stroke-linecap="round"', a1),
        '    </g>'])
if WAVE_ON:
    ARM = arm_layer('arm-right', '', anim(0), anim(2), anim(1)) + '\n' + arm_layer('arm-right-rest', '-rest')
else:
    ARM = arm_layer('arm-right', '')

svg = f'''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {VW} {VH}" role="img" aria-labelledby="hs-mascot-title">
  <title id="hs-mascot-title">{TITLE}</title>
  <style>
    /* {WHAT}.
       One loop of 3.5s; every animation starts at 0 and lasts the whole loop, so a frame of time t is the same in all of them.{'''
       The arm bends with SMIL animate elements on its paths, on the same 3.5s loop.''' if WAVE_ON else ''} */
    #mascot, #head, #eye-right-open, #eye-right-wink {{
      transform-box: view-box;
      animation-duration: 3.5s;
      animation-iteration-count: infinite;
      animation-timing-function: cubic-bezier(0.45, 0, 0.55, 1);
    }}
    /* {'Squash before the arm goes up, stretch while it rises' if WAVE_ON else 'A small stretch and settle'}: the whole mascot, around its feet */
    #mascot {{ transform-origin: {f(p(605,1456)[0])}px {f(p(605,1456)[1])}px; animation-name: hs-breathe; animation-timing-function: linear; }}
    /* Around the neck */
    #head {{ transform-origin: {f(p(*NECK)[0])}px {f(p(*NECK)[1])}px; animation-name: hs-tilt; animation-timing-function: linear; }}
{CSS_EYES}
{CSS_ARM}{TILT_KF}
{BREATHE_KF}
{CSS_WINK_KF}    @media (prefers-reduced-motion: reduce) {{
{REDUCED}
    }}
  </style>
  <defs>{defs}
  </defs>
  <g id="mascot">
    <g id="body">
      <path d="{path(BODY)}" fill="url(#hs-body)"/>
      <path d="{L([(450,1018),(438,1060),(425,1105),(414,1150),(407,1196)])}" fill="none" stroke="#2A31C9" stroke-opacity="0.8" stroke-width="13" stroke-linecap="round"/>
      <ellipse cx="{f(belly_c[0])}" cy="{f(belly_c[1])}" rx="136" ry="182" fill="url(#hs-belly)"/>
      <path d="M{pt(hl_a)}A131 177 0 0 0 {pt(hl_b)}" fill="none" stroke="#A8EFFC" stroke-opacity="0.75" stroke-width="5" stroke-linecap="round"/>
      <path d="{L([(477,866),(484,887),(492,904),(502,918),(514,931),(529,943),(548,953),(572,961),(600,965),(628,963),(653,957),(676,948),(694,936),(709,922),(721,908),(732,893)])}" fill="none" stroke="#4AF1FF" stroke-width="15" stroke-linecap="round"/>
      <path d="{L([(446,882),(418,906),(397,928),(381,948),(367,968),(355,990),(346,1012),(338,1036),(331,1060),(327,1084),(326,1108),(328,1132),(333,1156),(340,1178),(350,1198),(363,1214)])}" fill="none" stroke="url(#hs-line)" stroke-width="10" stroke-linecap="round"/>
    </g>
    <g id="head">
      <g fill="none" stroke="url(#hs-ear)" stroke-width="20">
        <circle cx="{f(p(440,269)[0])}" cy="{f(p(440,269)[1])}" r="81"/>
        <circle cx="{f(p(993,323)[0])}" cy="{f(p(993,323)[1])}" r="81"/>
      </g>
      <path d="{path(HEAD)}" fill="url(#hs-shell)"/>
      <path d="{path(PLATE)}" fill="url(#hs-plate)"/>
      <path d="{path(HEAD)}" fill="none" stroke="url(#hs-rim-light)" stroke-width="5"/>
      <path d="{path(VISOR)}" fill="#020204"/>
      <g clip-path="url(#hs-visor-clip)" fill="#FFFFFF" fill-opacity="0.155">
        <circle cx="{f(p(331,656)[0])}" cy="{f(p(331,656)[1])}" r="68"/>
        <circle cx="{f(p(917,746)[0])}" cy="{f(p(917,746)[1])}" r="70"/>
      </g>
      <path d="M{pt(p(590,601))}Q{pt(p(631,653))} {pt(p(673,605))}" fill="none" stroke="#FFFFFF" stroke-width="17" stroke-linecap="round"/>
      <g id="eye-left">{eye_open(EYE_L)}</g>
      <g id="eye-right-open">{eye_open(EYE_R)}</g>
      <g id="eye-right-wink">
        <path d="M{pt(p(866,559))}L{pt(p(778,592))}L{pt(p(853,645))}" fill="none" stroke="#FFFFFF" stroke-width="17" stroke-linecap="round" stroke-linejoin="round"/>
      </g>
    </g>
{ARM}
  </g>
</svg>
'''
open(OUT, 'w', encoding='utf-8', newline='\n').write(svg)
print('written', OUT, len(svg), 'bytes')
