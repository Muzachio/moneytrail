// Shows the app's notifications (ADR-0022). The service worker the build writes, sw.js, loads this
// file (vite.config.ts), so it works with the app closed too. Browsers run it as it is here: plain
// JavaScript, which no build step touches.

// The message is what the backend's PushMessage has; the two change together.
self.addEventListener('push', (event) => {
  const message = event.data.json()
  event.waitUntil(
    self.registration.showNotification(message.title, {
      body: message.body,
      lang: message.language,
      icon: '/pwa-192x192.png',
      // One with the tag of another still on the screen takes its place, so one sent twice shows once.
      tag: message.tag,
      data: { path: message.path },
    }),
  )
})

self.addEventListener('notificationclick', (event) => {
  event.notification.close()
  event.waitUntil(openApp(event.notification.data.path))
})

async function openApp(path) {
  // Also a window that opened before this service worker took over, which it does not control yet.
  const windows = await self.clients.matchAll({
    type: 'window',
    includeUncontrolled: true,
  })
  if (windows.length === 0) {
    return self.clients.openWindow(path)
  }
  // As it is, without loading the page: that would wipe a transaction half typed.
  return windows[0].focus()
}
