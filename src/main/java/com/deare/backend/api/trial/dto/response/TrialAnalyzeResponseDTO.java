package com.deare.backend.api.trial.dto.response;

import com.deare.backend.api.analyze.dto.result.EmotionDTO;

import java.util.List;

public record TrialAnalyzeResponseDTO(
        String trialToken,
        String ocrText,
        String summary,
        List<EmotionDTO> emotions
) {
}
