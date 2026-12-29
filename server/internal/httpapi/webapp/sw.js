'use strict';
// Shows the messages about new photos, and opens the folder of one that is tapped.
self.addEventListener('push', (event) => {
  const m = event.data ? event.data.json() : {};
  event.waitUntil(self.registration.showNotification(m.title || 'PhotoPack', { body: m.body || '', icon: 'logo.png', data: m }));
});
self.addEventListener('notificationclick', (event) => {
  event.notification.close();
  const m = event.notification.data || {};
  const url = new URL('../web', self.registration.scope.replace(/\/$/, '') + '/');
  url.hash = new URLSearchParams({ folder: m.folder_id || '', path: m.path || '' }).toString();
  event.waitUntil(self.clients.openWindow(url.href));
});
