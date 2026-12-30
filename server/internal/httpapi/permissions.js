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

  // Inside DSM's own window the administrator is already logged in to DSM, and that login is used.
  let inDSM = false;
  const dsmToken = () => {
    try { return window.parent !== window ? window.parent.SYNO.SDS.Session.SynoToken || '' : ''; } catch (e) { return ''; }
  };

  function showLogin(text) {
    inDSM = false;
    $('logout').hidden = false;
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

  // DSM's own API, as the administrator who is logged in here.
  async function core(fields) {
    const headers = token ? { 'X-SYNO-TOKEN': token } : {};
    const answer = await fetch('/webapi/entry.cgi', { method: 'POST', headers, body: new URLSearchParams({ version: '1', ...fields, ...(sid ? { _sid: sid } : {}) }) });
    return answer.json();
  }

  // The groups that DSM itself makes are no teams.
  const builtIn = ['administrators', 'users', 'http'];

  // Makes the shared folder of a group: hidden in My Network Places, for the group and for PhotoPack. When DSM does not
  // allow it, the folder may have been made by hand; attaching it then works all the same.
  async function makeShare(name) {
    const made = await core({ api: 'SYNO.Core.Share', method: 'create', name: JSON.stringify(name),
      shareinfo: JSON.stringify({ name, vol_path: '/volume1', desc: '', hidden: true, enable_recycle_bin: true, recycle_bin_admin_only: false }) });
    if (!made.success) return;
    const rights = (type, who) => core({ api: 'SYNO.Core.Share.Permission', method: 'set', name: JSON.stringify(name), user_group_type: JSON.stringify(type),
      permissions: JSON.stringify([{ name: who, is_readonly: false, is_writable: true, is_deny: false }]) });
    await rights('local_group', name);
    await rights('system', 'PhotoPack');
  }

  async function loadGroups() {
    const [answer, albums] = await Promise.all([core({ api: 'SYNO.Core.Group', method: 'list' }), api('GET', 'admin/team')]);
    const names = new Set(albums.map((a) => a.group));
    if (answer.success) for (const g of answer.data.groups) if (!builtIn.includes(g.name)) names.add(g.name);
    const body = $('groups');
    body.textContent = '';
    for (const group of [...names].sort((a, b) => a.localeCompare(b))) {
      const album = albums.find((a) => a.group.toLowerCase() === group.toLowerCase());
      const row = body.insertRow();
      row.insertCell().textContent = group;
      const folder = row.insertCell();
      const box = (label, on) => {
        const input = document.createElement('input');
        input.type = 'checkbox';
        input.checked = on;
        input.disabled = !album;
        input.setAttribute('aria-label', group + ': ' + t(label));
        row.insertCell().append(input);
        return input;
      };
      const edit = box('Rename and tag', !!album && album.can_edit);
      const mkdir = box('Create folders', !!album && album.can_mkdir);
      const save = async () => {
        await api('PUT', 'admin/team', { group, path: '/volume1/' + group, can_edit: edit.checked, can_mkdir: mkdir.checked });
        say(t('Saved.'));
      };
      edit.addEventListener('change', run(save));
      mkdir.addEventListener('change', run(save));
      if (album) { folder.textContent = album.path; continue; }
      const button = document.createElement('button');
      button.type = 'button';
            button.textContent = t('Create shared album');
      button.addEventListener('click', run(async () => {
        await makeShare(group);
        try { await save(); } catch (e) { throw new Error(t('The shared folder could not be made here. Make it in Control Panel, hidden in My Network Places, give the group and PhotoPack read and write access, and press the button again.')); }
        await loadGroups();
      }));
      folder.append(button);
    }
  }

  function inviteButton(account) {
    const button = document.createElement('button');
    button.type = 'button';
    const show = (invited) => {
      button.className = invited ? '' : 'blue';
      button.textContent = t(invited ? 'Invited' : 'Invite');
    };
    show(account.invited);
    button.disabled = !account.email;
    button.addEventListener('click', run(async () => {
      button.disabled = true;
      try {
        await api('POST', 'admin/invite', { id: account.id });
        show(true);
      } finally { button.disabled = false; }
    }));
    return button;
  }

  async function load() {
    const [list, invitations] = await Promise.all([api('GET', 'admin/permissions'), api('GET', 'admin/invite')]);
    await loadGroups();
    $('invite').checked = invitations.on;
    const body = $('users');
    body.textContent = '';
    for (const user of list) {
      const account = invitations.users.find((a) => a.id === user.id);
      const row = body.insertRow();
      row.insertCell().textContent = user.name;
      row.insertCell().textContent = account ? account.email : '';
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
      const test = row.insertCell();
      test.className = 'testapp';
      if (account) test.append(inviteButton(account));
    }
  }

  $('invite').addEventListener('change', run(async () => {
    await api('PUT', 'admin/invite', { on: $('invite').checked });
    say(t('Saved.'));
  }));

  async function start() {
    token = dsmToken();
    if (!token) { showLogin(''); return; }
    // An earlier login made on this page would be sent in place of DSM's.
    cookie('', '; Max-Age=0');
    try {
      await load();
      inDSM = true;
      $('logout').hidden = true;
      $('login').hidden = true;
      $('app').hidden = false;
    } catch (e) { showLogin(''); }
  }

  $('login').addEventListener('submit', run(login));
  $('logout').addEventListener('click', run(logout));
  start();
})();
