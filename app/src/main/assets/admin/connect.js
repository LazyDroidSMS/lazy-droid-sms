'use strict';
// The page "Connect": who gets in, and which apps do. Uses the parts from app.js.

const LISTEN = {
  tunnel: ['Tunnel only', 'Only the Cloudflare Tunnel and apps on the phone. Nothing on its Wi-Fi can connect.'],
  local: ['Local network', "Devices on the phone's Wi-Fi, Ethernet or VPN, and the tunnel. Never over mobile data."],
  anywhere: ['Anywhere', 'No checks. If the phone has a public address, that means the internet.'],
};
const SCOPES = {
  send: ['Send messages', 'Send SMS, and read the status of the messages this key sent.'],
  read: ['Read all messages', 'Every message, including incoming ones such as one-time codes.'],
  events: ['Follow the event stream', 'Every incoming SMS and status update, live.'],
  webhooks: ['Manage its own webhooks', 'Forward incoming SMS and status updates to a URL.'],
  'send:shortcode': ['Send to short codes', 'Numbers of 6 digits or fewer, which can be premium-rate.'],
};
const NEW_KEY = ['send', 'read'];
const EVENTS = ['sms:received', 'sms:sent', 'sms:delivered', 'sms:failed'];

function connectCards(opened) {
  return [keysCard(), webhooksCard(), serverCard(), tunnelCard(opened), retryCard(), streamCard()];
}

const patch = (change, done) => send('PATCH', 'settings', change, done);
const setting = (icon, text, name, detail) => toggle(icon, text, detail, more.settings[name], (on) => patch({ [name]: on }));

/** For a number: says no before the phone has to. */
const numberField = (id, label, name, attributes, before) => field(id, label, more.settings[name], { type: 'number', inputmode: 'numeric', ...attributes },
  (text) => (before ? before(Number(text)) : patch({ [name]: Number(text) }, 'Saved.')));

// Who can connect

function serverCard() {
  const { settings } = more;
  const running = status.server.state === 'running';
  const restarts = running ? ' The server restarts for that.' : '';
  const listen = Object.fromEntries(Object.entries(LISTEN).map(([name, [text, detail]]) => [name, el('span', {}, text, el('span', { class: 'small muted' }, detail))]));
  const effects = {
    tunnel: "Devices on the phone's Wi-Fi lose access, and HTTPS isn't served. Only the tunnel and apps on the phone can connect.",
    local: 'Only devices on the local network can connect, and the tunnel. Mobile data and public addresses are refused.',
    anywhere: 'Anything that can reach the phone can connect, which can include the internet. Only the API key protects it.',
  };
  return card('Who can connect', 'people',
    radios('Who can connect', listen, settings.listenMode, async (mode) => {
      ask(`Change it to "${LISTEN[mode][0]}"?`, effects[mode] + restarts, 'Change', () => patch({ listenMode: mode }, 'Saved.'));
      return false; // Until somebody agrees, it stays as it is.
    }),
    el('hr'),
    numberField('port', 'HTTP port', 'port', { min: 1024, max: 65535, hint: settings.tunnel ? 'Change it at Cloudflare too, where the tunnel leads to it.' : null }, (port) => new Promise((done) => {
      ask(`Move the server to port ${port}?`, `Apps that use port ${settings.port} lose access until you change it there.${restarts}`, 'Move', async () => done(await patch({ port }, 'Saved.')), undefined, () => done(false));
    })),
    muted(settings.httpsEnabled ? `HTTPS is on, on port ${settings.httpsPort}. ` : 'HTTPS is off. ', 'It needs a certificate, so you set it up on the phone.'));
}

