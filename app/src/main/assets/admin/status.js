'use strict';
// The page "Status": how things are. Uses the parts from app.js, and the pictures from stats.js.

function statusCards() {
  return [
    problemsCard(),
    todayCard(),
    addressCard(),
    simCard(status.sims, status.today.bySim, 'today'),
    el('section', { class: 'card', id: 'phone' }, phoneContent()),
  ];
}

/** Things that keep the gateway from working well. Where it can be done from here, with a link to it. */
function problemsCard() {
  if (!status.problems.length) return null;
  const fixes = { 'tunnel-only': ['#connect', 'Change who can connect'], 'no-keys': ['#connect', 'Create an API key'], 'keys-to-review': ['#connect', 'Review API keys'] };
  return el('section', { class: 'card' }, title('Needs attention', 'warning', { tint: 'warn' }),
    el('ul', { class: 'stack' }, status.problems.map(({ id, message }) =>
      el('li', {}, message, fixes[id] && [' ', el('a', { href: fixes[id][0], 'data-focus': 'fix-' + id }, fixes[id][1])]))));
}

function todayCard() {
  const { received, sent, failed, onTheWay } = status.today;
  const tile = (number, name, icon, color) => el('div', {}, tinted(icon, color), el('strong', { class: 'big' }, count(number)), name);
  return card('Today', 'time',
    el('div', { class: 'tiles' },
      tile(received, 'received', 'received', 'var(--received)'),
      tile(sent, 'sent', 'sent', 'var(--sent)'),
      tile(failed, 'failed', failed ? 'failed' : 'good', failed ? 'var(--bad)' : 'var(--good)')),
    onTheWay > 0 && muted(`${many(onTheWay, 'text')} still on the way.`));
}

function tinted(icon, color) {
  const drawn = symbol(icon);
  drawn.style.color = color;
  return drawn;
}

function addressCard() {
  const { state, addresses } = status.server;
  const { tunnel } = status;
  return card('Reach the API at', 'link',
    state !== 'running' && muted("Nowhere while the server is stopped. Texts still arrive on the phone, but they aren't forwarded."),
    addresses.map(({ from, url }) => line(from === 'internet' ? 'cloud' : 'network', el('span', { class: 'mono' }, url), from === 'internet' ? 'From the internet' : 'On the local network',
      el('button', { type: 'button', class: 'only', 'aria-label': `Copy ${url}`, 'data-focus': 'copy-' + url, onclick: () => copy(url) }, symbol('copy')))),
    state === 'running' && !addresses.length && muted('Only apps on the phone itself can reach it.'),
    tunnel.state !== 'off' && muted(`Tunnel: ${tunnelText()}`));
}

function tunnelText() {
  const { state, connections, problem } = status.tunnel;
  if (state === 'connected') return `connected (${many(connections, 'connection')} to Cloudflare)`;
  return state === 'connecting' ? 'connecting to Cloudflare\u2026' : state === 'off' ? 'off' : problem;
}

function phoneContent() {
  const { phone, usage } = status;
  const tile = (icon, number, name) => el('div', {}, tinted(icon, 'var(--primary)'), el('strong', { class: 'big' }, number), name);
  const battery = phone.batteryPercent != null && [`Battery ${phone.batteryPercent}%`, phone.charging && 'charging', phone.batteryCelsius != null && `${Math.round(phone.batteryCelsius)} \u00b0C`].filter(Boolean).join(', ');
  return [
    title(phone.model, 'phone', { end: `Android ${phone.android}` }),
    battery && el('p', {}, battery),
    phone.batteryPercent != null && phone.batteryPercent < 20 && !phone.charging && wrong('The battery is almost empty.'),
    phone.batteryCelsius >= 45 && wrong('The battery is too hot. Put the phone somewhere cooler.'),
    muted('What the gateway needs right now:'),
    el('div', { class: 'tiles' },
      tile('processor', usage.cpuPercent == null ? '\u2013' : percent(usage.cpuPercent), 'processor'),
      tile('memory', size(usage.memoryBytes), 'memory'),
      tile('storage', usage.diskBytes == null ? '\u2013' : size(usage.diskBytes), 'storage')),
    usage.phoneFreeDiskBytes < 1e9 && wrong(`Only ${size(usage.phoneFreeDiskBytes)} of storage are left on the phone.`),
  ].filter(Boolean);
}

/** The phone's numbers always change a little, so its card is apart from the rest of the page. */
function drawPhone() {
  if ($('phone')) $('phone').replaceChildren(...phoneContent());
}
