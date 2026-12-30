'use strict';
(function () {
  const $ = (id) => document.getElementById(id);
  const base = location.pathname.replace(/mails\/?$/, '');
  const cookie = (value, extra) => {
    document.cookie = 'id=' + value + '; path=' + base + '; SameSite=Strict' + (location.protocol === 'https:' ? '; Secure' : '') + extra;
  };
  let sid = '';
  let token = '';

  const say = (text) => { $('message').textContent = text; };

  async function dsm(fields) {
    const answer = await fetch('/webapi/entry.cgi', { method: 'POST', body: new URLSearchParams({ api: 'SYNO.API.Auth', version: '6', ...fields }) });
    return answer.json();
  }

  async function api(method, path, body) {
    const headers = {};
    if (token) headers['X-SYNO-TOKEN'] = token;
    if (body) headers['Content-Type'] = 'application/json';
    const answer = await fetch(base + 'api/v1/' + path, { method, headers, body: body ? JSON.stringify(body) : undefined });
    if (answer.status === 401) { showLogin(t('Please log in again.')); throw new Error(t('Please log in again.')); }
    const data = answer.status === 204 ? {} : await answer.json();
    if (!answer.ok) throw new Error(data.error ? tError(data.error) : t('It could not be done.'));
    return data;
  }

  // Every action says what went wrong in one place.
  const run = (action) => async (event) => {
    if (event) event.preventDefault();
    say('');
    try { await action(); } catch (e) { say(e.message); }
  };

  // Inside DSM's own window the administrator is already logged in to DSM, and that login is used.
  let inDSM = false;
  const dsmToken = () => {
    try { return window.parent !== window ? window.parent.SYNO.SDS.Session.SynoToken || '' : ''; } catch (e) { return ''; }
  };

  function showLogin(text) {
    inDSM = false;
    sid = token = '';
    cookie('', '; Max-Age=0');
    $('app').hidden = true;
    $('login').hidden = false;
    say(text || '');
  }

  const loginErrors = { 400: 'Wrong user name or password.', 401: 'This account is disabled.', 402: 'This account may not log in.', 403: 'Enter the verification code.', 404: 'Wrong verification code.', 407: 'This address is blocked.' };

  async function login() {
    const fields = { method: 'login', account: $('account').value, passwd: $('password').value, format: 'sid', enable_syno_token: 'yes' };
    if ($('code').value.trim()) fields.otp_code = $('code').value.trim();
    const answer = await dsm(fields);
    if (!answer.success) {
      const code = answer.error && answer.error.code;
      if (code === 403 || code === 404) $('coderow').hidden = false;
      throw new Error(t(loginErrors[code] || 'Login failed.'));
    }
    sid = answer.data.sid;
    token = answer.data.synotoken || '';
    cookie(sid, '');
    $('password').value = $('code').value = '';
    await load();
    $('login').hidden = true;
    $('app').hidden = false;
  }

  const kinds = { google: 'Google Play', apple: 'App Store', android: 'Android app', web: 'Browser', all: 'All in one' };
  const asked = new URLSearchParams(location.search).get('mail');
  let kind = Object.hasOwn(kinds, asked) ? asked : 'all';

  // What is written is saved by itself, one change after the other.
  const waiting = {};
  let timer = 0;
  let saving = Promise.resolve();
  function save() {
    clearTimeout(timer);
    saving = saving.then(run(async () => {
      const texts = { ...waiting };
      if (!Object.keys(texts).length) return;
      for (const key of Object.keys(texts)) delete waiting[key];
      try { await api('PUT', 'admin/invite/texts', { texts }); } catch (e) {
        for (const key of Object.keys(texts)) if (!(key in waiting)) waiting[key] = texts[key];
        throw e;
      }
      say(t('Saved.'));
    }));
    return saving;
  }
  function changed(key, text) {
    waiting[key] = text;
    clearTimeout(timer);
    timer = setTimeout(save, 600);
  }

  async function load() {
    const mail = await api('GET', 'admin/invite/mails/' + kind);
    $('kinds').replaceChildren(...Object.entries(kinds).map(([id, name]) => {
      const button = document.createElement('button');
      button.type = 'button';
      button.className = id === kind ? 'blue' : '';
      button.textContent = t(name);
      button.addEventListener('click', run(async () => { await save(); kind = id; await load(); }));
      return button;
    }));
    $('subject').value = mail.subject;
    $('mail').innerHTML = mail.html;
    for (const link of $('mail').querySelectorAll('a')) link.addEventListener('click', (event) => event.preventDefault());
    for (const text of $('mail').querySelectorAll('[data-text]')) {
      text.contentEditable = 'plaintext-only';
      text.addEventListener('input', () => changed(text.dataset.text, text.innerText));
      text.addEventListener('blur', save);
    }
  }

  $('subject').addEventListener('input', () => changed('subject', $('subject').value));
  $('subject').addEventListener('blur', save);
  $('original').addEventListener('click', run(async () => {
    if (!confirm(t('Bring back the original texts of this mail?'))) return;
    await save();
    const texts = { subject: null };
    for (const text of $('mail').querySelectorAll('[data-text]')) texts[text.dataset.text] = null;
    await api('PUT', 'admin/invite/texts', { texts });
    await load();
    say(t('Saved.'));
  }));

  // Opened from the window with the permissions, the page goes on with the login that is used there.
  const opened = () => {
    try { return window.opener.photoPackLogin(); } catch (e) { return null; }
  };

  async function start() {
    const from = opened();
    if (from) ({ sid, token } = from);
    else {
      token = dsmToken();
      if (!token) { showLogin(''); return; }
      // An earlier login made on this page would be sent in place of DSM's.
      cookie('', '; Max-Age=0');
    }
    try {
      await load();
      inDSM = true;
      $('login').hidden = true;
      $('app').hidden = false;
    } catch (e) { showLogin(''); }
  }

  $('login').addEventListener('submit', run(login));
  start();
})();
