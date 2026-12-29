'use strict';
// The statistics, and the charts. Uses the parts from app.js.

const RANGES = { day: '24 hours', week: '7 days', month: '30 days' };
const METRICS = { sent: ['Sent', 'sent'], received: ['Received', 'received'], failed: ['Failed', 'failed'], parts: ['SMS parts sent', 'page'] };
const LOADS = { cpuPercent: ['Processor', (value) => percent(value)], memoryBytes: ['Memory', (value) => size(value)], diskBytes: ['Storage', (value) => size(value)] };

/** The range on the page. Null while another page is open. */
let view = null;
let stats = null;
let metric = 'sent';
let load = 'cpuPercent';
let drawn = '';

// Numbers as people read them

function short(value) {
  return value < 99.95 ? value.toFixed(1).replace(/\.0$/, '') : String(Math.round(value));
}

function count(value) {
  if (value < 1e4) return value.toLocaleString('en-US');
  return value < 1e6 ? short(value / 1e3) + 'K' : short(value / 1e6) + 'M';
}

function size(value) {
  if (value < 1e3) return `${Math.round(value)} B`;
  if (value < 1e6) return short(value / 1e3) + ' kB';
  return value < 1e9 ? short(value / 1e6) + ' MB' : short(value / 1e9) + ' GB';
}

function percent(value) {
  if (value <= 0) return '0%';
  if (value < 0.1) return '<0.1%';
  return value < 10 ? short(value) + '%' : Math.round(value) + '%';
}

function many(value, one) {
  return `${count(value)} ${one}${value === 1 ? '' : 's'}`;
}

// Opening the page, and keeping it up to date

function showStats(visible) {
  drawn = '';
  if (!visible) { view = null; return; }
  view = Object.hasOwn(RANGES, place.rest) ? place.rest : 'week';
  $('filters').replaceChildren(choices('segments', 'Time', RANGES, view, (range) => goTo('statistics', range)));
  // The old numbers stay until the new ones are there, only paler.
  if (stats) drawStats(true); else show([muted('Adding up\u2026')], { list: true });
  if (stats && stats.range !== view) $('view').classList.add('old');
  refreshStats();
}

async function refreshStats() {
  if (!view) return;
  const asked = view;
  let fresh;
  try {
    fresh = await api('GET', `stats?range=${asked}`);
  } catch (error) {
    // The page's own refresh takes care of a phone that doesn't answer, or a key that no longer works.
    if (error.code >= 400 && error.code !== 401 && view === asked) show([wrong(error.message)], { list: true });
    return;
  }
  if (view !== asked) return;
  stats = fresh;
  drawHead();
  drawStats();
}

function statsHeadline() {
  return stats ? `${many(stats.received + stats.sent + stats.failed + stats.onTheWay, 'text')} in the last ${RANGES[stats.range]}` : 'Adding up\u2026';
}

function drawStats(force) {
  // Nothing new: leave alone what somebody is reading, selecting or pointing at.
  const now = JSON.stringify([stats, metric, load, Math.floor(Date.now() / 5000), silent]);
  if (!force && drawn && (now === drawn || $('view').querySelector('.chart:hover'))) return;
  drawn = now;
  const focused = document.activeElement?.dataset?.focus;
  const opened = new Set([...$('view').querySelectorAll('details[open]')].map((one) => one.dataset.name));
  const days = { day: 1, week: 7, month: 30 }[stats.range];
  show([
    textsCard(opened),
    arrivedCard(),
    stats.byKey.length > 0 && rankCard('Sent by', 'key', stats.byKey, opened),
    simCard(status.sims, stats.bySim, `in ${RANGES[stats.range]}`),
    stats.failures.length > 0 && rankCard('Why texts failed', 'warning', stats.failures, opened),
    usageCard(),
    loadCard(opened),
    stats.retentionDays > 0 && stats.retentionDays < days
      && muted(`Messages are only kept for ${many(stats.retentionDays, 'day')}, so older ones aren't in these numbers.`),
  ]);
  refocus(focused);
}

// Cards

