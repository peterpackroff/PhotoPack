'use strict';
(function () {
  const $ = (id) => document.getElementById(id);
  const base = location.pathname.replace(/permissions\/?$/, '');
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

  function showLogin(text) {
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

  async function logout() {
    const old = sid;
    showLogin('');
    await dsm({ method: 'logout', _sid: old });
  }

  const rights = ['create_places', 'edit_shared', 'create_tags', 'manage_tags'];

  async function load() {
    const list = await api('GET', 'admin/permissions');
    const body = $('users');
    body.textContent = '';
    for (const user of list) {
      const row = body.insertRow();
      row.insertCell().textContent = user.name;
      const boxes = rights.map((right) => {
        const box = document.createElement('input');
        box.type = 'checkbox';
        box.checked = user[right];
        box.setAttribute('aria-label', user.name + ': ' + t({ create_places: 'Create new places', edit_shared: 'Edit shared photos', create_tags: 'Create new tags', manage_tags: 'Manage tags' }[right]));
        row.insertCell().append(box);
        return box;
      });
      boxes.forEach((box) => box.addEventListener('change', run(async () => {
        const change = { id: user.id };
        rights.forEach((right, i) => { change[right] = boxes[i].checked; });
        await api('PUT', 'admin/permissions', change);
        say(t('Saved.'));
      })));
    }
  }

  $('login').addEventListener('submit', run(login));
  $('logout').addEventListener('click', run(logout));
})();
