import { findRoomByInvite } from './invite.js';
import { b64url, fail, fromB64url, json, now, readJson, sha256, uuidv7 } from './util.js';

const SESSION_SECONDS = 90 * 86400;
const CHALLENGE_SECONDS = 120;
const USER_LIMIT = 7; // DB 트리거(users_limit)의 값과 같아야 한다
export const RECOVERY_PATTERN = /^[A-HJ-NP-Z2-9]{24}$/;

const USER_LIMIT_MESSAGE =
  '운영자의 지갑 이슈로 더 이상 자리가 없어요 💸\n이 서비스는 7명까지만 함께할 수 있어요. 운영자에게 치킨을 사 주면... 그래도 7명이에요.';
const INVITE_MESSAGE =
  '초대받은 사람만 가입할 수 있어요. 친구에게 받은 초대 링크를 누르거나 초대 코드를 입력해 주세요.';

export async function challenge({ env }) {
  const value = b64url(crypto.getRandomValues(new Uint8Array(32)));
  await env.DB.prepare('INSERT INTO challenges (value, expires_at) VALUES (?, ?)')
    .bind(value, now() + CHALLENGE_SECONDS).run();
  return json({ challenge: value });
}

/** Android가 만드는 DER 형식의 ECDSA 서명을 WebCrypto가 받는 r||s(64바이트)로 바꾼다 */
function rawSignature(der) {
  let at = 0;
  const expect = (tag) => {
    if (der[at++] !== tag) fail(401, 'invalid_signature');
    const length = der[at++];
    if (!(length < 128) || at + length > der.length) fail(401, 'invalid_signature');
    return length;
  };
  if (expect(0x30) !== der.length - 2) fail(401, 'invalid_signature');
  const raw = new Uint8Array(64);
  for (const end of [32, 64]) {
    const length = expect(0x02);
    let number = der.subarray(at, at + length);
    at += length;
    while (number.length > 1 && number[0] === 0) number = number.subarray(1);
    if (number.length > 32) fail(401, 'invalid_signature');
    raw.set(number, end - number.length);
  }
  if (at !== der.length) fail(401, 'invalid_signature');
  return raw;
}

/**
 * 요청한 사람이 공개키의 개인키를 갖고 있는지 확인한다.
 * purpose를 서명에 포함해 한 용도의 서명을 다른 곳에 쓸 수 없게 한다.
 */
async function proveKey(env, { publicKey, challenge: value, signature }, purpose) {
  if ([publicKey, value, signature].some((v) => typeof v !== 'string' || !v || v.length > 200)) fail(400, 'invalid_request');
  // 성공 여부와 상관없이 한 번 쓰면 삭제
  const used = await env.DB.prepare('DELETE FROM challenges WHERE value = ? AND expires_at > ? RETURNING value')
    .bind(value, now()).first();
  if (!used) fail(401, 'challenge_expired');
  let key, bytes, der;
  try {
    bytes = fromB64url(publicKey);
    der = fromB64url(signature);
    key = await crypto.subtle.importKey('spki', bytes, { name: 'ECDSA', namedCurve: 'P-256' }, false, ['verify']);
  } catch {
    fail(401, 'invalid_signature');
  }
  const message = new TextEncoder().encode(`setlog-${purpose}\n${value}`);
  const ok = await crypto.subtle.verify({ name: 'ECDSA', hash: 'SHA-256' }, key, rawSignature(der), message);
  if (!ok) fail(401, 'invalid_signature');
  // 같은 키는 항상 같은 문자열이 되도록 다시 인코딩
  const canonical = b64url(bytes);
  return { publicKey: canonical, authId: await sha256(canonical) };
}

const findByAuthId = (env, authId) =>
  env.DB.prepare('SELECT id, public_id FROM users WHERE auth_id = ?').bind(authId).first();

