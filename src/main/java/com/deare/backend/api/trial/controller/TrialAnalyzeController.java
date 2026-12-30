package com.deare.backend.api.trial.controller;

import com.deare.backend.api.trial.dto.request.TrialAnalyzeRequestDTO;
import com.deare.backend.api.trial.dto.response.TrialAnalyzeResponseDTO;
import com.deare.backend.api.trial.service.TrialAnalyzeService;
import com.deare.backend.global.auth.cookie.CookieProvider;
import com.deare.backend.global.common.response.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.multipart.MultipartFile;

import java.beans.PropertyEditorSupport;
import java.util.UUID;

@Tag(name = "Trial", description = "비로그인 편지 분석 체험 API")
@ConditionalOnProperty(name = {"ocr.enabled", "aws.s3.enabled"}, havingValue = "true")
@RestController
@RequiredArgsConstructor
@RequestMapping("/trial")
public class TrialAnalyzeController {

    private final TrialAnalyzeService trialAnalyzeService;
    private final CookieProvider cookieProvider;

    /**
     * Swagger UI 등은 파일 칸을 비워두면 파일이 아닌 빈 문자열 파트(images=)를 보낸다.
     * 빈 문자열만 "파일 없음(null)"으로 바인딩하고(nonEmptyImages()에서 걸러짐),
     * 내용이 있는 문자열(예: "[object File]")은 파일이 제대로 전송되지 않은 것이므로 바인딩 에러(400)로 둔다.
     * → 조용히 무시하면 이미지 대신 텍스트만 분석되는 문제가 숨겨진다.
     */
    @InitBinder("trialAnalyzeRequestDTO")
    public void ignoreEmptyStringForImages(WebDataBinder binder) {
        binder.registerCustomEditor(MultipartFile.class, new PropertyEditorSupport() {
            @Override
            public void setAsText(String text) {
                if (text != null && !text.isBlank()) {
                    throw new IllegalArgumentException("images에는 파일만 보낼 수 있습니다.");
                }
                setValue(null);
            }
        });
    }

    @PostMapping(value = "/analyze", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(
            summary = "비로그인 편지 분석 체험",
            description = "로그인 없이 편지 이미지(최대 3장) 또는 텍스트(최대 5000자) 중 하나로 편지를 분석합니다. "
                    + "trial_id 쿠키 + IP 기준 하루 2회까지 가능하며, 결과는 trialToken으로 24시간 보관됩니다."
    )
    public ApiResponse<TrialAnalyzeResponseDTO> analyze(
            @Valid @ModelAttribute TrialAnalyzeRequestDTO request,
            @CookieValue(name = CookieProvider.TRIAL_ID_COOKIE_NAME, required = false) String trialIdCookie,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
        // 쿠키가 없거나 형식이 잘못됐으면 거절하지 않고 새로 발급한다.
        // (서비스에서 예외가 나도 쿠키는 내려가야 다음 요청에 같은 trial_id가 쓰이므로 서비스 호출 전에 설정)
        String trialId = trialIdCookie;
        if (!isValidUuid(trialId)) {
            trialId = UUID.randomUUID().toString();
            httpResponse.addHeader(HttpHeaders.SET_COOKIE, cookieProvider.createTrialIdCookie(trialId).toString());
        }

        String ip = httpRequest.getRemoteAddr();

        return ApiResponse.success(trialAnalyzeService.analyze(request, trialId, ip));
    }

    private boolean isValidUuid(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        try {
            UUID.fromString(value);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
