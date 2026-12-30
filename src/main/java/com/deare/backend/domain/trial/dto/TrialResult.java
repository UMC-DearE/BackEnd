package com.deare.backend.domain.trial.dto;

import java.util.List;

public record TrialResult(
        String content,
        String ocrText,
        String summary,
        List<Long> emotionIds,
        List<String> imageKeys,
        long createdAt
) {
    public TrialResult{
        emotionIds=(emotionIds==null)? List.of():List.copyOf(emotionIds);
        imageKeys=(imageKeys==null)? List.of():List.copyOf(imageKeys);
    }
}
