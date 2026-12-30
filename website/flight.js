// The rules behind the playground, the same as in the app. Times are minutes since midnight. Check: node website/flight.js
const OUT = 14 * 60 + 35, IN = 17 * 60 + 15
const clock = m => `${String(Math.floor(m / 60) % 24).padStart(2, '0')}:${String(m % 60).padStart(2, '0')}`
const span = m => m < 60 ? `${m} min` : `${Math.floor(m / 60)} h${m % 60 ? ` ${m % 60} min` : ''}`

function flightAt(now, late) {
  const out = OUT + late, into = IN + late, to = out - now, left = into - now
  const phase = now >= into ? 'landed' : now >= out ? 'air' : to <= 8 ? 'taxi' : to <= 30 ? 'boarding' : late >= 15 ? 'delayed' : 'ontime'
  return {
    phase, out, into,
    chip: { landed: 'Landed', air: 'In the air', taxi: 'Taxiing', boarding: 'Boarding', delayed: 'Delayed', ontime: 'On time' }[phase],
    title: { landed: 'Arrived in Madrid', air: `Arrives in Madrid in ${span(left)}`, taxi: 'On the way to the runway' }[phase] || `Departs in ${span(to)}`,
    // "On time" already stands in the chip then.
    delta: late > 0 ? `${span(late)} late` : late < 0 ? `${-late} min early` : phase === 'ontime' ? '' : 'On time',
    sign: phase === 'landed' ? ['belt', '14'] : phase === 'air' ? ['gate', 'MAD J48'] : ['gate', 'B12'],
    progress: Math.min(1, Math.max(0, (now - out) / (into - out)))
  }
}

/** How high the sun stands on this December day, roughly. */
const sunAt = m => m < 790 ? 18 : 18 - (m - 790) / 215 * 18

const SKIES = [[-14, [11, 16, 48], [27, 34, 80]], [-5, [42, 35, 88], [138, 59, 94]], [3, [36, 80, 127], [176, 80, 31]], [18, [27, 95, 168], [40, 115, 184]]]
function skyAt(sun) {
  const past = SKIES.findIndex(s => sun < s[0]), i = past < 0 ? SKIES.length - 1 : Math.max(1, past), [a, b] = [SKIES[i - 1], SKIES[i]]
  const t = Math.min(1, Math.max(0, (sun - a[0]) / (b[0] - a[0]))), mix = k => a[k].map((v, j) => Math.round(v + (b[k][j] - v) * t))
  return [mix(1), mix(2)].map(c => `rgb(${c})`)
}

if (typeof require === 'function' && require.main === module) {
  const a = require('node:assert')
  a.equal(flightAt(780, 35).title, 'Departs in 2 h 10 min'); a.equal(flightAt(780, 35).phase, 'delayed')
  a.equal(flightAt(780, 10).phase, 'ontime'); a.equal(flightAt(OUT - 20, 0).phase, 'boarding'); a.equal(flightAt(OUT, 0).phase, 'air')
  a.equal(flightAt(IN, 0).phase, 'landed'); a.equal(flightAt(IN, 0).progress, 1); a.equal(flightAt(OUT, 5).phase, 'taxi')
  a.equal(flightAt(780, 0).delta, ''); a.equal(clock(OUT + 35), '15:10'); a.equal(span(60), '1 h')
  a.equal(skyAt(30)[0], 'rgb(27,95,168)'); a.equal(skyAt(-40)[0], 'rgb(11,16,48)')
  console.log('ok')
}
