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

  const make = (tag, props) => Object.assign(document.createElement(tag), { ...(tag === 'button' ? { type: 'button' } : {}), ...props });

  function tick(row, label, on, change) {
    const box = make('input', { type: 'checkbox', checked: on, disabled: !change });
    box.setAttribute('aria-label', row.cells[0].textContent + ': ' + t(label));
    // A box that could not be saved goes back.
    if (change) box.addEventListener('change', run(async () => {
      try { await change(box.checked); } catch (e) { box.checked = !box.checked; throw e; }
      say(t('Saved.'));
    }));
    const cell = row.insertCell();
    cell.append(box);
    // The whole cell is the switch.
    cell.addEventListener('click', (e) => { if (e.target === cell) box.click(); });
    return box;
  }

  // DSM's own API, as the administrator who is logged in here.
  async function core(fields) {
    const headers = token ? { 'X-SYNO-TOKEN': token } : {};
    const answer = await fetch('/webapi/entry.cgi', { method: 'POST', headers, body: new URLSearchParams({ version: '1', ...fields, ...(sid ? { _sid: sid } : {}) }) });
    return answer.json();
  }

  // The groups that DSM itself makes are no teams.
  const builtIn = ['administrators', 'users', 'http'];

  const quoted = JSON.stringify;

  // What DSM itself lets a group, a user or PhotoPack do in a shared folder.
  const shareRight = (share, type, who, read, write) => core({ api: 'SYNO.Core.Share.Permission', method: 'set', name: quoted(share), user_group_type: quoted(type),
    permissions: quoted([].concat(who).map((name) => ({ name, is_readonly: read && !write, is_writable: write, is_deny: false }))) });

  // Makes the shared folder of a group: hidden in My Network Places, for the group and for PhotoPack. When DSM does not
  // allow it, the folder may have been made by hand; attaching it then works all the same.
  async function makeShare(name, write) {
    const made = await core({ api: 'SYNO.Core.Share', method: 'create', name: quoted(name),
      shareinfo: quoted({ name, vol_path: '/volume1', desc: '', hidden: true, enable_recycle_bin: true, recycle_bin_admin_only: false }) });
    if (!made.success) return;
    await shareRight(name, 'local_group', name, true, write);
    await shareRight(name, 'system', 'PhotoPack', true, true);
  }

  const fields = ['can_read', 'can_upload', 'can_edit', 'can_mkdir', 'can_link'];
  const labels = ['Read', 'Upload', 'Rename and tag', 'Create folders', 'Share links'];
  const only = (from) => Object.fromEntries(fields.map((f) => [f, !!from[f]]));
  const same = (a, b) => a.toLowerCase() === b.toLowerCase();
  const shut = new Set(); // the groups that are folded together
  let groups = []; // of DSM: the name and the members of each
  let servers = []; // the administrators of the server

  async function readGroups() {
    const answer = await core({ api: 'SYNO.Core.Group', method: 'list' });
    if (!answer.success) throw new Error(t('It could not be done.'));
    const members = async (name) => {
      const list = await core({ api: 'SYNO.Core.Group.Member', method: 'list', group: quoted(name), ingroup: 'true' });
      return list.success ? list.data.users.map((u) => u.name) : [];
    };
    servers = await members('administrators');
    groups = await Promise.all(answer.data.groups.filter((g) => !builtIn.includes(g.name)).map(async (g) => ({ name: g.name, members: await members(g.name) })));
  }

  // DSM keeps the last word on who may write, so what is chosen here is set there too: the group, and by name those who
  // may add photos when the group may not.
  async function writers(album, group, change) {
    const share = album.path.split('/').pop();
    const ok = (answer) => { if (!answer.success) throw new Error(t('It could not be done.')); };
    if (change.user) { ok(await shareRight(share, 'local_user', change.user, false, change.on)); return; }
    ok(await shareRight(share, 'local_group', album.group, true, change.on));
    if (change.on) return;
    for (const name of group.members) {
      const rule = album.rules.find((r) => same(r.user, name));
      ok(await shareRight(share, 'local_user', name, false, servers.some((s) => same(s, name)) || !!rule && rule.admin));
    }
  }

  async function loadGroups() {
    const [albums, rules] = await Promise.all([api('GET', 'admin/team'), api('GET', 'admin/rules')]);
    const body = $('groups');
    body.textContent = '';
    for (const [key, name] of [['own', 'Own folders'], ['invited', 'Invited by users']]) {
      const row = body.insertRow();
      row.className = 'own';
      row.insertCell().textContent = t(name);
      row.insertCell();
      fields.forEach((field, i) => tick(row, labels[i], rules[key][field], async (on) => {
        await api('PUT', 'admin/rules', { [key]: { ...rules[key], [field]: on } });
        rules[key][field] = on;
        if (key === 'invited') await loadGroups();
      }));
      row.insertCell();
    }
    const all = groups.concat(albums.filter((a) => !groups.some((g) => same(g.name, a.group))).map((a) => ({ name: a.group, members: [] })));
    for (const group of all.sort((a, b) => a.name.localeCompare(b.name))) groupRows(body, group, albums.find((a) => same(a.group, group.name)));
  }

  function groupRows(body, group, album) {
    const row = body.insertRow();
    const arrow = make('button', { className: 'ar' + (shut.has(group.name) ? ' shut' : '') });
    arrow.setAttribute('aria-label', group.name);
    row.insertCell().append(arrow, group.name);
    const folder = row.insertCell();
    // Before there is an album the boxes say what it is made with.
    const chosen = album ? only(album) : only({ can_read: true });
    fields.forEach((field, i) => tick(row, labels[i], chosen[field], async (on) => {
      if (album) {
        if (field === 'can_upload') await writers(album, group, { on });
        await api('PUT', 'admin/team', { group: group.name, path: album.path, ...chosen, [field]: on });
        await loadGroups();
      } else chosen[field] = on;
    }));
    row.insertCell();
    if (album) folder.textContent = album.path;
    else {
      const button = make('button', { textContent: t('Create shared album') });
      button.addEventListener('click', run(async () => {
        button.disabled = true;
        try {
          await makeShare(group.name, chosen.can_upload);
          await api('PUT', 'admin/team', { group: group.name, path: '/volume1/' + group.name, ...chosen });
        } catch (e) {
          button.disabled = false;
          throw new Error(t('The shared folder could not be made here. Make it in Control Panel, hidden in My Network Places, give the group and PhotoPack read and write access, and press the button again.'));
        }
        await loadGroups();
        say(t('Saved.'));
      }));
      folder.append(button);
    }
    const people = group.members.map((name) => ({ name })).concat(album ? album.guests.map((g) => ({ name: g.user, guest: g })) : []);
    const rows = people.map(({ name, guest }) => {
      const line = body.insertRow();
      line.className = 'm';
      line.hidden = shut.has(group.name);
      line.insertCell().textContent = name;
      line.insertCell().textContent = guest ? t('Invited by {0}', guest.by) : '';
      const server = !guest && servers.some((s) => same(s, name));
      const rule = guest || album && album.rules.find((r) => same(r.user, name)) || album || chosen;
      const now = server ? { ...only(Object.fromEntries(fields.map((f) => [f, true]))), admin: true } : { ...only(rule), admin: !!rule.admin };
      const save = async (change) => {
        const next = { ...now, ...change };
        if (next.admin) for (const f of fields) next[f] = true;
        if (!guest && next.can_upload !== now.can_upload) await writers(album, group, { user: name, on: next.can_upload });
        await api('PUT', 'admin/team/rule', { group: group.name, user: name, guest: !!guest, ...next });
        await loadGroups();
      };
      // An administrator of the album may do everything, so taking one thing away ends that.
      fields.forEach((field, i) => tick(line, labels[i], now[field], server || !album ? null : (on) => save({ [field]: on, admin: now.admin && on })));
      if (guest) line.insertCell();
      else tick(line, 'Administrator', now.admin, server || !album ? null : (on) => save({ admin: on }));
      return line;
    });
    arrow.addEventListener('click', () => {
      const closed = arrow.classList.toggle('shut');
      if (closed) shut.add(group.name); else shut.delete(group.name);
      for (const line of rows) line.hidden = closed;
    });
  }

  const rights = { use_app: 'Use PhotoPack', create_places: 'Create new places', edit_shared: 'Edit shared photos', create_tags: 'Create new tags', manage_tags: 'Manage tags', name_people: 'Name people' };

  async function loadPermissions() {
    const [list] = await Promise.all([api('GET', 'admin/permissions'), readGroups()]);
    await loadGroups();
    const body = $('users');
    body.textContent = '';
    for (const user of list) {
      const row = body.insertRow();
      row.insertCell().textContent = user.name;
      const server = servers.some((s) => same(s, user.id));
      for (const [right, label] of Object.entries(rights)) {
        tick(row, label, server || user[right], server ? null : (on) => api('PUT', 'admin/permissions', { id: user.id, [right]: on }));
      }
      // Only the user turns this on; here it can be turned off for one who has lost the only trusted device.
      tick(row, 'Trusted devices only', user.trusted_only, user.trusted_only ? (on) => api('PUT', 'admin/permissions', { id: user.id, trusted_only: on }) : null);
    }
  }

  // The mail server: each field is saved when it is left.
  const mailFields = { host: 'host', port: 'port', security: 'security', user: 'mailuser', password: 'mailpassword', sender: 'sender' };
  let saving = Promise.resolve();

  function showMail(setup) {
    for (const [field, id] of Object.entries(mailFields)) if (field !== 'password') $(id).value = setup[field] || '';
    $('mailpassword').value = '';
    $('mailpassword').placeholder = setup.has_password ? '••••••••' : '';
  }
  const loadMail = async () => showMail(await api('GET', 'admin/mail'));
  for (const [field, id] of Object.entries(mailFields)) {
    $(id).addEventListener('change', () => {
      const value = field === 'port' ? Number($(id).value) || 0 : $(id).value;
      if (field === 'password' && !value) return;
      saving = saving.then(run(async () => {
        const setup = await api('PUT', 'admin/mail', { [field]: value });
        if (field === 'password') { $(id).value = ''; $(id).placeholder = setup.has_password ? '••••••••' : ''; }
        say(t('Saved.'));
      }));
    });
  }
  $('trymail').addEventListener('click', run(async () => {
    $('trymail').disabled = true;
    try {
      await saving;
      const answer = await api('POST', 'admin/mail/test', {});
      say(answer.ok ? t('Test mail sent to {0}', answer.to) : t('The test mail could not be sent: {0}', answer.error));
    } finally { $('trymail').disabled = false; }
  }));

  const mails = { google: 'Google Play', apple: 'App Store', android: 'Android from server', web: 'Browser', all: 'All in one' };

  // The mail opens in a tab of its own, which uses the login of this page.
  window.photoPackLogin = () => ({ sid, token });

  function inviteCell(cell, user, kind, ready, sent) {
    const send = (button) => run(async () => {
      button.disabled = true;
      try {
        await api('POST', 'admin/invite', { id: user.id, mail: kind });
        inviteCell(cell, user, kind, ready, true);
      } finally { button.disabled = false; }
    });
    const button = make('button', sent ? { className: 'again', title: t('Invite again') } : { className: 'blue', textContent: t('Invite') });
    if (sent) button.setAttribute('aria-label', t('Invite again'));
    button.disabled = !ready;
    button.addEventListener('click', send(button));
    if (!sent) { cell.replaceChildren(button); return; }
    const box = make('div', { className: 'sent' });
    box.append(t('Sent'), button);
    cell.replaceChildren(box);
  }

  async function loadTest() {
    const [list, invitations] = await Promise.all([api('GET', 'admin/permissions'), api('GET', 'admin/invite')]);
    $('invite').checked = invitations.on;
    const body = $('testers');
    body.textContent = '';
    const design = body.insertRow();
    design.insertCell().textContent = t('Design');
    design.insertCell();
    for (const [kind, name] of Object.entries(mails)) {
      const see = make('button', { className: 'see', textContent: t('See mail') });
      see.setAttribute('aria-label', t('See mail') + ': ' + t(name));
      see.addEventListener('click', () => window.open(base + 'mails?mail=' + kind, '_blank'));
      design.insertCell().append(see);
    }
    for (const user of invitations.users) {
      const may = list.find((p) => p.id === user.id);
      const row = body.insertRow();
      row.insertCell().textContent = user.name;
      row.insertCell().textContent = user.email;
      const ready = !!user.email && user.allowed && (!may || may.use_app || servers.some((s) => same(s, user.id)));
      for (const kind of Object.keys(mails)) inviteCell(row.insertCell(), user, kind, ready && invitations.mails.includes(kind), !!user.sent[kind]);
    }
  }

  $('invite').addEventListener('change', run(async () => {
    await api('PUT', 'admin/invite', { on: $('invite').checked });
    say(t('Saved.'));
  }));

  // The log: the newest lines, and more when the end is reached.
  let oldest = 0;
  let more = false;
  let reading = null;
  const two = (n) => String(n).padStart(2, '0');

  async function readLog(fresh) {
    const answer = await api('GET', 'admin/activity' + (fresh ? '' : '?before=' + oldest));
    if (fresh) $('lines').textContent = '';
    for (const line of answer.items) {
      const row = $('lines').insertRow();
      const at = new Date(line.at);
      row.insertCell().textContent = at.getFullYear() + '-' + two(at.getMonth() + 1) + '-' + two(at.getDate()) + ' ' + two(at.getHours()) + ':' + two(at.getMinutes());
      row.insertCell().textContent = line.user;
      const texts = t(line.event).split('|');
      row.insertCell().textContent = texts[line.count > 1 && texts.length > 1 ? 1 : 0].replace(/\{(\w)\}/g, (all, what) => what === 'n' ? line.count : line.args[what] || '');
      const cell = row.insertCell();
      if (line.undo) {
        const undo = make('button', { textContent: t('Undo') });
        undo.addEventListener('click', run(async () => {
          undo.disabled = true;
          try { await api('POST', line.undo, {}); } catch (e) { undo.disabled = false; throw e; }
          await readLog(true);
        }));
        cell.append(undo);
      }
      oldest = line.id;
    }
    more = answer.more;
  }
  new IntersectionObserver((seen) => {
    if (!seen[0].isIntersecting || !more || reading) return;
    reading = run(() => readLog(false))().finally(() => { reading = null; });
  }).observe($('end'));

  const tabs = { permissions: loadPermissions, mail: loadMail, test: loadTest, log: () => readLog(true) };

  async function open(tab) {
    for (const button of document.querySelectorAll('.tabs button')) button.classList.toggle('on', button.dataset.tab === tab);
    for (const name of Object.keys(tabs)) $(name).hidden = name !== tab;
    await tabs[tab]();
  }
  for (const button of document.querySelectorAll('.tabs button')) button.addEventListener('click', run(() => open(button.dataset.tab)));
  const load = () => open('permissions');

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
