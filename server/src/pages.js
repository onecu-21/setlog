import { fail, json } from './util.js';

/** 설치 파일 내려받기. releases/ 아래만 공개하고 게시물은 열지 않는다 */
export async function downloadApk({ env, params: [name] }) {
  const object = await env.MEDIA.get(`releases/${name}`);
  if (!object) fail(404, 'not_found');
  return new Response(object.body, {
    headers: {
      'content-type': 'application/vnd.android.package-archive',
      'content-disposition': `attachment; filename="${name}"`,
      'content-length': String(object.size),
      'x-content-type-options': 'nosniff',
    },
  });
}

/** Android App Links 확인용. 서명 지문을 설정하기 전에는 빈 목록 */
export function assetLinks({ env }) {
  const fingerprints = env.ANDROID_CERT_SHA256.split(',').map((s) => s.trim()).filter(Boolean);
  return json(fingerprints.length ? [{
    relation: ['delegate_permission/common.handle_all_urls'],
    target: { namespace: 'android_app', package_name: env.ANDROID_PACKAGE, sha256_cert_fingerprints: fingerprints },
  }] : []);
}

/** 앱이 없는 친구에게 보이는 초대 안내. 주소에서 온 값은 형식이 맞을 때만 출력 */
export function invitePage({ params: [raw] }) {
  const code = /^[A-Za-z0-9]{8}$/.test(raw) ? raw.toUpperCase() : null;
  return new Response(`<!doctype html><html lang="ko"><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>방 초대</title>
<body style="font:16px/1.6 system-ui;text-align:center;padding:48px 20px">
<h1>친구가 방에 초대했어요</h1>
${code
    ? `<p>앱에서 아래 초대 코드를 입력해 주세요.</p><p style="font:32px monospace;letter-spacing:4px">${code}</p><p>앱이 없다면 초대한 친구에게 설치 파일을 받아 주세요.</p>`
    : '<p>초대 링크가 올바르지 않아요.</p>'}
</body></html>`, {
    status: code ? 200 : 404,
    headers: { 'content-type': 'text/html; charset=utf-8', 'referrer-policy': 'no-referrer' },
  });
}
