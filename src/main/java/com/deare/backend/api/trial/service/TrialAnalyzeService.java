package com.deare.backend.api.trial.service;

import com.deare.backend.api.analyze.dto.response.AnalyzeLetterResponseDTO;
import com.deare.backend.api.analyze.dto.result.EmotionDTO;
import com.deare.backend.api.analyze.service.LetterAnalyzeService;
import com.deare.backend.api.trial.dto.request.TrialAnalyzeRequestDTO;
import com.deare.backend.api.trial.dto.response.TrialAnalyzeResponseDTO;
import com.deare.backend.domain.image.entity.enums.FileType;
import com.deare.backend.domain.trial.dto.TrialResult;
import com.deare.backend.domain.trial.exception.TrialErrorCode;
import com.deare.backend.domain.trial.limit.TrialUsage;
import com.deare.backend.domain.trial.limit.TrialUsageLimiter;
import com.deare.backend.domain.trial.store.TrialResultStore;
import com.deare.backend.global.S3.service.S3Service;
import com.deare.backend.global.common.exception.GeneralException;
import com.deare.backend.global.external.gemini.adapter.ocr.OcrAdapter;
import com.deare.backend.global.external.gemini.dto.request.ocr.OcrPromptFactory;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Set;

@Slf4j
@ConditionalOnProperty(name = {"ocr.enabled", "aws.s3.enabled"}, havingValue = "true")
@Service
@RequiredArgsConstructor
public class TrialAnalyzeService {

    static final String S3_DIR_PREFIX = "trial/";
    private static final String IMAGE_SEPARATOR = "\n\n";

    // OCR에서 처리하는 JPG/PNG만 허용 (image/jpg는 일부 클라이언트가 보내는 비표준 값)
    private static final Set<String> ALLOWED_CONTENT_TYPES = Set.of("image/jpeg", "image/jpg", "image/png");
    private static final byte[] JPEG_SIGNATURE = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

    private final TrialUsageLimiter trialUsageLimiter;
    private final TrialResultStore trialResultStore;
    private final S3Service s3Service;
    private final OcrAdapter ocrAdapter;
    private final LetterAnalyzeService letterAnalyzeService;

    public TrialAnalyzeResponseDTO analyze(TrialAnalyzeRequestDTO request, String trialId, String ip) {
        List<MultipartFile> images = validateInput(request);

        TrialUsage usage = trialUsageLimiter.reserve(trialId, ip);

        String token = trialResultStore.newToken();
        List<String> uploadedKeys = new ArrayList<>();

        try {
            String ocrText = images.isEmpty() ? null : ocrImages(images, token, uploadedKeys);
            String content = (ocrText != null) ? ocrText : request.getText().trim();
            validateContent(content);

            AnalyzeLetterResponseDTO analyzed = letterAnalyzeService.analyzeWithoutUsageLimit(content);

            List<Long> emotionIds = analyzed.getEmotions().stream()
                    .map(EmotionDTO::getEmotionId)
                    .toList();
            trialResultStore.save(token, new TrialResult(
                    content,
                    ocrText,
                    analyzed.getSummary(),
                    emotionIds,
                    uploadedKeys,
                    System.currentTimeMillis()
            ));

            return new TrialAnalyzeResponseDTO(token, ocrText, analyzed.getSummary(), analyzed.getEmotions());

        } catch (RuntimeException e) {
            trialUsageLimiter.release(usage);
            uploadedKeys.forEach(this::deleteQuietly);
            throw e;
        }
    }

    private List<MultipartFile> validateInput(TrialAnalyzeRequestDTO request) {
        boolean hasImages = request.hasImages();
        boolean hasText = request.hasText();

        if (hasImages == hasText) {
            throw new GeneralException(TrialErrorCode.TRIAL_INVALID_INPUT);
        }
        if (!hasImages) {
            return List.of();
        }

        List<MultipartFile> images = request.nonEmptyImages();
        if (images.size() > TrialAnalyzeRequestDTO.MAX_IMAGES) {
            throw new GeneralException(TrialErrorCode.TRIAL_INVALID_INPUT);
        }
        images.forEach(this::validateImage);
        return images;
    }

    // S3 업로드·OCR 전에 확장자, Content-Type, 실제 파일 시그니처(매직 바이트)를 모두 검증
    private void validateImage(MultipartFile image) {
        try {
            FileType.from(image.getOriginalFilename());
        } catch (GeneralException e) {
            throw new GeneralException(TrialErrorCode.TRIAL_INVALID_IMAGE_TYPE);
        }

        String contentType = image.getContentType();
        if (contentType == null || !ALLOWED_CONTENT_TYPES.contains(contentType.toLowerCase())) {
            throw new GeneralException(TrialErrorCode.TRIAL_INVALID_IMAGE_TYPE);
        }

        byte[] header = readHeader(image, PNG_SIGNATURE.length);
        if (!startsWith(header, JPEG_SIGNATURE) && !startsWith(header, PNG_SIGNATURE)) {
            throw new GeneralException(TrialErrorCode.TRIAL_INVALID_IMAGE_TYPE);
        }
    }

    private byte[] readHeader(MultipartFile image, int length) {
        try (InputStream in = image.getInputStream()) {
            return in.readNBytes(length);
        } catch (IOException e) {
            log.error("[TRIAL] 이미지 헤더 읽기 실패 - name: {}", image.getOriginalFilename(), e);
            throw new GeneralException(TrialErrorCode.TRIAL_IMAGE_READ_FAILED);
        }
    }

    private static boolean startsWith(byte[] bytes, byte[] prefix) {
        return bytes.length >= prefix.length
                && Arrays.equals(bytes, 0, prefix.length, prefix, 0, prefix.length);
    }

    private String ocrImages(List<MultipartFile> images, String token, List<String> uploadedKeys) {
        List<String> texts = new ArrayList<>();

        for (MultipartFile image : images) {
            byte[] bytes = readBytes(image);

            S3Service.UploadedFile uploaded = s3Service.upload(image, S3_DIR_PREFIX + token);
            uploadedKeys.add(uploaded.key());

            String text = ocrAdapter.ocr(OcrPromptFactory.instruction(), Base64.getEncoder().encodeToString(bytes));
            // 체험은 OCR 결과를 사용자가 수정할 수 없으므로, 한 장이라도 인식되지 않으면 전체 실패 처리
            // (남은 이미지는 업로드·OCR 하지 않음)
            if (text == null || text.isBlank()) {
                throw new GeneralException(TrialErrorCode.TRIAL_CONTENT_NOT_RECOGNIZED);
            }
            texts.add(text.trim());
        }

        return String.join(IMAGE_SEPARATOR, texts);
    }

    private void validateContent(String content) {
        if (content == null || content.isBlank()) {
            throw new GeneralException(TrialErrorCode.TRIAL_CONTENT_NOT_RECOGNIZED);
        }
        if (content.length() > TrialAnalyzeRequestDTO.MAX_TEXT_LENGTH) {
            throw new GeneralException(TrialErrorCode.TRIAL_CONTENT_TOO_LONG);
        }
    }

    private byte[] readBytes(MultipartFile image) {
        try {
            return image.getBytes();
        } catch (IOException e) {
            log.error("[TRIAL] 이미지 읽기 실패 - name: {}", image.getOriginalFilename(), e);
            throw new GeneralException(TrialErrorCode.TRIAL_IMAGE_READ_FAILED);
        }
    }

    private void deleteQuietly(String key) {
        try {
            s3Service.delete(key);
        } catch (Exception e) {
            log.warn("[TRIAL] 업로드 이미지 정리 실패 - key: {}", key, e);
        }
    }
}
