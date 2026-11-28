import { b64url, now } from './util.js';

let cached = { token: '', until: 0 };
const encode = (value) => b64url(new TextEncoder().encode(JSON.stringify(value)));

async function accessToken(account) {
  if (cached.until > now()) return cached.token;
  const unsigned = `${encode({ alg: 'RS256', typ: 'JWT' })}.${encode({
    iss: account.client_email,
    scope: 'https://www.googleapis.com/auth/firebase.messaging',
    aud: 'https://oauth2.googleapis.com/token',
    iat: now(),
    exp: now() + 3600,
  })}`;
  const der = Uint8Array.from(atob(account.private_key.replace(/-----[^-]+-----|\s/g, '')), (c) => c.charCodeAt(0));
  const key = await crypto.subtle.importKey('pkcs8', der, { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' }, false, ['sign']);
  const signature = await crypto.subtle.sign('RSASSA-PKCS1-v1_5', key, new TextEncoder().encode(unsigned));
  const res = await fetch('https://oauth2.googleapis.com/token', {
    method: 'POST',
    body: new URLSearchParams({
      grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer',
      assertion: `${unsigned}.${b64url(signature)}`,
    }),
  });
  if (!res.ok) throw new Error(`FCM 인증 실패 ${res.status}`);
  const body = await res.json();
  cached = { token: body.access_token, until: now() + body.expires_in - 60 };
  return cached.token;
}

/** 채팅에 접속해 있지 않고 알림을 켠 사람에게 푸시를 보낸다. 설정 전에는 아무것도 하지 않는다 */
export async function sendPush(env, roomId, skipUserIds, data) {
  if (!env.FCM_SERVICE_ACCOUNT) return;
  const { results } = await env.DB.prepare(
    `SELECT s.token_hash, s.user_id, s.push_token FROM members m JOIN sessions s ON s.user_id = m.user_id
     WHERE m.room_id = ? AND m.notify = 1 AND s.push_token IS NOT NULL AND s.expires_at > ?`,
  ).bind(roomId, now()).all();
  // 무료 Worker의 호출당 외부 요청 한도(50)보다 적게
  const targets = results.filter((r) => !skipUserIds.has(r.user_id)).slice(0, 40);
  if (!targets.length) return;
  const account = JSON.parse(env.FCM_SERVICE_ACCOUNT);
  const bearer = await accessToken(account);
  await Promise.all(targets.map(async (target) => {
    const res = await fetch(`https://fcm.googleapis.com/v1/projects/${account.project_id}/messages:send`, {
      method: 'POST',
      headers: { authorization: `Bearer ${bearer}`, 'content-type': 'application/json' },
      body: JSON.stringify({ message: { token: target.push_token, data, android: { priority: 'high' } } }),
    });
    if (res.status === 404) {
      await env.DB.prepare('UPDATE sessions SET push_token = NULL WHERE token_hash = ?').bind(target.token_hash).run();
    }
  }));
}
