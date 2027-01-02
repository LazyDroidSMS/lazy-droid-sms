'use strict';
// The frame of the page: signing in, the way around, keeping up to date, and the parts that all pages are made of.
// Works with the API in docs/admin-api.md. Text from outside only ever becomes text: el() sets no HTML.

const $ = (id) => document.getElementById(id);
const GUIDE = 'https://github.com/LazyDroidSMS/lazy-droid-sms/blob/main/docs/';
const STORE = 'sga-key';
let key = null;
let status = null;
/** What only some pages need: settings, keys, webhooks and the log. Read again with every refresh of such a page. */
let more = {};
/** The phone didn't answer the last time. What is on the page is from before that. */
let silent = false;
/** Where somebody is. The rest is up to the page. */
let place = { page: 'status' };
let shown = '';
let timer = 0;
/** After a tap on "Check now" for the app: when, and what the last check was before it. */
let asked = null;

/** el('button', {class: 'primary', onclick: f}, 'Text', otherElement) */
function el(tag, attributes = {}, ...children) {
  const element = document.createElement(tag);
  for (const [name, value] of Object.entries(attributes)) {
    if (name.startsWith('on')) element.addEventListener(name.slice(2), value);
    // Set from here, because the page's rules forbid styles in the markup.
    else if (name === 'style') Object.assign(element.style, value);
    else if (value === true) element.setAttribute(name, '');
    else if (value !== false && value != null) element.setAttribute(name, value);
  }
  element.append(...children.flat(Infinity).filter((child) => child != null && child !== false));
  return element;
}

// Storage can be switched off in a browser. Then the key only lasts until the page is closed.
const stored = {
  read() { try { return localStorage.getItem(STORE) || sessionStorage.getItem(STORE); } catch { return null; } },
  write(value, stay) { try { (stay ? localStorage : sessionStorage).setItem(STORE, value); } catch { /* see above */ } },
  clear() { try { localStorage.removeItem(STORE); sessionStorage.removeItem(STORE); } catch { /* see above */ } },
};

const KEY_GONE = 'This key no longer works. Somebody has switched it off or revoked it on the phone.';

class ApiError extends Error {
  constructor(code, message) { super(message); this.code = code; }
}

async function api(method, path, body) {
  let response;
  try {
    response = await fetch('/api/v1/' + path, {
      method,
      headers: { Authorization: 'Bearer ' + key },
      body: body === undefined ? undefined : typeof body === 'string' ? body : JSON.stringify(body),
      cache: 'no-store',
    });
  } catch {
    throw new ApiError(0, "The phone doesn't answer.");
  }
  const text = await response.text();
  let answer = null;
  // Cloudflare answers with a web page while the tunnel is down.
  try { answer = text ? JSON.parse(text) : null; } catch { throw new ApiError(0, "The phone doesn't answer."); }
  if (!response.ok) throw new ApiError(response.status, answer?.error || `The phone answered ${response.status}.`);
  return answer;
}

// Signing in

function showLogin(message = '') {
  clearTimeout(timer);
  key = status = null;
  more = {};
  shown = '';
  silent = false;
  if ($('dialog').open) $('dialog').close();
  $('main').hidden = true;
  $('login').hidden = false;
  $('login-bubble').replaceChildren(bubble('plain'));
  $('login-error').textContent = message;
  $('login-plain').hidden = location.protocol === 'https:' || ['localhost', '127.0.0.1'].includes(location.hostname);
  $('key').focus();
  look.bar();
}

$('login-form').addEventListener('submit', async (event) => {
  event.preventDefault();
  // Only what can go into a header. Everything else can't be part of a key anyway.
  key = $('key').value.replace(/[^\x21-\x7e]/g, '');
  try {
    status = await api('GET', 'status');
    stored.clear();
    stored.write(key, $('stay').checked);
    $('key').value = '';
    showMain();
  } catch (error) {
    showLogin(error.code === 401 ? 'This key is wrong.' : error.message);
  }
});

function signOut() {
  stored.clear();
  showLogin();
}

// The way around

const PAGES = { status: [], statistics: [], connect: ['settings', 'keys', 'webhooks'], settings: ['settings'] };

for (const item of $('menu').children) item.prepend(el('span', { class: 'pill' }, symbol(item.dataset.symbol)));

/** #status, #statistics/<range>, #connect or #settings. */
function readPlace() {
  const [page, rest] = location.hash.slice(1).split('/');
  return Object.hasOwn(PAGES, page) ? { page, rest } : { page: 'status' };
}

