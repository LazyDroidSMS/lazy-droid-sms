'use strict';
// The symbols and the bubble of the app. The paths are those of design/ (Symbol.kt and Bubble.kt): change both.

const SYMBOLS = {
  website: 'M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18M3 12h18M12 3c-5 5-5 13 0 18M12 3c5 5 5 13 0 18',
  statistics: 'M4 20h16M7 16v-5M12 16V5M17 16V8',
  link: 'M10 14a4 4 0 0 0 5.7 0l3.3-3.3A4 4 0 0 0 13.3 5L12 6.3M14 10a4 4 0 0 0-5.7 0L5 13.3a4 4 0 0 0 5.7 5.7l1.3-1.3',
  settings: 'M4 7h8M18 7h2M15 4.5a2.5 2.5 0 1 1 0 5 2.5 2.5 0 0 1 0-5M4 17h2M12 17h8M9 14.5a2.5 2.5 0 1 1 0 5 2.5 2.5 0 0 1 0-5',
  people: 'M9 4.5a3.5 3.5 0 1 1 0 7 3.5 3.5 0 0 1 0-7M2.5 20c0-3.5 2.5-5.5 6.5-5.5s6.5 2 6.5 5.5M16 5a3.3 3.3 0 0 1 0 6.3M18 15c2.3 0.7 3.5 2.5 3.5 5',
  person: 'M12 4.5a3.75 3.75 0 1 1 0 7.5 3.75 3.75 0 0 1 0-7.5M5 20c0-3.5 2.8-5.5 7-5.5s7 2 7 5.5',
  page: 'M6 3h8l4 4v14H6zM14 3v4h4M9 12h6M9 16h6',
  processor: 'M7 7h10v10H7zM10 3v4M14 3v4M10 17v4M14 17v4M3 10h4M3 14h4M17 10h4M17 14h4',
  memory: 'M3 7h18v9H3zM7 10.5v2M12 10.5v2M17 10.5v2M6 16v3M12 16v3M18 16v3',
  storage: 'M12 3.5c4.4 0 8 1.3 8 3s-3.6 3-8 3-8-1.3-8-3 3.6-3 8-3M4 6.5v11c0 1.7 3.6 3 8 3s8-1.3 8-3v-11M4 12c0 1.7 3.6 3 8 3s8-1.3 8-3',
  add: 'M12 5v14M5 12h14',
  copy: 'M9 9h11v11H9zM5 15H4V4h11v1',
  network: 'M3 9.5c5-4.5 13-4.5 18 0M6.5 13.5c3-2.7 8-2.7 11 0M12 18h0.01',
  cloud: 'M7 18a4.5 4.5 0 0 1-0.5-9A6 6 0 0 1 18 9.5 4.3 4.3 0 0 1 17.5 18z',
  good: 'M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18M8 12.2l2.8 2.8L16 9.5',
  warning: 'M12 4l9.5 16h-19zM12 10v4M12 17h0.01',
  failed: 'M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18M9 9l6 6M15 9l-6 6',
  stop: 'M7 7h10v10H7z',
  start: 'M8 5l11 7-11 7z',
  refresh: 'M20 11a8 8 0 0 0-14.5-3.5L3 10M3 5v5h5M4 13a8 8 0 0 0 14.5 3.5L21 14M21 19v-5h-5',
  save: 'M12 15V4M7.5 8.5L12 4l4.5 4.5M5 14v6h14v-6',
  phone: 'M7 3h10v18H7zM11 18h2',
  time: 'M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18M12 7v5l3.5 2',
  look: 'M20 14.5A8.5 8.5 0 0 1 9.5 4 8.5 8.5 0 1 0 20 14.5z',
  more: 'M9 5l7 7-7 7',
  update: 'M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18M12 16V8M8.5 11.5L12 8l3.5 3.5',
  back: 'M19 12H5M11 6l-6 6 6 6',
  power: 'M12 3v8M7 6.5a8 8 0 1 0 10 0',
  overview: 'M4 11l8-7 8 7v9H4z',
  key: 'M8 11a4 4 0 1 1 0 8 4 4 0 0 1 0-8M11 12.2L20 4M16 7.5l3 3',
  guide: 'M12 6c-2-1.5-5-2-8-1.5v13c3-0.5 6 0 8 1.5 2-1.5 5-2 8-1.5v-13c-3-0.5-6 0-8 1.5M12 6v13',
  messages: 'M4 5h16v11H10l-5 4v-4H4zM8 9h8M8 12h5',
  received: 'M17 7L7 17M7 9v8h8',
  sent: 'M7 17L17 7M9 7h8v8',
  send: 'M4 5l17 7-17 7 3-7zM7 12h7',
  tick: 'M5 12.5l4.5 4.5L19 7',
  webhook: 'M12 4a3.5 3.5 0 0 1 3 5.3l-3 5M8.5 7.5A3.5 3.5 0 0 1 12 4M7 13a3.5 3.5 0 1 0 3.5 4H17M15.5 14a3.5 3.5 0 1 1 0.5 6',
  lock: 'M6 11h12v9H6zM8.5 11V8a3.5 3.5 0 0 1 7 0v3',
  live: 'M12 11.5v1M8 8.5a5 5 0 0 0 0 7M16 8.5a5 5 0 0 1 0 7M5 5.5a9 9 0 0 0 0 13M19 5.5a9 9 0 0 1 0 13',
  sim: 'M7 3h7l4 4v14H7zM10 12h5v5h-5z',
  help: 'M9 9a3 3 0 1 1 4.5 2.6c-1 0.6-1.5 1.2-1.5 2.4M12 17.5h0.01M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18',
  delete: 'M5 7h14M10 7V4h4v3M7 7l1 13h8l1-13M10.5 11v5M13.5 11v5',
};

