// 홈 화면 설치용 서비스 워커
// - 앱 파일을 저장해 두고, 인터넷이 되면 항상 새 버전을 먼저 받음
// - 다른 앱의 공유(주소, 글, 카톡 대화 파일, 사진)를 받아 앱에 넘김
const CACHE = 'reader-v3';
const SHARE = 'reader-share';
const FILES = ['./', 'index.html', 'manifest.webmanifest', 'icon-192.png', 'icon-512.png'];

self.addEventListener('install', e => {
  e.waitUntil(caches.open(CACHE).then(c => c.addAll(FILES)).then(() => self.skipWaiting()));
});

self.addEventListener('activate', e => {
  e.waitUntil(caches.keys().then(keys => Promise.all(keys.filter(k => k !== CACHE && k !== SHARE).map(k => caches.delete(k)))).then(() => self.clients.claim()));
});

async function takeShare(request) {
  const back = new URL('./?shared=1', self.registration.scope).href;
  try {
    const fd = await request.formData();
    const file = fd.get('file');
    const isImage = !!(file && file.size && /^image\//.test(file.type));
    const data = {
      title: fd.get('title') || '',
      text: fd.get('text') || '',
      url: fd.get('url') || '',
      fileText: file && file.size && !isImage ? await file.text() : '',
      fileName: file && file.name ? file.name : '',
      image: isImage
    };
    const c = await caches.open(SHARE);
    if (isImage) await c.put('shared-image', new Response(file, { headers: { 'Content-Type': file.type } }));
    await c.put('shared', new Response(JSON.stringify(data), { headers: { 'Content-Type': 'application/json' } }));
  } catch (err) {}
  return Response.redirect(back, 303);
}

self.addEventListener('fetch', e => {
  const url = new URL(e.request.url);
  if (e.request.method === 'POST' && url.origin === location.origin && url.pathname.endsWith('/share')) {
    e.respondWith(takeShare(e.request));
    return;
  }
  if (e.request.method !== 'GET' || url.origin !== location.origin) return; // 다른 사이트 요청은 건드리지 않음
  e.respondWith(
    fetch(e.request).then(r => {
      const copy = r.clone();
      caches.open(CACHE).then(c => c.put(e.request, copy));
      return r;
    }).catch(() => caches.match(e.request, { ignoreSearch: true }))
  );
});
