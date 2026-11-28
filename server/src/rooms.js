import { deletePrefix } from './cleanup.js';
import { findRoomByInvite, inviteToken } from './invite.js';
import { fail, inviteCode, json, logSlot, now, readJson, text, uuidv7 } from './util.js';

const nickname = (value) => text(value, 12, 'invalid_nickname');
const requirePublicId = (user) => user.public_id || fail(403, 'public_id_required');

export async function membership(env, roomId, userId) {
  const row = await env.DB.prepare(
    `SELECT r.id, r.name, r.invite_code, r.invite_token, r.owner_id, m.nickname, m.notify
     FROM members m JOIN rooms r ON r.id = m.room_id WHERE m.room_id = ? AND m.user_id = ?`,
  ).bind(roomId, userId).first();
  // 방이 있는지도 알려 주지 않는다
  return row ?? fail(404, 'room_not_found');
}

const roomView = (room, userId) => ({
  id: room.id,
  name: room.name,
  inviteCode: room.invite_code,
  inviteToken: room.invite_token,
  isOwner: room.owner_id === userId,
  nickname: room.nickname,
  notify: Boolean(room.notify),
});

export async function listRooms({ env, user }) {
  const { day, hour } = logSlot();
  const { results } = await env.DB.prepare(
    `SELECT r.id, r.name, r.invite_code, r.invite_token, r.owner_id, m.nickname, m.notify,
       (SELECT COUNT(*) FROM members x WHERE x.room_id = r.id) AS member_count,
       (SELECT COUNT(*) FROM posts p WHERE p.room_id = r.id AND p.day = ? AND p.hour = ?) AS posted_now
     FROM members m JOIN rooms r ON r.id = m.room_id WHERE m.user_id = ? ORDER BY m.joined_at, m.rowid`,
  ).bind(day, hour, user.id).all();
  return json({
    day,
    hour,
    rooms: results.map((r) => ({ ...roomView(r, user.id), memberCount: r.member_count, postedNow: r.posted_now })),
  });
}

export async function createRoom({ env, request, user }) {
  requirePublicId(user);
  const body = await readJson(request);
  const name = text(body.name, 30, 'invalid_room_name');
  const nick = nickname(body.nickname);
  const id = uuidv7();
  await env.DB.batch([
    env.DB.prepare('INSERT INTO rooms (id, name, invite_code, invite_token, owner_id, created_at) VALUES (?, ?, ?, ?, ?, ?)')
      .bind(id, name, inviteCode(), inviteToken(), user.id, now()),
    env.DB.prepare('INSERT INTO members (room_id, user_id, nickname, joined_at) VALUES (?, ?, ?, ?)')
      .bind(id, user.id, nick, now()),
  ]);
  return json(roomView(await membership(env, id, user.id), user.id), 201);
}

const requireInvite = async (env, value) => (await findRoomByInvite(env, value)) ?? fail(404, 'invite_not_found');

export async function previewInvite({ env, params: [code] }) {
  const room = await requireInvite(env, code);
  const row = await env.DB.prepare('SELECT COUNT(*) AS count FROM members WHERE room_id = ?').bind(room.id).first();
  return json({ name: room.name, memberCount: row.count });
}

export async function joinRoom({ env, request, user }) {
  requirePublicId(user);
  const body = await readJson(request);
  const room = await requireInvite(env, body.code);
  const nick = nickname(body.nickname);
  try {
    await env.DB.prepare(
      'INSERT INTO members (room_id, user_id, nickname, joined_at) VALUES (?, ?, ?, ?) ON CONFLICT(room_id, user_id) DO NOTHING',
    ).bind(room.id, user.id, nick, now()).run();
  } catch (error) {
    if (String(error.message).includes('UNIQUE')) fail(409, 'nickname_taken');
    throw error;
  }
  return json(roomView(await membership(env, room.id, user.id), user.id));
}

