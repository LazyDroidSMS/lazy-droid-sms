'use strict';
// Dark, light, or like the device. Runs before the page shows, so that it never flashes in the wrong colors.

const LOOKS = { auto: 'Auto', dark: 'Dark', light: 'Light' };

const look = {
  device: matchMedia('(prefers-color-scheme: dark)'),
  chosen: 'auto',
  choose(name) {
    look.chosen = name;
    // Storage can be switched off in a browser. Then it only lasts until the page is closed.
    try { localStorage.setItem('sga-look', name); } catch { /* see above */ }
    look.apply();
  },
  apply() {
    document.documentElement.classList.toggle('dark', look.chosen === 'dark' || (look.chosen === 'auto' && look.device.matches));
    look.bar();
  },
  /** Browsers on phones paint their own bar in this color, so that it goes on above the header. */
  bar() {
    const head = document.getElementById('head');
    const color = head?.offsetHeight ? getComputedStyle(head).backgroundColor : getComputedStyle(document.documentElement).getPropertyValue('--bg').trim();
    document.querySelector('meta[name=theme-color]').content = color;
  },
};
try { look.chosen = Object.hasOwn(LOOKS, localStorage.getItem('sga-look')) ? localStorage.getItem('sga-look') : 'auto'; } catch { /* see above */ }
look.device.addEventListener('change', look.apply);
look.apply();