function tunnelCard(opened) {
  const { settings } = more;
  const [text, icon, tint] = { off: ['Off'], connecting: ['Connecting', 'time'], connected: ['Connected', 'good', 'good'], problem: ['Not connected', 'warning', 'warn'] }[status.tunnel.state] || [status.tunnel.state];
  return card('Cloudflare Tunnel', 'cloud',
    el('span', { class: 'state' }, icon && symbol(icon, tint), text),
    status.tunnel.problem && wrong(status.tunnel.problem),
    status.connection.cloudflare
      ? muted("You're connected through this tunnel. To switch it off or change its token, use the phone or its local network.")
      : [
        toggle('website', 'Switched on', 'Reach the API from the internet, without opening ports.', settings.tunnel, async (on) => {
          if (!on) return patch({ tunnel: false });
          return new Promise((done) => ask('Make the API public?', "Anyone on the internet who has the tunnel's address can reach the API. Requests still need an API key, so keep your keys secret.", 'Switch on',
            async () => done(await patch({ tunnel: true })), undefined, () => done(false)));
        }),
        line('key', settings.hasTunnelToken ? 'Token saved' : 'No token yet', null, button(settings.hasTunnelToken ? 'Change' : 'Enter', null, editToken, { focus: 'token' })),
      ],
    status.tunnel.apiHostname && line('website', 'https://' + status.tunnel.apiHostname, 'The API'),
    status.tunnel.adminHostname && line('website', 'https://' + status.tunnel.adminHostname, 'This admin page'),
    status.tunnel.state === 'connected' && !status.tunnel.apiHostname && muted(`No hostname leads to the API yet. At Cloudflare, add a published application to this tunnel, with the service URL http://localhost:${settings.port}.`),
    el('details', { 'data-name': 'log', open: opened.has('log'), ontoggle: (event) => { if (event.target.open) readLog(); } }, el('summary', {}, 'Log of the tunnel'), el('div', { id: 'log', class: 'log', tabindex: 0 }, readLog.last || '\u2026')));
}

async function readLog() {
  try {
    const { lines } = await api('GET', 'tunnel/log');
    readLog.last = lines.join('\n') || 'Nothing yet.';
    const log = $('log');
    if (log && log.textContent !== readLog.last) { log.textContent = readLog.last; log.scrollTop = log.scrollHeight; }
  } catch { /* The page's own refresh takes care of a phone that doesn't answer. */ }
}

function editToken() {
  form('Tunnel token', [
    el('label', { for: 'token' }, 'Token or install command from Cloudflare'),
    el('input', { id: 'token', type: 'password', autocomplete: 'off', required: true }),
    location.protocol !== 'https:' && muted("This connection isn't encrypted. On a network you don't trust, enter it on the phone."),
  ], 'Save', () => patch({ tunnelToken: $('token').value }, 'Saved.'));
}

function streamCard() {
  return card('Event stream', 'live',
    setting('live', 'Serve the event stream', 'eventStream', 'Apps such as LDS Companion get new texts and updates at once, over a connection that stays open.'),
    more.settings.eventStream && muted(`${many(status.listeners, 'app')} listening right now.`));
}

// API keys

function when(key) {
  if (!key.enabled) return 'Off, its requests are refused';
  if (key.needsReview) return 'To review: it may do everything';
  return key.lastUsedAt ? `Last used ${ago(key.lastUsedAt)}` : 'Never used';
}

function keysCard() {
  return card('API keys', 'key',
    muted('Each app or user gets its own key, with only the permissions it needs.'),
    !more.keys.length && wrong('No keys yet. The API refuses every request until you create one.'),
    more.keys.map((key) => line('key', key.name, when(key), button('Open', null, () => openKey(key.id), { focus: 'key-' + key.id }), key.needsReview ? 'warn' : key.enabled ? '' : 'quiet')),
    el('div', { class: 'row' }, button('New key', 'add', createKey, { focus: 'new-key' })));
}

/** Boxes to tick. Short codes only make sense for a key that can send. */
function scopeBoxes(chosen) {
  const boxes = Object.entries(SCOPES).map(([name, [text, detail]]) => {
    const input = el('input', { type: 'checkbox', name: 'scope', value: name, checked: chosen.includes(name), onchange: update });
    return el('label', { class: 'check' }, input, el('span', {}, text, el('span', { class: 'small muted' }, detail)));
  });
  const box = el('div', { role: 'group', 'aria-label': 'Permissions' }, boxes);
  const input = (name) => box.querySelector(`input[value="${name}"]`);
  function update() {
    const short = input('send:shortcode');
    short.disabled = !input('send').checked;
    if (short.disabled) short.checked = false;
  }
  update();
  return box;
}
const ticked = () => [...$('dialog').querySelectorAll('input[name=scope]:checked')].map((box) => box.value);

