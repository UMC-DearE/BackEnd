package com.deare.backend.api.user;

import com.deare.backend.api.user.dto.request.ProfileUpdateRequestDTO;
import com.deare.backend.api.user.dto.response.ProfileResponseDTO;
import com.deare.backend.api.user.dto.response.ProfileUpdateResponseDTO;
import com.deare.backend.api.user.service.UserServiceImpl;
import com.deare.backend.domain.image.repository.ImageRepository;
import com.deare.backend.domain.letter.repository.LetterRepository;
import com.deare.backend.domain.setting.repository.UserSettingRepository;
import com.deare.backend.domain.user.entity.User;
import com.deare.backend.domain.user.entity.enums.Provider;
import com.deare.backend.domain.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UserServiceImplTest {

    private LetterRepository letterRepository;
    private UserServiceImpl service;
    private User user;

    @BeforeEach
    void setUp() {
        UserRepository userRepository = mock(UserRepository.class);
        letterRepository = mock(LetterRepository.class);
        service = new UserServiceImpl(
                userRepository,
                mock(ImageRepository.class),
                mock(UserSettingRepository.class),
                letterRepository
        );
        user = User.signUpUser(Provider.KAKAO, "provider-id", "user@example.com", "디어리");
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(userRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(user));
    }

    /** 신규 회원은 튜토리얼 미완료 상태와 편지 수를 반환하는가? */
    @Test
    void newUserProfileHasNoTutorialDoneAtAndReturnsLetterCount() {
        when(letterRepository.countVisibleLettersByUser(eq(1L), any(LocalDateTime.class))).thenReturn(2L);

        ProfileResponseDTO response = service.getMyProfile(1L);

        assertThat(response.tutorialDoneAt()).isNull();
        assertThat(response.letterCount()).isEqualTo(2L);
    }

    /** 완료 요청 시 완료 시각이 저장되고, 수정/조회 응답에 모두 반영되는가? */
    @Test
    void tutorialDoneIsSavedAndReturned() {
        ProfileUpdateResponseDTO updated = service.updateMyProfile(1L, tutorialRequest(true));

        assertThat(updated.tutorialDoneAt()).isNotNull();
        assertThat(updated.nickname()).isEqualTo("디어리");
        assertThat(service.getMyProfile(1L).tutorialDoneAt()).isEqualTo(updated.tutorialDoneAt());
    }

    /** 다시 보기로 완료 요청이 반복되어도 최초 완료 시각이 유지되는가? */
    @Test
    void repeatedTutorialDoneKeepsFirstCompletedAt() {
        LocalDateTime firstDoneAt = LocalDateTime.of(2026, 1, 1, 0, 0);
        ReflectionTestUtils.setField(user, "tutorialDoneAt", firstDoneAt);

        service.updateMyProfile(1L, tutorialRequest(true));

        assertThat(user.getTutorialDoneAt()).isEqualTo(firstDoneAt);
    }

    /** tutorialDone이 없거나 false이면 완료 상태가 바뀌지 않는가? */
    @Test
    void profileUpdateWithoutTutorialDoneDoesNotChangeTutorialState() {
        service.updateMyProfile(1L, new ProfileUpdateRequestDTO("새이름", null, null, null, null));
        service.updateMyProfile(1L, tutorialRequest(false));

        assertThat(user.getNickname()).isEqualTo("새이름");
        assertThat(user.getTutorialDoneAt()).isNull();
    }

    private ProfileUpdateRequestDTO tutorialRequest(boolean tutorialDone) {
        return new ProfileUpdateRequestDTO(null, null, null, null, tutorialDone);
    }
}
