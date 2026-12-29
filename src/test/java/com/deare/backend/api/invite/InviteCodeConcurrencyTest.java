package com.deare.backend.api.invite;

import com.deare.backend.api.invite.dto.response.MyInviteResponseDTO;
import com.deare.backend.api.invite.service.InviteService;
import com.deare.backend.api.invite.service.InviteServiceImpl;
import com.deare.backend.api.setting.service.SettingWriteServiceImpl;
import com.deare.backend.domain.invite.repository.UserInviteCodeRepository;
import com.deare.backend.domain.user.entity.User;
import com.deare.backend.domain.user.entity.enums.Provider;
import com.deare.backend.domain.user.repository.UserRepository;
import com.deare.backend.global.config.QuerydslConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@Import({QuerydslConfig.class, InviteServiceImpl.class, SettingWriteServiceImpl.class})
@ActiveProfiles("test")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class InviteCodeConcurrencyTest {

    @Autowired private InviteService inviteService;
    @Autowired private UserRepository userRepository;
    @Autowired private UserInviteCodeRepository inviteCodeRepository;
    @Autowired private TransactionTemplate transactionTemplate;

    @AfterEach
    void tearDown() {
        inviteCodeRepository.deleteAll();
        userRepository.deleteAll();
    }

    /**
     * 초대 코드가 없는 사용자의 동시 첫 요청 검증
     * (1) 두 요청이 모두 예외 없이 정상 종료되는가?
     * (2) 두 요청이 동일한 초대 코드를 반환하는가?
     * (3) 초대 코드가 한 건만 저장되는가?
     */
    @Test
    void concurrentFirstRequestsReturnSameCode() throws Exception {
        User user = saveUser();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        String firstCode;
        String secondCode;

        try {
            List<Future<MyInviteResponseDTO>> results = List.of(
                    executor.submit(() -> getMyInviteAfterSignal(user.getId(), ready, start)),
                    executor.submit(() -> getMyInviteAfterSignal(user.getId(), ready, start))
            );

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            firstCode = results.get(0).get(5, TimeUnit.SECONDS).inviteCode();
            secondCode = results.get(1).get(5, TimeUnit.SECONDS).inviteCode();
        } finally {
            executor.shutdownNow();
        }

        assertThat(firstCode).isEqualTo(secondCode);
        assertThat(inviteCodeRepository.findAll())
                .singleElement()
                .satisfies(code -> assertThat(code.getInviteCode()).isEqualTo(firstCode));
    }

    /**
     * 사용자 row lock과 기존 초대 코드 조회의 독립성 검증
     * (1) 다른 트랜잭션이 사용자 row lock을 보유해도 기존 코드를 대기 없이 반환하는가?
     */
    @Test
    void existingCodeIsReturnedWhileUserRowIsLocked() {
        User user = saveUser();
        String issuedCode = inviteService.issueCode(user.getId()).inviteCode();
        ExecutorService executor = Executors.newSingleThreadExecutor();

        try {
            MyInviteResponseDTO result = transactionTemplate.execute(status -> {
                userRepository.findByIdForUpdate(user.getId()).orElseThrow();
                try {
                    return executor.submit(() -> inviteService.getMyInvite(user.getId()))
                            .get(5, TimeUnit.SECONDS);
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
            });

            assertThat(result.inviteCode()).isEqualTo(issuedCode);
        } finally {
            executor.shutdownNow();
        }
    }

    private User saveUser() {
        return userRepository.saveAndFlush(User.signUpUser(
                Provider.GOOGLE,
                "concurrent-invite",
                "concurrent-invite@example.com",
                "concurrent-invite"
        ));
    }

    private MyInviteResponseDTO getMyInviteAfterSignal(
            Long userId,
            CountDownLatch ready,
            CountDownLatch start
    ) throws InterruptedException {
        ready.countDown();
        start.await();
        return inviteService.getMyInvite(userId);
    }
}
