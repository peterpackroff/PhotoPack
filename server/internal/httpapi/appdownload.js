'use strict';
(function () {
  const $ = (id) => document.getElementById(id);
  const base = location.pathname.replace(/app\/?$/, '');
  const key = new URLSearchParams(location.search).get('key') || '';
  let token = '';

  const say = (text) => { $('message').textContent = text; };
  const run = (action) => async (event) => {
    event.preventDefault();
    say('');
    try { await action(); } catch (e) { say(e.message); }
  };
  const loginErrors = { 400: 'Wrong user name or password.', 401: 'This account is disabled.', 402: 'This account may not log in.', 403: 'Enter the verification code.', 404: 'Wrong verification code.', 407: 'This address is blocked.' };

  $('login').addEventListener('submit', run(async () => {
    const fields = { api: 'SYNO.API.Auth', version: '6', method: 'login', account: $('account').value, passwd: $('password').value, format: 'sid', enable_syno_token: 'yes' };
    if ($('code').value.trim()) fields.otp_code = $('code').value.trim();
    const answer = await (await fetch('/webapi/entry.cgi', { method: 'POST', body: new URLSearchParams(fields) })).json();
    if (!answer.success) {
      const code = answer.error && answer.error.code;
      if (code === 403 || code === 404) $('coderow').hidden = false;
      throw new Error(t(loginErrors[code] || 'Login failed.'));
    }
    token = answer.data.synotoken || '';
    document.cookie = 'id=' + answer.data.sid + '; path=' + base + '; SameSite=Strict' + (location.protocol === 'https:' ? '; Secure' : '');
    $('password').value = $('code').value = '';
    $('login').hidden = true;
    $('app').hidden = false;
  }));

  $('download').addEventListener('click', run(async () => {
    const button = $('download');
    button.disabled = true;
    try {
      const answer = await fetch(base + 'api/v1/app/android?key=' + encodeURIComponent(key), { headers: token ? { 'X-SYNO-TOKEN': token } : {} });
      if (!answer.ok) {
        const data = await answer.json().catch(() => ({}));
        throw new Error(data.error ? tError(data.error) : t('It could not be done.'));
      }
      const link = document.createElement('a');
      link.href = URL.createObjectURL(await answer.blob());
      link.download = 'PhotoPack.apk';
      link.click();
    } finally { button.disabled = false; }
  }));
})();
