package com.deare.backend.domain.user.entity;

import com.deare.backend.domain.user.entity.enums.Provider;
import com.deare.backend.domain.user.entity.enums.Role;
import com.deare.backend.global.common.entity.BaseTimeEntity;
import com.deare.backend.domain.image.entity.Image;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "users")
public class User extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "user_id")
    private Long id;

    @Column(name = "nickname", nullable = false, length = 20)
    private String nickname;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false)
    private Role role = Role.ROLE_USER;

    @Enumerated(EnumType.STRING)
    @Column(name = "provider", nullable = false)
    private Provider provider;

    @Column(name = "provider_id", nullable = false, length = 100)
    private String providerId;

    @Column(name = "email", nullable = false, length = 100)
    private String email;

    @Column(name = "intro", nullable = true, length = 50)
    private String intro;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "image_id")
    private Image image;

    @Column(name = "tutorial_done_at")
    private LocalDateTime tutorialDoneAt;

    /**
     * API (/auth/signup) 회원 가입
     * TO-DO : service 로직에서 User-Terms 매핑하기
     * @param provider 소셜 프로바이더(<- signup-token)
     * @param providerId 소셜 프로바이더 아이디(<- signup-token)
     * @param email 소셜 가입 아이디(<- signup-token)
     * @param nickname (<-api/auth/signup)
     * @return DB 저장할 User
     */
    public static User signUpUser(
            Provider provider, String providerId, String email, String nickname
    ) {
        User user = new User();

        user.provider = provider;
        user.providerId = providerId;
        user.email = email;
        user.nickname = nickname;

        // role -> Default Value
        return user;
    }

    public void updateNickname(String nickname) {
        this.nickname = nickname;
    }

    public void updateIntro(String intro) {
        this.intro = intro;
    }

    public void setImage(Image image) {
        this.image = image;
    }

    /** 튜토리얼 완료/건너뛰기 처리. 다시 보기로 재요청되어도 최초 완료 시각을 유지한다. */
    public void completeTutorial() {
        if (this.tutorialDoneAt == null) {
            this.tutorialDoneAt = LocalDateTime.now();
        }
    }

}
