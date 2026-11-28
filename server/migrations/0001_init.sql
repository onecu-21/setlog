-- 시각은 모두 유닉스 초, ID는 UUIDv7
CREATE TABLE users (
  id            TEXT PRIMARY KEY,          -- 내부 ID (API로 내보내지 않음)
  google_sub    TEXT NOT NULL UNIQUE,
  public_id     TEXT UNIQUE,               -- 표시 ID, 가입 직후에는 NULL
  public_id_at  INTEGER,                   -- 마지막으로 정한 시각
  created_at    INTEGER NOT NULL
);

CREATE TABLE sessions (
  token_hash  TEXT PRIMARY KEY,
  user_id     TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  push_token  TEXT,
  expires_at  INTEGER NOT NULL
);
CREATE INDEX sessions_user ON sessions(user_id);

CREATE TABLE rooms (
  id           TEXT PRIMARY KEY,
  name         TEXT NOT NULL,
  invite_code  TEXT NOT NULL UNIQUE,
  owner_id     TEXT NOT NULL REFERENCES users(id),
  created_at   INTEGER NOT NULL
);

CREATE TABLE members (
  room_id    TEXT NOT NULL REFERENCES rooms(id) ON DELETE CASCADE,
  user_id    TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  nickname   TEXT NOT NULL,
  notify     INTEGER NOT NULL DEFAULT 1,
  joined_at  INTEGER NOT NULL,
  PRIMARY KEY (room_id, user_id),
  UNIQUE (room_id, nickname)
);
CREATE INDEX members_user ON members(user_id);

CREATE TABLE posts (
  id          TEXT PRIMARY KEY,
  room_id     TEXT NOT NULL REFERENCES rooms(id) ON DELETE CASCADE,
  user_id     TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  day         TEXT NOT NULL,               -- 오전 4시에 시작하는 날짜 (KST)
  hour        INTEGER NOT NULL,            -- 0~23 (KST)
  type        TEXT NOT NULL,               -- video/mp4 | image/png
  size        INTEGER NOT NULL,
  r2_key      TEXT NOT NULL,
  created_at  INTEGER NOT NULL,
  UNIQUE (room_id, user_id, day, hour)
);
CREATE INDEX posts_room_day ON posts(room_id, day);
CREATE INDEX posts_day ON posts(day);

CREATE TABLE comments (
  id          TEXT PRIMARY KEY,
  post_id     TEXT NOT NULL REFERENCES posts(id) ON DELETE CASCADE,
  user_id     TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  body        TEXT NOT NULL,
  created_at  INTEGER NOT NULL
);
CREATE INDEX comments_post ON comments(post_id);

CREATE TABLE reactions (
  post_id  TEXT NOT NULL REFERENCES posts(id) ON DELETE CASCADE,
  user_id  TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  emoji    TEXT NOT NULL,
  PRIMARY KEY (post_id, user_id, emoji)
);

CREATE TABLE messages (
  id          TEXT PRIMARY KEY,
  room_id     TEXT NOT NULL REFERENCES rooms(id) ON DELETE CASCADE,
  user_id     TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  body        TEXT NOT NULL,
  created_at  INTEGER NOT NULL
);
CREATE INDEX messages_room ON messages(room_id, id);
CREATE INDEX messages_created ON messages(created_at);
