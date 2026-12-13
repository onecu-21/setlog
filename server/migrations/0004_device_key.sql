-- Google 로그인 대신 기기 하드웨어 키로 인증
-- auth_id: 공개키의 SHA-256. 아직 키를 등록하지 않은 예전 가입자는 이전 값이 남아 있다
-- (이름을 바꾸면 users_limit 트리거의 참조도 함께 바뀐다)
ALTER TABLE users RENAME COLUMN google_sub TO auth_id;
ALTER TABLE users ADD COLUMN public_key TEXT;

-- 한 번만 쓰는 서명 요청 값
CREATE TABLE challenges (
  value       TEXT PRIMARY KEY,
  expires_at  INTEGER NOT NULL
);

-- 휴대폰을 바꾸거나 앱을 지운 사람에게 운영자가 발급하는 일회용 코드
CREATE TABLE recovery_codes (
  code_hash   TEXT PRIMARY KEY,
  user_id     TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  expires_at  INTEGER NOT NULL
);