const LIMITS = { maxParts: ['SMS parts per text', 255], ratePerMinute: ['Texts a minute', 1000], ratePerDay: ['Texts in 24 hours', 100000] };

/** What the key may send. An empty field is no limit. */
function limitFields(key) {
  return [
    el('h3', {}, 'Sending limits'),
    muted("If somebody else gets hold of the key, they can't run up a big bill. Leave a field empty for no limit."),
    el('label', { for: 'countries' }, 'Countries'),
    el('input', { id: 'countries', autocomplete: 'off', placeholder: 'All, or for example PH, US', value: (key.countries || []).join(', ') }),
    Object.entries(LIMITS).map(([name, [text, max]]) => [
      el('label', { for: name }, text),
      el('input', { id: name, type: 'number', min: 1, max, placeholder: 'No limit', value: key[name] || '' }),
    ]),
    muted('A long text is sent in parts, and carriers charge for each. A part has up to 160 characters, or 70 with emoji or other special characters.'),
  ];
}

/** The phone checks the countries, and says what is wrong with them. */
function limits() {
  const countries = $('countries').value.split(/[\s,;]+/).filter(Boolean);
  return { countries: countries.length ? countries : null, ...Object.fromEntries(Object.keys(LIMITS).map((name) => [name, Number($(name).value) || 0])) };
}

function createKey() {
  form('New API key', [
    el('label', { for: 'name' }, 'Name'),
    el('input', { id: 'name', maxlength: 64, autocomplete: 'off', placeholder: 'billing-app', required: true }),
    el('h3', {}, 'This key may'),
    scopeBoxes(NEW_KEY),
    muted('If it can send, it gets sending limits. Open the key afterwards to change them.'),
  ], 'Create', async () => {
    const made = await send('POST', 'keys', { name: $('name').value, scopes: ticked() });
    if (made) showOnce(`Key for "${made.name}"`, made.key, "Copy it now. It won't be shown again. If you lose it, regenerate it.");
    return false; // The next dialog is already open, or this one stays with what was typed.
  });
}

/** Something that the phone only says once. Closes with its button only, so that it isn't lost to a stray click. */
function showOnce(text, secret, advice) {
  open(el('h2', {}, text), el('p', {}, advice), el('p', { class: 'mono key-once' }, secret),
    el('div', { class: 'row' }, button('Copy', 'copy', () => copy(secret), { kind: 'primary' }), button('Done', null, close, { kind: 'quiet' })));
  $('dialog').dataset.stay = '';
}

function openKey(id) {
  const key = more.keys.find((one) => one.id === id);
  if (!key) return;
  const hooks = more.webhooks.filter((hook) => hook.createdVia === 'api' && hook.createdBy === key.name);
  form(key.name, [
    muted(`Starts with ${key.prefix}\u2026, created ${new Date(key.createdAt).toLocaleDateString('en-US', { dateStyle: 'medium' })}. ${when(key)}.`),
    key.needsReview && wrong("It was made before permissions existed, so it has all of them. Take away what it doesn't need."),
    el('label', { class: 'line switch' }, el('span', { class: 'grow' }, 'Let it in', muted('Off refuses its requests and pauses its webhooks, without deleting it.')), el('input', { id: 'enabled', type: 'checkbox', role: 'switch', checked: key.enabled })),
    el('h3', {}, 'What it may do'),
    scopeBoxes(key.scopes),
    limitFields(key),
    el('div', { class: 'row' },
      button('Regenerate', 'refresh', () => ask(`Regenerate "${key.name}"?`, 'The current key stops working at once. Whatever uses it needs the new one. Its permissions and webhooks stay.', 'Regenerate', async () => {
        const made = await send('POST', `keys/${id}/regenerate`);
        if (made) showOnce(`New key for "${made.name}"`, made.key, "Copy it now. It won't be shown again. If you lose it, regenerate it.");
      })),
      button('Revoke', 'delete', () => ask(`Revoke "${key.name}"?`,
        `It stops working at once and is deleted${hooks.length ? `, with ${many(hooks.length, 'webhook')} it registered: ${hooks.map((hook) => hook.url).join(', ')}` : ''}. Messages it sent keep its name.`,
        'Revoke', () => send('DELETE', 'keys/' + id, undefined, 'Revoked.'), 'danger'), { kind: 'danger' })),
  ], 'Save', () => {
    const scopes = ticked();
    if (!scopes.length) { toast('A key needs at least one permission. To stop it, switch it off.'); return false; }
    return send('PATCH', 'keys/' + id, { enabled: $('enabled').checked, scopes, ...limits() }, 'Saved.');
  });
}

