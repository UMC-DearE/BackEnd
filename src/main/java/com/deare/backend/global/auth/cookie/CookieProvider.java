package com.deare.backend.global.auth.cookie;

import com.deare.backend.global.auth.jwt.JwtProperties;
import com.deare.backend.global.auth.signupToken.SignupTokenProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
@RequiredArgsConstructor
public class CookieProvider {

    /** 2/5 도입 완료
     * secure(true) 는 http 미지원 -> 일단 false 변경 후 nginx 도입 이후에 실제 서비스 배포에서는 true 바꾸기
     */
    /** TODO
     *  프론트 주소 나오면 SecurityConfig 세팅과 동시에 쿠키에 Domain(.deare.kr) 세팅
     */

    private final JwtProperties jwtProperties;
    private final SignupTokenProperties signupTokenProperties;

    // === Refresh Token Cookie ===

    public ResponseCookie createRefreshTokenCookie(String refreshToken) {
        return ResponseCookie.from("refresh_token", refreshToken)
                .httpOnly(true)
                .secure(true)
                .path("/")
                .maxAge(Duration.ofMillis(jwtProperties.getRefreshTokenExpiration()))
                .sameSite("None")
                .build();
    }

    public ResponseCookie expireRefreshTokenCookie() {
        return ResponseCookie.from("refresh_token", "")
                .httpOnly(true)
                .secure(true)
                .path("/")
                .maxAge(0)
                .sameSite("None")
                .build();
    }

    // === Signup Token Cookie ===

    public ResponseCookie createSignupTokenCookie(String signupToken) {
        return ResponseCookie.from("signup_token", signupToken)
                .httpOnly(true)
                .secure(true)
                .path("/api/v1/auth")
                .maxAge(Duration.ofMillis(signupTokenProperties.getExpiration()))
                .sameSite("None")
                .build();
    }

    // === Trial Id Cookie (비로그인 체험 사용량 식별용) ===

    public static final String TRIAL_ID_COOKIE_NAME = "trial_id";
    private static final Duration TRIAL_ID_MAX_AGE = Duration.ofDays(365);

    public ResponseCookie createTrialIdCookie(String trialId) {
        return ResponseCookie.from(TRIAL_ID_COOKIE_NAME, trialId)
                .httpOnly(true)
                .secure(true)
                .path("/api/v1/trial")
                .maxAge(TRIAL_ID_MAX_AGE)
                .sameSite("None")
                .build();
    }

    public ResponseCookie expireSignupTokenCookie() {
        return ResponseCookie.from("signup_token", "")
                .httpOnly(true)
                .secure(true)
                .path("/api/v1/auth")
                .maxAge(0)
                .sameSite("None")
                .build();
    }
}
