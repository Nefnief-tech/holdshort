#!/usr/bin/env bash
# The app's own map for the airports on the website: website/map/ is made from assets/map, so change it there and run this.
# Differences: airports come straight from the snapshot (web.js), the page can steer the camera, and there is no aircraft.
set -euo pipefail
cd "$(dirname "$0")/.."
a=app/src/main/assets/map; o=website/map; mkdir -p $o
cp $a/{airports,gates,lights,plane}.js $a/maplibre* $o/
sed -e 's/^  ready = true;$/  ready = true;\n  window.map = map;/' -e '/^  if (on) load();$/d' $a/map.js > $o/map.js
grep -q 'window.map = map' $o/map.js && ! grep -q 'if (on) load();' $o/map.js
sed -e "s#connect-src 'self'#connect-src 'self' https://raw.githubusercontent.com#" \
  -e 's#^<script type="module"#<script src="web.js"></script>\n<script type="module"#' \
  -e 's#^</style>#  \#solid, \#credit { display: none }\n</style>#' $a/index.html > $o/index.html
cat > $o/web.js <<'J'
// Made by tools/website_map.sh. In the app AirportDrawings.kt does this.
const snapshot = 'https://raw.githubusercontent.com/Nefnief-tech/holdshort-airports/main/';
const plainFetch = window.fetch.bind(window);
window.fetch = async (url, options) => {
  if (url === 'airports.json') return plainFetch(`${snapshot}index.json`);
  const icao = /^([A-Z0-9]+)-\d+\.json$/.exec(url)?.[1];
  if (!icao) return plainFetch(url, options);
  const zipped = await plainFetch(`${snapshot}airports/${icao}.json.gz`);
  if (!zipped.ok) throw new Error(`${icao}: ${zipped.status}`);
  return new Response(zipped.body.pipeThrough(new DecompressionStream('gzip')));
};
J
