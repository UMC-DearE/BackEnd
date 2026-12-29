package com.deare.backend.api.user.dto.response;

import java.time.LocalDateTime;

public record ProfileUpdateResponseDTO(
        Long userId,
        String nickname,
        String intro,
        String profileImageUrl,
        LocalDateTime tutorialDoneAt
) {
}
