-- 초대 링크에 쓰는 64자 무작위 값. 직접 입력하는 8자리 코드와 별개
ALTER TABLE rooms ADD COLUMN invite_token TEXT;
UPDATE rooms SET invite_token = lower(hex(randomblob(32)));
CREATE UNIQUE INDEX rooms_invite_token ON rooms(invite_token);
