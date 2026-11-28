-- 서비스 전체 가입자는 7명까지. 이미 가입한 사람의 재로그인은 막지 않는다
CREATE TRIGGER users_limit
BEFORE INSERT ON users
WHEN (SELECT COUNT(*) FROM users) >= 7
  AND NOT EXISTS (SELECT 1 FROM users WHERE google_sub = NEW.google_sub)
BEGIN
  SELECT RAISE(ABORT, 'user_limit');
END;
