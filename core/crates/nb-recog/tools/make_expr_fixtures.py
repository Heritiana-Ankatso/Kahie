"""Writes tests/fixtures/expr_strokes.json: handwritten expressions drawn by Mikajy's synthetic
generator (training/synth) with fonts the glyph model was NOT trained on.

Usage (needs a Mikajy checkout, GPL-3.0-or-later after the owner's relicensing, and its dependencies):
    python3 -I make_expr_fixtures.py <mikajy>/training <dir with held-out OFL .ttf> out.json [count] [seed]
Each entry: {"latex", "expected" (linear syntax of nb_math::parse), "strokes": [[[x, y], ...]]}.
"""
import json, re, sys
sys.path.insert(0, sys.argv[1])
import numpy as np
from synth.glyphs import GlyphBank
from synth.session import make_sample

DOMAINS = ['arith', 'fraction', 'power', 'root', 'trig']


def braces(s, i):
    """Index just after the {...} group starting at s[i] == '{', and its inside."""
    d = 0
    for j in range(i, len(s)):
        d += (s[j] == '{') - (s[j] == '}')
        if d == 0:
            return j + 1, s[i + 1:j]
    raise ValueError


def lin(s):
    s = s.replace('\\left', '').replace('\\right', '').replace('\\times', '*').replace('\\div', '/').replace('\\cdot', '*')
    s = s.replace('\\pi', 'pi')
    out, i = '', 0
    while i < len(s):
        if s.startswith('\\frac', i):
            j, a = braces(s, s.index('{', i)); k, b = braces(s, j)
            out += '(%s)/(%s)' % (lin(a), lin(b)); i = k
        elif s.startswith('\\sqrt', i):
            j, a = braces(s, s.index('{', i)); out += 'sqrt(%s)' % lin(a); i = j
        elif s[i] == '^':
            if s[i + 1] == '{':
                j, a = braces(s, i + 1); out += '^(%s)' % lin(a); i = j
            else:
                out += '^(%s)' % s[i + 1]; i += 2
        elif s[i] == '\\':
            m = re.match(r'\\([a-z]+)', s[i:])
            out += m.group(1); i += len(m.group(0))
            if m.group(1) in ('sin', 'cos', 'tan', 'ln', 'log'):
                t = s[i:].lstrip()
                if t and t[0] != '(' and t[0] != '\\':
                    k = re.match(r'[a-z0-9]', t)
                    if k:
                        out += '(%s)' % k.group(0); i = len(s) - len(t) + 1
        elif s[i] in '{}':
            i += 1                                      # grouping braces carry no meaning here
        else:
            out += s[i]; i += 1
    return re.sub(r'\s+', '', out)


def main():
    train, fonts, dest = sys.argv[1:4]
    count = int(sys.argv[4]) if len(sys.argv) > 4 else 40
    seed = int(sys.argv[5]) if len(sys.argv) > 5 else 11          # the committed test set uses 11; tune on another seed
    bank = GlyphBank(fonts)
    rng = np.random.default_rng(seed)
    res, tries = [], 0
    while len(res) < count and tries < count * 400:
        tries += 1
        smp = make_sample(rng, bank, DOMAINS[tries % len(DOMAINS)])
        if not smp or len(smp['latex']) != 1 or smp.get('late_groups'):
            continue
        try:
            e = lin(smp['latex'][0])
        except Exception:
            continue
        letters = re.sub(r'sin|cos|tan|ln|log|pi', '', e)
        if '\\' in e or len(e) > 24 or re.search(r'[^0-9+\-*/()=^.xabnte]', letters):
            continue                                    # only symbols the glyph model has (x is the x-shaped glyph)
        strokes = [[[round(float(p[0]), 1), round(float(p[1]), 1)] for p in s['pts']] for s in smp['strokes']]
        res.append({'latex': smp['latex'][0], 'expected': e, 'strokes': strokes})
    json.dump(res, open(dest, 'w'), separators=(',', ':'))
    print(len(res), 'fixtures')


main()
