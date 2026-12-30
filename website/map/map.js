// The free map. FreeMap.kt calls show() with what to draw and look() with where to look.
import * as maplibregl from './maplibre-gl.mjs';
import { detailed } from './airports.js';
import { locate } from './gates.js';
import { lights, runways } from './lights.js';
import { planeLayer } from './plane.js';

const options = new URLSearchParams(location.search);
const dark = options.get('dark') === 'true';
/** From here on an airport fills the screen. */
const CLOSE = 12.5;
const interactive = options.get('interactive') === 'true';
const DOOR = 'M468.5,508.5Q480,497 480,480Q480,463 468.5,451.5Q457,440 440,440Q423,440 411.5,451.5Q400,463 400,480Q400,497 411.5,508.5Q423,520 440,520Q457,520 468.5,508.5ZM280,840L280,760L520,720Q520,720 520,720Q520,720 520,720L520,275Q520,260 511,248Q502,236 488,234L280,200L280,120L500,156Q544,164 572,197Q600,230 600,274L600,718Q600,747 581,769.5Q562,792 533,797L280,840ZM280,760L680,760L680,200Q680,200 680,200Q680,200 680,200L280,200Q280,200 280,200Q280,200 280,200L280,760ZM160,840Q143,840 131.5,828.5Q120,817 120,800Q120,783 131.5,771.5Q143,760 160,760L200,760L200,200Q200,167 223.5,143.5Q247,120 280,120L680,120Q713,120 736.5,143.5Q760,167 760,200L760,760L800,760Q817,760 828.5,771.5Q840,783 840,800Q840,817 828.5,828.5Q817,840 800,840L160,840Z';
const PLANE = 'M22.5 12c0-.8-1.1-1.4-2.5-1.4h-4.8L9.6 2.5H7.4l2.7 8.1H5.6L3.6 8H2l1.1 4L2 16h1.6l2-2.6h4.5l-2.7 8.1h2.2l5.6-8.1H20c1.4 0 2.5-.6 2.5-1.4Z';
document.getElementById('credit').style.background = dark ? '#000a' : '#fffa';
document.body.classList.toggle('dark', dark);
const collect = (features) => ({ type: 'FeatureCollection', features });
const line = ({ points, color, width }) => ({
  type: 'Feature', properties: { color, width }, geometry: { type: 'LineString', coordinates: points },
});

// Before anything is loaded, so that nothing Android says is lost.
let ready = false, scene, view, plane, moving, frame, gate, sign, still = true;
window.show = (next) => { scene = next; draw(); };
window.look = (next) => { view = next; still = true; aim(); };

// Without a connection the route is still drawn, on an empty globe.
const empty = { version: 8, sources: {}, layers: [{ id: 'background', type: 'background', paint: { 'background-color': dark ? '#26282b' : '#f2f3f0' } }] };
const style = await fetch(`https://tiles.openfreemap.org/styles/${dark ? 'dark' : 'positron'}`)
  .then((r) => (r.ok ? r.json() : empty)).catch(() => empty);
style.projection = { type: 'globe' };
// Their dark map is nearly black on black: here land stands out from the sea, and runways from the land.
const colors = {
  background: '#26282b', water: '#0f1113', waterway: '#0f1113', landcover_ice_shelf: '#2e3033', landcover_glacier: '#2e3033',
  landuse_residential: '#2b2d30', landuse_park: '#292c2d', building: '#303236', road_area_pier: '#26282b', road_pier: '#26282b',
  'aeroway-area': '#2e3034', 'aeroway-taxiway': '#45484d', 'aeroway-runway': '#34373c', 'aeroway-runway-casing': '#5a5e64',
  highway_path: '#33363a', highway_minor: '#33363a', highway_major_inner: '#3a3d41', highway_major_subtle: '#3a3d41',
  highway_motorway_inner: '#404348', highway_motorway_subtle: '#3a3d41', boundary_state: '#3d4045', 'boundary_country_z0-4': '#4a4e54', 'boundary_country_z5-': '#4a4e54',
};
if (dark) {
  // The pattern of the woods is missing from their pictures.
  style.layers = style.layers.filter((l) => l.id !== 'landcover_wood');
  for (const l of style.layers) {
    if (l.id in colors) l.paint[`${l.type}-color`] = colors[l.id];
    if (l.type === 'symbol' && l.paint?.['text-color']) Object.assign(l.paint, { 'text-color': l.id === 'water_name' ? '#5f6970' : '#9a9da2', 'text-halo-color': '#17181a' });
  }
}
// One name for each place, in English like the app where there is one.
for (const l of style.layers) if (JSON.stringify(l.layout?.['text-field'] ?? '').includes('name')) l.layout['text-field'] = ['coalesce', ['get', 'name:en'], ['get', 'name_en'], ['get', 'name:latin'], ['get', 'name']];

