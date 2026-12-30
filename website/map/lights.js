// Runway lights in the usual pattern, because the map only knows where the runways are, not their lamps.
// tools/lights_test.mjs checks it.
const METER = 1 / 111_320;
const metric = (lat) => {
  const x = METER / Math.cos(lat * Math.PI / 180);
  return { far: (a, b) => Math.hypot((a[0] - b[0]) / x, (a[1] - b[1]) / METER), x };
};

/** The two ends of every runway. The map cuts them up at the edges of its tiles, so pieces with one name that meet are joined. */
export function runways(pieces) {
  const joined = [];
  for (const { ref, line } of pieces) {
    const name = ref ? ref.replace(/\b0(?=\d)/g, '') : null;
    const { far } = metric(line[0][1]);
    const meets = joined.filter((r) => r.name === name && r.points.some((p) => line.some((q) => far(p, q) < 400)));
    const all = { name, points: [...line, ...meets.flatMap((r) => r.points)] };
    for (const r of meets) joined.splice(joined.indexOf(r), 1);
    joined.push(all);
  }
  return joined.map(({ points }) => {
    const { far } = metric(points[0][1]);
    const farthest = (from) => points.reduce((best, p) => (far(from, p) > far(from, best) ? p : best), from);
    const a = farthest(points[0]);
    return [a, farthest(a)];
  }).filter(([a, b]) => metric(a[1]).far(a, b) > 500);
}

/** White along the edges and the middle, green where it begins, red where it ends, and the white row that leads in. */
export function lights([a, b]) {
  const { far, x } = metric(a[1]), length = far(a, b);
  const ux = (b[0] - a[0]) / x / length, uy = (b[1] - a[1]) / METER / length;
  const at = (along, across) => [a[0] + (ux * along - uy * across) * x, a[1] + (uy * along + ux * across) * METER];
  const all = [], add = (color, along, across) => all.push({ color, at: at(along, across) });
  const steps = Math.round(length / 60);
  for (let i = 1; i < steps; i++) {
    const along = i * length / steps;
    for (const across of [-24, 24]) add('white', along, across);
    add('middle', along, 0);
  }
  for (const [end, out] of [[0, -1], [length, 1]]) {
    for (let across = -24; across <= 24; across += 6) {
      add('green', end + out * 6, across);
      add('red', end - out * 6, across);
    }
    // Short runways rarely have the lead-in.
    if (length < 1500) continue;
    for (let away = 60; away <= 420; away += 60) add('white', end + out * away, 0);
    for (const across of [-15, -7.5, 7.5, 15]) add('white', end + out * 300, across);
  }
  return all;
}