// Webhooks

function webhooksCard() {
  const origin = (hook) => ({ phone: 'Added on the phone', admin: `Added with admin key "${hook.createdBy}"`, api: `Added by API key "${hook.createdBy}"` }[hook.createdVia] || 'Added through the API');
  return card('Webhooks', 'webhook',
    muted('Each one gets incoming texts and status updates at its URL.'),
    !more.webhooks.length && el('p', {}, "None yet. Incoming texts and updates aren't sent anywhere."),
    more.webhooks.map((hook) => {
      const paused = hook.createdVia === 'api' && more.keys.some((key) => key.name === hook.createdBy && !key.enabled);
      return el('div', { class: 'stack' }, el('hr'),
        toggle('webhook', el('span', { class: 'mono' }, hook.url), hook.events.join(', '), hook.enabled, (on) => send('PATCH', 'webhooks/' + hook.id, { enabled: on }), 'hook-' + hook.id),
        hook.insecure && wrong('Its certificate is not checked: anyone on the way there could receive what is sent to it.'),
        paused && wrong('Paused, because its API key is off.'),
        el('div', { class: 'row' }, el('span', { class: 'grow small muted' }, origin(hook), hook.headers.length > 0 && `. Headers: ${hook.headers.map((header) => header.key).join(', ')}`),
          button('Delete', null, () => ask('Delete this webhook?', `${hook.url} \u2013 nothing more is sent to it, and what still waits for another try is dropped.`, 'Delete',
            () => send('DELETE', 'webhooks/' + hook.id, undefined, 'Deleted.'), 'danger'), { kind: 'danger', focus: 'delete-' + hook.id })));
    }),
    el('div', { class: 'row' }, button('Add webhook', 'add', addWebhook)),
    el('hr'),
    setting('lock', "API keys can't change webhooks", 'webhooksPhoneOnly', 'Then only the phone and this page can add or remove them.'));
}

function addWebhook() {
  const box = (name, text, checked) => el('label', { class: 'check' }, el('input', { type: 'checkbox', name, value: text, checked }), el('span', {}, text));
  form('Add a webhook', [
    el('label', { for: 'url' }, 'URL'),
    el('input', { id: 'url', type: 'url', autocapitalize: 'none', autocomplete: 'off', placeholder: 'https://example.com/sms', required: true }),
    el('h3', {}, 'Send it'),
    EVENTS.map((name) => box('event', name, true)),
    el('label', { class: 'check' }, el('input', { id: 'insecure', type: 'checkbox' }), el('span', {}, "Don't check its certificate", el('span', { class: 'small muted' }, 'Only for a test server with a certificate of its own.'))),
  ], 'Add', async () => {
    const events = [...$('dialog').querySelectorAll('input[name=event]:checked')].map((one) => one.value);
    const made = await send('POST', 'webhooks', { url: $('url').value.trim(), events, insecure: $('insecure').checked });
    if (made) showOnce('Signing secret', made.secret, "Copy it to the receiver, which can check with it that a delivery comes from this phone. It won't be shown again.");
    return false;
  });
}

function retryCard() {
  return card('Webhook retries', 'refresh',
    muted('A failed webhook is tried again after 10, 20, 40 seconds and so on, and then at this interval.'),
    numberField('retry-seconds', 'Retry interval in seconds', 'webhookRetrySeconds', { min: 10, max: 99999 }),
    numberField('retry-hours', 'Give up after so many hours', 'webhookRetryHours', { min: 1, max: 720 }));
}
