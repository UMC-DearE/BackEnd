package com.deare.backend.domain.trial.exception;

import com.deare.backend.global.common.exception.BaseErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum TrialErrorCode implements BaseErrorCode {

    TRIAL_RESULT_NOT_FOUND(
            HttpStatus.NOT_FOUND,
            "TRIAL_40401",
            "체험 결과가 없거나 만료되었습니다."
    ),

    TRIAL_RESULT_SAVE_FAILED(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "TRIAL_50001",
            "체험 결과 저장에 실패했습니다."
    ),

    TRIAL_RESULT_CORRUPTED(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "TRIAL_50003",
            "체험 결과를 읽는 중 오류가 발생했습니다."
    ),

    TRIAL_DAILY_LIMIT_EXCEEDED(
            HttpStatus.TOO_MANY_REQUESTS,
            "TRIAL_42901",
            "오늘 체험 횟수를 다 썼어요."
    ),

    TRIAL_USAGE_CHECK_FAILED(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "TRIAL_50002",
            "체험 사용량 확인 중 오류가 발생했습니다."
    );

    private final HttpStatus status;
    private final String code;
    private final String message;
}