const goTo = (...parts) => { location.hash = parts.filter(Boolean).join('/'); };

function showMain() {
  $('login').hidden = true;
  $('main').hidden = false;
  route();
  plan();
}

function route() {
  place = readPlace();
  for (const item of $('menu').children) mark(item, item.getAttribute('href') === '#' + place.page);
  $('filters').replaceChildren();
  shown = '';
  showStats(place.page === 'statistics');
  render();
  // A page that needs more than the status gets it at once.
  if (PAGES[place.page].some((name) => !more[name])) refresh();
}

function mark(item, current) {
  if (current) item.setAttribute('aria-current', 'page');
  else item.removeAttribute('aria-current');
  return item;
}

window.addEventListener('hashchange', () => {
  if (!key || !status) return;
  const focused = document.activeElement?.dataset?.focus;
  route();
  refocus(focused);
  window.scrollTo(0, 0);
});

// Keeping up to date

const busy = () => status && (status.update.activity !== 'idle' || status.backup.running || status.tunnel.state === 'connecting');

function plan() {
  clearTimeout(timer);
  if (key && !document.hidden) timer = setTimeout(refresh, busy() ? 1500 : 5000);
}

async function refresh() {
  if (!key) return;
  clearTimeout(timer);
  const used = key;
  const wanted = PAGES[place.page];
  try {
    const [fresh, ...rest] = await Promise.all(['status', ...wanted].map((path) => api('GET', path)));
    if (key !== used) return;
    status = fresh;
    wanted.forEach((name, i) => { more[name] = rest[i]; });
    silent = false;
    render();
    refreshStats();
  } catch (error) {
    if (key !== used) return;
    if (error.code === 401) { stored.clear(); return showLogin(KEY_GONE); }
    silent = true;
    render();
  }
  plan();
}

document.addEventListener('visibilitychange', () => { if (!document.hidden) refresh(); });

function toast(text) {
  $('toast').textContent = text;
  $('toast').hidden = false;
  clearTimeout(toast.timer);
  toast.timer = setTimeout(() => { $('toast').hidden = true; }, 6000);
}

/** Sends a change, and shows what comes of it. What the phone answered, or true, if it worked. Otherwise false. */
async function send(method, path, body, done) {
  try {
    const answer = await api(method, path, body);
    if (done) toast(done);
    await refresh();
    return answer ?? true;
  } catch (error) {
    if (error.code === 401) showLogin(KEY_GONE);
    else toast(error.message);
    return false;
  }
}

// What's on the page

/** Nothing gets in or out there: the server is stopped, or the phone doesn't answer. Then, everything about it is grey. */
const asleep = () => silent || status.server.state !== 'running';