if (style.sources.openmaptiles) {
  const of = (...kinds) => ['in', ['get', 'class'], ['literal', kinds]];
  const layer = (id, type, kinds, rest) => ({ id, type, source: 'openmaptiles', 'source-layer': 'aeroway', filter: of(...kinds), ...rest });
  const label = (id, kinds, minzoom, size, color, along) => layer(id, 'symbol', kinds, {
    minzoom,
    layout: {
      'text-field': ['join', ['split', ['to-string', ['get', 'ref']], ';'], '/'], 'text-font': ['Noto Sans Bold'], 'text-size': size,
      ...(along ? { 'symbol-placement': 'line', 'symbol-spacing': 300 } : { 'text-padding': 1 }),
    },
    paint: { 'text-color': color, 'text-halo-color': dark ? '#17181a' : '#ffffff', 'text-halo-width': 1.2 },
  });
  const ground = style.layers.findIndex((l) => l.id === 'building');
  style.layers.splice(ground < 0 ? style.layers.length : ground, 0,
    layer('apron', 'fill', ['apron'], { minzoom: 11, paint: { 'fill-color': dark ? '#303338' : '#e2e5e8' } }));
  if (!dark) {
    for (const l of style.layers) {
      if (/^aeroway-(runway|area)/.test(l.id)) l.paint[`${l.type}-color`] = '#9aa3ae';
      if (l.id === 'aeroway-taxiway') l.paint['line-color'] = '#c5cbd2';
    }
  }
  // As wide as they are, about 50 m, so that the lights stand on their edges.
  for (const l of style.layers) if (/^aeroway-runway/.test(l.id)) l.paint['line-width'] = ['interpolate', ['exponential', 2], ['zoom'], 12, 4, 20, 1024];
  // At an airport nobody looks for streets.
  for (const l of style.layers) if (l.id.startsWith('highway_name')) l.minzoom = 16;
  style.layers.push(
    { id: 'terminals', type: 'fill', source: 'openmaptiles', 'source-layer': 'building', minzoom: 13,
      paint: { 'fill-color': dark ? '#6b7480' : '#aab4bf', 'fill-opacity': ['case', ['boolean', ['feature-state', 'terminal'], false], 1, 0] } },
    { id: 'solid', type: 'fill-extrusion', source: 'openmaptiles', 'source-layer': 'building', minzoom: 13, layout: { visibility: 'none' }, paint: {
      'fill-extrusion-color': ['case', ['boolean', ['feature-state', 'terminal'], false], dark ? '#7d8795' : '#aab4bf', dark ? '#3a3e44' : '#dfe3e7'],
      // Roofs of the same height would flicker where they overlap.
      'fill-extrusion-height': ['+', ['coalesce', ['get', 'render_height'], 4], ['*', 0.15, ['%', ['to-number', ['id']], 7]], ['case', ['boolean', ['feature-state', 'terminal'], false], 1.5, 0]],
      'fill-extrusion-base': ['coalesce', ['get', 'render_min_height'], 0],
    } },
    label('taxiways', ['taxiway'], 14.5, 10, dark ? '#a4a9b0' : '#5b6470', true),
    label('runways', ['runway'], 12, 13, dark ? '#ffffff' : '#1c1f23', true),
    label('gates', ['gate'], 14.8, 12, dark ? '#ffffff' : '#1c1f23', false),
  );
}

const map = new maplibregl.Map({
  container: 'map', style, center: [0, 30], zoom: 1, attributionControl: false,
  interactive, maxPitch: 0, dragRotate: false, pitchWithRotate: false,
});
map.touchZoomRotate.disableRotation();

function track(p) {
  plane.setLngLat([p.lon, p.lat]).setRotation(p.heading - 90);
  if (solid) pursue(p);
  map.getSource('tail').setData(collect(scene.plane?.tail ? [line({ points: [scene.plane.tail, [p.lon, p.lat]], color: scene.plane.color, width: 4 })] : []));
}

