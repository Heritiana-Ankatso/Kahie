// Tools by category and by level, and what the toolbar shows for each way of working.
//
//   level 1  basic: always available, what the default app shows
//   level 2  advanced: with the Advanced switch
//   level 3  extras: only with the optional Kahie Extras download
//
// The toolbar strip shows the tools of the chosen *profile* ("Notes", "Maths", "Teaching", "Sketching") plus the one or two
// other tools used most recently, gathered by category; the Tools panel lists everything available, category by category.
// Pure functions (no DOM), so they are unit-tested.

export const CATEGORIES = ['write', 'erase', 'insert', 'maths', 'geometry', 'present'];

export const PROFILES = {
  notes: { mode: 'simple', pins: ['pen', 'highlighter', 'eraser', 'select', 'text'] },
  maths: { mode: 'advanced', pins: ['pen', 'eraser', 'select', 'math', 'plot', 'shapes', 'ruler', 'protractor'] },
  teach: { mode: 'simple', pins: ['pen', 'highlighter', 'eraser', 'select', 'text', 'laser', 'curtain', 'timer'] },
  sketch: { mode: 'advanced', pins: ['pen', 'highlighter', 'eraser', 'select', 'image', 'hand'] },
};
export const PROFILE_IDS = Object.keys(PROFILES);

// Tools usable at this mode: level 1 always, level 2 in Advanced, level 3 whenever the extras supply them.
export const usable = (defs, mode) => defs.filter((d) => d.level === 1 || d.level === 3 || (d.level === 2 && mode === 'advanced'));

// Ids shown on the toolbar strip, gathered by category. `defs` are the usable tools.
// With no profile chosen the strip is what it always was: the basic tools, and in Advanced all the advanced ones too.
export function stripIds({ profile, defs, active = null, recent = [], maxRecent = 2 }) {
  const byId = new Map(defs.map((d) => [d.id, d]));
  let ids = PROFILES[profile]
    ? PROFILES[profile].pins.filter((id) => byId.has(id))
    : defs.filter((d) => d.level <= 2).map((d) => d.id);
  const extra = [];
  for (const id of [active, ...recent]) if (id && byId.has(id) && !ids.includes(id) && !extra.includes(id) && extra.length < maxRecent) extra.push(id);
  ids = [...ids, ...extra];
  const rank = (id) => CATEGORIES.indexOf(byId.get(id).cat);
  return ids.map((id, i) => [id, i]).sort((a, b) => rank(a[0]) - rank(b[0]) || a[1] - b[1]).map(([id]) => id);
}

// For the panel: [{ cat, items }] in category order, basic tools before advanced before extras inside each.
export function byCategory(defs) {
  return CATEGORIES.map((cat) => ({ cat, items: defs.filter((d) => d.cat === cat).map((d, i) => [d, i]).sort((a, b) => a[0].level - b[0].level || a[1] - b[1]).map(([d]) => d) }))
    .filter((g) => g.items.length);
}

// Most recent first, no duplicates, at most `max`.
export const pushRecent = (recent, id, max = 6) => [id, ...(recent || []).filter((x) => x !== id)].slice(0, max);