function render() {
  drawHead();
  // Nothing new: leave the page alone, also what is selected or focused in it.
  const now = JSON.stringify([
    { ...status, time: Math.floor(status.time / 60000), usage: null,
      // They always change a little. Their card is kept up to date by itself.
      phone: { ...status.phone, batteryPercent: 0, batteryCelsius: 0 } },
    silent, PAGES[place.page].map((name) => more[name]),
  ]);
  drawPhone();
  if (now === shown) return;
  // Following a change here would get in the way of typing.
  if (shown && isTyping()) return;
  shown = now;
  const focused = document.activeElement?.dataset?.focus;
  const opened = new Set([...$('view').querySelectorAll('details[open]')].map((one) => one.dataset.name));
  $('notices').replaceChildren(...notices());
  const missing = PAGES[place.page].some((name) => !more[name]);
  if (missing) show([muted(silent ? "The phone doesn't answer." : 'One moment\u2026')], { list: true });
  else if (place.page === 'status') show(statusCards());
  else if (place.page === 'connect') show(connectCards(opened));
  else if (place.page === 'settings') show(settingCards());
  if (asked && status.update.activity === 'idle' && status.update.checkedAt !== asked.before) {
    // The new version shows up at the top, which may be out of sight. Long after the tap, leave the page alone.
    const recent = status.update.available && Date.now() - asked.at < 60000;
    asked = null;
    if (recent) return window.scrollTo({ top: 0, behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth' });
  }
  refocus(focused);
}

function refocus(name) {
  if (name && document.activeElement?.dataset?.focus !== name) document.querySelector(`[data-focus="${CSS.escape(name)}"]`)?.focus({ preventScroll: true });
}

const AWAY = "The phone doesn't answer. Trying again.";

/** The colored top: where somebody is, how things are, and the bubble. */
function drawHead() {
  const grey = asleep();
  const { state, addresses } = status.server;
  const from = new Set(addresses.map((address) => address.from));
  const reach = from.has('internet') ? (from.has('local') ? 'the internet and the local network' : 'the internet') : from.has('local') ? 'the local network' : null;
  const [title, detail] = {
    status: [status.phone.model, state === 'running' ? `Running. ${reach ? `Reachable from ${reach}` : 'Only apps on the phone can reach it'}`
      : state === 'failed' ? "The server couldn't start" : 'The server is stopped'],
    statistics: ['Statistics', statsHeadline()],
    connect: ['Connect', `${many(status.apiKeys, 'API key')}, ${many(status.webhooks, 'webhook')}`],
    settings: ['Settings', `LazyDroidSMS ${status.version}`],
  }[place.page];
  const now = JSON.stringify([place.page, title, detail, grey, silent, state]);
  if (drawHead.shown === now && $('head').hasChildNodes()) return;
  drawHead.shown = now;
  const focused = document.activeElement?.dataset?.focus;
  $('head').className = grey ? 'asleep' : '';
  // The phone's name first: somebody may have several of these pages open.
  document.title = `${status.phone.model} \u2013 ${place.page === 'status' ? 'LazyDroidSMS' : title}`;
  const buttons = place.page === 'status' && !silent && (state === 'running'
    ? button('Stop', 'stop', stopServer, { focus: 'power' })
    : button('Start', 'start', startServer, { kind: 'primary', focus: 'power' }));
  $('head').replaceChildren(
    el('div', { class: 'grow' }, el('h1', {}, title), el('p', {}, silent ? AWAY : detail), buttons && el('div', { class: 'row' }, buttons)),
    bubble(place.page, grey),
  );
  refocus(focused);
  look.bar();
}

async function startServer() {
  const answer = await send('POST', 'start');
  if (answer) toast(answer.server.state === 'running' ? 'The server is running.' : answer.server.problem || "The server hasn't started yet.");
}

function stopServer() {
  ask('Stop the server?', 'The API stops answering, and new texts are no longer forwarded to webhooks until somebody starts it again. This page stays open.', 'Stop',
    () => send('POST', 'stop', undefined, 'The server is stopped.'));
}

function notices() {
  const { update } = status;
  const notice = (icon, text, ...more) => el('div', { class: 'notice' }, symbol(icon, 'warn'), el('p', { class: 'grow' }, text), ...more);
  const list = [];
  if (silent) list.push(notice('warning', `The phone doesn't answer. What is below is from ${new Date(status.time).toLocaleTimeString('en-US', { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })}. If this stays, reload the page.`));
  if (status.connection.readOnly) list.push(notice('key', "You signed in with a read-only key, so you can't change anything here."));
  if (status.connection.cloudflare && !status.connection.access) {
    list.push(notice('warning', 'Anyone on the internet can open this login page. Put Cloudflare Access in front, which first checks who somebody is.',
      el('a', { href: GUIDE + 'admin.md#protect-it-with-cloudflare-access', target: '_blank', rel: 'noopener noreferrer' }, 'Show me how')));
  }
  if (update.available && update.activity === 'idle') {
    list.push(el('div', { class: 'notice' }, symbol('update'), el('p', { class: 'grow' }, `${update.available} of LazyDroidSMS is available.`, !update.alone && ' Somebody has to install it on the phone.'),
      update.alone && button('Update', null, installUpdate, { kind: 'primary', focus: 'update-install' })));
  } else if (update.activity === 'downloading' || update.activity === 'installing') {
    list.push(el('div', { class: 'card' }, working(`Updating LazyDroidSMS: ${update.activity}. The phone is away for a few seconds.`, update.percent)));
  }
  return list;
}

function installUpdate() {
  ask('Update LazyDroidSMS?', 'The phone makes a backup, downloads the new version and installs it. The server and this page are away for a few seconds.', 'Update',
    () => send('POST', 'update/install'));
}

function ago(time) {
  const minutes = Math.floor((status.time - time) / 60000);
  if (minutes < 1) return 'just now';
  const [count, unit] = minutes < 60 ? [minutes, 'minute'] : minutes < 2880 ? [Math.floor(minutes / 60), 'hour'] : [Math.floor(minutes / 1440), 'day'];
  return `${count} ${unit}${count === 1 ? '' : 's'} ago`;
}

// Cards

const GAP = 12;
/** Which card stands on which side. As long as the cards are the same, so are the sides, or cards would jump across while one grows. */
let sides = { of: [], key: '' };
const grown = new ResizeObserver(() => requestAnimationFrame(arrange));

/** Fills the page with [cards]. Where there is room for two columns, they stand next to each other, unless it's a list to read. */
function show(cards, { list = false } = {}) {
  const view = $('view');
  view.className = list ? 'one' : '';
  view.replaceChildren(...cards.flat(Infinity).filter(Boolean));
  arrange();
  grown.disconnect();
  for (const card of view.children) grown.observe(card);
}

/**
 * Two columns. The cards of a list ("in-rows") read like text, from left to right and then down, and "whole" ones take both columns.
 * All others go to the shorter side. The order on the page stays as it is, also for a screen reader. Like Cards() in design/.
 */
function arrange() {
  const view = $('view');
  const cards = [...view.children];
  const two = !view.classList.contains('one') && cards.length > 1 && view.clientWidth >= 620;
  view.classList.toggle('two', two);
  if (!two) {
    for (const card of cards) Object.assign(card.style, { gridColumn: '', gridRow: '' });
    return;
  }
  const heights = cards.map((card) => Math.ceil(card.getBoundingClientRect().height));
  const spots = cards.map((card) => ['whole', 'in-rows'].find((spot) => card.classList.contains(spot)));
  const at = [place.page, ...spots].join('/');
  const known = sides.key === at;
  if (!known) sides = { key: at, of: [] };
  const columns = [0, 0];
  cards.forEach((card, i) => {
    const whole = spots[i] === 'whole';
    const listed = spots[i] === 'in-rows';
    if (!known) {
      if (listed) sides.of[i] = spots[i - 1] === 'in-rows' ? 1 - sides.of[i - 1] : 0;
      else sides.of[i] = !whole && columns[1] < columns[0] ? 1 : 0;
    }
    const side = sides.of[i];
    if (whole || (listed && side === 0)) columns.fill(Math.max(...columns));
    Object.assign(card.style, { gridColumn: whole ? '1 / -1' : String(side + 1), gridRow: `${columns[side] + 1} / span ${heights[i] + GAP}` });
    columns[side] += heights[i] + GAP;
    if (whole) columns.fill(Math.max(...columns));
  });
}

/** How wide the inside of a card is, on a page with two columns if there is room. */
function cardWidth() {
  const width = $('notices').clientWidth;
  return Math.max(220, (width >= 620 ? (width - GAP) / 2 : width) - 32);
}

function title(text, icon, { end, tint } = {}) {
  return el('div', { class: 'title' }, symbol(icon, tint), el('h2', {}, text), end && el('span', { class: 'small muted' }, end));
}

function card(text, icon, ...content) {
  return el('section', { class: 'card' }, title(text, icon), ...content);
}

function button(text, icon, onclick, { kind, focus, disabled } = {}) {
  return el('button', { type: 'button', class: kind, disabled, onclick, 'data-focus': focus || text }, icon && symbol(icon), text);
}

/** A row with its symbol, what it is, and more about it. [end] is what somebody can do with it. */
function line(icon, text, detail, end, tint = '') {
  return el('div', { class: 'line' }, el('span', { class: 'tile' }, symbol(icon, tint)),
    el('div', { class: 'grow' }, text, detail && el('div', { class: 'small muted' }, detail)), end);
}

/** The whole row is one switch. It takes effect at once, and jumps back if it doesn't work. */
function toggle(icon, text, detail, checked, change, focus = 'switch-' + text) {
  const input = el('input', { type: 'checkbox', role: 'switch', checked, 'data-focus': focus, onchange: async () => {
    if (!await change(input.checked)) input.checked = !input.checked;
  } });
  return el('label', { class: 'line switch' }, el('span', { class: 'tile' }, symbol(icon)),
    el('span', { class: 'grow' }, text, detail && el('div', { class: 'small muted' }, detail)), input);
}

/** A few choices side by side. [choices] are names and texts. */
function choices(kind, label, options, chosen, choose) {
  return el('div', { class: kind, role: 'group', 'aria-label': label }, Object.entries(options).map(([name, text]) =>
    el('button', { type: 'button', 'aria-pressed': String(name === chosen), 'data-focus': `${label}-${name}`, onclick: () => { if (name !== chosen) choose(name); } }, text)));
}

/** One below the other, for longer texts. */
function radios(label, options, chosen, choose) {
  return el('div', { role: 'radiogroup', 'aria-label': label }, Object.entries(options).map(([name, text]) => {
    const input = el('input', { type: 'radio', name: label, checked: name === chosen, 'data-focus': `${label}-${name}`, onchange: async () => {
      if (!await choose(name)) { shown = ''; render(); }
    } });
    return el('label', { class: 'check' }, input, text);
  }));
}

const wrong = (text) => el('p', { class: 'wrong' }, symbol('warning'), el('span', { class: 'grow' }, text));
const muted = (...text) => el('p', { class: 'small muted' }, ...text);

function working(text, percent) {
  return el('div', {}, muted(text), percent == null ? el('div', { class: 'running' }) : el('progress', { max: 100, value: percent, 'aria-label': text }));
}

/** A field with a button that saves it. Until then, nothing overwrites what somebody types. */
function field(id, label, value, { hint, yes = 'Save', ...attributes }, save) {
  const input = el('input', { id, value, 'data-was': value, 'data-focus': id, autocapitalize: 'none', autocomplete: 'off', spellcheck: 'false', required: true, ...attributes, oninput: () => { submit.disabled = input.value === input.dataset.was; } });
  const submit = el('button', { disabled: true, 'data-focus': id + '-save' }, yes);
  return el('form', { class: 'stack', onsubmit: async (event) => {
    event.preventDefault();
    const { was } = input.dataset;
    input.dataset.was = input.value;
    submit.disabled = true;
    if (await save(input.value)) return;
    input.dataset.was = was;
    submit.disabled = false;
  } }, el('label', { for: id }, label), el('div', { class: 'with-button' }, input, submit), hint && muted(hint));
}
const isTyping = () => [...$('view').querySelectorAll('input[data-was]')].some((input) => input.value !== input.dataset.was);

/** Browsers only have a clipboard for pages with encryption, and on the phone's network there is none. */
async function copy(text) {
  try {
    await navigator.clipboard.writeText(text);
  } catch {
    const area = el('textarea', { readonly: true, class: 'hidden-title' }, text);
    document.body.append(area);
    area.select();
    const copied = document.execCommand('copy');
    area.remove();
    if (!copied) return toast(text);
  }
  toast('Copied.');
}

// Dialogs

function open(...content) {
  const dialog = $('dialog');
  delete dialog.dataset.stay;
  dialog.replaceChildren(el('div', { class: 'card' }, ...content));
  if (!dialog.open) dialog.showModal();
}
const close = () => $('dialog').close();
const stays = () => 'stay' in $('dialog').dataset;
$('dialog').addEventListener('click', (event) => { if (event.target === $('dialog') && !stays()) close(); });
$('dialog').addEventListener('cancel', (event) => { if (stays()) event.preventDefault(); });

function buttons(yes, action, kind = 'primary') {
  return el('div', { class: 'row' },
    el('button', { class: kind, type: action ? 'button' : 'submit', onclick: action }, yes),
    el('button', { class: 'quiet', type: 'button', onclick: close }, 'Cancel'));
}

/** [no] is called if somebody changes their mind, whichever way. */
function ask(title, text, yes, action, kind, no) {
  let agreed = false;
  open(el('h2', {}, title), el('p', {}, text), buttons(yes, () => { agreed = true; close(); action(); }, kind));
  if (no) $('dialog').addEventListener('close', () => { if (!agreed) no(); }, { once: true });
}

function form(title, fields, yes, submit) {
  open(el('h2', {}, title), el('form', { class: 'stack', onsubmit: async (event) => { event.preventDefault(); if (await submit()) close(); } }, fields, buttons(yes)));
}

// Start. The other scripts have to be there first.

async function start() {
  key = stored.read();
  if (!key) return showLogin();
  try {
    status = await api('GET', 'status');
    showMain();
  } catch (error) {
    if (error.code === 401) { stored.clear(); return showLogin(KEY_GONE); }
    showLogin(error.message);
    // For example while the app updates itself. The key is still stored, unless somebody typed a new one.
    if (error.code === 0) setTimeout(() => { if (!key && !$('key').value) start(); }, 5000);
  }
}
document.addEventListener('DOMContentLoaded', start);