/** On to the new position instead of jumping there, like Plane in MapScreen.kt. */
function fly(to) {
  if (moving && moving.lon === to.lon && moving.lat === to.lat && moving.heading === to.heading) return track(plane.at);
  const from = plane.at ?? to, turn = ((to.heading - from.heading + 540) % 360) - 180, start = performance.now();
  // A little longer than they are apart, so it doesn't stop to wait. Farther than about 20 km is another place.
  const far = Math.hypot(to.lat - from.lat, (to.lon - from.lon) * Math.cos(to.lat * Math.PI / 180)) > 0.18;
  const glide = plane.at && !far ? Math.min(5000, Math.max(1000, to.at - moving.at + 500)) : 0;
  moving = to;
  cancelAnimationFrame(frame);
  const step = (now) => {
    const t = glide ? Math.min(1, Math.max(0, (now - start) / glide)) : 1;
    plane.at = { lon: from.lon + (to.lon - from.lon) * t, lat: from.lat + (to.lat - from.lat) * t, heading: from.heading + turn * t };
    track(plane.at);
    if (t < 1) frame = requestAnimationFrame(step);
  };
  step(start);
}

function draw() {
  if (!ready || !scene) return;
  mark(scene.gate);
  map.getSource('lines').setData(collect(scene.lines.map(line)));
  map.getSource('dots').setData(collect(scene.dots.map((p) => ({ type: 'Feature', properties: {}, geometry: { type: 'Point', coordinates: p } }))));
  map.setPaintProperty('dots', 'circle-color', scene.dotColor);
  map.setPaintProperty('dots', 'circle-radius', scene.dotRadius);
  if (!scene.plane) {
    cancelAnimationFrame(frame);
    plane?.remove();
    plane = moving = undefined;
    map.getSource('tail').setData(collect([]));
    nearby();
    return;
  }
  if (!plane) {
    const element = document.createElement('div');
    element.className = 'plane';
    element.innerHTML = `<svg viewBox="0 0 24 24" width="32" height="32"><path d="${PLANE}"/></svg>`;
    plane = new maplibregl.Marker({ element, rotationAlignment: 'map', pitchAlignment: 'map' })
      .setLngLat([scene.plane.lon, scene.plane.lat]).addTo(map);
  }
  plane.getElement().firstChild.setAttribute('fill', scene.plane.color);
  dress();
  fly(scene.plane);
  nearby();
}

const gatesOn = (m) => m.querySourceFeatures('openmaptiles', { sourceLayer: 'aeroway', filter: ['==', ['get', 'class'], 'gate'] })
  .map((f) => ({ ref: f.properties.ref, at: f.geometry.coordinates }));

/** Looks over a whole airport on a map nobody sees, because the one on screen only knows what it shows. */
async function survey(center, zoom, size, read) {
  const container = document.createElement('div');
  container.style.cssText = `position:fixed;left:-3000px;width:${size}px;height:${size}px`;
  document.body.append(container);
  const all = new maplibregl.Map({
    container, interactive: false, attributionControl: false, pixelRatio: 0.25, center, zoom,
    style: { version: 8, sources: { openmaptiles: style.sources.openmaptiles }, layers: [{ id: 'a', type: 'circle', source: 'openmaptiles', 'source-layer': 'aeroway', paint: { 'circle-opacity': 0 } }] },
  });
  await Promise.race([all.once('idle'), new Promise((done) => setTimeout(done, 15000))]);
  const found = read(all);
  all.remove();
  container.remove();
  return found;
}

const lit = new Map();
/** Switches the runway lights on at the airport in sight, on the dark map only. */
async function light() {
  if (!dark || !style.sources.openmaptiles || !scene || map.getZoom() < 12) return;
  const { lng, lat } = map.getCenter();
  const near = scene.dots.find((p) => Math.hypot(p[1] - lat, (((p[0] - lng + 540) % 360) - 180) * Math.cos(lat * Math.PI / 180)) < 0.1);
  if (!near || lit.has(`${near}`)) return;
  lit.set(`${near}`, []);
  const found = await survey(near, 12, 1536, (m) => m.querySourceFeatures('openmaptiles', { sourceLayer: 'aeroway', filter: ['==', ['get', 'class'], 'runway'] })
    .flatMap((f) => (f.geometry.type === 'LineString' ? [f.geometry.coordinates] : f.geometry.type === 'MultiLineString' ? f.geometry.coordinates : [])
      .map((line) => ({ ref: f.properties.ref, line }))));
  // Without a connection it is tried again the next time.
  if (!found.length) return void lit.delete(`${near}`);
  lit.set(`${near}`, runways(found).flatMap(lights));
  map.getSource('lamps').setData(collect([...lit.values()].flat().map(({ color, at }) => ({ type: 'Feature', properties: { color }, geometry: { type: 'Point', coordinates: at } }))));
}

