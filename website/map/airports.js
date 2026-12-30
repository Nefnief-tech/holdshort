// Airports drawn in detail, from X-Plane Scenery Gateway packs. AirportDrawings.kt loads them from our own copy.
/** ICAO code to [lon, lat, pack, artist]. */
let airports = {}, asked = false;
/** What the free map draws of an airport, in the way here. */
const plain = ['apron', 'aeroway-taxiway', 'aeroway-runway', 'aeroway-runway-casing', 'aeroway-area', 'taxi-lamps'];

/** West, south, east, north. */
const box = (ring) => { const x = ring.map((p) => p[0]), y = ring.map((p) => p[1]); return [Math.min(...x), Math.min(...y), Math.max(...x), Math.max(...y)]; };
const meet = (a, b) => a[0] < b[2] && b[0] < a[2] && a[1] < b[3] && b[1] < a[3];

/** Returns what to call whenever the map has moved, come to rest or been raised. */
export function detailed(map, dark, raised) {
  const known = {}, doubled = new Set();
  let shown = '';

  const add = (id, d) => {
    const c = dark ? { asphalt: '#2d3034', concrete: '#383c42', runway: '#43474e', yellow: '#b9a13a', white: '#8c9198', red: '#9c4a45' }
      : { asphalt: '#d3d7dc', concrete: '#e4e7ea', runway: '#9aa3ae', yellow: '#c99a00', white: '#ffffff', red: '#c8453d' };
    for (const part of ['pave', 'runways', 'lines', 'flood', 'solids']) map.addSource(`${id}-${part}`, { type: 'geojson', data: d[part], maxzoom: 16 });
    const own = [];
    const layer = (part, type, source, under, rest) => {
      own.push(`${id}-${part}`);
      map.addLayer({ id: `${id}-${part}`, type, source: `${id}-${source}`, minzoom: 11, ...rest }, under);
    };
    layer('pave', 'fill', 'pave', 'building', { paint: { 'fill-color': ['case', ['any', ['==', ['get', 's'], 2], ['all', ['>=', ['get', 's'], 50], ['<', ['get', 's'], 58]]], c.concrete, c.asphalt] } });
    layer('runways', 'fill', 'runways', 'building', { paint: { 'fill-color': c.runway } });
    for (const color of ['white', 'red', 'yellow']) {
      layer(color, 'line', 'lines', 'building', { minzoom: 14, filter: ['==', ['get', 'c'], color], paint: { 'line-color': c[color], 'line-width': ['interpolate', ['exponential', 2], ['zoom'], 14, 0.6, 17, 1.5, 20, 7] } });
    }
    if (dark) {
      layer('flood', 'circle', 'flood', 'building', { minzoom: 14, paint: { 'circle-color': '#ffd9a0', 'circle-blur': 1, 'circle-opacity': 0.22, 'circle-pitch-alignment': 'map', 'circle-radius': ['interpolate', ['exponential', 2], ['zoom'], 13, 4, 20, 540] } });
      for (const [lamp, color] of [['green', '#3ddc84'], ['blue', '#4d8dff']]) {
        layer(lamp, 'line', 'lines', 'glow', { minzoom: 14, filter: ['==', ['get', 'c'], lamp], layout: { 'line-cap': 'round' }, paint: { 'line-color': color, 'line-width': 1.8, 'line-dasharray': [0, 7] } });
      }
    }
    // The free map runs neighbouring buildings together, so from above the terminals are theirs, too.
    layer('plan', 'fill', 'solids', 'taxiways', { minzoom: 12, filter: ['==', ['get', 'k'], 'term'], paint: { 'fill-color': dark ? '#6d7482' : '#a9b4bf' } });
    layer('solid', 'fill-extrusion', 'solids', 'taxiways', { minzoom: 12, paint: {
      'fill-extrusion-color': ['match', ['get', 'k'], 'term', dark ? '#8a94a3' : '#b3bdc8', 'roof', dark ? '#a7b0bd' : '#cfd6dd', 'glass', dark ? '#71899b' : '#a9c8d8',
        'plant', dark ? '#6c7683' : '#99a4b0', 'jet', dark ? '#c9d0d9' : '#f4f6f8', dark ? '#4a4f57' : '#d5dade'],
      'fill-extrusion-height': ['get', 't'], 'fill-extrusion-base': ['get', 'b'],
    } });
    known[id] = { own, boxes: d.solids.features.map((f) => box(f.geometry.coordinates[0])), built: d.built };
  };

  const show = (id, on) => { if (map.getLayer(id)) map.setLayoutProperty(id, 'visibility', on ? 'visible' : 'none'); };

  return function place() {
    const { lng, lat } = map.getCenter();
    const near = map.getZoom() >= 11;
    if (near && !asked) {
      asked = true;
      fetch('airports.json').then((r) => r.json()).then((d) => { airports = d; place(); }).catch(() => { asked = false; });
    }
    const far = (id) => Math.hypot(airports[id][1] - lat, (airports[id][0] - lng) * Math.cos(lat * Math.PI / 180));
    const [here] = near ? Object.keys(airports).filter((id) => far(id) < 0.1).sort((a, b) => far(a) - far(b)) : [];
    if (here && !(here in known)) {
      known[here] = null;
      // If it fails, the free map's own drawing stays.
      fetch(`${here}-${airports[here][2]}.json`).then((r) => r.json()).then((d) => { add(here, d); place(); }).catch((e) => console.warn(`${e}`));
    }
    const now = here && known[here] ? here : undefined;
    // Some packs know no shapes of the terminals: there the free map's stay.
    const built = now && known[now].built;
    if (now && raised()) {
      // Where both know a building, the one of the pack stays.
      const before = doubled.size;
      for (const b of map.querySourceFeatures('openmaptiles', { sourceLayer: 'building' })) {
        if (b.id == null || doubled.has(b.id)) continue;
        const parts = b.geometry.type === 'Polygon' ? [b.geometry.coordinates] : b.geometry.coordinates;
        if (parts.some(([ring]) => { const its = box(ring); return known[now].boxes.some((one) => meet(one, its)); })) doubled.add(b.id);
      }
      if (doubled.size > before) map.setFilter('solid', ['!', ['in', ['id'], ['literal', [...doubled]]]]);
    }
    const state = `${now} ${raised()}`;
    if (state === shown) return;
    shown = state;
    for (const id of plain) show(id, !now);
    show('building', !(now && raised()));
    show('terminals', !(built || (now && raised())));
    for (const [id, one] of Object.entries(known)) for (const l of one?.own ?? []) show(l, id === now && (l === `${id}-solid` ? raised() : l !== `${id}-plan` || !raised()));
  };
}
