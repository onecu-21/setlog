// 운영자용: 휴대폰을 바꾸거나 앱을 지운 친구의 일회용 복구 코드를 만든다.
//   npm run recover -- <표시ID>
import { spawnSync } from 'node:child_process';
import { createHash, randomInt } from 'node:crypto';
import { createRequire } from 'node:module';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const publicId = (process.argv[2] ?? '').toLowerCase();
if (!/^[a-z0-9_]{4,20}$/.test(publicId)) {
  console.error('사용법: npm run recover -- <표시ID>');
  process.exit(1);
}
const chars = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
const code = Array.from({ length: 24 }, () => chars[randomInt(chars.length)]).join('');
const hash = createHash('sha256').update(code).digest('hex');
const expires = Math.floor(Date.now() / 1000) + 86400;
const sql = `DELETE FROM recovery_codes WHERE user_id IN (SELECT id FROM users WHERE public_id = '${publicId}');
INSERT INTO recovery_codes (code_hash, user_id, expires_at)
SELECT '${hash}', id, ${expires} FROM users WHERE public_id = '${publicId}' RETURNING user_id;`;

const wrangler = join(dirname(createRequire(import.meta.url).resolve('wrangler/package.json')), 'bin', 'wrangler.js');
const local = process.argv.indexOf('--local');
const where = local < 0 ? ['--remote'] : ['--local', ...(process.argv[local + 1] ? ['--persist-to', process.argv[local + 1]] : [])];
const result = spawnSync(process.execPath, [wrangler, 'd1', 'execute', 'setlog-db', ...where, '--json', '--command', sql], {
  cwd: join(dirname(fileURLToPath(import.meta.url)), '..'),
  encoding: 'utf8',
  env: { ...process.env, CI: 'true' },
});
if (result.status !== 0) {
  console.error(result.stdout + result.stderr);
  process.exit(1);
}
if (!/"user_id"/.test(result.stdout)) {
  console.error(`표시 ID '${publicId}'인 가입자가 없어요.`);
  process.exit(1);
}
console.log(`복구 코드 (24시간, 한 번만 사용): ${code}`);
console.log('친구의 새 앱에서 시작 화면의 입력칸에 넣으면 기존 계정이 이어집니다.');
