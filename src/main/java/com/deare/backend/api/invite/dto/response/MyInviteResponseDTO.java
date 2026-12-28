package com.deare.backend.api.invite.dto.response;

public record MyInviteResponseDTO(String inviteCode, String inviteUrl, long joinedCount) {
}
