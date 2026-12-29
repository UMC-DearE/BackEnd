package com.deare.backend.api.trial.controller;

import com.deare.backend.api.trial.dto.response.TrialAnalyzeResponseDTO;
import com.deare.backend.api.trial.service.TrialAnalyzeService;
import com.deare.backend.domain.trial.exception.TrialErrorCode;
import com.deare.backend.global.auth.cookie.CookieProvider;
import com.deare.backend.global.auth.jwt.JwtProperties;
import com.deare.backend.global.auth.signupToken.SignupTokenProperties;
import com.deare.backend.global.common.exception.GeneralException;
import com.deare.backend.global.common.exception.GlobalExceptionHandler;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TrialAnalyzeControllerTest {

    private static final String URL = "/trial/analyze"; // standalone이라 /api/v1 prefix 없음
    private static final String VALID_TRIAL_ID = "11111111-1111-1111-1111-111111111111";

    private TrialAnalyzeService trialAnalyzeService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        trialAnalyzeService = mock(TrialAnalyzeService.class);
        CookieProvider cookieProvider = new CookieProvider(mock(JwtProperties.class), mock(SignupTokenProperties.class));
        mockMvc = MockMvcBuilders.standaloneSetup(new TrialAnalyzeController(trialAnalyzeService, cookieProvider))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void 쿠키가_없으면_새_trial_id를_발급하고_분석한다() throws Exception {
        givenAnalyzeSuccess();

        MvcResult result = mockMvc.perform(multipart(URL).param("text", "편지 내용"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.trialToken").value("token"))
                .andReturn();

        String setCookie = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertThat(setCookie)
                .startsWith("trial_id=")
                .contains("HttpOnly", "Secure", "Path=/api/v1/trial", "SameSite=None");

        String issuedId = setCookie.substring("trial_id=".length(), setCookie.indexOf(';'));
        assertThat(UUID.fromString(issuedId)).isNotNull();
        verify(trialAnalyzeService).analyze(any(), eq(issuedId), eq("127.0.0.1"));
    }

    @Test
    void 유효한_쿠키가_있으면_그대로_쓰고_재발급하지_않는다() throws Exception {
        givenAnalyzeSuccess();

        mockMvc.perform(multipart(URL).param("text", "편지 내용")
                        .cookie(new Cookie("trial_id", VALID_TRIAL_ID)))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));

        verify(trialAnalyzeService).analyze(any(), eq(VALID_TRIAL_ID), anyString());
    }

    @Test
    void 형식이_잘못된_쿠키는_거절하지_않고_재발급한다() throws Exception {
        givenAnalyzeSuccess();

        mockMvc.perform(multipart(URL).param("text", "편지 내용")
                        .cookie(new Cookie("trial_id", "not-a-uuid")))
                .andExpect(status().isOk())
                .andExpect(header().exists(HttpHeaders.SET_COOKIE));

        ArgumentCaptor<String> trialId = ArgumentCaptor.forClass(String.class);
        verify(trialAnalyzeService).analyze(any(), trialId.capture(), anyString());
        assertThat(trialId.getValue()).isNotEqualTo("not-a-uuid");
    }

    @Test
    void Swagger처럼_빈_images_문자열이_와도_텍스트로_분석한다() throws Exception {
        givenAnalyzeSuccess();

        // Swagger UI는 파일 칸을 비워두면 파일이 아니라 빈 문자열 파트(images=)를 보낸다
        mockMvc.perform(multipart(URL).param("images", "").param("text", "편지 내용"))
                .andExpect(status().isOk());

        verify(trialAnalyzeService).analyze(any(), anyString(), anyString());
    }

    @Test
    void images에_파일이_아닌_문자열이_오면_조용히_무시하지_않고_400() throws Exception {
        // 파일 대신 문자열이 오면(Swagger 파일 배열 전송 오류 등) 텍스트만 분석되지 않도록 막는다
        mockMvc.perform(multipart(URL).param("images", "[object File]").param("text", "편지 내용"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(trialAnalyzeService);
    }

    @Test
    void 이미지가_4장이면_서비스를_호출하지_않고_400() throws Exception {
        var request = multipart(URL);
        for (int i = 0; i < 4; i++) {
            request.file(new MockMultipartFile("images", "a" + i + ".jpg", "image/jpeg", new byte[]{1}));
        }

        mockMvc.perform(request).andExpect(status().isBadRequest());

        verifyNoInteractions(trialAnalyzeService);
    }

    @Test
    void 한도_초과면_429와_메시지를_내려주고_쿠키는_발급된다() throws Exception {
        when(trialAnalyzeService.analyze(any(), anyString(), anyString()))
                .thenThrow(new GeneralException(TrialErrorCode.TRIAL_DAILY_LIMIT_EXCEEDED));

        mockMvc.perform(multipart(URL).param("text", "편지 내용"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.message").value("오늘 체험 횟수를 다 썼어요."))
                .andExpect(header().exists(HttpHeaders.SET_COOKIE));
    }

    private void givenAnalyzeSuccess() {
        when(trialAnalyzeService.analyze(any(), anyString(), anyString()))
                .thenReturn(new TrialAnalyzeResponseDTO("token", null, "요약", List.of()));
    }
}
