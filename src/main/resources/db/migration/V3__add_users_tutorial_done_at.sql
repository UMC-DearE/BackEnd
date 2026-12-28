-- 튜토리얼 완료(또는 건너뛰기) 시각. NULL이면 튜토리얼 노출 대상
-- MySQL DDL은 롤백되지 않으므로, 기존 회원 백필은 V4로 분리한다
ALTER TABLE users ADD COLUMN tutorial_done_at DATETIME(6) NULL;
