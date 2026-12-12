# setlog

[English](README.md) · 한국어

친구 몇 명이 하루를 한 시간씩 남기는 안드로이드 브이로그 앱입니다.
SETLOG(셋로그)의 사용 방식에서 영감을 받은 개인 프로젝트이며, 해당 서비스와 관련이 없습니다.

설치 파일은 [Releases](https://github.com/onecu-21/setlog/releases)에서 받을 수 있습니다. Android 10 이상이 필요하고, 원 운영자의 서버는 가입자를 7명까지만 받습니다.

## 기능

- Google 로그인, 표시 ID, 방별 닉네임 (서비스 전체 가입자 7명 제한)
- 초대 코드와 초대 링크
- 시간 칸마다 영상(H.264, 10초, FHD 이하) 또는 사진(PNG) 하나, 파일당 10MB 이하
- 하루는 오전 4시부터 다음 날 3시 59분까지 (한국 시간)
- 친구별 분할 화면, 댓글, 이모지 반응
- 방 채팅 (30일 보관)
- 지난 하루를 ZIP으로 저장 (게시물은 하루가 끝난 뒤 7일 보관)
- 매시간 또는 3시간마다 촬영 알림

아직 없는 것: 메시지 푸시 알림(서버 코드만 있음), 표시 ID 변경 화면, 방별 채팅 알림 설정 화면, 자동 편집 영상(v2).

## 구성

| 폴더 | 내용 |
|---|---|
| `app/` | Kotlin, Jetpack Compose, CameraX, Media3 |
| `server/` | Cloudflare Workers, D1, R2, Durable Objects |

## 직접 운영하기

저장소의 설정값은 원 운영자의 서버를 가리킵니다. 자신의 값으로 바꿔 주세요.

1. Google Cloud에서 OAuth **웹** 클라이언트와 **Android** 클라이언트(패키지 이름, 서명 SHA-1)를 만듭니다.
2. `server/`에서 리소스를 만듭니다.
   ```sh
   npx wrangler d1 create setlog-db
   npx wrangler r2 bucket create setlog-videos
   ```
3. `server/wrangler.jsonc`의 `database_id`, `GOOGLE_CLIENT_ID`, `ANDROID_PACKAGE`, `ANDROID_CERT_SHA256`을 바꿉니다.
4. 배포합니다.
   ```sh
   npm run db:remote
   npm run deploy
   ```
5. `app/app/build.gradle.kts`의 `SERVER_HOST`, `GOOGLE_WEB_CLIENT_ID`와 `AndroidManifest.xml`의 초대 링크 `android:host`를 바꿉니다.

설치 파일을 서버에서 배포하려면 R2의 `releases/setlog-1.0.apk`처럼 올리면 `/download/setlog-1.0.apk`에서 받을 수 있습니다.

가입 인원은 `server/migrations/0002_user_limit.sql`에서 정합니다. 이미 적용한 DB는 새 마이그레이션으로 바꿔야 합니다.

## 개발

```sh
# 서버 테스트 (로컬에서만 실행)
cd server && npm install && npm test

# 앱 빌드 (Android SDK 37.1, JDK는 Android Studio 내장 버전)
cd app && ./gradlew assembleDebug

# 배포용 빌드 (지금은 개발용 키로 서명)
cd app && ./gradlew assembleRelease
```

## 라이선스

[Apache License 2.0](LICENSE)

앱에 포함된 IBM Plex Sans KR, IBM Plex Mono 글꼴은 SIL Open Font License 1.1을 따릅니다.
라이선스 전문은 `app/app/src/main/assets/licenses/`에 있습니다.