function textsCard(opened) {
  return card('Texts', 'statistics',
    // Each number is also the button that shows it in the chart.
    el('div', { class: 'metrics', role: 'group', 'aria-label': 'Shown in the chart' }, Object.entries(METRICS).map(([name, [title, icon]]) =>
      el('button', { type: 'button', 'aria-pressed': String(name === metric), 'data-focus': 'metric-' + name, onclick: () => { metric = name; drawStats(true); } },
        symbol(icon), el('span', {}, el('strong', { class: 'big' }, count(stats[name])), el('small', {}, title))))),
    chart(metric, METRICS[metric][0], stats.columns.map((column) => ({ ...column, value: column[metric] })), count, { whole: true, opened }));
}

function arrivedCard() {
  const outgoing = stats.sent + stats.failed + stats.onTheWay;
  if (!outgoing) return null;
  const noReport = stats.sent - stats.delivered;
  const row = (icon, tint, name, number) => el('li', {}, el('div', { class: 'pair' }, symbol(icon, tint), el('span', { class: 'grow' }, name), el('span', { class: 'number' }, count(number))));
  return el('section', { class: 'card' }, title('Did they arrive?', 'send', { end: many(outgoing, 'text') }),
    bar([['var(--good)', stats.delivered], ['var(--rest)', noReport], ['var(--bad)', stats.failed]], outgoing),
    el('ul', { class: 'numbers' },
      row('good', 'good', 'Delivered', stats.delivered),
      row('tick', 'quiet', 'Sent, no report', noReport),
      row('failed', 'bad', 'Failed', stats.failed),
      stats.onTheWay > 0 && row('time', 'quiet', 'On the way', stats.onTheWay)),
    noReport > 0 && muted('Not every carrier says when a text has arrived.'));
}

/** The most frequent ones first. */
function rankCard(text, icon, entries, opened) {
  const most = Math.max(1, ...entries.map((entry) => entry.count));
  const row = (entry) => el('li', {}, pair(entry.name || 'Unknown', count(entry.count)), el('div', { class: 'rank', style: { width: `${entry.count / most * 100}%` } }));
  return card(text, icon, el('ul', { class: 'numbers' }, entries.slice(0, 8).map(row)),
    entries.length > 8 && el('details', { 'data-name': text, open: opened.has(text) }, el('summary', {}, `${entries.length - 8} more`), el('ul', { class: 'numbers' }, entries.slice(8).map(row))));
}

const swatch = (color) => el('span', { class: 'swatch', style: { background: color } });
const legend = (...entries) => el('div', { class: 'legend' }, entries.map(([color, name]) => el('span', {}, swatch(color), name)));

/** Each SIM with what went through it. [used] can also know one that isn't in the phone any more. */
function simCard(sims, used, period) {
  const row = (slot, name, detail) => {
    const { received = 0, sent = 0 } = used.find((one) => one.slot === slot) || {};
    return el('li', {}, el('div', { class: 'line' }, el('span', { class: 'sim', 'aria-hidden': 'true' }, slot == null ? '?' : String(slot + 1)), el('div', { class: 'grow' }, name, muted(detail))),
      received + sent > 0 && bar([['var(--received)', received], ['var(--sent)', sent]]),
      muted(`${count(received)} received, ${count(sent)} sent ${period}`));
  };
  const gone = used.filter((one) => !sims.some((sim) => sim.slot === one.slot));
  return card('SIM cards', 'sim',
    !sims.length && el('p', {}, 'No active SIM cards found, or the app may not look for them.'),
    el('ul', { class: 'numbers' },
      sims.map((sim) => row(sim.slot, sim.carrierName || sim.displayName || `SIM ${sim.slot + 1}`,
        [sim.number, sim.isDefaultSms && 'used by default', `simSlot ${sim.slot}`, `subscriptionId ${sim.subscriptionId}`].filter(Boolean).join(', '))),
      gone.map((one) => row(one.slot, one.slot == null ? 'Unknown SIM' : `SIM ${one.slot + 1}`, one.slot == null ? "Android didn't say which one" : 'Not in the phone right now'))),
    used.some((one) => one.received + one.sent > 0) && legend(['var(--received)', 'Received'], ['var(--sent)', 'Sent']));
}

function pair(name, number, detail, color) {
  return el('div', { class: 'pair' }, color && swatch(color), el('span', { class: 'grow' }, name, detail && muted(detail)), el('span', { class: 'number' }, number));
}

