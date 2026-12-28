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
    );

    private final HttpStatus status;
    private final String code;
    private final String message;
}
