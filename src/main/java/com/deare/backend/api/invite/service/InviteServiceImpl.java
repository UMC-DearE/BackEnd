package com.deare.backend.api.invite.service;

import com.deare.backend.api.auth.exception.AuthErrorCode;
import com.deare.backend.api.invite.dto.response.InviteCodeResponseDTO;
import com.deare.backend.api.invite.dto.response.InviteValidationResponseDTO;
import com.deare.backend.api.invite.dto.response.MyInviteResponseDTO;
import com.deare.backend.api.invite.exception.InviteErrorCode;
import com.deare.backend.api.setting.service.SettingWriteService;
import com.deare.backend.domain.invite.entity.UserInviteCode;
import com.deare.backend.domain.invite.entity.UserInviteHistory;
import com.deare.backend.domain.invite.repository.UserInviteCodeRepository;
import com.deare.backend.domain.invite.repository.UserInviteHistoryRepository;
import com.deare.backend.domain.setting.entity.UserSetting;
import com.deare.backend.domain.setting.repository.UserSettingRepository;
import com.deare.backend.domain.user.entity.User;
import com.deare.backend.domain.user.repository.UserRepository;
import com.deare.backend.global.common.exception.GeneralException;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;

import java.security.SecureRandom;

@Service
@RequiredArgsConstructor
public class InviteServiceImpl implements InviteService {

    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
    private static final int CODE_LENGTH = 12;
    private static final int MAX_GENERATION_ATTEMPTS = 5;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserRepository userRepository;
    private final UserInviteCodeRepository inviteCodeRepository;
    private final UserInviteHistoryRepository inviteHistoryRepository;
    private final UserSettingRepository userSettingRepository;
    private final SettingWriteService settingWriteService;

    @Value("${app.frontend-base-url:https://www.deare.kr}")
    private String frontendBaseUrl;

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public InviteCodeResponseDTO issueCode(Long userId) {
        UserInviteCode code = inviteCodeRepository.findByUserId(userId)
                .orElseGet(() -> createCodeWithLock(userId));
        String link = UriComponentsBuilder.fromUriString(frontendBaseUrl)
                .pathSegment("login")
                .queryParam("inviteCode", code.getInviteCode())
                .build().toUriString();
        return new InviteCodeResponseDTO(code.getInviteCode(), link);
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MyInviteResponseDTO getMyInvite(Long userId) {
        InviteCodeResponseDTO invite = issueCode(userId);
        long joinedCount = inviteHistoryRepository.countByInviterId(userId);
        return new MyInviteResponseDTO(invite.inviteCode(), invite.inviteUrl(), joinedCount);
    }

    @Override
    @Transactional(readOnly = true)
    public InviteValidationResponseDTO validate(String inviteCode) {
        if (inviteCode == null || inviteCode.isBlank()
                || !inviteCodeRepository.existsByInviteCode(inviteCode)) {
            throw new GeneralException(InviteErrorCode.INVALID_INVITE_CODE);
        }
        return new InviteValidationResponseDTO(inviteCode);
    }

    @Override
    @Transactional
    public void applySignupBenefit(String inviteCode, User invitee) {
        if (inviteCode == null || inviteCode.isBlank()) {
            throw new GeneralException(InviteErrorCode.INVALID_INVITE_CODE);
        }
        User inviter = inviteCodeRepository.findWithUserByInviteCode(inviteCode)
                .map(UserInviteCode::getUser)
                .orElseThrow(() -> new GeneralException(InviteErrorCode.INVALID_INVITE_CODE));
        if (inviter.getId().equals(invitee.getId())) {
            throw new GeneralException(InviteErrorCode.INVALID_INVITE_CODE);
        }
        if (inviteHistoryRepository.existsByInviteeId(invitee.getId())) return;

        inviteHistoryRepository.saveAndFlush(UserInviteHistory.create(inviter, invitee));
        applyInviterBenefit(inviter);
        applyInviteeBenefit(invitee);
    }

    private UserInviteCode createCodeWithLock(Long userId) {
        User user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new GeneralException(AuthErrorCode.USER_NOT_FOUND));
        // 먼저 커밋된 코드를 재조회하기 위해 READ_COMMITTED 필요
        return inviteCodeRepository.findByUserId(userId)
                .orElseGet(() -> createUniqueCode(user));
    }

    private UserInviteCode createUniqueCode(User user) {
        for (int attempt = 0; attempt < MAX_GENERATION_ATTEMPTS; attempt++) {
            String value = randomCode();
            if (!inviteCodeRepository.existsByInviteCode(value)) {
                return inviteCodeRepository.save(UserInviteCode.create(user, value));
            }
        }
        throw new GeneralException(InviteErrorCode.LINK_PROCESSING_FAILED);
    }

    private String randomCode() {
        StringBuilder code = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++)
            code.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        return code.toString();
    }

    private void applyInviterBenefit(User user) {
        UserSetting setting = applyMembershipBenefit(user);
        setting.requestInviterFeatureGuide();
    }

    private void applyInviteeBenefit(User user) {
        UserSetting setting = applyMembershipBenefit(user);
        setting.requestInviteeHomeGuide();
    }

    private UserSetting applyMembershipBenefit(User user) {
        settingWriteService.ensureSettingExists(user.getId());
        UserSetting setting = userSettingRepository.findByUser_Id(user.getId())
                .orElseThrow(() -> new GeneralException(InviteErrorCode.LINK_PROCESSING_FAILED));
        if (!setting.isPlus()) setting.upgradeToPlus();
        return setting;
    }
}