/** In 3D and up close the flat plane gives way to the real one, as soon as that is loaded. */
let model = null, chasing = false, looked = 0, chased = 0, flew = false;
const real = () => solid && model && map.getZoom() >= CLOSE;
function dress() {
  plane?.setOpacity(real() ? '0' : `${scene.plane.opacity}`);
  map.triggerRepaint();
}

async function load() {
  if (model !== null) return;
  model = false;
  // Only on the ground is the height always known.
  const now = () => real() && plane?.at && { ...plane.at, altitude: (scene.plane.altitude ?? 1000) * 0.3048, opacity: scene.plane.opacity };
  try {
    map.addLayer(await planeLayer(now, dark));
    model = true;
  } catch (e) {
    // The flat one stays.
    console.warn(`${e}`);
  }
  dress();
}

/** Stays with the plane until somebody drags the map away. */
function pursue(p) {
  map.triggerRepaint();
  // Not against a finger on the map, nor while still on the way there.
  if (!chasing || map.isMoving()) return;
  const time = performance.now(), part = 1 - Math.exp((chased - time) / 150), c = map.getCenter();
  chased = time;
  map.setCenter([c.lng + (p.lon - c.lng) * part, c.lat + (p.lat - c.lat) * part]);
  // While it moves the map never rests, which is when lights and terminals are looked for.
  if (time - looked < 2000) return;
  looked = time;
  terminals();
  light();
  place?.();
}

/** Draws the airports known in detail. */
let place;
/** Tilted, with buildings as high as the map knows them. From far away it goes to the plane. */
let solid = false;
const button = document.getElementById('solid');
function raise(on, animate = true) {
  if (solid === on) return;
  solid = on;
  button.setAttribute('aria-pressed', on);
  map.setLayoutProperty('solid', 'visibility', on ? 'visible' : 'none');
  place?.();
  const turn = on ? 'enable' : 'disable';
  map.touchPitch[turn]();
  map.touchZoomRotate[`${turn}Rotation`]();
  if (on) map.setMaxPitch(70);
  if (plane) dress();
  chasing = on && !!plane && map.getZoom() < CLOSE;
  flew = chasing;
  const there = chasing ? { center: plane.getLngLat(), zoom: 14.5 } : {};
  const done = () => { if (!solid) map.setMaxPitch(0); };
  map.once('moveend', done);
  const time = chasing ? 1800 : 700;
  map.easeTo({ ...there, pitch: on ? 60 : 0, bearing: on ? -20 : 0, duration: animate ? time : 0 });
}
button.addEventListener('click', () => {
  // Whoever was flown to the plane also gets back from there.
  const back = solid && flew;
  raise(!solid, !back);
  if (back) aim();
});

/** The yellow sign on the gate that matters now, as in the app. */
async function mark(wanted) {
  if (!interactive || !style.sources.openmaptiles || JSON.stringify(wanted) === JSON.stringify(gate?.wanted)) return;
  sign?.remove();
  sign = undefined;
  map.setFilter('gates', ['==', ['get', 'class'], 'gate']);
  const mine = gate = { wanted };
  if (!wanted) return;
  const found = await survey(wanted.airport, 14, 2048, (m) => locate(gatesOn(m), wanted.name));
  if (gate !== mine || !found) return;
  gate.at = found.at;
  // The sign says it already.
  map.setFilter('gates', ['all', ['==', ['get', 'class'], 'gate'], ['!=', ['get', 'ref'], found.ref]]);
  const element = document.createElement('div');
  element.className = 'gate';
  element.innerHTML = `<svg viewBox="0 0 960 960"><path d="${DOOR}"/></svg><span></span>`;
  element.lastChild.textContent = wanted.name;
  element.style.background = wanted.color;
  element.style.color = wanted.onColor;
  sign = new maplibregl.Marker({ element }).setLngLat(found.at).addTo(map);
  nearby();
  if (still && view?.gate) aim();
}

/** From far away the sign would only cover the airport, and there are no buildings to raise. */
const nearby = () => {
  const zoom = map.getZoom();
  if (scene?.plane) dress();
  if (sign) sign.getElement().style.visibility = zoom > 11 ? '' : 'hidden';
  button.hidden = !interactive || !style.sources.openmaptiles || (zoom < CLOSE && !plane);
};

