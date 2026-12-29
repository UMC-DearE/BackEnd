-- 기존 회원은 튜토리얼 대상에서 제외 (재실행해도 이미 기록된 완료 시각은 유지)
UPDATE users SET tutorial_done_at = NOW(6) WHERE tutorial_done_at IS NULL;