function svg(tag, attributes, ...children) {
  const element = document.createElementNS('http://www.w3.org/2000/svg', tag);
  for (const [name, value] of Object.entries(attributes)) {
    if (name.startsWith('on')) element.addEventListener(name.slice(2), value);
    // Set from here, because the page's rules forbid styles in the markup.
    else if (name === 'style') Object.assign(element.style, value);
    else if (value != null) element.setAttribute(name, value);
  }
  element.append(...children);
  return element;
}

/** There are always words next to it, so a screen reader skips it. */
function symbol(name, kind = '') {
  return svg('svg', { class: `symbol ${kind}`, viewBox: '0 0 24 24', 'aria-hidden': 'true' }, svg('path', { d: SYMBOLS[name] }));
}

/** The speech bubble of the app icon. Its antenna shows where somebody is. Asleep, it's grey, with its eyes closed. */
function bubble(pose, asleep = false) {
  const line = (d, width, kind = 'body') => svg('path', { d, class: `${kind} line`, 'stroke-width': width });
  const dot = (cx, cy, r, kind) => svg('circle', { cx, cy, r, class: kind });
  const antenna = {
    statistics: () => [line('M22 15v3M33 9v9M44 4v14', 6)],
    settings: () => [line('M24 4v14M40 4v14', 3), dot(24, 12, 4.5, 'body'), dot(40, 8, 4.5, 'body')],
    connect: () => [line('M40 20l5-9', 3.5), dot(46.5, 8.5, 4, 'body'), ...(asleep ? [] : [line('M38 3.5a10 10 0 0 0-1 8M55 3.5a10 10 0 0 1 1 8', 2.5)])],
  }[pose]?.() || [line('M40 20l5-9', 3.5), dot(46.5, 8.5, 4, 'body')];
  const y = pose === 'statistics' ? 30.5 : 33;
  return svg('svg', { class: `bubble${asleep ? ' asleep' : ''}`, viewBox: '0 0 64 64', 'aria-hidden': 'true' }, ...antenna,
    svg('path', { d: 'M20 19h24a14 14 0 0 1 0 28H31l-11 10v-10a14 14 0 0 1 0-28z', class: 'body' }),
    ...(asleep ? [line('M19 32q5 5 10 0M36 32q5 5 10 0', 3.8, 'eyes')] : [dot(24, y, 4.2, 'eyes'), dot(41, y, 4.2, 'eyes')]));
}
