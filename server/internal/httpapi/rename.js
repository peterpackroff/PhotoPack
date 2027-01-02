'use strict';
(function () {
  const $ = (id) => document.getElementById(id);
  const base = location.pathname.replace(/rename\/?$/, '');
  const cookie = (value, extra) => {
    document.cookie = 'id=' + value + '; path=' + base + '; SameSite=Strict' + (location.protocol === 'https:' ? '; Secure' : '') + extra;
  };
  let sid = '';
  let token = '';
  let state = null;
  let timer = 0;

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
    clearTimeout(timer);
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

  function cell(row, content) {
    const td = row.insertCell();
    if (typeof content === 'string') td.textContent = content; else td.append(content);
    return td;
  }

  function button(label, action) {
    const b = document.createElement('button');
    b.type = 'button';
    b.className = 'quiet';
    b.textContent = label;
    b.addEventListener('click', run(action));
    return b;
  }

  const folderName = (id) => (state.folders.find((f) => f.id === id) || { name: '' }).name;
  const names = (id) => $(id).value.split(',').map((n) => n.trim()).filter(Boolean);

  async function load() {
    state = await api('GET', 'rename');
    $('none').hidden = state.folders.length > 0;
    $('work').hidden = state.folders.length === 0;
    const chosen = $('folder').value;
    $('folder').replaceChildren(...state.folders.map((f) => new Option(f.name, f.id)));
    if (state.folders.some((f) => f.id === chosen)) $('folder').value = chosen;
    if (!$('template').value) $('template').value = state.template;

    $('rules').replaceChildren();
    $('norules').hidden = state.rules.length > 0;
    for (const rule of state.rules) {
      const row = $('rules').insertRow();
      cell(row, folderName(rule.folder_id));
      cell(row, rule.options.template);
      cell(row, button(t('Stop'), async () => {
        await api('DELETE', 'rename/rules/' + rule.folder_id);
        await load();
      }));
    }

    $('runs').replaceChildren();
    $('nolog').hidden = state.runs.length > 0;
    let working = false;
    for (const r of state.runs) {
      const row = $('runs').insertRow();
      cell(row, new Date(r.created_at).toLocaleString(LOCALE, { dateStyle: 'long', timeStyle: 'short' }));
      cell(row, folderName(r.folder_id) + ', ' + r.user);
      cell(row, t('{0}: {1} of {2} renamed', t(r.state), r.renamed, r.total) + (r.failed ? ', ' + t('{0} failed', r.failed) : '') + (r.note ? '. ' + tError(r.note) : ''));
      cell(row, button(t('Show'), () => show(r.id)));
      const busy = r.state === 'running' || r.state === 'undoing';
      working = working || busy;
      if (!busy && r.state !== 'undone' && r.renamed > 0) {
        cell(row, button(t('Undo'), async () => {
          if (!confirm(t('Give the files their old names back? Automatic renaming of new files in this folder is stopped too.'))) return;
          await api('POST', 'rename/runs/' + r.id + '/undo', {});
          await load();
        }));
      }
    }

    $('permissions').hidden = !state.admin;
    if (state.admin && !$('users').value && !$('groups').value) {
      $('users').value = state.grant.users.join(', ');
      $('groups').value = state.grant.groups.join(', ');
    }
    clearTimeout(timer);
    if (working) timer = setTimeout(run(load), 2000);
  }

  async function show(id) {
    const data = await api('GET', 'rename/runs/' + id);
    $('items').replaceChildren();
    for (const item of data.items) {
      const row = $('items').insertRow();
      cell(row, item.Old);
      cell(row, item.New);
      cell(row, item.Error ? tError(item.Error) : t(item.State));
    }
    if (data.total > data.items.length) cell($('items').insertRow(), t('and {0} more', data.total - data.items.length));
  }

  const request = () => ({
    folder_id: $('folder').value,
    options: {
      template: $('template').value,
      screenshot_prefix: $('shots').checked,
      find: $('find').value,
      replace: $('replace').value,
      regex: $('regex').checked,
      start: Number($('start').value) || 0,
      digits: Number($('digits').value) || 0,
      subfolder: $('subfolder').value.trim().replace(/^\/+|\/+$/g, ''),
    },
  });

  let previewed = null;

  async function preview() {
    const wanted = request();
    say(t('Making the preview…'));
    const data = await api('POST', 'rename/preview', wanted);
    say('');
    previewed = { wanted, total: data.total };
    $('summary').textContent = t('{0} files get a new name. {1} keep theirs. {2} are left out.', data.total, data.unchanged, data.skipped_total);
    $('changes').replaceChildren();
    for (const c of data.changes) {
      const row = $('changes').insertRow();
      cell(row, c.old);
      cell(row, c.new);
    }
    for (const s of data.skipped) {
      const row = $('changes').insertRow();
      cell(row, s.name);
      cell(row, t('Left out: {0}', tError(s.why)));
    }
    $('previewbox').hidden = false;
    choose();
  }

  const scope = () => (document.querySelector('input[name=scope]:checked') || {}).value;
  function choose() { $('apply').disabled = !previewed || !scope(); }

  // A change of anything makes the preview old.
  function stale() {
    previewed = null;
    $('previewbox').hidden = true;
    for (const r of document.querySelectorAll('input[name=scope]')) r.checked = false;
    choose();
  }

  async function apply() {
    const chosen = scope();
    const question = chosen === 'all'
      ? t('Rename {0} files now, and new files from now on?', previewed.total)
      : t('Rename new files in this folder from now on? The files there now keep their names.');
    if (!confirm(question)) return;
    await api('POST', 'rename/apply', { ...previewed.wanted, scope: chosen });
    stale();
    await load();
  }

  for (const [label, field] of [['File name', '{name}'], ['Date', '{date}'], ['Time', '{time}'], ['Year', '{year}'], ['Month', '{month}'], ['Day', '{day}'], ['Hour', '{hour}'], ['Minute', '{minute}'], ['Second', '{second}'], ['Folder name', '{folder}'], ['Number', '{number}']]) {
    $('fields').append(button(t(label), async () => {
      const box = $('template');
      box.setRangeText(field, box.selectionStart, box.selectionEnd, 'end');
      box.focus();
      stale();
    }));
  }

  for (const id of ['folder', 'subfolder', 'template', 'find', 'replace', 'regex', 'start', 'digits', 'shots']) $(id).addEventListener('input', stale);
  for (const r of document.querySelectorAll('input[name=scope]')) r.addEventListener('change', choose);
  $('login').addEventListener('submit', run(login));
  $('logout').addEventListener('click', run(logout));
  $('preview').addEventListener('click', run(preview));
  $('apply').addEventListener('click', run(apply));
  $('save').addEventListener('click', run(async () => {
    await api('PUT', 'admin/rename', { users: names('users'), groups: names('groups') });
    say(t('Permissions saved.'));
  }));
})();