export async function listMembers({ env, user, params: [roomId] }) {
  const room = await membership(env, roomId, user.id);
  const { results } = await env.DB.prepare(
    `SELECT u.public_id, m.nickname, m.user_id FROM members m JOIN users u ON u.id = m.user_id
     WHERE m.room_id = ? ORDER BY m.joined_at, m.rowid`,
  ).bind(roomId).all();
  return json({
    members: results.map((r) => ({ publicId: r.public_id, nickname: r.nickname, isOwner: r.user_id === room.owner_id })),
  });
}

export async function updateMembership({ env, request, user, params: [roomId] }) {
  await membership(env, roomId, user.id);
  const body = await readJson(request);
  const nick = body.nickname === undefined ? null : nickname(body.nickname);
  if (body.notify !== undefined && typeof body.notify !== 'boolean') fail(400, 'invalid_notify');
  const notify = body.notify === undefined ? null : Number(body.notify);
  try {
    await env.DB.prepare(
      'UPDATE members SET nickname = COALESCE(?, nickname), notify = COALESCE(?, notify) WHERE room_id = ? AND user_id = ?',
    ).bind(nick, notify, roomId, user.id).run();
  } catch (error) {
    if (String(error.message).includes('UNIQUE')) fail(409, 'nickname_taken');
    throw error;
  }
  return json(roomView(await membership(env, roomId, user.id), user.id));
}

export async function reissueInvite({ env, user, params: [roomId] }) {
  const room = await membership(env, roomId, user.id);
  if (room.owner_id !== user.id) fail(403, 'owner_only');
  const code = inviteCode();
  const token = inviteToken();
  await env.DB.prepare('UPDATE rooms SET invite_code = ?, invite_token = ? WHERE id = ?').bind(code, token, roomId).run();
  return json({ inviteCode: code, inviteToken: token });
}

export async function leaveRoom({ env, user, params: [roomId] }) {
  await membership(env, roomId, user.id);
  await env.DB.batch([
    env.DB.prepare('DELETE FROM members WHERE room_id = ? AND user_id = ?').bind(roomId, user.id),
    // 방장이 나가면 가장 먼저 들어온 사람에게 넘긴다
    env.DB.prepare(
      `UPDATE rooms SET owner_id = (SELECT user_id FROM members WHERE room_id = ?1 ORDER BY joined_at, rowid LIMIT 1)
       WHERE id = ?1 AND owner_id = ?2 AND EXISTS (SELECT 1 FROM members WHERE room_id = ?1)`,
    ).bind(roomId, user.id),
  ]);
  const left = await env.DB.prepare('SELECT 1 FROM members WHERE room_id = ? LIMIT 1').bind(roomId).first();
  if (!left) {
    await deletePrefix(env, `rooms/${roomId}/`);
    await env.DB.prepare('DELETE FROM rooms WHERE id = ?').bind(roomId).run();
  }
  return json({ ok: true });
}

export async function listMessages({ env, url, user, params: [roomId] }) {
  await membership(env, roomId, user.id);
  const before = url.searchParams.get('before') ?? '~';
  const { results } = await env.DB.prepare(
    `SELECT x.id, u.public_id, m.nickname, x.body, x.created_at FROM messages x
     JOIN users u ON u.id = x.user_id LEFT JOIN members m ON m.room_id = x.room_id AND m.user_id = x.user_id
     WHERE x.room_id = ? AND x.id < ? AND x.created_at > ? ORDER BY x.id DESC LIMIT 50`,
  ).bind(roomId, before, now() - 30 * 86400).all();
  return json({
    messages: results.reverse().map((r) => ({
      id: r.id, publicId: r.public_id, nickname: r.nickname, text: r.body, createdAt: r.created_at,
    })),
  });
}

export async function openChat({ env, request, user, params: [roomId] }) {
  await membership(env, roomId, user.id);
  if (request.headers.get('upgrade')?.toLowerCase() !== 'websocket') fail(426, 'websocket_required');
  const headers = new Headers(request.headers);
  headers.delete('authorization');
  headers.set('x-room-id', roomId);
  headers.set('x-user-id', user.id);
  headers.set('x-session', user.tokenHash);
  return env.CHAT.get(env.CHAT.idFromName(roomId)).fetch(new Request(request.url, { headers }));
}