function table(head, rows) {
  return el('div', { class: 'wide' }, el('table', { class: head.length > 2 ? 'many' : null },
    head.some(Boolean) && el('thead', {}, el('tr', {}, head.map((name) => el('th', { scope: 'col' }, name)))),
    el('tbody', {}, rows.map((row) => el('tr', {}, row.map((cell) => el('td', {}, cell)))))));
}

/** What the gateway needs right now, next to all the rest of the phone. */
function usageCard() {
  const { usage } = status;
  const need = (icon, name, number) => el('div', { class: 'title' }, symbol(icon, 'quiet'), el('span', { class: 'grow' }, name), el('span', { class: 'small muted' }, number));
  const shares = (app, phone, free) => bar([['var(--primary)', app], ['var(--rest)', Math.max(0, phone - free - app)]], phone);
  return el('section', { class: 'card' }, title('What the app needs', 'phone', { end: 'Right now' }),
    el('div', { class: 'stack' }, need('processor', 'Processor', usage.cpuPercent == null ? 'Measuring\u2026' : percent(usage.cpuPercent)), bar([['var(--primary)', usage.cpuPercent || 0]], 100)),
    el('div', { class: 'stack' }, need('memory', 'Memory', `${size(usage.memoryBytes)} of ${size(usage.phoneMemoryBytes)}`), shares(usage.memoryBytes, usage.phoneMemoryBytes, usage.phoneFreeMemoryBytes)),
    usage.diskBytes != null && el('div', { class: 'stack' }, need('storage', 'Storage', `${size(usage.diskBytes)} of ${size(usage.phoneDiskBytes)}`), shares(usage.diskBytes, usage.phoneDiskBytes, usage.phoneFreeDiskBytes)),
    legend(['var(--primary)', 'LazyDroidSMS'], ['var(--rest)', 'Everything else'], ['var(--track)', 'Free']));
}

function loadCard(opened) {
  if (!stats.columns.some((column) => column.memoryBytes != null)) return null;
  const [text, format] = LOADS[load];
  return card('Over time', 'time',
    choices('segments', 'Shown in the chart', Object.fromEntries(Object.entries(LOADS).map(([name, [title]]) => [name, title])), load, (name) => { load = name; drawStats(true); }),
    chart('load', text, stats.columns.map((column) => ({ ...column, value: column[load] })), format, { line: true, opened }));
}

// Pictures of numbers. They only repeat what is also there as text, so for a screen reader they are silent or one sentence.

/** How a whole splits up, as one bar. What is missing until [whole] stays empty. */
function bar(parts, whole = parts.reduce((sum, [, value]) => sum + value, 0)) {
  return el('div', { class: 'bar', 'aria-hidden': 'true' }, parts.filter(([, value]) => value > 0 && whole > 0).map(([color, value]) =>
    el('span', { style: { background: color, width: `${value / whole * 100}%` } })));
}

function axisEnd(largest, whole) {
  if (largest <= 0) return whole ? 2 : 1;
  const unit = 10 ** Math.floor(Math.log10(largest));
  const steps = unit < 1 ? [1, 2, 5, 10] : [1, 2, 3, 4, 5, 6, 8, 10];
  const end = steps.find((step) => step * unit >= largest * 0.999999) * unit;
  return whole ? Math.max(2, Math.ceil(end / 2) * 2) : end;
}

/**
 * Something over time, as columns or as a [line]. The words above it are for the newest moment, or for the one somebody points
 * at or goes to with the arrow keys. The same numbers are there as a table.
 */
