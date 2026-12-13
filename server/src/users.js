import { fail, json, now, readJson } from './util.js';

const CHANGE_SECONDS = 30 * 86400;
const RESERVED = new Set(['admin', 'administrator', 'system', 'setlog', 'official', 'support', 'null', 'undefined', 'root']);

function publicId(value) {
  const id = typeof value === 'string' ? value.trim().toLowerCase() : '';
  if (!/^[a-z0-9_]{4,20}$/.test(id)) fail(400, 'invalid_public_id');
  if (RESERVED.has(id)) fail(409, 'public_id_taken');
  return id;
}

export function me({ user }) {
  return json({
    publicId: user.public_id,
    deviceBound: Boolean(user.device_bound),
    publicIdChangeableAt: user.public_id_at ? user.public_id_at + CHANGE_SECONDS : 0,
  });
}

export async function checkPublicId({ env, url, user }) {
  const id = publicId(url.searchParams.get('id'));
  const owner = await env.DB.prepare('SELECT id FROM users WHERE public_id = ?').bind(id).first();
  return json({ available: !owner || owner.id === user.id });
}

export async function setPublicId({ env, request, user }) {
  const id = publicId((await readJson(request)).publicId);
  if (id === user.public_id) return json({ publicId: id });
  const time = now();
  try {
    // 30일 제한을 UPDATE 조건에 넣어 동시에 두 번 바꾸는 것도 막는다
    const result = await env.DB.prepare(
      'UPDATE users SET public_id = ?, public_id_at = ? WHERE id = ? AND (public_id_at IS NULL OR public_id_at <= ?)',
    ).bind(id, time, user.id, time - CHANGE_SECONDS).run();
    if (!result.meta.changes) fail(429, 'public_id_changed_recently');
  } catch (error) {
    if (String(error.message).includes('UNIQUE')) fail(409, 'public_id_taken');
    throw error;
  }
  return json({ publicId: id });
}

export async function setPushToken({ env, request, user }) {
  const { token } = await readJson(request);
  if (token !== null && !(typeof token === 'string' && token.length > 0 && token.length <= 4096)) fail(400, 'invalid_token');
  const statements = [env.DB.prepare('UPDATE sessions SET push_token = ? WHERE token_hash = ?').bind(token, user.tokenHash)];
  // 같은 휴대폰의 이전 로그인에는 알림이 가지 않게
  if (token) {
    statements.push(env.DB.prepare('UPDATE sessions SET push_token = NULL WHERE push_token = ? AND token_hash != ?').bind(token, user.tokenHash));
  }
  await env.DB.batch(statements);
  return json({ ok: true });
}

export async function logout({ env, user }) {
  await env.DB.prepare('DELETE FROM sessions WHERE token_hash = ?').bind(user.tokenHash).run();
  return json({ ok: true });
}