// Every dropdown opens our own list: narrower than the field, its sides where the straight line of the field begins, and a
// blue line round the chosen one. The select stays as the field, so its value and events work as before.
(() => {
  let list = null, owner = null;
  const close = () => { if (list) list.remove(); list = owner = null; };
  const open = (select) => {
    const same = owner === select;
    close();
    if (same || select.disabled) return;
    const box = select.getBoundingClientRect();
    owner = select;
    list = document.createElement('div');
    list.className = 'ddl';
    list.setAttribute('role', 'listbox');
    for (const option of select.options) {
      const line = document.createElement('button');
      line.type = 'button';
      line.setAttribute('role', 'option');
      line.setAttribute('aria-selected', String(option.selected));
      line.textContent = option.textContent;
      line.disabled = option.disabled;
      line.onclick = () => {
        close();
        if (select.value !== option.value) {
          select.value = option.value;
          select.dispatchEvent(new Event('input', { bubbles: true }));
          select.dispatchEvent(new Event('change', { bubbles: true }));
        }
        select.focus();
      };
      list.append(line);
    }
    list.style.left = box.left + 22 + 'px';
    list.style.minWidth = Math.max(box.width - 44, 0) + 'px';
    (select.closest('dialog') || document.body).append(list);
    const room = window.innerHeight - box.bottom - 12;
    list.style.maxHeight = Math.max(room, 180) + 'px';
    list.style.top = (room < 180 ? Math.max(box.top - list.offsetHeight - 4, 8) : box.bottom + 4) + 'px';
    const chosen = list.querySelector('[aria-selected=true]');
    if (chosen) chosen.focus();
  };
  const hit = (e) => e.target.closest && e.target.closest('select');
  const press = (e) => { const select = hit(e); if (select) { e.preventDefault(); open(select); } else if (list && !list.contains(e.target)) close(); };
  document.addEventListener('mousedown', press);
  // A touch screen opens its own wheel unless the touch itself is taken.
  let moved = false;
  document.addEventListener('touchstart', () => { moved = false; }, { passive: true });
  document.addEventListener('touchmove', () => { moved = true; }, { passive: true });
  document.addEventListener('touchend', (e) => { if (!moved) press(e); }, { passive: false });
  document.addEventListener('keydown', (e) => {
    if (e.key === 'Escape' && list) { e.stopPropagation(); close(); return; }
    const select = hit(e);
    if (select && ['Enter', ' ', 'ArrowDown', 'ArrowUp'].includes(e.key)) { e.preventDefault(); open(select); }
  }, true);
  window.addEventListener('resize', close);
  document.addEventListener('scroll', (e) => { if (list && e.target !== list) close(); }, true);
})();
