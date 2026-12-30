{
const $ = (s, el = document) => el.querySelector(s), $$ = (s, el = document) => [...el.querySelectorAll(s)]
const calm = matchMedia('(prefers-reduced-motion: reduce)'), clamp = (v, a = 0, b = 1) => Math.min(b, Math.max(a, v))
const smooth = t => t * t * (3 - 2 * t), lerp = (a, b, t) => a + (b - a) * t

// ---- The flight. One entry per stop: when it is, which screen shows, and how the phone stands.
// x, y: from the middle, in % of the stage. r: rotation around x, y, z. s: size.
const STOPS = [
  { name: 'Start', at: 780, screen: 'home', x: 22, y: 10, r: [50, -4, -30], s: 1.04 },
  { name: 'Gate', at: 782, screen: 'gate', x: 20, y: 0, r: [4, -24, 2], s: 1 },
  { name: 'Your plane', at: 790, screen: 'gate', x: 19, y: -14, r: [8, 22, -2], s: 1.35 },
  { name: 'Boarding', at: 888, screen: 'boarding', x: 21, y: 0, r: [2, -20, 1], s: 1 },
  { name: 'Taxiing', at: 907, screen: 'taxi', x: 19, y: -9, r: [26, 16, -7], s: 1.4 },
  { name: 'In the air', at: 935, screen: 'air', x: 22, y: 16, r: [54, 6, 28], s: 1 },
  { name: 'Map', at: 995, screen: 'map', x: 21, y: 0, r: [6, -26, 3], s: 1.02 },
  { name: 'Belt', at: 1072, screen: 'landed', x: 20, y: 0, r: [4, 22, -2], s: 1 },
  { name: 'Ticket', at: 1130, screen: 'tickets', x: 20, y: 0, r: [14, -26, 6], s: 1.02 }
]
const LAST = STOPS.length - 1, TAXI = 4
// The aircraft: at which stop, where, how wide (% of the stage), which picture of the turn, how visible.
const FLY = [
  [0, 17, -17, 62, 6, 1], [.55, 44, -26, 70, 17, 1], [1, 115, -44, 80, 24, 1], [1.05, 115, -44, 80, 24, 0],
  [4.2, -115, 18, 60, 20, 0], [4.25, -115, 18, 60, 20, 1], [4.8, 4, -14, 66, 30, 1], [5.2, 24, -19, 68, 40, 1], [5.8, 110, -52, 60, 62, 1], [6, 112, -52, 60, 64, 0]
]
const CLOUDS = [[-30, 62, 46, .5, 0], [38, 20, 34, .35, 1], [8, 88, 62, .8, 2], [60, 70, 56, 1, 0], [-44, 118, 60, 1.15, 1], [30, 140, 40, .6, 2]]

const flight = $('#flight'), stage = $('.stage'), phone = $('.phone'), beats = $$('.beats article'), canvas = $('.plane'), pen = canvas.getContext('2d')
const skyEl = $('.sky'), sun = $('.sky .sun'), track = $('.track'), marker = $('.marker'), fill = $('.track .line b')
flight.style.height = `${STOPS.length * 100}vh`

const names = [...new Set(STOPS.map(s => s.screen))]
$('.screen').innerHTML = names.map(n => `<img src="img/${n}.webp" width="1080" height="2340" alt="" draggable="false">`).join('')
const screens = Object.fromEntries($$('.screen img').map((el, i) => [names[i], el]))
// Thickness: thin slices behind each other.
$('.body').innerHTML = Array.from({ length: 11 }, (_, i) => `<i style="transform:translateZ(${-i * 1.5}px)"></i>`).join('')
$('.clouds').innerHTML = CLOUDS.map(c => `<img src="img/cloud${c[4]}.webp" alt="" style="width:${c[2]}vmax">`).join('')
const clouds = $$('.clouds img')

track.insertAdjacentHTML('beforeend', STOPS.map((s, i) => `<button type="button" style="left:${i / LAST * 100}%"><span>${s.name}</span></button>`).join(''))
const stops = $$('.track button')
const go = i => scrollTo({ top: flight.offsetTop + i / LAST * (flight.offsetHeight - innerHeight), behavior: calm.matches ? 'auto' : 'smooth' })
stops.forEach((b, i) => b.addEventListener('click', () => go(i)))
$('[data-stop]').addEventListener('click', e => { e.preventDefault(); go(+e.currentTarget.dataset.stop) })

// Pictures of the turning aircraft: the first at once, the others after the page.
const frames = []
const load = i => { const im = frames[i] = new Image(); im.src = `img/fly/${String(i).padStart(3, '0')}.webp`; im.onload = () => { im.ready = true; drawn = -1; wake() } }
let drawn = -1
load(6)
addEventListener('load', () => { if (!calm.matches) for (let i = 0; i < 72; i++) if (i !== 6) load(i) })
function drawPlane(want) {
  let f = Math.round(want)
  for (let d = 0; d < 72 && !frames[f]?.ready; d++) f = [want - d, want + d].map(v => clamp(Math.round(v), 0, 71)).find(v => frames[v]?.ready) ?? f
  if (f === drawn || !frames[f]?.ready) return
  pen.clearRect(0, 0, 1200, 600); pen.drawImage(frames[f], 0, 0, 1200, 600); drawn = f
}

let at = -1, turn = [0, 0], pull = [0, 0], drag = null, awake = false
const goal = () => clamp((scrollY - flight.offsetTop) / (flight.offsetHeight - innerHeight)) * LAST

function draw(p) {
  const i = Math.min(LAST - 1, Math.floor(p)), t = p - i, a = STOPS[i], b = STOPS[i + 1]
  // Every stop rests for a while, the way between them is quick.
  const m = smooth(clamp((t - .22) / .56)), wide = innerWidth > 860, still = calm.matches
  const pick = k => lerp(a[k], b[k], m), rot = still ? [0, 0, 0] : a.r.map((v, k) => lerp(v, b.r[k], m))
  const W = stage.clientWidth, H = stage.clientHeight
  const x = wide ? pick('x') : 0, y = wide ? pick('y') : lerp(a.y, b.y, m) * .2 + 27, s = still ? 1 : wide ? pick('s') : 1 + (pick('s') - 1) * .4
  phone.style.transform = `translate3d(${x / 100 * W}px,${y / 100 * H}px,0) rotateX(${rot[0] + turn[0]}deg) rotateY(${rot[1] + turn[1]}deg) rotateZ(${rot[2]}deg) scale(${s})`
  phone.style.setProperty('--glare', `${50 + (rot[1] + turn[1]) * 2.4}%`)
  const near = STOPS[Math.round(i + m)]
  for (const n of names) {
    // The next screen slides over the last one, so that any point in between looks right.
    const slide = a.screen !== b.screen && n === b.screen, q = still ? +(m > .5) : clamp(m * 1.5 - .25), el = screens[n]
    el.style.visibility = n === a.screen || slide && q > 0 ? 'visible' : 'hidden'; el.style.zIndex = slide ? 2 : 1
    el.style.transform = slide ? `translateX(${(1 - q) * 100}%)` : n === a.screen && a.screen !== b.screen ? `translateX(${q * -25}%)` : ''
  }
  beats.forEach((el, k) => {
    const d = i + (t < .5 ? clamp(t / .36) * .5 : 1 - clamp((1 - t) / .36) * .5) - k, o = clamp(1 - Math.abs(d) * 2)
    el.style.opacity = o; el.style.visibility = o > .01 ? 'visible' : 'hidden'
    el.style.transform = still ? '' : `translateY(${-d * 70}px)`
  })
  stops.forEach((el, k) => el.setAttribute('aria-current', STOPS[k] === near ? 'step' : 'false'))

  const now = lerp(a.at, b.at, m), high = sunAt(now), [top, low] = skyAt(high)
  skyEl.style.background = `linear-gradient(${top},${low} 92%)`
  sun.style.transform = `translate(${lerp(72, 88, p / LAST) / 100 * W}px,${lerp(wide ? 12 : 46, 100, clamp((16 - high) / 20)) / 100 * H}px)`
  $('.clouds').style.opacity = lerp(.95, .22, clamp((14 - high) / 20))
  clouds.forEach((el, k) => {
    const [cx, cy, , depth] = CLOUDS[k], move = still ? 0 : p
    el.style.transform = `translate3d(${(cx - move * depth * 5) / 100 * W}px,${((cy + move * depth * 26) % 210 - 50) / 100 * H}px,0)`
  })

  // The line below: held at the marking until the flight takes off.
  marker.style.left = `${p / LAST * 100}%`; fill.style.transform = `scaleX(${p / LAST})`
  track.classList.toggle('gone', p > TAXI + .5)

  let k = FLY.findIndex(f => f[0] > p); k = k < 1 ? (k ? FLY.length - 1 : 1) : k
  const f = FLY[k - 1], g = FLY[k], u = clamp((p - f[0]) / (g[0] - f[0])), v = f.map((n, j) => lerp(n, g[j], u))
  const shown = still ? p < .5 : f[5] === 1 && v[0] < 6
  canvas.style.visibility = shown ? 'visible' : 'hidden'
  if (shown) {
    if (still) v.splice(0, 5, 0, 17, -36, 46, 6)
    const size = v[3] / 100 * (wide ? W : W * 1.5)
    canvas.style.transform = `translate(-50%,-50%) translate(${v[1] / 100 * W * (wide ? 1 : .8)}px,${(v[2] + (wide ? 0 : 27)) / 100 * H}px) scale(${size / 1200})`
    drawPlane(v[4])
  }
}

function tick() {
  const to = goal(), ease = calm.matches ? 1 : .14
  at = at < 0 || Math.abs(to - at) < .0008 ? to : lerp(at, to, ease)
  turn = turn.map((v, i) => Math.abs(pull[i] - v) < .02 ? pull[i] : lerp(v, pull[i], .16))
  draw(at)
  awake = at !== to || turn.some((v, i) => v !== pull[i])
  if (awake) requestAnimationFrame(tick)
}
function wake() { if (!awake) { awake = true; requestAnimationFrame(tick) } }
addEventListener('scroll', () => { wake(); roll() }, { passive: true })
addEventListener('resize', () => { wake(); roll() })
calm.addEventListener('change', wake)

// Turn the phone by hand; it swings back.
phone.addEventListener('pointerdown', e => { drag = [e.clientX, e.clientY]; phone.setPointerCapture(e.pointerId) })
phone.addEventListener('pointermove', e => { if (drag) { pull = [clamp((drag[1] - e.clientY) * .25, -40, 40), clamp((e.clientX - drag[0]) * .25, -45, 45)]; wake() } })
for (const x of ['pointerup', 'pointercancel']) phone.addEventListener(x, () => { drag = null; pull = [0, 0]; wake() })

// ---- Playground
const AIR = [
  ['Lufthansa', 'LH1112', 'a320_DLH', '#2b62ff'], ['easyJet', 'U28630', 'a319_EZY', '#ff6600'], ['Ryanair', 'FR2741', 'b737_RYR', '#2f6bff'], ['KLM', 'KL1702', 'b787_KLM', '#00a1de'],
  ['Emirates', 'EK141', 'a380_UAE', '#e0322f'], ['Delta', 'DL108', 'a321_DAL', '#e2435f'], ['Air France', 'AF1300', 'a350_AFR', '#4d7fd6'], ['Any other', 'XY123', 'a320_plain', '#8c8c8c']
]
const ICON = {
  gate: 'M120-120v-80h80v-560q0-33 23.500-56.500T280-840h400q33 0 56.500 23.500T760-760v560h80v80H120Zm160-80h400v-560H280v560Zm160-280q17 0 28.500-11.500T480-520q0-17-11.500-28.500T440-560q-17 0-28.500 11.500T400-520q0 17 11.500 28.500T440-480Z',
  belt: 'M280-160q-33 0-56.500-23.500T200-240v-400q0-33 23.500-56.500T280-720h80v-80q0-33 23.500-56.500T440-880h80q33 0 56.500 23.500T600-800v80h80q33 0 56.500 23.500T760-640v400q0 33-23.500 56.500T680-160q0 17-11.500 28.500T640-120q-17 0-28.500-11.500T600-160H360q0 17-11.500 28.500T320-120q-17 0-28.500-11.500T280-160Zm0-80h400v-400H280v400Zm160-480h80v-80h-80v80Z'
}
$('.airlines').innerHTML = AIR.map(([n], i) => `<label><input type="radio" name="airline" id="airline${i}" value="${i}"${i ? '' : ' checked'}><span>${n}</span></label>`).join('')
const lateIn = $('#late'), clockIn = $('#clock'), card = $('.card'), put = (s, v) => { const el = $(s); if (el.textContent !== v) el.textContent = v }
const by = v => v > 0 ? `${span(v)} late` : v < 0 ? `${-v} min early` : 'on time'
function play() {
  const [name, ident, pic, colour] = AIR[$('input[name=airline]:checked').value], late = +lateIn.value, now = +clockIn.value, f = flightAt(now, late)
  const [top, low] = skyAt(sunAt(now)), img = $('.cardsky img'), src = `img/fleet/${pic}_angle.webp`
  if (!img.src.endsWith(src)) img.src = src
  img.alt = name === 'Any other' ? 'White aircraft without paint' : `Aircraft of ${name}`
  $('.cardsky').style.background = `linear-gradient(${top},${low} 60%,color-mix(in srgb,${colour} 26%,#101014))`
  $('.cardsky .sun').style.transform = `translate(0,${clamp((16 - sunAt(now)) / 20) * 150}px)`
  $('.cardbody').style.background = `linear-gradient(color-mix(in srgb,${colour} 26%,#101014),#141414 85%)`
  card.dataset.phase = f.phase; card.dataset.late = late > 0 ? 'yes' : ''
  put('#lateOut', by(late)); put('#clockOut', clock(now)); put('.chip', f.chip); put('.ident', `${ident}, today`); put('.card h3', f.title); put('.delta', f.delta)
  put('.out', clock(f.out)); put('.in', clock(f.into)); put('.outWas', late ? `Scheduled ${clock(OUT)}` : ''); put('.inWas', late ? `Scheduled ${clock(IN)}` : '')
  $('.sign').innerHTML = `<svg viewBox="0 -960 960 960" aria-hidden="true"><path d="${ICON[f.sign[0]]}"/></svg><span class="sr">${f.sign[0] === 'gate' ? 'Gate' : 'Belt'}</span> ${f.sign[1]}`
  $('.mini').classList.toggle('gone', f.progress > 0); $('.mini').style.setProperty('--p', f.progress)
  put('.note p', { landed: `${ident} landed in Madrid. Baggage at belt 14.`, air: `${ident} took off at ${clock(f.out)}. Lands about ${clock(f.into)}.`, boarding: `${ident} is boarding at gate B12.`, taxi: `${ident} is on the way to the runway.` }[f.phase] || (late ? `${ident} now departs ${clock(f.out)}, ${by(late)}.` : `${ident} departs on time at ${clock(f.out)}.`))
  for (const r of [lateIn, clockIn]) r.style.setProperty('--at', `${(r.value - r.min) / (r.max - r.min) * 100}%`)
  lateIn.setAttribute('aria-valuetext', by(late)); clockIn.setAttribute('aria-valuetext', clock(now))
}
$('form').addEventListener('input', play); $('form').addEventListener('submit', e => e.preventDefault())

// ---- Widgets: the app's own drawings, one per shape
const SIZES = [['Tiny', 420, 236, 'the time and the gate'], ['Small', 420, 420, 'time, gate and progress'], ['Strip', 893, 210, 'both times on one line'], ['Wide', 893, 415, 'both times, state and gate'], ['Card', 893, 525, 'the plane as well'], ['Large', 893, 1003, 'the plane and the next flights']]
const widget = $('.widget'), grip = $('.widget button'), wImg = $('.widget img')
let size = 4
$('.sizes').innerHTML = SIZES.map(([n]) => `<button type="button">${n}</button>`).join('')
const unit = () => $('.home').clientWidth / 893
function show(i) {
  size = clamp(i, 0, SIZES.length - 1); const [n, w, h, what] = SIZES[size]
  wImg.src = `img/widget${size}.webp`; wImg.alt = `${n} widget with ${what}`
  widget.style.width = `${w * unit()}px`; widget.style.height = `${h * unit()}px`
  $$('.sizes button').forEach((b, k) => b.setAttribute('aria-pressed', k === size))
}
$$('.sizes button').forEach((b, i) => b.addEventListener('click', () => show(i)))
let hold = false
grip.addEventListener('pointerdown', e => { hold = true; grip.setPointerCapture(e.pointerId); e.preventDefault(); grip.focus({ preventScroll: true }) })
grip.addEventListener('pointermove', e => {
  if (!hold) return
  const r = widget.getBoundingClientRect(), w = (e.clientX - r.left) / unit(), h = (e.clientY - r.top) / unit()
  const best = SIZES.reduce((b, s, i) => { const d = Math.hypot(s[1] - w, s[2] - h); return d < b[0] ? [d, i] : b }, [1e9, 0])[1]
  if (best !== size) show(best)
})
for (const x of ['pointerup', 'pointercancel']) grip.addEventListener(x, () => { hold = false })
grip.addEventListener('keydown', e => { const d = { ArrowRight: 1, ArrowDown: 1, ArrowLeft: -1, ArrowUp: -1 }[e.key]; if (d) { e.preventDefault(); show(size + d) } })
addEventListener('resize', () => show(size))

// ---- Airports: a picture until somebody wants to turn one, then the app's own map (map/, made by tools/website_map.sh)
// lon, lat, zoom, bearing, gate
const PLACES = [
  ['London Heathrow', 'EGLL', -0.4560, 51.4687, 15.6, 0, '5'], ['Frankfurt', 'EDDF', 8.5655, 50.0494, 15.5, -35, 'A24'], ['New York JFK', 'KJFK', -73.7850, 40.6468, 15.5, -20, '8'],
  ['Munich', 'EDDM', 11.7860, 48.3540, 15.1, 20], ['Paris CDG', 'LFPG', 2.5680, 49.0040, 15.2, -30], ['Nuremberg', 'EDDN', 11.0765, 49.4952, 16, -20]
]
const field = $('.field'), shot = $('.field img'), open = $('.open'), turnIn = $('#turn'), closeIn = $('#close'), told = $('#airports .hint')
let spot = 0, chart = null, grab = null
$('.places').innerHTML = PLACES.map(([n]) => `<button type="button">${n}</button>`).join('')
const near = async (ready, ms) => { for (const end = Date.now() + ms; Date.now() < end; await new Promise(r => setTimeout(r, 100))) if (ready()) return true; return false }
function steer() {
  for (const r of [turnIn, closeIn]) r.style.setProperty('--at', `${(r.value - r.min) / (r.max - r.min) * 100}%`)
  chart?.map.jumpTo({ bearing: +turnIn.value, zoom: +closeIn.value })
}
function visit(i) {
  spot = i; const [name, icao, lon, lat, zoom, bearing, gate] = PLACES[i]
  $$('.places button').forEach((b, k) => b.setAttribute('aria-pressed', k === i))
  shot.src = `img/airport_${icao}.webp`; shot.alt = `${name} airport in 3D on the map of the app`
  turnIn.value = bearing; closeIn.value = zoom - (field.clientWidth < 700 ? .8 : 0)
  chart?.show({ lines: [], dots: [], dotColor: '#ffffff', dotRadius: 0, gate: gate && { name: gate, airport: [lon, lat], color: '#FFC800', onColor: '#0A0A0A' } })
  chart?.map.jumpTo({ center: [lon, lat], pitch: 60 })
  steer(); glide()
}
open.addEventListener('click', async () => {
  open.disabled = true; open.textContent = 'Loading the map'
  const frame = document.createElement('iframe')
  frame.title = 'Map of the airport'; frame.tabIndex = -1; frame.src = 'map/index.html?interactive=true&dark=true'
  shot.after(frame)
  if (await near(() => frame.contentWindow.map?.jumpTo, 20000)) {
    chart = frame.contentWindow
    // It only stands up when it is close, and turns by itself then: so there first, and turn it back after.
    visit(spot); chart.document.getElementById('solid').click(); visit(spot)
    // Better a moment longer on the picture than half an airport.
    await near(() => chart.map.getLayer(`${PLACES[spot][1]}-solid`) && chart.map.areTilesLoaded(), 12000)
    field.classList.add('live'); $('.steer').hidden = false; turnIn.focus({ preventScroll: true })
    // The landing is over and the map lower, so that the sliders fit below it.
    landing.scrollIntoView({ block: 'start' })
    told.textContent = 'Drag sideways to turn it, or use the sliders.'
  } else {
    frame.remove(); open.disabled = false; open.textContent = 'Try again'
    told.textContent = "The map didn't load. It needs a connection and a browser with WebGL 2."
  }
})
for (const r of [turnIn, closeIn]) r.addEventListener('input', steer)
$$('.places button').forEach((b, i) => b.addEventListener('click', () => visit(i)))
field.addEventListener('pointerdown', e => { if (chart && !e.target.closest('a')) { grab = [e.clientX, +turnIn.value]; field.setPointerCapture(e.pointerId) } })
field.addEventListener('pointermove', e => { if (grab) { turnIn.value = (grab[1] - (e.clientX - grab[0]) * .3 + 540) % 360 - 180; steer() } })
for (const x of ['pointerup', 'pointercancel']) field.addEventListener(x, () => { grab = null })

// ---- The landing at Heathrow, by scrolling. RUNWAY: where it lies in the picture of 1600 x 900.
const landing = $('.landing'), lander = $('.lander'), glider = $('.lander canvas'), shade = $('.lander svg'), dust = $('.lander i'), wash = glider.getContext('2d')
const RUNWAY = 749, DOWN = .66, coming = []
let flown = -1, gliding = false, painted = -1
new IntersectionObserver((seen, eye) => {
  if (!seen[0].isIntersecting) return
  eye.disconnect()
  for (let i = calm.matches ? 23 : 0; i < 24; i++) { const im = coming[i] = new Image(); im.src = `img/land/${String(i).padStart(3, '0')}.webp`; im.onload = () => { im.ready = true; painted = -1; glide() } }
}, { rootMargin: '250% 0px' }).observe(landing)
// 0 when the picture comes in from below, 1 when the page moves on.
const wanted = () => { const r = landing.getBoundingClientRect(), from = innerHeight * .55; return calm.matches ? 1 : clamp((from - r.top) / (from + r.height - (innerHeight + field.clientHeight) / 2)) }
function land(p) {
  const W = field.clientWidth, H = field.clientHeight, ground = H - (900 - RUNWAY) * Math.max(W / 1600, H / 900)
  const u = clamp(p / DOWN), roll = clamp((p - DOWN) / (1 - DOWN)), w = clamp(W * .36, 250, 560)
  const x = W * (roll ? .42 + .2 * (1 - (1 - roll) ** 2) : lerp(-.22, .42, u)), high = H * .52 * (1 - u) ** 1.7
  // It comes in with its nose up, a little more just before the wheels touch, then the nose comes down.
  const nose = -(3 + 2.5 * smooth(clamp((u - .7) / .3))) * (1 - smooth(clamp(roll / .4)))
  lander.style.visibility = spot === 0 && p > 0 ? 'visible' : 'hidden'
  glider.style.setProperty('--w', `${w}px`)
  glider.style.transform = `translate(${x - w / 2}px,${ground - high - w * .38}px) rotate(${nose}deg)`
  const far = high / H, s = w * .8
  shade.style.width = shade.style.height = `${s}px`
  shade.style.transform = `translate(${x - s / 2}px,${ground - s / 2}px) scaleY(.47)`
  shade.style.opacity = lerp(.62, .12, clamp(far * 2.4)); shade.style.filter = `blur(${2 + far * 40}px)`
  const puff = clamp(roll / .3)
  dust.style.width = `${w * .5}px`; dust.style.height = `${w * .12}px`; dust.style.opacity = puff && puff < 1 ? .5 * (1 - puff) : 0
  dust.style.transform = `translate(${W * .42 - w * (.3 + puff * .1)}px,${ground - w * .06}px) scale(${.4 + puff})`
  const f = Math.round(23 * smooth(clamp(u / .9))), im = coming[f]
  if (f !== painted && im?.ready) { wash.clearRect(0, 0, 1000, 500); wash.drawImage(im, 0, 0, 1000, 500); painted = f }
}
function glide() {
  if (gliding) return
  gliding = true
  requestAnimationFrame(function step() {
    const to = wanted()
    flown = flown < 0 || calm.matches || Math.abs(to - flown) < .0006 ? to : lerp(flown, to, .14)
    land(flown)
    if (flown === to) gliding = false; else requestAnimationFrame(step)
  })
}
addEventListener('scroll', glide, { passive: true }); addEventListener('resize', glide); calm.addEventListener('change', glide)

// ---- The last plane rolls over the line as you reach the end.
const get = $('#get'), roller = $('.roller')
function roll() {
  const t = calm.matches ? 0 : clamp((innerHeight * .75 - get.getBoundingClientRect().top) / (innerHeight * .75))
  roller.style.setProperty('--t', smooth(t))
}

play(); show(size); visit(0); roll(); draw(at = goal())
}