/** 복구 코드의 계정을 새 키로 옮긴다. 이전 기기의 로그인은 모두 끊는다 */
async function recover(env, { authId, publicKey }, code) {
  const row = await env.DB.prepare('DELETE FROM recovery_codes WHERE code_hash = ? AND expires_at > ? RETURNING user_id')
    .bind(await sha256(code), now()).first();
  if (!row) fail(403, 'invalid_recovery_code');
  await env.DB.batch([
    env.DB.prepare('UPDATE users SET auth_id = ?, public_key = ? WHERE id = ?').bind(authId, publicKey, row.user_id),
    env.DB.prepare('DELETE FROM sessions WHERE user_id = ?').bind(row.user_id),
  ]);
  return findByAuthId(env, authId);
}

/**
 * 등록된 키는 그대로 통과. 새로 가입하려면 유효한 초대가 필요하다.
 * 가입자가 아무도 없을 때의 첫 사람(운영자)만 초대 없이 가입한다.
 */
export async function findOrCreateUser(env, device, invite) {
  const existing = await findByAuthId(env, device.authId);
  if (existing) return existing;

  const code = typeof invite === 'string' ? invite.trim().toUpperCase() : '';
  if (RECOVERY_PATTERN.test(code)) return recover(env, device, code);

  const { count } = await env.DB.prepare('SELECT COUNT(*) AS count FROM users').bind().first();
  if (count >= USER_LIMIT) fail(403, 'user_limit', USER_LIMIT_MESSAGE);
  if (count > 0 && !(await findRoomByInvite(env, invite))) fail(403, 'invite_required', INVITE_MESSAGE);
  try {
    // 동시에 가입해도 첫 사람 예외는 한 명에게만, 7명 제한은 DB 트리거가 지킨다
    await env.DB.prepare(
      `INSERT INTO users (id, auth_id, public_key, created_at) SELECT ?, ?, ?, ?
       WHERE ? = 1 OR NOT EXISTS (SELECT 1 FROM users) ON CONFLICT(auth_id) DO NOTHING`,
    ).bind(uuidv7(), device.authId, device.publicKey, now(), count > 0 ? 1 : 0).run();
  } catch (error) {
    if (String(error.message).includes('user_limit')) fail(403, 'user_limit', USER_LIMIT_MESSAGE);
    throw error;
  }
  return (await findByAuthId(env, device.authId)) ?? fail(403, 'invite_required', INVITE_MESSAGE);
}

/** 가입, 로그인, 복구를 모두 처리한다 */
export async function deviceLogin({ env, request }) {
  const body = await readJson(request);
  const device = await proveKey(env, body, 'login');
  const user = await findOrCreateUser(env, device, body.invite);
  const token = b64url(crypto.getRandomValues(new Uint8Array(32)));
  await env.DB.prepare('INSERT INTO sessions (token_hash, user_id, expires_at) VALUES (?, ?, ?)')
    .bind(await sha256(token), user.id, now() + SESSION_SECONDS).run();
  return json({ token, user: { publicId: user.public_id } });
}

/**
 * Google 로그인 시절의 가입자가 로그인된 상태에서 기기 키를 처음 등록한다.
 * 키가 이미 있으면 바꿀 수 없다 (토큰이 유출돼도 계정을 가져가지 못하게).
 */
export async function bindDevice({ env, request, user }) {
  const device = await proveKey(env, await readJson(request), 'bind');
  try {
    const result = await env.DB.prepare('UPDATE users SET auth_id = ?, public_key = ? WHERE id = ? AND public_key IS NULL')
      .bind(device.authId, device.publicKey, user.id).run();
    if (!result.meta.changes) fail(409, 'device_already_bound');
  } catch (error) {
    if (String(error.message).includes('UNIQUE')) fail(409, 'device_in_use');
    throw error;
  }
  return json({ ok: true });
}

export async function authenticate(env, request) {
  const token = /^Bearer ([\w-]{20,100})$/.exec(request.headers.get('authorization') ?? '')?.[1];
  if (!token) fail(401, 'login_required');
  const tokenHash = await sha256(token);
  const user = await env.DB.prepare(
    `SELECT u.id, u.public_id, u.public_id_at, u.public_key IS NOT NULL AS device_bound
     FROM sessions s JOIN users u ON u.id = s.user_id WHERE s.token_hash = ? AND s.expires_at > ?`,
  ).bind(tokenHash, now()).first();
  if (!user) fail(401, 'login_required');
  return { ...user, tokenHash };
}
