import { checkMedia, readLimited } from './media.js';
import { membership } from './rooms.js';
import { daysLeft, fail, json, logSlot, now, oldestKeptDay, readJson, text, uuidv7 } from './util.js';

const EMOJI = new Set(['❤️', '😂', '👀', '🔥']);

/** 시간 칸은 서버가 올린 시각으로 정한다. 같은 칸에 다시 올리면 교체 */
export async function upload({ env, request, user, params: [roomId] }) {
  await membership(env, roomId, user.id);
  const type = request.headers.get('content-type');
  if (!['video/mp4', 'image/png'].includes(type)) fail(415, 'unsupported_type');
  const bytes = await readLimited(request);
  checkMedia(type, bytes);

  const { day, hour } = logSlot();
  const id = uuidv7();
  const key = `rooms/${roomId}/${day}/${id}.${type === 'video/mp4' ? 'mp4' : 'png'}`;
  await env.MEDIA.put(key, bytes, { httpMetadata: { contentType: type } });

  const slot = [roomId, user.id, day, hour];
  let replaced;
  try {
    // batch는 하나의 트랜잭션이라 교체 중에 칸이 비거나 두 개가 되지 않는다
    [replaced] = await env.DB.batch([
      env.DB.prepare('DELETE FROM posts WHERE room_id = ? AND user_id = ? AND day = ? AND hour = ? RETURNING r2_key').bind(...slot),
      env.DB.prepare(
        'INSERT INTO posts (id, room_id, user_id, day, hour, type, size, r2_key, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)',
      ).bind(id, ...slot, type, bytes.length, key, now()),
    ]);
  } catch (error) {
    await env.MEDIA.delete(key);
    throw error;
  }
  for (const old of replaced.results) await env.MEDIA.delete(old.r2_key);
  return json({ id, day, hour, type, size: bytes.length }, 201);
}

export async function listDays({ env, user, params: [roomId] }) {
  await membership(env, roomId, user.id);
  const { results } = await env.DB.prepare(
    `SELECT day, COUNT(*) AS count, SUM(size) AS size FROM posts
     WHERE room_id = ? AND day >= ? GROUP BY day ORDER BY day DESC`,
  ).bind(roomId, oldestKeptDay()).all();
  const today = logSlot().day;
  return json({
    today,
    days: results.map((r) => ({
      ...r,
      finished: r.day < today,
      daysLeft: r.day < today ? daysLeft(r.day) : null,
    })),
  });
}

export async function listPosts({ env, url, user, params: [roomId] }) {
  await membership(env, roomId, user.id);
  const day = url.searchParams.get('day') ?? logSlot().day;
  if (!/^\d{4}-\d{2}-\d{2}$/.test(day) || day < oldestKeptDay()) fail(400, 'invalid_day');
  const filter = 'p.room_id = ? AND p.day = ?';
  const [posts, reactions] = await env.DB.batch([
    env.DB.prepare(
      `SELECT p.id, p.hour, p.type, p.size, p.created_at, u.public_id, m.nickname, p.user_id,
         (SELECT COUNT(*) FROM comments c WHERE c.post_id = p.id) AS comment_count
       FROM posts p JOIN users u ON u.id = p.user_id
       LEFT JOIN members m ON m.room_id = p.room_id AND m.user_id = p.user_id
       WHERE ${filter} ORDER BY p.created_at, p.id`,
    ).bind(roomId, day),
    env.DB.prepare(
      `SELECT x.post_id, x.emoji, COUNT(*) AS count, MAX(x.user_id = ?) AS mine
       FROM reactions x JOIN posts p ON p.id = x.post_id WHERE ${filter} GROUP BY x.post_id, x.emoji`,
    ).bind(user.id, roomId, day),
  ]);
  return json({
    day,
    posts: posts.results.map((p) => ({
      id: p.id,
      hour: p.hour,
      type: p.type,
      size: p.size,
      createdAt: p.created_at,
      publicId: p.public_id,
      nickname: p.nickname,
      mine: p.user_id === user.id,
      commentCount: p.comment_count,
      reactions: reactions.results
        .filter((r) => r.post_id === p.id)
        .map((r) => ({ emoji: r.emoji, count: r.count, mine: Boolean(r.mine) })),
    })),
  });
}

