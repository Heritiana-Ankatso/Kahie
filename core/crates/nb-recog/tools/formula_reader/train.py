"""Small reader for handwritten formulas: strokes -> LaTeX tokens.

Image of the strokes -> small CNN -> GRU decoder with attention. Trained on lines in the app's
format ({"latex": ..., "strokes": [[[x, y], ...], ...]}): the synthetic formulas the app makes from
the owner's symbol sheet, plus their typed corrections.

    python3 -I train.py --train a.jsonl [more.jsonl] --test b.jsonl --out reader.pt [--epochs 12]

Everything runs on the CPU. The result is a research model, not shipped in the app.
"""
import argparse, json, random, sys, time
import numpy as np
import torch
import torch.nn as nn
import torch.nn.functional as F
from PIL import Image, ImageDraw

H, W = 64, 256
BOS, EOS, PAD = 0, 1, 2


def tokens(s):
    """The same tokens as SyntheticFormulas.tokens."""
    out, i = [], 0
    while i < len(s):
        c = s[i]
        if c == " ":
            i += 1
        elif c == "\\":
            j = i + 1
            if j < len(s) and s[j].isalpha():
                while j < len(s) and s[j].isalpha():
                    j += 1
            else:
                j += 1
            t = s[i:j]
            if t != "\\,":
                out.append(t)
            i = j
        else:
            out.append(c); i += 1
    return out


def render(strokes, k=4):
    pts = [p for s in strokes for p in s]
    xs, ys = [p[0] for p in pts], [p[1] for p in pts]
    x0, y0, x1, y1 = min(xs), min(ys), max(xs), max(ys)
    m = 3
    sc = min((W - 2 * m) / max(x1 - x0, 1e-3), (H - 2 * m) / max(y1 - y0, 1e-3))
    sc = min(sc, 2.0)  # do not blow a single symbol up
    ox = (W - (x1 - x0) * sc) / 2; oy = (H - (y1 - y0) * sc) / 2
    im = Image.new("L", (W * k, H * k), 0)
    d = ImageDraw.Draw(im)
    for s in strokes:
        q = [((x - x0) * sc + ox) * k for x, _ in s], [((y - y0) * sc + oy) * k for _, y in s]
        xy = list(zip(*q))
        if len(xy) == 1:
            xy = xy * 2
        d.line(xy, fill=255, width=int(1.6 * k), joint="curve")
    return np.asarray(im.resize((W, H), Image.BILINEAR), dtype=np.uint8)


def load(paths):
    rows = []
    for p in paths:
        for line in open(p):
            o = json.loads(line)
            if o["strokes"]:
                rows.append((o["latex"], o["strokes"]))
    return rows


