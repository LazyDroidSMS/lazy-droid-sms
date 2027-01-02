'use strict';
// The page "Settings". Uses the parts from app.js, and patch() and the like from connect.js.

const OFTEN = { daily: 'Daily', weekly: 'Weekly', monthly: 'Monthly' };

function settingCards() {
  return [browserCard(), generalCard(), backupCard(), updateCard()];
}

/** The only card that isn't about the phone. */
function browserCard() {
  const choose = (name) => { look.choose(name); shown = ''; render(); };
  return card('This browser', 'website',
    line('look', 'Look', 'Auto follows this device'),
    choices('segments', 'Look', LOOKS, look.chosen, choose),
    line('key', `Signed in as "${status.connection.key}"`, `The name of your ${status.connection.readOnly ? 'read-only ' : ''}admin key`, button('Sign out', null, signOut)));
}

function generalCard() {
  const { retentionDays } = more.settings;
  return card('General', 'settings',
    setting('power', 'Start on boot', 'startOnBoot', 'Brings the server and this page back after a restart of the phone or an app update.'),
    el('hr'),
    numberField('retention', 'Keep messages for so many days', 'retentionDays', { min: 0, max: 99999, hint: '0 keeps them forever.' }, (days) => {
      const change = () => patch({ retentionDays: days }, 'Saved.');
      if (days === 0 || (retentionDays !== 0 && days >= retentionDays)) return change();
      return new Promise((done) => ask(`Keep messages for ${many(days, 'day')}?`, 'At the next daily cleanup, older ones are deleted for good.', 'Save', async () => done(await change()), 'danger', () => done(false)));
    }),
    muted('The rest of the settings, such as HTTPS, the default SMS app and this page itself, is only on the phone.'));
}

function backupCard() {
  const { backup } = status;
  const { settings } = more;
  if (!backup.folder) {
    return card('Backup', 'save', el('p', {}, 'Nobody has chosen a folder for backups yet. On the phone, open Settings > Backup & restore.'));
  }
  return card('Backup', 'save',
    muted(`Goes into the folder "${backup.folderName || 'chosen on the phone'}" on the phone, unencrypted and with all secrets. To restore one, use the phone.`),
    backup.running ? working('Making a backup') : [
      backup.lastAt ? el('p', {}, `Last one ${ago(backup.lastAt)}: `, el('span', { class: 'mono' }, backup.lastFile)) : el('p', {}, 'None yet.'),
      backup.problem && wrong(backup.problem),
    ],
    el('div', { class: 'row' }, button('Back up now', null, () => send('POST', 'backup', undefined, 'The phone is making a backup.'), { disabled: backup.running })),
    el('hr'),
    setting('time', 'Back up by itself', 'backup'),
    settings.backup && choices('segments', 'How often to back up', OFTEN, settings.backupFrequency, (backupFrequency) => patch({ backupFrequency })),
    numberField('keep', 'Keep so many backups', 'backupKeep', { min: 1, max: 100, hint: 'Older ones are deleted.' }));
}

function updateCard() {
  const { update, version } = status;
  const hasNotes = typeof update.notesUrl === 'string' && update.notesUrl.startsWith('https://github.com/');
  return card(`LazyDroidSMS ${version}`, 'update',
    update.problem && wrong(update.problem),
    update.activity === 'checking' ? working('Looking for a new version')
      : update.available ? el('p', {}, `${update.available} is available. `, hasNotes && el('a', { href: update.notesUrl, target: '_blank', rel: 'noopener noreferrer' }, "What's new"))
        : update.checkedAt && muted(`This is the newest version. Last checked ${ago(update.checkedAt)}.`),
    el('div', { class: 'row' }, button('Check now', 'refresh', checkForUpdate, { focus: 'update-check', disabled: update.activity !== 'idle' })),
    el('hr'),
    setting('update', 'Update by itself', 'autoUpdate', 'Looks for new versions and installs them, except for major ones. Makes a backup first.'),
    more.settings.autoUpdate && [
      choices('segments', 'How often to look for updates', OFTEN, more.settings.updateFrequency, (updateFrequency) => patch({ updateFrequency })),
      setting('network', 'Only on Wi-Fi', 'updateWifiOnly'),
    ],
    !update.alone && muted('On this phone, somebody has to confirm each update.'));
}

function checkForUpdate() {
  asked = { at: Date.now(), before: status.update.checkedAt };
  send('POST', 'update/check');
}
