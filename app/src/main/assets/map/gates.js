// Finds a gate among the names on the map: "C39-C42", "D53/D54" and "B/C30-B/C33" stand for several.
// tools/gates_test.mjs checks it.
const canon = (name) => name.replace(/^([A-Z]*)0*(?=\d)/, '$1');

function several(end) {
  const parts = end.split('/').filter(Boolean);
  // "B/C30": the letter alone shares the number of the one after it.
  return parts.map((p, i) => (/\d/.test(p) ? p : p + (parts.slice(i + 1).find((q) => /\d/.test(q)) ?? '').replace(/^[A-Z]+/, ''))).map(canon);
}

export function names(ref) {
  const all = new Set();
  for (const part of `${ref ?? ''}`.toUpperCase().replace(/\b(GATES?|TOR)\b/g, '').replace(/\s+/g, '').split(/[;,]/)) {
    const ends = part.split(/[-–]/).filter(Boolean);
    // "B-12" is one gate, not a range.
    if (ends.length === 2 && /^[A-Z]+$/.test(ends[0])) ends.splice(0, 2, ends.join(''));
    const [from = [], to = []] = ends.map(several);
    for (const name of [...from, ...to]) all.add(name);
    for (const a of from) {
      const [, letters, low] = a.match(/^([A-Z]*)(\d+)$/) ?? [];
      const high = to.map((b) => b.match(/^([A-Z]*)(\d+)$/)).find((m) => m && m[1] === letters)?.[2];
      if (high - low <= 30) for (let n = +low; n <= +high; n++) all.add(letters + n);
    }
  }
  return all;
}

/** The one that is [gate], or nothing when it is unknown or the name is used in several places: a wrong sign is worse than none. */
export function locate(gates, gate) {
  const mine = names(gate);
  const hits = gates.map((g) => ({ ...g, names: names(g.ref) })).filter((g) => [...mine].some((n) => g.names.has(n)));
  const least = Math.min(...hits.map((g) => g.names.size));
  // The one with this name alone before a range that includes it.
  const best = hits.filter((g) => g.names.size === least);
  if (!best.length) return null;
  const far = (a, b) => Math.hypot(a[1] - b[1], (a[0] - b[0]) * Math.cos(a[1] * Math.PI / 180)) * 111_000;
  return best.every((g) => far(g.at, best[0].at) < 200) ? best[0] : null;
}
