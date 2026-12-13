// 로컬 D1, R2, Durable Object로 서버 전체를 검사한다. Cloudflare 계정은 건드리지 않는다.
import assert from 'node:assert/strict';
import { spawn, spawnSync } from 'node:child_process';
import { generateKeyPairSync, sign as ecSign } from 'node:crypto';
import { mkdirSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { dirname, join } from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';
import { findOrCreateUser } from '../src/auth.js';
import { daysLeft, logSlot, oldestKeptDay, sha256, uuidv7 } from '../src/util.js';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const state = join(root, '.wrangler', 'test');
const require = createRequire(import.meta.url);
const wrangler = join(dirname(require.resolve('wrangler/package.json')), 'bin', 'wrangler.js');
const PORT = 8799;
const base = `http://127.0.0.1:${PORT}`;
let passed = 0;
const test = async (name, fn) => {
  await fn();
  passed++;
  console.log('  통과', name);
};

// ---- 단위 검사 ----
await test('하루는 오전 4시(KST)에 바뀐다', () => {
  const kst = (s) => Date.parse(`${s}+09:00`);
  assert.deepEqual(logSlot(kst('2026-11-28T03:59:59')), { day: '2026-11-27', hour: 3 });
  assert.deepEqual(logSlot(kst('2026-11-28T04:00:00')), { day: '2026-11-28', hour: 4 });
  const t = kst('2026-11-28T15:00:00');
  assert.equal(oldestKeptDay(t), '2026-11-21');
  assert.equal(daysLeft('2026-11-27', t), 7);
  assert.equal(daysLeft('2026-11-21', t), 1);
});

await test('UUIDv7 형식과 시간 순서', () => {
  assert.match(uuidv7(), /^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/);
  assert.ok(uuidv7(1000) < uuidv7(2000));
});

// ---- 테스트용 파일 ----
const u32 = (n) => { const b = Buffer.alloc(4); b.writeUInt32BE(n); return b; };
const box = (type, ...parts) => { const body = Buffer.concat(parts); return Buffer.concat([u32(body.length + 8), Buffer.from(type), body]); };
function mp4({ seconds = 2, codec = 'avc1', width = 1080, height = 1920 } = {}) {
  const mvhd = Buffer.alloc(100); mvhd.writeUInt32BE(1000, 12); mvhd.writeUInt32BE(seconds * 1000, 16);
  const hdlr = Buffer.alloc(24); hdlr.write('vide', 8);
  const entry = Buffer.alloc(78); entry.writeUInt16BE(width, 24); entry.writeUInt16BE(height, 26);
  const stsd = box('stsd', u32(0), u32(1), box(codec, entry));
  return Buffer.concat([
    box('ftyp', Buffer.from('isom'), u32(0)),
    box('moov', box('mvhd', mvhd), box('trak', box('mdia', box('hdlr', hdlr), box('minf', box('stbl', stsd))))),
    box('mdat', Buffer.alloc(1000, 7)),
  ]);
}
function png(width = 1920, height = 1080) {
  const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(width); ihdr.writeUInt32BE(height, 4); ihdr[8] = 8; ihdr[9] = 2;
  const chunk = (type, data) => Buffer.concat([u32(data.length), Buffer.from(type), data, u32(0)]);
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', ihdr), chunk('IEND', Buffer.alloc(0))]);
}

// ---- 로컬 서버 준비 ----
rmSync(state, { recursive: true, force: true });
mkdirSync(state, { recursive: true });
const run = (args) => {
  const r = spawnSync(process.execPath, [wrangler, ...args, '--persist-to', state], { cwd: root, encoding: 'utf8', env: { ...process.env, CI: 'true' } });
  assert.equal(r.status, 0, r.stdout + r.stderr);
  return r.stdout;
};
run(['d1', 'migrations', 'apply', 'setlog-db', '--local']);

// Google 로그인 대신 세션을 로컬 DB에 직접 넣는다
const people = ['a', 'b', 'c'].map((n) => ({ id: uuidv7(), token: `test-token-${n}-${'x'.repeat(20)}` }));
const oldRoom = uuidv7();
const seed = [];
for (const [i, p] of people.entries()) {
  seed.push(`INSERT INTO users (id, auth_id, created_at) VALUES ('${p.id}', 'sub${i}', 0);`);
  seed.push(`INSERT INTO sessions (token_hash, user_id, expires_at) VALUES ('${await sha256(p.token)}', '${p.id}', 9999999999);`);
}
// 정리 작업이 지워야 할 오래된 데이터
seed.push(`INSERT INTO rooms (id, name, invite_code, owner_id, created_at) VALUES ('${oldRoom}', 'old', 'OLDROOM2', '${people[2].id}', 0);`);
seed.push(`INSERT INTO posts VALUES ('${uuidv7()}', '${oldRoom}', '${people[2].id}', '2000-01-01', 5, 'image/png', 1, 'rooms/${oldRoom}/old.png', 0);`);
seed.push(`INSERT INTO messages VALUES ('${uuidv7()}', '${oldRoom}', '${people[2].id}', 'old', 0);`);
writeFileSync(join(state, 'seed.sql'), seed.join('\n'));
run(['d1', 'execute', 'setlog-db', '--local', '--file', join(state, 'seed.sql')]);

const server = spawn(process.execPath, [wrangler, 'dev', '--port', String(PORT), '--ip', '127.0.0.1', '--persist-to', state, '--test-scheduled', '--local-upstream', `127.0.0.1:${PORT}`,
  // 배포 설정값과 상관없이 "서명 지문 설정 전" 상태를 검사
  '--var', 'ANDROID_CERT_SHA256:'], { cwd: root });
let log = '';
server.stdout.on('data', (d) => (log += d));
server.stderr.on('data', (d) => (log += d));

const api = async (who, method, path, body, headers = {}) => {
  const raw = Buffer.isBuffer(body);
  const res = await fetch(base + path, {
    method,
    headers: {
      ...(who === null ? {} : { authorization: `Bearer ${people[who].token}` }),
      ...(body && !raw ? { 'content-type': 'application/json' } : {}),
      ...headers,
    },
    body: body && !raw ? JSON.stringify(body) : body,
  });
  const type = res.headers.get('content-type') ?? '';
  return { status: res.status, headers: res.headers, body: type.includes('json') ? await res.json() : Buffer.from(await res.arrayBuffer()) };
};
const expect = async (promise, status, error) => {
  const res = await promise;
  assert.equal(res.status, status, JSON.stringify(res.body));
  if (error) assert.equal(res.body.error, error);
  return res.body;
};

try {
  for (let i = 0; ; i++) {
    try { await fetch(base); break; } catch { if (i > 120) throw new Error('서버가 시작되지 않음'); await new Promise((r) => setTimeout(r, 500)); }
  }
  const [A, B, C] = [0, 1, 2];
  let room, post;
  const video = { 'content-type': 'video/mp4' };
  const image = { 'content-type': 'image/png' };

  await test('로그인 필요', async () => {
    await expect(api(null, 'GET', '/rooms'), 401, 'login_required');
    await expect(api(null, 'POST', '/auth/google', { idToken: 'x' }), 404, 'not_found');
  });

  await test('표시 ID 규칙, 중복, 30일 제한', async () => {
    await expect(api(A, 'POST', '/rooms', { name: '방', nickname: '가' }), 403, 'public_id_required');
    await expect(api(A, 'PUT', '/me/public-id', { publicId: 'ab' }), 400, 'invalid_public_id');
    await expect(api(A, 'PUT', '/me/public-id', { publicId: 'admin' }), 409, 'public_id_taken');
    assert.equal((await expect(api(A, 'PUT', '/me/public-id', { publicId: 'Jimin_07' }), 200)).publicId, 'jimin_07');
    await expect(api(B, 'PUT', '/me/public-id', { publicId: 'jimin_07' }), 409, 'public_id_taken');
    assert.equal((await expect(api(B, 'GET', '/me/public-id/check?id=jimin_07'), 200)).available, false);
    await expect(api(B, 'PUT', '/me/public-id', { publicId: 'doyun' }), 200);
    await expect(api(C, 'PUT', '/me/public-id', { publicId: 'seoa' }), 200);
    await expect(api(A, 'PUT', '/me/public-id', { publicId: 'newname' }), 429, 'public_id_changed_recently');
  });

  await test('방 만들기, 초대, 방별 닉네임', async () => {
    room = await expect(api(A, 'POST', '/rooms', { name: '동네 친구들', nickname: '지민' }), 201);
    assert.match(room.inviteCode, /^[A-Z2-9]{8}$/);
    assert.equal((await expect(api(B, 'GET', `/invites/${room.inviteCode}`), 200)).memberCount, 1);
    await expect(api(B, 'POST', '/rooms/join', { code: room.inviteCode, nickname: '지민' }), 409, 'nickname_taken');
    await expect(api(B, 'POST', '/rooms/join', { code: room.inviteCode.toLowerCase(), nickname: '도윤' }), 200);
    await expect(api(B, 'PATCH', `/rooms/${room.id}/me`, { nickname: '열세글자가넘는아주긴닉네임' }), 400, 'invalid_nickname');
    const { members } = await expect(api(B, 'GET', `/rooms/${room.id}/members`), 200);
    assert.deepEqual(members.map((m) => m.publicId), ['jimin_07', 'doyun']);
    assert.ok(!JSON.stringify(members).includes(people[A].id), '내부 ID가 노출되면 안 됨');
    await expect(api(C, 'GET', `/rooms/${room.id}/members`), 404, 'room_not_found');
    await expect(api(B, 'POST', `/rooms/${room.id}/invite`), 403, 'owner_only');
    const old = room;
    assert.match(old.inviteToken, /^[A-Za-z0-9_-]{64}$/);
    assert.equal((await expect(api(B, 'GET', `/invites/${old.inviteToken}`), 200)).name, '동네 친구들');
    const fresh = await expect(api(A, 'POST', `/rooms/${room.id}/invite`), 200);
    assert.notEqual(fresh.inviteToken, old.inviteToken);
    for (const code of [old.inviteCode, old.inviteToken]) {
      await expect(api(C, 'POST', '/rooms/join', { code, nickname: '서아' }), 404, 'invite_not_found');
    }
    await expect(api(C, 'POST', '/rooms/join', { code: fresh.inviteToken, nickname: '서아' }), 200);
    await expect(api(C, 'DELETE', `/rooms/${room.id}/me`), 200);
  });

  await test('업로드 검사: 크기, 형식, 길이, 코덱, 해상도', async () => {
    const up = (body, headers) => api(A, 'PUT', `/rooms/${room.id}/posts`, body, headers);
    await expect(up(Buffer.alloc(10 * 1024 * 1024 + 1), video), 413, 'file_too_large');
    await expect(up(Buffer.from('hello'), { 'content-type': 'image/jpeg' }), 415, 'unsupported_type');
    await expect(up(Buffer.alloc(100), image), 415, 'invalid_png');
    await expect(up(png(4000, 3000), image), 415, 'image_too_large');
    await expect(up(mp4({ seconds: 11 }), video), 415, 'video_too_long');
    await expect(up(mp4({ codec: 'hvc1' }), video), 415, 'video_must_be_h264');
    await expect(up(mp4({ width: 3840, height: 2160 }), video), 415, 'video_too_large');
    await expect(up(Buffer.alloc(100, 1), video), 415, 'invalid_mp4');
    await expect(api(C, 'PUT', `/rooms/${room.id}/posts`, png(), image), 404, 'room_not_found');
  });

  await test('한 칸에 하나, 다시 올리면 교체', async () => {
    const first = await expect(api(A, 'PUT', `/rooms/${room.id}/posts`, mp4({ seconds: 10 }), video), 201);
    post = await expect(api(A, 'PUT', `/rooms/${room.id}/posts`, png(), image), 201);
    const { posts } = await expect(api(B, 'GET', `/rooms/${room.id}/posts?day=${post.day}`), 200);
    // 두 업로드 사이에 정각이 지나면 칸이 둘이 된다
    assert.equal(posts.length, first.hour === post.hour ? 1 : 2);
    if (first.hour === post.hour) await expect(api(B, 'GET', `/posts/${first.id}/file`), 404);
    const { days } = await expect(api(B, 'GET', `/rooms/${room.id}/days`), 200);
    assert.equal(days[0].day, post.day);
  });

  await test('내려받기, 부분 요청, 방 밖 접근 차단', async () => {
    const full = await api(B, 'GET', `/posts/${post.id}/file`);
    assert.equal(full.status, 200);
    assert.deepEqual(full.body, png());
    const part = await api(B, 'GET', `/posts/${post.id}/file`, null, { range: 'bytes=1-3' });
    assert.equal(part.status, 206);
    assert.equal(part.body.toString(), 'PNG');
    assert.equal(part.headers.get('content-range'), `bytes 1-3/${png().length}`);
    await expect(api(C, 'GET', `/posts/${post.id}/file`), 404);
  });

  await test('댓글과 반응', async () => {
    const { id } = await expect(api(B, 'POST', `/posts/${post.id}/comments`, { text: '좋다' }), 201);
    await expect(api(B, 'PUT', `/posts/${post.id}/reactions`, { emoji: '🔥' }), 200);
    await expect(api(B, 'PUT', `/posts/${post.id}/reactions`, { emoji: '🔥' }), 200);
    await expect(api(B, 'PUT', `/posts/${post.id}/reactions`, { emoji: 'x' }), 400, 'invalid_emoji');
    const { posts } = await expect(api(B, 'GET', `/rooms/${room.id}/posts?day=${post.day}`), 200);
    const found = posts.find((p) => p.id === post.id);
    assert.equal(found.commentCount, 1);
    assert.deepEqual(found.reactions, [{ emoji: '🔥', count: 1, mine: true }]);
    await expect(api(A, 'DELETE', `/comments/${id}`), 404);
    await expect(api(B, 'DELETE', `/comments/${id}`), 200);
    await expect(api(B, 'DELETE', `/posts/${post.id}`), 403, 'not_yours');
  });

  await test('채팅 WebSocket: 전달, 저장, 나간 사람 차단', async () => {
    const connect = (who) => new Promise((resolve, reject) => {
      const ws = new WebSocket(`ws://127.0.0.1:${PORT}/rooms/${room.id}/ws`, { headers: { authorization: `Bearer ${people[who].token}` } });
      ws.inbox = [];
      ws.addEventListener('message', (e) => ws.inbox.push(e.data));
      ws.closed = new Promise((r) => ws.addEventListener('close', (e) => r(e.code)));
      ws.addEventListener('open', () => resolve(ws));
      ws.addEventListener('error', reject);
    });
    const until = async (check) => { for (let i = 0; i < 100; i++) { if (check()) return; await new Promise((r) => setTimeout(r, 50)); } throw new Error('응답 시간 초과'); };
    await assert.rejects(connect(C));
    const a = await connect(A);
    const b = await connect(B);
    a.send('ping');
    await until(() => a.inbox.includes('pong'));
    a.send(JSON.stringify({ text: '안녕' }));
    await until(() => b.inbox.length === 1);
    assert.equal(JSON.parse(b.inbox[0]).message.nickname, '지민');
    const { messages } = await expect(api(B, 'GET', `/rooms/${room.id}/messages`), 200);
    assert.deepEqual(messages.map((m) => m.text), ['안녕']);
    await expect(api(B, 'DELETE', `/rooms/${room.id}/me`), 200);
    a.send(JSON.stringify({ text: '나갔어?' }));
    assert.equal(await b.closed, 4003);
    assert.equal(b.inbox.length, 1);
    a.close();
  });

  await test('초대 페이지와 App Links 파일', async () => {
    const page = await api(null, 'GET', '/i/ab7k9q2m');
    assert.ok(page.body.toString().includes('AB7K9Q2M'));
    const bad = await api(null, 'GET', '/i/%3Cscript%3E');
    assert.equal(bad.status, 404);
    assert.ok(!bad.body.toString().includes('script'));
    const long = await api(null, 'GET', `/i/${'aB3_-'.repeat(12)}abcd`);
    assert.equal(long.status, 200);
    assert.ok(long.body.toString().includes('/download/setlog.apk'));
    assert.deepEqual(await expect(api(null, 'GET', '/.well-known/assetlinks.json'), 200), []);
  });

  await test('설치 파일 내려받기는 releases/ 만', async () => {
    writeFileSync(join(state, 'fake.apk'), 'apk');
    run(['r2', 'object', 'put', 'setlog-videos/releases/setlog-9.9.apk', '--file', join(state, 'fake.apk'), '--local']);
    const file = await api(null, 'GET', '/download/setlog-9.9.apk');
    assert.equal(file.status, 200);
    assert.equal(file.body.toString(), 'apk');
    assert.match(file.headers.get('content-disposition'), /attachment/);
    await expect(api(null, 'GET', '/download/setlog-0.0.apk'), 404);
    const latest = /"LATEST_APK": "([^"]+)"/.exec(readFileSync(join(root, 'wrangler.jsonc'), 'utf8'))[1];
    run(['r2', 'object', 'put', `setlog-videos/releases/${latest}`, '--file', join(state, 'fake.apk'), '--local']);
    const newest = await api(null, 'GET', '/download/setlog.apk');
    assert.equal(newest.status, 200);
    assert.ok(newest.headers.get('content-disposition').includes(latest));
    await expect(api(null, 'GET', '/download/..%2Frooms'), 404);
  });

  await test('정리 작업: 오래된 게시물만 삭제', async () => {
    const count = () => JSON.parse(run(['d1', 'execute', 'setlog-db', '--local', '--json', '--command',
      "SELECT (SELECT COUNT(*) FROM posts WHERE day='2000-01-01') AS old, (SELECT COUNT(*) FROM messages WHERE body='old') AS chat, (SELECT COUNT(*) FROM posts WHERE day!='2000-01-01') AS kept"]))[0].results[0];
    assert.equal((await fetch(`${base}/__scheduled?cron=0+*+*+*+*`)).status, 200);
    await new Promise((r) => setTimeout(r, 1500));
    const result = count();
    assert.equal(result.old, 0);
    assert.equal(result.chat, 0);
    assert.ok(result.kept >= 1);
  });

  await test('마지막 사람이 나가면 방 삭제, 로그아웃', async () => {
    await expect(api(A, 'DELETE', `/rooms/${room.id}/me`), 200);
    await expect(api(A, 'GET', `/posts/${post.id}/file`), 404);
    assert.deepEqual((await expect(api(A, 'GET', '/rooms'), 200)).rooms, []);
    await expect(api(A, 'POST', '/auth/logout'), 200);
    await expect(api(A, 'GET', '/me'), 401);
  });

  // Android Keystore처럼 P-256 키로 DER 서명을 만드는 가짜 기기
  const phone = () => {
    const keys = generateKeyPairSync('ec', { namedCurve: 'P-256' });
    const publicKey = keys.publicKey.export({ type: 'spki', format: 'der' }).toString('base64url');
    return async (purpose = 'login') => {
      const { challenge } = await expect(api(null, 'POST', '/auth/challenge', {}), 200);
      const signature = ecSign('sha256', Buffer.from(`setlog-${purpose}\n${challenge}`), keys.privateKey).toString('base64url');
      return { publicKey, challenge, signature };
    };
  };
  const login = (body, invite) => api(null, 'POST', '/auth/device', { ...body, invite });
  const bearer = (token) => ({ authorization: `Bearer ${token}` });

  await test('기기 키: 초대로 가입, 재로그인, 위조와 재사용 거부', async () => {
    const owned = await expect(api(B, 'POST', '/rooms', { name: '새 방', nickname: '도윤' }), 201);
    const mine = phone();
    await expect(login(await mine()), 403, 'invite_required');
    const request = await mine();
    const first = await expect(login(request, owned.inviteToken), 200);
    await expect(api(null, 'GET', '/me', null, bearer(first.token)), 200);
    await expect(login(request, owned.inviteToken), 401, 'challenge_expired');
    // 초대 없이 다시 로그인해도 같은 계정
    await expect(api(null, 'PUT', '/me/public-id', { publicId: 'newphone' }, bearer(first.token)), 200);
    assert.equal((await expect(login(await mine()), 200)).user.publicId, 'newphone');
    const other = phone();
    await expect(login({ ...(await mine()), publicKey: (await other()).publicKey }), 401, 'invalid_signature');
    await expect(login(await mine('bind')), 401, 'invalid_signature');
    await expect(login({ ...(await mine()), signature: 'AAAA' }), 401, 'invalid_signature');
    await expect(login({ ...(await mine()), challenge: 'made-up' }), 401, 'challenge_expired');
    // 이미 키가 있는 계정은 바꿀 수 없다
    await expect(api(null, 'POST', '/me/device-key', await other('bind'), bearer(first.token)), 409, 'device_already_bound');
  });

  await test('예전 가입자의 키 등록과 복구 코드', async () => {
    const old = phone();
    assert.equal((await expect(api(B, 'GET', '/me'), 200)).deviceBound, false);
    await expect(api(B, 'POST', '/me/device-key', await old('bind')), 200);
    assert.equal((await expect(api(B, 'GET', '/me'), 200)).deviceBound, true);
    assert.equal((await expect(login(await old()), 200)).user.publicId, 'doyun');

    const script = spawnSync(process.execPath, [join(root, 'scripts', 'recover.mjs'), 'doyun', '--local', state],
      { cwd: root, encoding: 'utf8' });
    assert.equal(script.status, 0, script.stderr);
    const code = /[A-Z2-9]{24}/.exec(script.stdout)[0];
    const replacement = phone();
    const recovered = await expect(login(await replacement(), code.toLowerCase()), 200);
    assert.equal(recovered.user.publicId, 'doyun');
    await expect(api(B, 'GET', '/me'), 401); // 이전 기기의 로그인은 끊긴다
    await expect(login(await old()), 403, 'invite_required');
    await expect(login(await phone()(), code), 403, 'invalid_recovery_code');
  });

  await test('가입자 7명 제한, 기존 가입자는 통과', async () => {
    const insert = (sub) => spawnSync(process.execPath, [wrangler, 'd1', 'execute', 'setlog-db', '--local', '--persist-to', state, '--command',
      `INSERT INTO users (id, auth_id, created_at) VALUES ('${uuidv7()}', '${sub}', 0) ON CONFLICT(auth_id) DO NOTHING`],
    { cwd: root, encoding: 'utf8', env: { ...process.env, CI: 'true' } });
    for (let i = 4; i < 7; i++) assert.equal(insert(`sub${i}`).status, 0);
    const eighth = insert('sub7');
    assert.notEqual(eighth.status, 0);
    assert.match(eighth.stdout + eighth.stderr, /user_limit/);
    assert.equal(insert('sub0').status, 0);

  });

  await test('새 가입은 초대가 있어야 하고 7명까지', async () => {
    // 실제 마이그레이션을 적용한 메모리 DB로 가입 규칙 검사
    const db = new DatabaseSync(':memory:');
    for (const file of readdirSync(join(root, 'migrations')).sort()) db.exec(readFileSync(join(root, 'migrations', file), 'utf8'));
    const env = { DB: { prepare: (sql) => ({ bind: (...args) => ({
      first: async () => db.prepare(sql).get(...args) ?? null,
      run: async () => db.prepare(sql).run(...args),
    }) }) } };
    const signUp = (name, invite) => findOrCreateUser(env, { authId: name, publicKey: `key-${name}` }, invite);
    const owner = await signUp('owner');
    const token = 'T'.repeat(64);
    db.prepare('INSERT INTO rooms (id, name, invite_code, invite_token, owner_id, created_at) VALUES (?, ?, ?, ?, ?, 0)')
      .run('room', 'r', 'ABCD2345', token, owner.id);
    for (const invite of [undefined, '', 'WRONG234', 't'.repeat(64), 123]) {
      await assert.rejects(signUp('stranger', invite), { code: 'invite_required' });
    }
    await signUp('code', 'abcd2345');
    await signUp('link', token);
    for (let i = 3; i < 7; i++) await signUp(`friend${i}`, token);
    await assert.rejects(signUp('eighth', token), (e) => e.code === 'user_limit' && e.detail.includes('지갑'));
    assert.equal((await signUp('owner')).id, owner.id);
    assert.equal(db.prepare('SELECT COUNT(*) AS n FROM users').get().n, 7);
  });

  console.log(`\n${passed}개 모두 통과`);
} catch (error) {
  console.error(log.slice(-4000));
  console.error(error);
  process.exitCode = 1;
} finally {
  if (process.platform === 'win32') spawnSync('taskkill', ['/pid', String(server.pid), '/t', '/f']);
  else server.kill();
}