/** Terminals aren't marked in the data: they are the buildings with gates in them, or right at the wall. */
function terminals() {
  if (map.getZoom() < 13.9 || !style.sources.openmaptiles) return;
  const gates = gatesOn(map).map((g) => g.at);
  if (!gates.length) return;
  const squeeze = Math.cos(gates[0][1] * Math.PI / 180), near = 25 / 111_000;
  const touches = (ring, [x, y]) => {
    let inside = false;
    for (let i = 0, j = ring.length - 1; i < ring.length; j = i++) {
      const [ax, ay] = ring[i], [bx, by] = ring[j];
      if ((ay > y) !== (by > y) && x < (bx - ax) * (y - ay) / (by - ay) + ax) inside = !inside;
      const dx = (bx - ax) * squeeze, dy = by - ay, px = (x - ax) * squeeze, py = y - ay;
      const t = Math.min(1, Math.max(0, (px * dx + py * dy) / (dx * dx + dy * dy || 1)));
      if (Math.hypot(px - t * dx, py - t * dy) < near) return true;
    }
    return inside;
  };
  for (const b of map.querySourceFeatures('openmaptiles', { sourceLayer: 'building' })) {
    const state = { source: 'openmaptiles', sourceLayer: 'building', id: b.id };
    if (b.id == null || map.getFeatureState(state).terminal) continue;
    const shapes = b.geometry.type === 'Polygon' ? [b.geometry.coordinates] : b.geometry.coordinates;
    if (shapes.some(([outer]) => gates.some((g) => touches(outer, g)))) map.setFeatureState(state, { terminal: true });
  }
}

function aim() {
  if (!ready || !view) return;
  if (view.gate && gate?.at) return map.jumpTo({ center: gate.at, zoom: 15.5 });
  if (view.zoom != null) {
    const there = { center: view.around[0], zoom: view.zoom };
    // Already down there: roll along with it.
    if (view.zoom > 10 && map.getZoom() > view.zoom - 1) map.easeTo({ ...there, duration: 1000 });
    else map.jumpTo(there);
    return;
  }
  raise(false, false);
  const lon = view.around.map((p) => p[0]), lat = view.around.map((p) => p[1]);
  map.fitBounds([[Math.min(...lon), Math.min(...lat)], [Math.max(...lon), Math.max(...lat)]], {
    padding: { top: view.top, left: 40, right: 40, bottom: 40 }, animate: false,
  });
}

map.once('style.load', () => {
  for (const id of ['lines', 'tail', 'dots']) map.addSource(id, { type: 'geojson', data: collect([]) });
  for (const id of ['lines', 'tail']) {
    map.addLayer({ id, type: 'line', source: id, layout: { 'line-cap': 'round', 'line-join': 'round' }, paint: { 'line-color': ['get', 'color'], 'line-width': ['get', 'width'] } });
  }
  if (dark && style.sources.openmaptiles) {
    const color = ['match', ['get', 'color'], 'green', '#3dff7c', 'red', '#ff4a3d', 'middle', '#fff1d6', '#ffe2a8'];
    const size = (at12, at17) => ['interpolate', ['exponential', 1.6], ['zoom'], 12, at12, 17, ['*', at17, ['match', ['get', 'color'], 'middle', 0.6, 1]]];
    map.addSource('lamps', { type: 'geojson', data: collect([]) });
    // Under the names, and the glow under the lamps. Taxiways have green ones along the middle: a dash of no length with round ends.
    map.addLayer({ id: 'taxi-lamps', type: 'line', source: 'openmaptiles', 'source-layer': 'aeroway', minzoom: 14, filter: ['==', ['get', 'class'], 'taxiway'],
      layout: { 'line-cap': 'round' }, paint: { 'line-color': '#2fbf6a', 'line-width': 1.6, 'line-dasharray': [0, 8], 'line-opacity': 0.8 } }, 'taxiways');
    map.addLayer({ id: 'glow', type: 'circle', source: 'lamps', minzoom: 12, paint: { 'circle-color': color, 'circle-radius': size(2.6, 14), 'circle-blur': 1, 'circle-opacity': 0.55 } }, 'taxiways');
    map.addLayer({ id: 'lamps', type: 'circle', source: 'lamps', minzoom: 12, paint: { 'circle-color': color, 'circle-radius': size(0.8, 3) } }, 'taxiways');
  }
  map.addLayer({ id: 'dots', type: 'circle', source: 'dots' });
  ready = true;
  window.map = map;
  map.on('zoom', nearby);
  map.on('zoomend', () => { if (map.getZoom() < CLOSE) raise(false); });
  map.on('dragstart', () => { chasing = false; });
  if (interactive) map.on('idle', () => { terminals(); light(); });
  if (interactive && style.sources.openmaptiles) {
    place = detailed(map, dark, () => solid);
    map.on('moveend', place);
    map.on('idle', place);
  }
  // Whoever moved the map meanwhile isn't pulled away when the gate is found.
  map.on('movestart', (e) => { if (e.originalEvent) still = false; });
  aim();
  draw();
});
