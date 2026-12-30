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