class Reader(nn.Module):
    def __init__(self, nv, d=192):
        super().__init__()
        def blk(i, o): return nn.Sequential(nn.Conv2d(i, o, 3, padding=1), nn.BatchNorm2d(o), nn.ReLU())
        self.enc = nn.Sequential(blk(1, 32), nn.MaxPool2d(2), blk(32, 64), nn.MaxPool2d(2), blk(64, 128), nn.MaxPool2d(2), blk(128, d))
        self.pos = nn.Parameter(torch.randn(1, (H // 8) * (W // 8), d) * 0.02)
        self.emb = nn.Embedding(nv, d)
        self.gru = nn.GRUCell(2 * d, d)
        self.q = nn.Linear(d, d)
        self.out = nn.Linear(2 * d, nv)
        self.d = d

    def encode(self, x):
        f = self.enc(x)                       # B, d, H/8, W/8
        return f.flatten(2).transpose(1, 2) + self.pos

    def step(self, mem, h, tok):
        a = torch.softmax((mem * self.q(h)[:, None]).sum(-1) / self.d ** 0.5, dim=1)
        ctx = (a[..., None] * mem).sum(1)
        h = self.gru(torch.cat([self.emb(tok), ctx], -1), h)
        return self.out(torch.cat([h, ctx], -1)), h

    def forward(self, x, tgt):
        mem = self.encode(x)
        h = mem.mean(1)
        logits = []
        for t in range(tgt.shape[1] - 1):
            l, h = self.step(mem, h, tgt[:, t]); logits.append(l)
        return torch.stack(logits, 1)

    @torch.no_grad()
    def decode(self, x, maxlen=60):
        mem = self.encode(x); h = mem.mean(1)
        tok = torch.full((x.shape[0],), BOS, dtype=torch.long)
        out = []
        for _ in range(maxlen):
            l, h = self.step(mem, h, tok); tok = l.argmax(-1); out.append(tok)
        return torch.stack(out, 1).tolist()


def edit(a, b):
    d = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        p, d[0] = d[0], i
        for j, y in enumerate(b, 1):
            p, d[j] = d[j], min(d[j] + 1, d[j - 1] + 1, p + (x != y))
    return d[-1]


def evaluate(model, imgs, toks, itos):
    model.eval(); exact = errs = total = 0
    for i in range(0, len(imgs), 128):
        x = torch.from_numpy(imgs[i:i + 128]).float()[:, None] / 255
        for seq, ref in zip(model.decode(x), toks[i:i + 128]):
            hyp = []
            for t in seq:
                if t == EOS: break
                hyp.append(itos[t])
            exact += hyp == ref; errs += edit(hyp, ref); total += len(ref)
    return exact / len(imgs), errs / total


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--train", nargs="+", required=True)
    ap.add_argument("--test", nargs="+", required=True)
    ap.add_argument("--out", default="reader.pt")
    ap.add_argument("--epochs", type=int, default=12)
    ap.add_argument("--limit", type=int, default=0)
    a = ap.parse_args()
    torch.set_num_threads(4); torch.manual_seed(0); random.seed(0)
    tr, te = load(a.train), load(a.test)
    if a.limit: tr = tr[:a.limit]
    vocab = ["<s>", "</s>", "<pad>"] + sorted({t for l, _ in tr + te for t in tokens(l)})
    stoi = {t: i for i, t in enumerate(vocab)}
    t0 = time.time()
    tri = np.stack([render(s) for _, s in tr]); tei = np.stack([render(s) for _, s in te])
    trt = [tokens(l) for l, _ in tr]; tet = [tokens(l) for l, _ in te]
    print(f"{len(tr)} train, {len(te)} test, {len(vocab)} tokens, rendered in {time.time() - t0:.0f} s", flush=True)
    model = Reader(len(vocab))
    opt = torch.optim.AdamW(model.parameters(), 2e-3, weight_decay=1e-4)
    steps = a.epochs * (len(tr) // 64); sched = torch.optim.lr_scheduler.OneCycleLR(opt, 3e-3, total_steps=steps)
    for ep in range(a.epochs):
        model.train(); order = np.random.permutation(len(tr)); tot = 0
        for b in range(len(tr) // 64):
            idx = order[b * 64:(b + 1) * 64]
            x = torch.from_numpy(tri[idx]).float()[:, None] / 255
            # a little shift and scale noise on the picture
            if random.random() < 0.5:
                x = torch.roll(x, (random.randint(-2, 2), random.randint(-6, 6)), (2, 3))
            L = max(len(trt[i]) for i in idx) + 2
            tgt = torch.full((len(idx), L), PAD, dtype=torch.long)
            for r, i in enumerate(idx):
                s = [BOS] + [stoi[t] for t in trt[i]] + [EOS]; tgt[r, :len(s)] = torch.tensor(s)
            loss = F.cross_entropy(model(x, tgt).reshape(-1, len(vocab)), tgt[:, 1:].reshape(-1), ignore_index=PAD)
            opt.zero_grad(); loss.backward(); nn.utils.clip_grad_norm_(model.parameters(), 1.0); opt.step(); sched.step(); tot += loss.item()
        ex, ter = evaluate(model, tei, tet, vocab)
        print(f"epoch {ep + 1}: loss {tot / (len(tr) // 64):.3f}  held-out writers: exact {ex:.1%}  token error {ter:.1%}  ({time.time() - t0:.0f} s)", flush=True)
    torch.save({"model": model.state_dict(), "vocab": vocab}, a.out)


if __name__ == "__main__":
    main()
