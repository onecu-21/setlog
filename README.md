# setlog

English · [한국어](README.ko-KR.md)

An Android vlog app where a few friends record their day, one hour at a time.
A personal project inspired by how SETLOG (셋로그) is used; it is not affiliated with that service.

Get the installer from [Releases](https://github.com/onecu-21/setlog/releases). It needs Android 10 or later, and the original operator's server accepts only 7 users. The app's interface is in Korean.

## Features

- Google sign-in, display ID, per-room nicknames (7 users across the whole service)
- Invite codes and invite links
- One video (H.264, 10 s, up to FHD) or photo (PNG) per hourly slot, up to 10 MB per file
- A day runs from 4:00 AM to 3:59 AM the next day (Korea time)
- Split view per friend, comments, emoji reactions
- Room chat (kept for 30 days)
- Save the past day as a ZIP (posts are kept for 7 days after the day ends)
- Recording reminders every hour or every 3 hours

Not there yet: message push notifications (server code only), a screen for changing the display ID, per-room chat notification settings, auto-edited videos (v2).

## Layout

| Folder | Contents |
|---|---|
| `app/` | Kotlin, Jetpack Compose, CameraX, Media3 |
| `server/` | Cloudflare Workers, D1, R2, Durable Objects |

## Running your own

The configuration in this repository points to the original operator's server. Replace it with your own values.

1. In Google Cloud, create an OAuth **web** client and an **Android** client (package name, signing SHA-1).
2. Create the resources in `server/`.
   ```sh
   npx wrangler d1 create setlog-db
   npx wrangler r2 bucket create setlog-videos
   ```
3. Change `database_id`, `GOOGLE_CLIENT_ID`, `ANDROID_PACKAGE` and `ANDROID_CERT_SHA256` in `server/wrangler.jsonc`.
4. Deploy.
   ```sh
   npm run db:remote
   npm run deploy
   ```
5. Change `SERVER_HOST` and `GOOGLE_WEB_CLIENT_ID` in `app/app/build.gradle.kts`, and the invite link's `android:host` in `AndroidManifest.xml`.

To distribute the installer from your server, upload it to R2 as `releases/setlog-1.0.apk`; it is then served at `/download/setlog-1.0.apk`.

The user limit is set in `server/migrations/0002_user_limit.sql`. For a database where it has already been applied, change it with a new migration.

## Development

```sh
# Server tests (run locally only)
cd server && npm install && npm test

# Build the app (Android SDK 37.1, the JDK bundled with Android Studio)
cd app && ./gradlew assembleDebug

# Release build (currently signed with the development key)
cd app && ./gradlew assembleRelease
```

## License

[Apache License 2.0](LICENSE)

The bundled IBM Plex Sans KR and IBM Plex Mono fonts are under the SIL Open Font License 1.1.
The full license texts are in `app/app/src/main/assets/licenses/`.
