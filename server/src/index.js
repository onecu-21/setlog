import { authenticate, bindDevice, challenge, deviceLogin } from './auth.js';
import { cleanup } from './cleanup.js';
import { assetLinks, downloadApk, downloadLatest, invitePage } from './pages.js';
import * as posts from './posts.js';
import * as rooms from './rooms.js';
import * as users from './users.js';
import { fail, HttpError, json } from './util.js';

export { ChatRoom } from './chat.js';

const ID = '([0-9a-f-]{36})';
const route = (method, pattern, handler, open = false) => ({ method, regex: new RegExp(`^${pattern}$`), handler, open });

const routes = [
  route('GET', '/\\.well-known/assetlinks\\.json', assetLinks, true),
  route('GET', '/i/([^/]+)', invitePage, true),
  route('GET', '/download/setlog\\.apk', downloadLatest, true),
  route('GET', '/download/(setlog-[0-9]+\\.[0-9]+\\.apk)', downloadApk, true),
  route('POST', '/auth/challenge', challenge, true),
  route('POST', '/auth/device', deviceLogin, true),
  route('POST', '/me/device-key', bindDevice),
  route('POST', '/auth/logout', users.logout),
  route('GET', '/me', users.me),
  route('GET', '/me/public-id/check', users.checkPublicId),
  route('PUT', '/me/public-id', users.setPublicId),
  route('PUT', '/me/push-token', users.setPushToken),
  route('GET', '/rooms', rooms.listRooms),
  route('POST', '/rooms', rooms.createRoom),
  route('POST', '/rooms/join', rooms.joinRoom),
  route('GET', '/invites/([A-Za-z0-9_-]{8,64})', rooms.previewInvite),
  route('GET', `/rooms/${ID}/members`, rooms.listMembers),
  route('PATCH', `/rooms/${ID}/me`, rooms.updateMembership),
  route('DELETE', `/rooms/${ID}/me`, rooms.leaveRoom),
  route('POST', `/rooms/${ID}/invite`, rooms.reissueInvite),
  route('GET', `/rooms/${ID}/messages`, rooms.listMessages),
  route('GET', `/rooms/${ID}/ws`, rooms.openChat),
  route('PUT', `/rooms/${ID}/posts`, posts.upload),
  route('GET', `/rooms/${ID}/posts`, posts.listPosts),
  route('GET', `/rooms/${ID}/days`, posts.listDays),
  route('GET', `/posts/${ID}/file`, posts.download),
  route('DELETE', `/posts/${ID}`, posts.removePost),
  route('GET', `/posts/${ID}/comments`, posts.listComments),
  route('POST', `/posts/${ID}/comments`, posts.addComment),
  route('PUT', `/posts/${ID}/reactions`, posts.react),
  route('DELETE', `/posts/${ID}/reactions`, posts.react),
  route('DELETE', `/comments/${ID}`, posts.removeComment),
];

export default {
  async fetch(request, env, ctx) {
    try {
      const url = new URL(request.url);
      // 다운로드 전용 주소에서는 최신 설치 파일만 준다 (API는 열지 않음)
      if (url.hostname === env.DOWNLOAD_HOST) {
        if (request.method !== 'GET' || !['/', '/setlog.apk'].includes(url.pathname)) fail(404, 'not_found');
        return await downloadLatest({ env });
      }
      for (const { method, regex, handler, open } of routes) {
        const match = method === request.method && regex.exec(url.pathname);
        if (!match) continue;
        const user = open ? null : await authenticate(env, request);
        return await handler({ env, ctx, request, url, user, params: match.slice(1) });
      }
      fail(404, 'not_found');
    } catch (error) {
      if (error instanceof HttpError) return json({ error: error.code, message: error.detail }, error.status);
      console.error(error.stack ?? error);
      return json({ error: 'server_error' }, 500);
    }
  },

  async scheduled(event, env, ctx) {
    ctx.waitUntil(cleanup(env));
  },
};
