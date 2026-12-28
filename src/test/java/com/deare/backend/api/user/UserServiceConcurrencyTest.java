package com.deare.backend.api.user;

import com.deare.backend.api.user.dto.request.ProfileUpdateRequestDTO;
import com.deare.backend.api.user.dto.response.ProfileUpdateResponseDTO;
import com.deare.backend.api.user.service.UserService;
import com.deare.backend.api.user.service.UserServiceImpl;
import com.deare.backend.domain.user.entity.User;
import com.deare.backend.domain.user.entity.enums.Provider;
import com.deare.backend.domain.user.repository.UserRepository;
import com.deare.backend.global.config.QuerydslConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

@DataJpaTest
@Import({QuerydslConfig.class, UserServiceImpl.class})
@ActiveProfiles("test")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class UserServiceConcurrencyTest {

    @Autowired private UserService userService;
    @Autowired private UserRepository userRepository;
    @Autowired private PlatformTransactionManager transactionManager;

    private Long userId;

    @BeforeEach
    void setUp() {
        userId = userRepository.saveAndFlush(User.signUpUser(
                Provider.GOOGLE, "concurrent-profile", "concurrent-profile@example.com", "디어리"
        )).getId();
    }

    @AfterEach
    void tearDown() {
        userRepository.deleteById(userId);
    }

    /** 완료 요청이 동시에 들어와도 먼저 저장된 완료 시각이 유지되는가? */
    @Test
    void concurrentTutorialDoneKeepsFirstCompletedAt() throws Exception {
        LocalDateTime firstDoneAt = completeTutorialWhile(
                new ProfileUpdateRequestDTO(null, null, null, null, true));

        assertThat(findUser().getTutorialDoneAt()).isCloseTo(firstDoneAt, within(1, ChronoUnit.MICROS));
    }

    /** 완료 요청과 닉네임 수정이 동시에 들어와도 완료 상태가 사라지지 않는가? */
    @Test
    void concurrentNicknameUpdateDoesNotEraseTutorialDoneAt() throws Exception {
        LocalDateTime firstDoneAt = completeTutorialWhile(
                new ProfileUpdateRequestDTO("새이름", null, null, null, null));

        User user = findUser();
        assertThat(user.getNickname()).isEqualTo("새이름");
        assertThat(user.getTutorialDoneAt()).isNotNull()
                .isCloseTo(firstDoneAt, within(1, ChronoUnit.MICROS));
    }

    /** 튜토리얼 완료 트랜잭션이 커밋되기 전에 다른 수정 요청을 시작시키고, 최초 완료 시각을 반환한다. */
    private LocalDateTime completeTutorialWhile(ProfileUpdateRequestDTO concurrentRequest) throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            AtomicReference<Future<ProfileUpdateResponseDTO>> concurrent = new AtomicReference<>();
            LocalDateTime firstDoneAt = new TransactionTemplate(transactionManager).execute(status -> {
                LocalDateTime doneAt = userService.updateMyProfile(
                        userId, new ProfileUpdateRequestDTO(null, null, null, null, true)).tutorialDoneAt();
                userRepository.flush();

                concurrent.set(executor.submit(() -> userService.updateMyProfile(userId, concurrentRequest)));
                // 선행 트랜잭션이 끝날 때까지 후행 요청은 대기해야 한다
                assertThatThrownBy(() -> concurrent.get().get(300, TimeUnit.MILLISECONDS))
                        .isInstanceOf(TimeoutException.class);
                return doneAt;
            });
            concurrent.get().get(5, TimeUnit.SECONDS);
            return firstDoneAt;
        } finally {
            executor.shutdownNow();
        }
    }

    private User findUser() {
        return userRepository.findById(userId).orElseThrow();
    }
}
