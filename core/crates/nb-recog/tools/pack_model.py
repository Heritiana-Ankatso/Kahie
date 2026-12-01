"""Packs a trained glyph model for Kahie and writes a Rust parity fixture.

    python3 pack_model.py <model4.json (float32 checkpoint)> <heldout.npz> <crates/nb-recog dir>

Writes models/glyph-v1.f16.json (float16 weights, the format `nb_recog::glyph::GlyphModel` loads)
and tests/fixtures/glyph_parity.json: 16 held-out images with the probabilities a plain numpy
forward pass gives on the *float16-rounded* weights. The Rust test must agree within 1e-3.
The training script is Mikajy's `training/train4.py` (see models/MODEL.md for the exact command).
"""
import base64, json, pathlib, sys
import numpy as np

T = ("w1", "b1", "w2", "b2", "w3", "b3", "w4", "b4")


def conv(x, w, b):
    H, W, _ = x.shape
    p = np.pad(x, ((1, 1), (1, 1), (0, 0)))
    o = np.zeros((H, W, w.shape[3]), np.float32) + b
    for ky in range(3):
        for kx in range(3):
            o += np.einsum('hwc,cd->hwd', p[ky:ky + H, kx:kx + W], w[ky, kx])
    return np.maximum(o, 0)


def pool(x):
    H, W, C = x.shape
    return x.reshape(H // 2, 2, W // 2, 2, C).max(axis=(1, 3))


def forward(P, img):
    h = pool(conv(img.reshape(28, 28, 1), P['w1'], P['b1']))
    h = pool(conv(h, P['w2'], P['b2'])).reshape(-1)
    h = np.maximum(h @ P['w3'] + P['b3'], 0)
    z = h @ P['w4'] + P['b4']
    e = np.exp(z - z.max())
    return e / e.sum()


def main():
    src, held, crate = sys.argv[1], sys.argv[2], pathlib.Path(sys.argv[3])
    m = json.load(open(src))
    nc = len(m['cls'])
    raw = {k: np.frombuffer(base64.b64decode(m[k]), dtype='<f4') for k in T}
    f16 = {k: v.astype('<f2') for k, v in raw.items()}
    assert all(np.isfinite(v).all() for v in f16.values())
    c1, c2, fc = len(raw['b1']), len(raw['b2']), len(raw['b3'])
    shapes = dict(w1=(3, 3, 1, c1), b1=(c1,), w2=(3, 3, c1, c2), b2=(c2,), w3=(49 * c2, fc), b3=(fc,), w4=(fc, nc), b4=(nc,))
    P = {k: f16[k].astype(np.float32).reshape(shapes[k]) for k in T}
    out = {'fmt': 'f16', 'cls': m['cls'], **{k: base64.b64encode(f16[k].tobytes()).decode() for k in T}}
    (crate / 'models').mkdir(exist_ok=True)
    (crate / 'models/glyph-v1.f16.json').write_text(json.dumps(out, separators=(',', ':'), ensure_ascii=False))
    d = np.load(held)
    rng = np.random.default_rng(5)
    idx = rng.choice(len(d['Xh']), 16, replace=False)
    xs = [np.round(d['Xh'][i], 4).astype(np.float32) for i in idx]        # what the Rust test is given
    fx = [{'x': [float(v) for v in x], 'p': [float(v) for v in forward(P, x)]} for x in xs]
    (crate / 'tests/fixtures').mkdir(parents=True, exist_ok=True)
    (crate / 'tests/fixtures/glyph_parity.json').write_text(json.dumps({'cls': m['cls'], 'cases': fx}, separators=(',', ':'), ensure_ascii=False))
    ok = np.mean([np.argmax(forward(P, d['Xh'][i])) == d['Yh'][i] for i in range(0, len(d['Xh']), 7)])
    print('classes', nc, 'f16 held-out-font accuracy (numpy, sampled)', round(float(ok), 4))


main()