function chart(kind, text, points, format, { whole = false, line: asLine = false, opened }) {
  const [width, height, bottom, top] = [cardWidth(), 190, 166, 8];
  const largest = Math.max(0, ...points.map((point) => point.value || 0));
  const end = axisEnd(largest, whole);
  const labels = [end, end / 2, 0].map(format);
  const left = Math.max(...labels.map((label) => label.length)) * 7 + 14;
  const slot = (width - left) / (points.length || 1);
  const wide = Math.min(24, Math.max(1, slot - 2));
  const every = Math.max(1, Math.ceil(50 / slot));
  const middle = (i) => left + slot * (i + 0.5);
  const y = (value) => bottom - (bottom - top) * value / end;
  const newest = points.length - 1;
  let at = newest;

  const name = el('span', { class: 'muted' });
  const number = el('strong', {});
  const dot = svg('circle', { class: 'dot', r: 5 });
  const columns = [];
  const read = (i) => {
    at = i;
    const point = points[i];
    if (!point) { name.textContent = 'Nothing yet'; return; }
    name.textContent = point.name;
    number.textContent = point.value == null ? 'not measured' : format(point.value);
    columns.forEach((column, one) => column?.classList.toggle('on', one === i));
    dot.style.display = asLine && point.value != null ? '' : 'none';
    if (point.value != null) { dot.setAttribute('cx', middle(i)); dot.setAttribute('cy', y(point.value)); }
  };
  const point = (event) => {
    const box = picture.getBoundingClientRect();
    read(Math.min(newest, Math.max(0, Math.floor(((event.clientX - box.left) / box.width * width - left) / slot))));
  };
  const keys = (event) => {
    const step = { ArrowLeft: -1, ArrowRight: 1 }[event.key];
    if (!step) return;
    event.preventDefault();
    read(Math.min(Math.max(0, at + step), newest));
  };
  const most = points.reduce((best, one) => (one.value > (best?.value || 0) ? one : best), null);
  const picture = svg('svg', {
    class: 'chart', viewBox: `0 0 ${width} ${height}`, role: 'img', tabindex: 0, 'data-focus': 'chart-' + (asLine ? 'line' : 'columns'), onkeydown: keys,
    onpointermove: point, onpointerdown: point, onpointerleave: () => read(newest), onblur: () => read(newest),
    'aria-label': `${text}, ${RANGES[stats.range]}. ${most ? `Most: ${format(most.value)}, ${most.name}.` : 'Nothing yet.'}`,
  });
  labels.forEach((label, i) => {
    const at = top + (bottom - top) * i / 2;
    picture.append(svg('line', { class: 'grid', x1: left, x2: width, y1: at, y2: at }), svg('text', { x: left - 8, y: at + 4, 'text-anchor': 'end' }, label));
  });
  if (asLine) {
    // It has a hole where nothing was measured.
    const runs = [[]];
    points.forEach((one, i) => { if (one.value == null) runs.push([]); else runs.at(-1).push([middle(i), y(one.value)]); });
    for (const run of runs.filter((one) => one.length)) {
      const way = 'M' + run.map(([x, at]) => `${x.toFixed(1)} ${at.toFixed(1)}`).join('L');
      if (run.length > 1) picture.append(svg('path', { class: 'under', d: `${way}V${bottom}H${run[0][0].toFixed(1)}Z` }));
      // A line without a length still shows as a point.
      picture.append(svg('path', { class: 'way', d: run.length > 1 ? way : `${way}h0.01` }));
    }
    picture.append(dot);
  } else {
    points.forEach(({ value }, i) => {
      if (!(value > 0)) return columns.push(null);
      const tall = Math.max(2, bottom - y(value));
      const round = Math.min(4, wide / 2, tall);
      const column = svg('path', { class: 'column', d: `M${middle(i) - wide / 2},${bottom} v${round - tall} q0,${-round} ${round},${-round} h${wide - 2 * round} q${round},0 ${round},${round} v${tall - round} z` });
      columns.push(column);
      picture.append(column);
    });
  }
  points.forEach((one, i) => {
    if ((newest - i) % every || middle(i) < left + 14) return;
    // The newest may stand further left, to stay inside. Then, the one before it may have no room.
    const last = i === newest && middle(i) > width - 22;
    if (i < newest && middle(i) > width - 74) return;
    picture.append(svg('text', { x: last ? width : middle(i), y: height - 6, 'text-anchor': last ? 'end' : 'middle' }, one.short));
  });
  read(newest);
  return el('div', { class: 'of-' + kind }, el('div', { class: 'reading' }, name, number), picture,
    el('details', { 'data-name': text, open: opened.has(text) }, el('summary', {}, 'Show numbers'),
      table(['Time', text], [...points].reverse().map((one) => [one.name, one.value == null ? '\u2013' : format(one.value)]))));
}

let resized = 0;
window.addEventListener('resize', () => {
  clearTimeout(resized);
  resized = setTimeout(() => {
    if (!key || !status) return;
    look.bar();
    if (view && stats) drawStats(true);
    else arrange();
  }, 150);
});
