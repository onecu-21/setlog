export class HttpError extends Error {
  constructor(status, code, detail) {
    super(code);
    this.status = status;
    this.code = code;
    this.detail = detail; // 앱에 그대로 보여 줄 안내 문구
  }
}

export const fail = (status, code, detail) => {
  throw new HttpError(status, code, detail);
};

export const json = (data, status = 200) => Response.json(data, { status });

export const now = () => Math.floor(Date.now() / 1000);

export function uuidv7(ms = Date.now()) {
  const b = crypto.getRandomValues(new Uint8Array(16));
  for (let i = 5, t = ms; i >= 0; i--, t = Math.floor(t / 256)) b[i] = t % 256;
  b[6] = (b[6] & 0x0f) | 0x70;
  b[8] = (b[8] & 0x3f) | 0x80;
  const h = hex(b);
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`;
}

export const hex = (bytes) => [...new Uint8Array(bytes)].map((x) => x.toString(16).padStart(2, '0')).join('');

export const sha256 = async (text) => hex(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(text)));

export const b64url = (bytes) =>
  btoa(String.fromCharCode(...new Uint8Array(bytes))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');

export const fromB64url = (s) =>
  Uint8Array.from(atob(s.replace(/-/g, '+').replace(/_/g, '/')), (c) => c.charCodeAt(0));

// 혼동하기 쉬운 0, O, 1, I 제외 (32글자라 나머지 연산에 편향이 없음)
const CODE_CHARS = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
export const inviteCode = () =>
  [...crypto.getRandomValues(new Uint8Array(8))].map((x) => CODE_CHARS[x % 32]).join('');

const KST = 9 * 3600_000;
const DAY = 86400_000;

/** 하루는 오전 4시(KST)에 시작해 다음 날 3시 59분에 끝난다 */
export function logSlot(ms = Date.now()) {
  return {
    day: new Date(ms + KST - 4 * 3600_000).toISOString().slice(0, 10),
    hour: new Date(ms + KST).getUTCHours(),
  };
}

export const KEEP_DAYS = 7;
export const CHAT_KEEP_SECONDS = 30 * 86400;

/** 하루가 끝난 뒤 KEEP_DAYS일 동안 보관. 이 날짜보다 이전이면 삭제 대상 */
export const oldestKeptDay = (ms = Date.now()) =>
  new Date(Date.parse(logSlot(ms).day) - KEEP_DAYS * DAY).toISOString().slice(0, 10);

/** 삭제까지 남은 날. 어제는 7, 보관 마지막 날은 1 */
export const daysLeft = (day, ms = Date.now()) =>
  KEEP_DAYS + 1 - Math.round((Date.parse(logSlot(ms).day) - Date.parse(day)) / DAY);

export async function readJson(request) {
  if (Number(request.headers.get('content-length')) > 16_384) fail(413, 'body_too_large');
  const body = await request.json().catch(() => null);
  if (!body || typeof body !== 'object' || Array.isArray(body)) fail(400, 'invalid_json');
  return body;
}

/** 앞뒤 공백을 뺀 1~max 글자(코드 포인트 기준) 문자열 */
export function text(value, max, code) {
  if (typeof value !== 'string') fail(400, code);
  const s = value.trim();
  const length = [...s].length;
  if (length < 1 || length > max) fail(400, code);
  return s;
}
