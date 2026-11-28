import { DurableObject } from 'cloudflare:workers';
import { sendPush } from './push.js';
import { now, uuidv7 } from './util.js';

const MAX_CHARS = 1000;

/** 방 하나당 하나. Hibernation API를 써서 조용한 동안에는 과금 시간이 쌓이지 않는다 */
export class ChatRoom extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair('ping', 'pong'));
  }

  // Worker가 로그인과 방 참여를 확인한 뒤에만 호출한다
  async fetch(request) {
    const [client, server] = Object.values(new WebSocketPair());
    this.ctx.acceptWebSocket(server);
    server.serializeAttachment({
      roomId: request.headers.get('x-room-id'),
      userId: request.headers.get('x-user-id'),
      session: request.headers.get('x-session'),
    });
    return new Response(null, { status: 101, webSocket: client });
  }

  async webSocketMessage(ws, raw) {
    const { roomId, userId, session } = ws.deserializeAttachment();
    let body;
    try {
      body = JSON.parse(raw).text.trim();
    } catch {
      return ws.send(JSON.stringify({ error: 'invalid_message' }));
    }
    if (!body || [...body].length > MAX_CHARS) return ws.send(JSON.stringify({ error: 'invalid_message' }));

    // 지금 로그인 상태이고 방에 남아 있는 세션만 보내고 받을 수 있다
    const { results } = await this.env.DB.prepare(
      `SELECT s.token_hash, m.user_id, m.nickname, u.public_id FROM members m
       JOIN sessions s ON s.user_id = m.user_id JOIN users u ON u.id = m.user_id
       WHERE m.room_id = ? AND s.expires_at > ?`,
    ).bind(roomId, now()).all();
    const allowed = new Set(results.map((r) => r.token_hash));
    const sender = results.find((r) => r.token_hash === session && r.user_id === userId);
    if (!sender) return ws.close(4003, 'not_allowed');

    const message = { id: uuidv7(), publicId: sender.public_id, nickname: sender.nickname, text: body, createdAt: now() };
    await this.env.DB.prepare('INSERT INTO messages (id, room_id, user_id, body, created_at) VALUES (?, ?, ?, ?, ?)')
      .bind(message.id, roomId, userId, body, message.createdAt).run();

    const payload = JSON.stringify({ message });
    const online = new Set([userId]);
    for (const socket of this.ctx.getWebSockets()) {
      const peer = socket.deserializeAttachment();
      try {
        if (!allowed.has(peer.session)) socket.close(4003, 'not_allowed');
        else {
          socket.send(payload);
          online.add(peer.userId);
        }
      } catch {
        // 이미 닫히는 중인 연결
      }
    }
    this.ctx.waitUntil(
      sendPush(this.env, roomId, online, { type: 'chat', roomId, title: sender.nickname, body: [...body].slice(0, 100).join('') })
        .catch((e) => console.error('push', e.message)),
    );
  }

  webSocketClose(ws, code) {
    try {
      ws.close(code === 1005 || code === 1006 ? 1000 : code);
    } catch {
      // 이미 닫힘
    }
  }
}
