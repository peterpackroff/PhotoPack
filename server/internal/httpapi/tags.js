'use strict';
(function () {
  const $ = (id) => document.getElementById(id);
  const base = location.pathname.replace(/tags\/?$/, '');
  const cookie = (value, extra) => {
    document.cookie = 'id=' + value + '; path=' + base + '; SameSite=Strict' + (location.protocol === 'https:' ? '; Secure' : '') + extra;
  };
  let sid = '';
  let token = '';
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

  const marked = new Set();
  let writing = false;
  let busy = false;

  const photoCount = (n) => t(n === 1 ? '{0} photo' : '{0} photos', n);

  function choose() {
    $('merge').textContent = t(marked.size > 1 ? 'Merge' : 'Rename');
    $('merge').disabled = !writing || busy || !marked.size || !$('name').value.trim();
    $('delete').disabled = !writing || busy || !marked.size;
  }

  async function load() {
    const state = await api('GET', 'admin/tags');
    writing = state.write_files;
    $('off').hidden = writing;
    $('notags').hidden = state.tags.length > 0;
    $('work').hidden = state.tags.length === 0;
    for (const name of [...marked]) if (!state.tags.some((t) => t.name === name)) marked.delete(name);

    $('tags').replaceChildren();
    for (const tag of state.tags) {
      const row = $('tags').insertRow();
      const label = document.createElement('label');
      const box = document.createElement('input');
      box.type = 'checkbox';
      box.checked = marked.has(tag.name);
      box.addEventListener('change', () => {
        if (box.checked) marked.add(tag.name); else marked.delete(tag.name);
        // The first marked tag is the name to begin from.
        if (box.checked && marked.size === 1) $('name').value = tag.name;
        if (!marked.size) $('name').value = '';
        choose();
      });
      label.append(box, ' ' + tag.name);
      // The whole line marks the tag, apart from its button.
      row.addEventListener('click', (e) => { if (!e.target.closest('label,button,a')) box.click(); });
      cell(row, label);
      cell(row, photoCount(tag.count));
      cell(row, button(t('Show'), () => showPhotos(tag.name)));
    }

    $('runs').replaceChildren();
    $('nolog').hidden = state.runs.length > 0;
    busy = false;
    for (const r of state.runs) {
      const row = $('runs').insertRow();
      cell(row, new Date(r.created_at).toLocaleString(LOCALE, { dateStyle: 'long', timeStyle: 'short' }));
      cell(row, r.user);
      cell(row, r.to ? r.from.join(', ') + ' → ' + r.to : t('Deleted: {0}', r.from.join(', ')));
      cell(row, t('{0}: {1} of {2} changed', t(r.state), r.changed, r.total) + (r.failed ? ', ' + t('{0} failed', r.failed) : ''));
      cell(row, button(t('Show'), () => showRun(r.id)));
      const working = r.state === 'running' || r.state === 'undoing';
      busy = busy || working;
      if (!working && r.state !== 'undone' && (r.changed > 0 || r.state === 'stopped')) {
        cell(row, button(t('Undo'), async () => {
          if (!confirm(t('Give the photos the tags they had before?'))) return;
          await api('POST', 'admin/tags/runs/' + r.id + '/undo', {});
          await load();
        }));
      }
    }
    choose();
    clearTimeout(timer);
    if (busy) timer = setTimeout(run(load), 2000);
  }

  async function change(to, question) {
    if (!confirm(question)) return;
    await api('POST', 'admin/tags/change', { from: [...marked], to });
    marked.clear();
    $('name').value = '';
    closePhotos();
    await load();
  }

  async function showRun(id) {
    const data = await api('GET', 'admin/tags/runs/' + id);
    $('items').replaceChildren();
    for (const item of data.items) {
      const row = $('items').insertRow();
      cell(row, item.name);
      cell(row, item.error ? tError(item.error) : t(item.state));
    }
    if (data.total > data.items.length) cell($('items').insertRow(), t('and {0} more', data.total - data.items.length));
  }

  // The photos of a tag. A picture is fetched with the login token, which an address of an image cannot carry.
  let shown = 0;
  let cursor = '';
  let tagShown = '';
  let addresses = [];

  function closePhotos() {
    shown += 1;
    for (const a of addresses) URL.revokeObjectURL(a);
    addresses = [];
    $('photos').replaceChildren();
    $('photosbox').hidden = true;
  }

  async function morePhotos() {
    const now = shown;
    const query = new URLSearchParams({ tag: tagShown, limit: '60' });
    if (cursor) query.set('cursor', cursor);
    const data = await api('GET', 'photos?' + query);
    if (now !== shown) return;
    cursor = data.next_cursor || '';
    $('more').hidden = !cursor;
    for (const photo of data.items) {
      const frame = document.createElement('div');
      frame.className = 'frame';
      frame.title = photo.name;
      frame.textContent = photo.name;
      $('photos').append(frame);
      const answer = await fetch(base + 'api/v1/photos/' + encodeURIComponent(photo.id) + '/thumbnail?size=medium&fit=square', { headers: token ? { 'X-SYNO-TOKEN': token } : {} });
      if (now !== shown) return;
      if (!answer.ok) continue;
      const picture = document.createElement('img');
      picture.alt = photo.name;
      picture.src = URL.createObjectURL(await answer.blob());
      addresses.push(picture.src);
      frame.replaceChildren(picture);
    }
  }

  async function showPhotos(tag) {
    closePhotos();
    tagShown = tag;
    cursor = '';
    $('photostitle').textContent = tag;
    $('photosbox').hidden = false;
    $('photosbox').scrollIntoView();
    await morePhotos();
  }

  $('name').addEventListener('input', choose);
  $('login').addEventListener('submit', run(login));
  $('logout').addEventListener('click', run(logout));
  $('close').addEventListener('click', run(async () => closePhotos()));
  $('more').addEventListener('click', run(morePhotos));
  $('merge').addEventListener('click', run(async () => {
    const to = $('name').value.trim();
    const from = [...marked];
    await change(to, from.length > 1 ? t('Merge {0} into {1}?', from.join(', '), to) : t('Rename {0} to {1}?', from[0], to));
  }));
  $('delete').addEventListener('click', run(() => change('', t('Delete {0} from all photos? The photos stay.', [...marked].join(', ')))));
})();
