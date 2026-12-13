import { CHAT_KEEP_SECONDS, now, oldestKeptDay } from './util.js';

export async function deletePrefix(env, prefix) {
  for (;;) {
    const { objects, truncated } = await env.MEDIA.list({ prefix });
    if (objects.length) await env.MEDIA.delete(objects.map((o) => o.key));
    if (!truncated) return;
  }
}

/** 매시간 실행. 무료 플랜의 호출당 한도를 넘지 않게 나눠 지우고, 남으면 다음 실행에서 이어서 */
export async function cleanup(env) {
  const day = oldestKeptDay();
  for (let i = 0; i < 10; i++) {
    const { results } = await env.DB.prepare('SELECT id, r2_key FROM posts WHERE day < ? LIMIT 90').bind(day).all();
    if (!results.length) break;
    // 파일을 먼저 지운다. 중간에 실패해도 DB 기록이 남아 다시 시도된다
    await env.MEDIA.delete(results.map((r) => r.r2_key));
    await env.DB.prepare(`DELETE FROM posts WHERE id IN (${results.map(() => '?').join(',')})`)
      .bind(...results.map((r) => r.id)).run();
  }
  await env.DB.batch([
    env.DB.prepare('DELETE FROM messages WHERE created_at <= ?').bind(now() - CHAT_KEEP_SECONDS),
    env.DB.prepare('DELETE FROM sessions WHERE expires_at <= ?').bind(now()),
    env.DB.prepare('DELETE FROM challenges WHERE expires_at <= ?').bind(now()),
    env.DB.prepare('DELETE FROM recovery_codes WHERE expires_at <= ?').bind(now()),
  ]);
}