/** 게시물이 있고 내가 그 방에 있을 때만 */
async function visiblePost(env, postId, userId) {
  const post = await env.DB.prepare(
    `SELECT p.id, p.user_id, p.r2_key, p.type FROM posts p
     JOIN members m ON m.room_id = p.room_id AND m.user_id = ? WHERE p.id = ? AND p.day >= ?`,
  ).bind(userId, postId, oldestKeptDay()).first();
  return post ?? fail(404, 'post_not_found');
}

export async function download({ env, request, user, params: [postId] }) {
  const post = await visiblePost(env, postId, user.id);
  const object = await env.MEDIA.get(post.r2_key, { range: request.headers });
  if (!object) fail(404, 'post_not_found');
  const headers = new Headers({
    'content-type': post.type,
    'accept-ranges': 'bytes',
    'cache-control': 'private, max-age=86400',
    'x-content-type-options': 'nosniff',
  });
  // 영상 재생기의 탐색을 위한 부분 요청
  if (request.headers.has('range') && object.range) {
    const offset = object.range.offset ?? object.size - object.range.suffix;
    const length = object.range.length ?? object.size - offset;
    headers.set('content-range', `bytes ${offset}-${offset + length - 1}/${object.size}`);
    headers.set('content-length', String(length));
    return new Response(object.body, { status: 206, headers });
  }
  headers.set('content-length', String(object.size));
  return new Response(object.body, { headers });
}

export async function removePost({ env, user, params: [postId] }) {
  const post = await visiblePost(env, postId, user.id);
  if (post.user_id !== user.id) fail(403, 'not_yours');
  await env.MEDIA.delete(post.r2_key);
  await env.DB.prepare('DELETE FROM posts WHERE id = ?').bind(postId).run();
  return json({ ok: true });
}

export async function listComments({ env, user, params: [postId] }) {
  await visiblePost(env, postId, user.id);
  const { results } = await env.DB.prepare(
    `SELECT c.id, c.body, c.created_at, c.user_id, u.public_id, m.nickname FROM comments c
     JOIN posts p ON p.id = c.post_id JOIN users u ON u.id = c.user_id
     LEFT JOIN members m ON m.room_id = p.room_id AND m.user_id = c.user_id
     WHERE c.post_id = ? ORDER BY c.id LIMIT 200`,
  ).bind(postId).all();
  return json({
    comments: results.map((c) => ({
      id: c.id, text: c.body, createdAt: c.created_at, publicId: c.public_id, nickname: c.nickname, mine: c.user_id === user.id,
    })),
  });
}

export async function addComment({ env, request, user, params: [postId] }) {
  await visiblePost(env, postId, user.id);
  const body = text((await readJson(request)).text, 300, 'invalid_comment');
  const id = uuidv7();
  await env.DB.prepare('INSERT INTO comments (id, post_id, user_id, body, created_at) VALUES (?, ?, ?, ?, ?)')
    .bind(id, postId, user.id, body, now()).run();
  return json({ id }, 201);
}

export async function removeComment({ env, user, params: [commentId] }) {
  const result = await env.DB.prepare(
    `DELETE FROM comments WHERE id = ?1 AND user_id = ?2 AND EXISTS (
       SELECT 1 FROM posts p JOIN members m ON m.room_id = p.room_id AND m.user_id = ?2 WHERE p.id = comments.post_id)`,
  ).bind(commentId, user.id).run();
  if (!result.meta.changes) fail(404, 'comment_not_found');
  return json({ ok: true });
}

export async function react({ env, request, user, params: [postId] }) {
  await visiblePost(env, postId, user.id);
  const { emoji } = await readJson(request);
  if (!EMOJI.has(emoji)) fail(400, 'invalid_emoji');
  const sql = request.method === 'PUT'
    ? 'INSERT OR IGNORE INTO reactions (post_id, user_id, emoji) VALUES (?, ?, ?)'
    : 'DELETE FROM reactions WHERE post_id = ? AND user_id = ? AND emoji = ?';
  await env.DB.prepare(sql).bind(postId, user.id, emoji).run();
  return json({ ok: true });
}
