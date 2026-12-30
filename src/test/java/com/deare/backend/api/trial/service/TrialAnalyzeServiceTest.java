package com.deare.backend.api.trial.service;

import com.deare.backend.api.analyze.dto.response.AnalyzeLetterResponseDTO;
import com.deare.backend.api.analyze.dto.result.EmotionDTO;
import com.deare.backend.api.analyze.service.LetterAnalyzeService;
import com.deare.backend.api.trial.dto.request.TrialAnalyzeRequestDTO;
import com.deare.backend.api.trial.dto.response.TrialAnalyzeResponseDTO;
import com.deare.backend.domain.trial.dto.TrialResult;
import com.deare.backend.domain.trial.exception.TrialErrorCode;
import com.deare.backend.domain.trial.limit.TrialUsage;
import com.deare.backend.domain.trial.limit.TrialUsageLimiter;
import com.deare.backend.domain.trial.store.TrialResultStore;
import com.deare.backend.global.S3.service.S3Service;
import com.deare.backend.global.common.exception.GeneralException;
import com.deare.backend.global.external.feign.exception.ExternalApiErrorCode;
import com.deare.backend.global.external.feign.exception.ExternalApiException;
import com.deare.backend.global.external.gemini.adapter.ocr.OcrAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TrialAnalyzeServiceTest {

    private static final String TRIAL_ID = "11111111-1111-1111-1111-111111111111";
    private static final String IP = "1.2.3.4";
    private static final String TOKEN = "22222222-2222-2222-2222-222222222222";
    private static final String IMAGE_KEY = "trial/" + TOKEN + "/a.jpg";
    private static final String KEY_1 = "trial/" + TOKEN + "/1.jpg";
    private static final String KEY_2 = "trial/" + TOKEN + "/2.jpg";
    private static final byte[] JPEG_BYTES = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0x10};
    private static final byte[] PNG_BYTES = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0};
    private static final TrialUsage USAGE = new TrialUsage("cookieKey", "ipKey");

    @Mock private TrialUsageLimiter trialUsageLimiter;
    @Mock private TrialResultStore trialResultStore;
    @Mock private S3Service s3Service;
    @Mock private OcrAdapter ocrAdapter;
    @Mock private LetterAnalyzeService letterAnalyzeService;
    @InjectMocks private TrialAnalyzeService trialAnalyzeService;

    @Test
    void 텍스트_입력이면_OCR_없이_분석하고_결과를_저장한다() {
        givenReserved();
        when(letterAnalyzeService.analyzeWithoutUsageLimit("편지 내용")).thenReturn(analyzed());

        TrialAnalyzeResponseDTO response = trialAnalyzeService.analyze(textRequest("  편지 내용  "), TRIAL_ID, IP);

        assertThat(response.trialToken()).isEqualTo(TOKEN);
        assertThat(response.ocrText()).isNull();
        assertThat(response.summary()).isEqualTo("요약");
        assertThat(response.emotions()).hasSize(2);

        TrialResult saved = captureSaved();
        assertThat(saved.content()).isEqualTo("편지 내용");
        assertThat(saved.ocrText()).isNull();
        assertThat(saved.emotionIds()).containsExactly(1L, 2L);
        assertThat(saved.imageKeys()).isEmpty();
        verifyNoInteractions(s3Service, ocrAdapter);
        verify(trialUsageLimiter, never()).release(any());
    }

    @Test
    void 이미지_입력이면_S3_업로드와_OCR_후_분석한다() {
        givenReserved();
        when(s3Service.upload(any(MultipartFile.class), eq("trial/" + TOKEN)))
                .thenReturn(new S3Service.UploadedFile(IMAGE_KEY, "url"));
        when(ocrAdapter.ocr(anyString(), anyString())).thenReturn(" 손글씨 편지 ");
        when(letterAnalyzeService.analyzeWithoutUsageLimit("손글씨 편지")).thenReturn(analyzed());

        TrialAnalyzeResponseDTO response = trialAnalyzeService.analyze(imageRequest(image()), TRIAL_ID, IP);

        assertThat(response.ocrText()).isEqualTo("손글씨 편지");
        TrialResult saved = captureSaved();
        assertThat(saved.content()).isEqualTo("손글씨 편지");
        assertThat(saved.imageKeys()).containsExactly(IMAGE_KEY);
        verify(s3Service, never()).delete(anyString());
    }

    @Test
    void 이미지와_텍스트를_함께_보내면_차감하지_않고_400() {
        TrialAnalyzeRequestDTO request = imageRequest(image());
        request.setText("편지 내용");

        assertError(request, TrialErrorCode.TRIAL_INVALID_INPUT);
        verifyNoInteractions(trialUsageLimiter, s3Service, ocrAdapter, letterAnalyzeService);
    }

    @Test
    void 아무것도_보내지_않으면_차감하지_않고_400() {
        assertError(new TrialAnalyzeRequestDTO(), TrialErrorCode.TRIAL_INVALID_INPUT);
        verifyNoInteractions(trialUsageLimiter);
    }

    @Test
    void 빈_파일만_있으면_입력_없음으로_본다() {
        MockMultipartFile empty = new MockMultipartFile("images", "a.jpg", "image/jpeg", new byte[0]);

        assertError(imageRequest(empty), TrialErrorCode.TRIAL_INVALID_INPUT);
        verifyNoInteractions(trialUsageLimiter);
    }

    @Test
    void 이미지가_아닌_파일이면_차감하지_않고_400() {
        MockMultipartFile pdf = new MockMultipartFile("images", "a.pdf", "application/pdf", new byte[]{1});

        assertError(imageRequest(pdf), TrialErrorCode.TRIAL_INVALID_IMAGE_TYPE);
        verifyNoInteractions(trialUsageLimiter);
    }

    @Test
    void 한도_초과면_업로드와_AI_호출을_하지_않는다() {
        when(trialUsageLimiter.reserve(TRIAL_ID, IP))
                .thenThrow(new GeneralException(TrialErrorCode.TRIAL_DAILY_LIMIT_EXCEEDED));

        assertError(imageRequest(image()), TrialErrorCode.TRIAL_DAILY_LIMIT_EXCEEDED);
        verifyNoInteractions(s3Service, ocrAdapter, letterAnalyzeService, trialResultStore);
        verify(trialUsageLimiter, never()).release(any());
    }

    @Test
    void OCR_결과가_비어있으면_반납하고_업로드한_이미지를_지운다() {
        givenReserved();
        when(s3Service.upload(any(MultipartFile.class), anyString()))
                .thenReturn(new S3Service.UploadedFile(IMAGE_KEY, "url"));
        when(ocrAdapter.ocr(anyString(), anyString())).thenReturn("   ");

        assertError(imageRequest(image()), TrialErrorCode.TRIAL_CONTENT_NOT_RECOGNIZED);
        verify(trialUsageLimiter).release(USAGE);
        verify(s3Service).delete(IMAGE_KEY);
        verifyNoInteractions(letterAnalyzeService);
    }

    @Test
    void AI_분석이_실패하면_같은_예외를_던지고_반납_삭제하며_저장하지_않는다() {
        givenReserved();
        when(s3Service.upload(any(MultipartFile.class), anyString()))
                .thenReturn(new S3Service.UploadedFile(IMAGE_KEY, "url"));
        when(ocrAdapter.ocr(anyString(), anyString())).thenReturn("손글씨 편지");
        ExternalApiException aiError = new ExternalApiException(ExternalApiErrorCode.AI_TIMEOUT);
        when(letterAnalyzeService.analyzeWithoutUsageLimit(anyString())).thenThrow(aiError);

        assertThatThrownBy(() -> trialAnalyzeService.analyze(imageRequest(image()), TRIAL_ID, IP))
                .isSameAs(aiError);
        verify(trialUsageLimiter).release(USAGE);
        verify(s3Service).delete(IMAGE_KEY);
        verify(trialResultStore, never()).save(anyString(), any());
    }

    @Test
    void Redis_저장이_실패해도_반납한다() {
        givenReserved();
        when(letterAnalyzeService.analyzeWithoutUsageLimit(anyString())).thenReturn(analyzed());
        doThrow(new GeneralException(TrialErrorCode.TRIAL_RESULT_SAVE_FAILED))
                .when(trialResultStore).save(eq(TOKEN), any());

        assertError(textRequest("편지 내용"), TrialErrorCode.TRIAL_RESULT_SAVE_FAILED);
        verify(trialUsageLimiter).release(USAGE);
    }

    @Test
    void 이미지_삭제가_실패해도_원래_예외가_유지된다() {
        givenReserved();
        when(s3Service.upload(any(MultipartFile.class), anyString()))
                .thenReturn(new S3Service.UploadedFile(IMAGE_KEY, "url"));
        when(ocrAdapter.ocr(anyString(), anyString())).thenReturn("");
        doThrow(new RuntimeException("S3 down")).when(s3Service).delete(IMAGE_KEY);

        assertError(imageRequest(image()), TrialErrorCode.TRIAL_CONTENT_NOT_RECOGNIZED);
        verify(trialUsageLimiter).release(USAGE);
    }

    @Test
    void OCR_결과가_5000자를_넘으면_400() {
        givenReserved();
        when(s3Service.upload(any(MultipartFile.class), anyString()))
                .thenReturn(new S3Service.UploadedFile(IMAGE_KEY, "url"));
        when(ocrAdapter.ocr(anyString(), anyString())).thenReturn("가".repeat(5001));

        assertError(imageRequest(image()), TrialErrorCode.TRIAL_CONTENT_TOO_LONG);
        verify(trialUsageLimiter).release(USAGE);
        verify(s3Service).delete(IMAGE_KEY);
        verifyNoInteractions(letterAnalyzeService);
    }

    @Test
    void 여러_이미지를_모두_인식하면_순서대로_합쳐서_분석한다() {
        givenReserved();
        when(s3Service.upload(any(MultipartFile.class), eq("trial/" + TOKEN)))
                .thenReturn(new S3Service.UploadedFile(KEY_1, "url1"))
                .thenReturn(new S3Service.UploadedFile(KEY_2, "url2"));
        when(ocrAdapter.ocr(anyString(), anyString()))
                .thenReturn("첫 장")
                .thenReturn("둘째 장");
        when(letterAnalyzeService.analyzeWithoutUsageLimit("첫 장\n\n둘째 장")).thenReturn(analyzed());

        TrialAnalyzeResponseDTO response = trialAnalyzeService.analyze(imageRequest(image(), image()), TRIAL_ID, IP);

        assertThat(response.ocrText()).isEqualTo("첫 장\n\n둘째 장");
        assertThat(captureSaved().imageKeys()).containsExactly(KEY_1, KEY_2);
    }

    @Test
    void 여러_이미지_중_한_장이라도_OCR_결과가_비면_전체_실패하고_남은_이미지는_처리하지_않는다() {
        givenReserved();
        when(s3Service.upload(any(MultipartFile.class), anyString()))
                .thenReturn(new S3Service.UploadedFile(KEY_1, "url1"))
                .thenReturn(new S3Service.UploadedFile(KEY_2, "url2"));
        when(ocrAdapter.ocr(anyString(), anyString()))
                .thenReturn("첫 장")
                .thenReturn("  ");

        assertError(imageRequest(image(), image(), image()), TrialErrorCode.TRIAL_CONTENT_NOT_RECOGNIZED);

        verify(s3Service, times(2)).upload(any(MultipartFile.class), anyString());
        verify(ocrAdapter, times(2)).ocr(anyString(), anyString());
        verify(s3Service).delete(KEY_1);
        verify(s3Service).delete(KEY_2);
        verify(trialUsageLimiter).release(USAGE);
        verifyNoInteractions(letterAnalyzeService);
        verify(trialResultStore, never()).save(anyString(), any());
    }

    @Test
    void 여러_이미지_중_두번째_OCR_호출이_실패하면_업로드한_이미지를_모두_지운다() {
        givenReserved();
        when(s3Service.upload(any(MultipartFile.class), anyString()))
                .thenReturn(new S3Service.UploadedFile(KEY_1, "url1"))
                .thenReturn(new S3Service.UploadedFile(KEY_2, "url2"));
        when(ocrAdapter.ocr(anyString(), anyString()))
                .thenReturn("첫 장")
                .thenThrow(new ExternalApiException(ExternalApiErrorCode.AI_TIMEOUT));

        assertThatThrownBy(() -> trialAnalyzeService.analyze(imageRequest(image(), image(), image()), TRIAL_ID, IP))
                .isInstanceOf(ExternalApiException.class);

        verify(s3Service, times(2)).upload(any(MultipartFile.class), anyString());
        verify(s3Service).delete(KEY_1);
        verify(s3Service).delete(KEY_2);
        verify(trialUsageLimiter).release(USAGE);
        verifyNoInteractions(letterAnalyzeService);
    }

    @Test
    void PNG_이미지는_통과한다() {
        givenReserved();
        when(s3Service.upload(any(MultipartFile.class), anyString()))
                .thenReturn(new S3Service.UploadedFile(IMAGE_KEY, "url"));
        when(ocrAdapter.ocr(anyString(), anyString())).thenReturn("손글씨 편지");
        when(letterAnalyzeService.analyzeWithoutUsageLimit("손글씨 편지")).thenReturn(analyzed());

        MockMultipartFile png = new MockMultipartFile("images", "a.PNG", "image/png", PNG_BYTES);

        assertThat(trialAnalyzeService.analyze(imageRequest(png), TRIAL_ID, IP).ocrText()).isEqualTo("손글씨 편지");
    }

    @Test
    void SVG_파일이면_차감하지_않고_400() {
        byte[] svg = "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>".getBytes();
        assertInvalidImage(new MockMultipartFile("images", "a.svg", "image/svg+xml", svg));
    }

    @Test
    void 허용하지_않는_Content_Type이면_차감하지_않고_400() {
        assertInvalidImage(new MockMultipartFile("images", "a.jpg", "image/gif", JPEG_BYTES));
    }

    @Test
    void 확장자가_허용되지_않으면_차감하지_않고_400() {
        assertInvalidImage(new MockMultipartFile("images", "a.gif", "image/jpeg", JPEG_BYTES));
        assertInvalidImage(new MockMultipartFile("images", "noext", "image/jpeg", JPEG_BYTES));
    }

    @Test
    void 확장자와_Content_Type만_이미지인_가짜_파일이면_차감하지_않고_400() {
        byte[] html = "<html><script>alert(1)</script></html>".getBytes();
        assertInvalidImage(new MockMultipartFile("images", "a.jpg", "image/jpeg", html));
    }

    @Test
    void 시그니처보다_짧은_파일이면_차감하지_않고_400() {
        assertInvalidImage(new MockMultipartFile("images", "a.png", "image/png", new byte[]{(byte) 0x89, 0x50}));
    }

    @Test
    void 여러_이미지_중_하나라도_형식이_틀리면_업로드_전에_400() {
        MockMultipartFile fake = new MockMultipartFile("images", "b.jpg", "image/jpeg", "not image".getBytes());
        assertInvalidImage(image(), fake);
    }

    // ---- helpers ----

    private void assertInvalidImage(MultipartFile... images) {
        assertError(imageRequest(images), TrialErrorCode.TRIAL_INVALID_IMAGE_TYPE);
        verifyNoInteractions(trialUsageLimiter, s3Service, ocrAdapter, letterAnalyzeService, trialResultStore);
    }

    private void givenReserved() {
        when(trialUsageLimiter.reserve(TRIAL_ID, IP)).thenReturn(USAGE);
        when(trialResultStore.newToken()).thenReturn(TOKEN);
    }

    private void assertError(TrialAnalyzeRequestDTO request, TrialErrorCode expected) {
        assertThatThrownBy(() -> trialAnalyzeService.analyze(request, TRIAL_ID, IP))
                .isInstanceOf(GeneralException.class)
                .extracting(e -> ((GeneralException) e).getErrorCode())
                .isEqualTo(expected);
    }

    private TrialResult captureSaved() {
        ArgumentCaptor<TrialResult> captor = ArgumentCaptor.forClass(TrialResult.class);
        verify(trialResultStore).save(eq(TOKEN), captor.capture());
        return captor.getValue();
    }

    private TrialAnalyzeRequestDTO textRequest(String text) {
        TrialAnalyzeRequestDTO request = new TrialAnalyzeRequestDTO();
        request.setText(text);
        return request;
    }

    private TrialAnalyzeRequestDTO imageRequest(MultipartFile... images) {
        TrialAnalyzeRequestDTO request = new TrialAnalyzeRequestDTO();
        request.setImages(List.of(images));
        return request;
    }

    private MockMultipartFile image() {
        return new MockMultipartFile("images", "a.jpg", "image/jpeg", JPEG_BYTES);
    }

    private AnalyzeLetterResponseDTO analyzed() {
        return AnalyzeLetterResponseDTO.builder()
                .summary("요약")
                .emotions(List.of(
                        EmotionDTO.builder().emotionId(1L).emotionName("기쁨").build(),
                        EmotionDTO.builder().emotionId(2L).emotionName("설렘").build()
                ))
                .build();
    }
}
