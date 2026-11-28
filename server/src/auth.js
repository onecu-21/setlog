import { findRoomByInvite } from './invite.js';
import { b64url, fail, fromB64url, now, sha256, uuidv7 } from './util.js';

const CERTS_URL = 'https://www.googleapis.com/oauth2/v3/certs';
const SESSION_SECONDS = 90 * 86400;
let certCache = { keys: [], until: 0 };

async function googleKeys() {
  if (certCache.until > Date.now()) return certCache.keys;
  const res = await fetch(CERTS_URL);
  if (!res.ok) fail(503, 'google_unavailable');
  const maxAge = Number(/max-age=(\d+)/.exec(res.headers.get('cache-control') ?? '')?.[1] ?? 300);
  certCache = { keys: (await res.json()).keys, until: Date.now() + maxAge * 1000 };
  return certCache.keys;
}

/** Google ID 토큰의 서명, 발급자, 대상, 만료를 확인하고 내용을 돌려준다 */
export async function verifyIdToken(token, clientId, keys) {
  const parts = typeof token === 'string' ? token.split('.') : [];
  if (parts.length !== 3) fail(401, 'invalid_id_token');
  let header, claims, signature;
  try {
    const decode = (s) => JSON.parse(new TextDecoder().decode(fromB64url(s)));
    header = decode(parts[0]);
    claims = decode(parts[1]);
    signature = fromB64url(parts[2]);
  } catch {
    fail(401, 'invalid_id_token');
  }
  const jwk = header?.alg === 'RS256' && keys.find((k) => k.kid === header.kid);
  if (!jwk) fail(401, 'invalid_id_token');
  const algorithm = { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' };
  const key = await crypto.subtle.importKey('jwk', jwk, algorithm, false, ['verify']);
  const signed = new TextEncoder().encode(`${parts[0]}.${parts[1]}`);
  if (!(await crypto.subtle.verify(algorithm, key, signature, signed))) fail(401, 'invalid_id_token');
  if (
    !['accounts.google.com', 'https://accounts.google.com'].includes(claims.iss) ||
    claims.aud !== clientId ||
    !(claims.exp > now() - 60) ||
    typeof claims.sub !== 'string' || !claims.sub
  ) fail(401, 'invalid_id_token');
  return claims;
}

const USER_LIMIT_MESSAGE =
  '운영자의 지갑 이슈로 더 이상 자리가 없어요 💸\n이 서비스는 7명까지만 함께할 수 있어요. 운영자에게 치킨을 사 주면... 그래도 7명이에요.';

const INVITE_MESSAGE =
  '초대받은 사람만 가입할 수 있어요. 친구에게 받은 초대 링크를 누르거나 초대 코드를 입력해 주세요.';
const USER_LIMIT = 7; // DB 트리거(users_limit)의 값과 같아야 한다

/**
 * 기존 가입자는 그대로 통과. 새로 가입하려면 유효한 초대가 필요하다.
 * 가입자가 아무도 없을 때의 첫 사람(운영자)만 초대 없이 가입한다.
 */
export async function findOrCreateUser(env, sub, invite) {
  const find = () => env.DB.prepare('SELECT id, public_id FROM users WHERE google_sub = ?').bind(sub).first();
  const existing = await find();
  if (existing) return existing;

  const { count } = await env.DB.prepare('SELECT COUNT(*) AS count FROM users').bind().first();
  if (count >= USER_LIMIT) fail(403, 'user_limit', USER_LIMIT_MESSAGE);
  if (count > 0 && !(await findRoomByInvite(env, invite))) fail(403, 'invite_required', INVITE_MESSAGE);
  try {
    // 동시에 가입해도 첫 사람 예외는 한 명에게만, 7명 제한은 DB 트리거가 지킨다
    await env.DB.prepare(
      `INSERT INTO users (id, google_sub, created_at) SELECT ?, ?, ?
       WHERE ? = 1 OR NOT EXISTS (SELECT 1 FROM users) ON CONFLICT(google_sub) DO NOTHING`,
    ).bind(uuidv7(), sub, now(), count > 0 ? 1 : 0).run();
  } catch (error) {
    if (String(error.message).includes('user_limit')) fail(403, 'user_limit', USER_LIMIT_MESSAGE);
    throw error;
  }
  return (await find()) ?? fail(403, 'invite_required', INVITE_MESSAGE);
}

export async function login(env, idToken, invite) {
  if (!env.GOOGLE_CLIENT_ID) fail(503, 'login_not_configured');
  const { sub } = await verifyIdToken(idToken, env.GOOGLE_CLIENT_ID, await googleKeys());
  const user = await findOrCreateUser(env, sub, invite);
  const token = b64url(crypto.getRandomValues(new Uint8Array(32)));
  await env.DB.prepare('INSERT INTO sessions (token_hash, user_id, expires_at) VALUES (?, ?, ?)')
    .bind(await sha256(token), user.id, now() + SESSION_SECONDS).run();
  return { token, user: { publicId: user.public_id } };
}

export async function authenticate(env, request) {
  const token = /^Bearer ([\w-]{20,100})$/.exec(request.headers.get('authorization') ?? '')?.[1];
  if (!token) fail(401, 'login_required');
  const tokenHash = await sha256(token);
  const user = await env.DB.prepare(
    `SELECT u.id, u.public_id, u.public_id_at FROM sessions s JOIN users u ON u.id = s.user_id
     WHERE s.token_hash = ? AND s.expires_at > ?`,
  ).bind(tokenHash, now()).first();
  if (!user) fail(401, 'login_required');
  return { ...user, tokenHash };
}
