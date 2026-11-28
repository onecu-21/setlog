import { b64url } from './util.js';

/** 링크용: 384비트 무작위 값 (64자) */
export const inviteToken = () => b64url(crypto.getRandomValues(new Uint8Array(48)));

export const TOKEN_PATTERN = /^[A-Za-z0-9_-]{64}$/;
export const CODE_PATTERN = /^[A-Za-z0-9]{8}$/;

/** 8자리 코드나 64자 링크 값에 해당하는 방. 없으면 null */
export async function findRoomByInvite(env, value) {
  const text = typeof value === 'string' ? value.trim() : '';
  if (TOKEN_PATTERN.test(text)) {
    return env.DB.prepare('SELECT id, name FROM rooms WHERE invite_token = ?').bind(text).first();
  }
  if (CODE_PATTERN.test(text)) {
    return env.DB.prepare('SELECT id, name FROM rooms WHERE invite_code = ?').bind(text.toUpperCase()).first();
  }
  return null;
}
