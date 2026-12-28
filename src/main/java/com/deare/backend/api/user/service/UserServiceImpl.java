package com.deare.backend.api.user.service;

import com.deare.backend.api.user.dto.response.ProfileResponseDTO;
import com.deare.backend.api.user.dto.request.ProfileUpdateRequestDTO;
import com.deare.backend.api.user.dto.response.ProfileUpdateResponseDTO;
import com.deare.backend.domain.image.entity.Image;
import com.deare.backend.domain.image.repository.ImageRepository;
import com.deare.backend.domain.letter.repository.LetterRepository;
import com.deare.backend.domain.setting.entity.enums.MembershipPlan;
import com.deare.backend.domain.setting.entity.UserSetting;
import com.deare.backend.domain.setting.repository.UserSettingRepository;
import com.deare.backend.domain.user.entity.User;
import com.deare.backend.domain.user.exception.UserErrorCode;
import com.deare.backend.domain.user.repository.UserRepository;
import com.deare.backend.global.common.exception.GeneralException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
@Transactional
public class UserServiceImpl implements UserService {

    private final UserRepository userRepository;
    private final ImageRepository imageRepository;
    private final UserSettingRepository userSettingRepository;
    private final LetterRepository letterRepository;

    @Override
    @Transactional(readOnly = true)
    public ProfileResponseDTO getMyProfile(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new GeneralException(UserErrorCode.USER_NOT_FOUND));

        MembershipPlan plan = userSettingRepository.findByUser_Id(userId)
                .map(UserSetting::getMembershipPlan)
                .orElse(MembershipPlan.FREE);

        long letterCount = letterRepository.countVisibleLettersByUser(userId, LocalDateTime.now());

        return toProfileResponse(user, plan, letterCount);
    }

    @Override
    public ProfileUpdateResponseDTO updateMyProfile(Long userId, ProfileUpdateRequestDTO request) {
        // 동시 수정 요청이 최초 튜토리얼 완료 시각을 덮어쓰지 않도록 사용자 행을 잠근다
        User user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new GeneralException(UserErrorCode.USER_NOT_FOUND));

        if (Boolean.TRUE.equals(request.resetProfileImage())) {
            user.setImage(null);
        } else if (request.imageId() != null) {
            Image image = imageRepository.findByIdAndIsDeletedFalse(request.imageId())
                    .orElseThrow(() -> new GeneralException(UserErrorCode.USER_IMAGE_NOT_FOUND));
            user.setImage(image);
        }

        if (request.nickname() != null) {
            user.updateNickname(request.nickname());
        }

        if (request.intro() != null) {
            user.updateIntro(request.intro());
        }

        if (Boolean.TRUE.equals(request.tutorialDone())) {
            user.completeTutorial();
        }

        return toUpdateResponse(user);
    }

    private ProfileResponseDTO toProfileResponse(User user, MembershipPlan plan, long letterCount) {
        return new ProfileResponseDTO(
                user.getId(),
                user.getNickname(),
                user.getIntro(),
                user.getImage() != null ? user.getImage().getUrl() : null,
                plan,
                user.getEmail(),
                user.getProvider(),
                user.getTutorialDoneAt(),
                letterCount
        );
    }

    private ProfileUpdateResponseDTO toUpdateResponse(User user) {
        return new ProfileUpdateResponseDTO(
                user.getId(),
                user.getNickname(),
                user.getIntro(),
                user.getImage() != null ? user.getImage().getUrl() : null,
                user.getTutorialDoneAt()
        );
    }
}
