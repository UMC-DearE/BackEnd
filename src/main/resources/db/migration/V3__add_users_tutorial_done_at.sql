-- 튜토리얼 완료(또는 건너뛰기) 시각. NULL이면 튜토리얼 노출 대상
ALTER TABLE users ADD COLUMN tutorial_done_at DATETIME(6) NULL;

-- 기존 회원은 튜토리얼 대상에서 제외
UPDATE users SET tutorial_done_at = NOW(6);
