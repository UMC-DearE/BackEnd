package com.deare.backend.domain.trial.limit;

import com.deare.backend.domain.trial.exception.TrialErrorCode;
import com.deare.backend.global.common.exception.GeneralException;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class TrialUsageLimiter {
    static final String COOKIE_KEY_PREFIX="AI_USAGE:TRIAL:COOKIE:";
    static final String IP_KEY_PREFIX="AI_USAGE:TRIAL:IP:";
    static final String ATTEMPT_KEY_PREFIX="AI_USAGE:TRIAL:ATTEMPT:COOKIE:";
    private static final String UNKNOWN_IP="unknown";
    private static final ZoneId ZONE=ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter DATE_FORMAT=DateTimeFormatter.ofPattern("yyyyMMdd");

    private final RedisTemplate<String, String> redisTemplate;
    // 테스트에서 자정 경계 시각을 고정하기 위해 필드로 분리
    private Clock clock=Clock.system(ZONE);

    @Value("${ai.trial.daily-limit-cookie:2}")
    private int cookieDailyLimit;


    @Value("${ai.trial.daily-limit-ip:2}")
    private int ipDailyLimit;

    // 실패해도 반납하지 않는 쿠키별 일일 요청 횟수 (외부 API 반복 호출 방지)
    @Value("${ai.trial.daily-attempt-limit-cookie:15}")
    private int attemptDailyLimit;

    private static final DefaultRedisScript<Long> RESERVE_SCRIPT = new DefaultRedisScript<>(
            """
            local cookieCount = tonumber(redis.call('GET', KEYS[1]) or '0')
            local ipCount = tonumber(redis.call('GET', KEYS[2]) or '0')
            local attemptCount = tonumber(redis.call('GET', KEYS[3]) or '0')
            if cookieCount >= tonumber(ARGV[1]) or ipCount >= tonumber(ARGV[2]) then
                return -1
            end
            if attemptCount >= tonumber(ARGV[3]) then
                return -2
            end
            for i = 1, #KEYS do
                redis.call('INCR', KEYS[i])
                if redis.call('TTL', KEYS[i]) == -1 then
                    redis.call('EXPIRE', KEYS[i], ARGV[4])
                end
            end
            return 1
            """,
            Long.class
    );

    private static final DefaultRedisScript<Long> RELEASE_SCRIPT = new DefaultRedisScript<>(
            """
            for i = 1, #KEYS do
                local current = tonumber(redis.call('GET', KEYS[i]) or '0')
                if current > 0 then
                    redis.call('DECR', KEYS[i])
                end
            end
            return 1
            """,
            Long.class
    );

    public TrialUsage reserve(String trialId, String ip){
        if(trialId==null||trialId.isBlank()){
            throw new IllegalArgumentException("trialId는 비어있을 수 없습니다.");
        }
        // 날짜 키와 TTL을 같은 시각 기준으로 계산 (자정 경계에서 날짜와 TTL이 어긋나지 않도록)
        ZonedDateTime now=now();
        String today=now.format(DATE_FORMAT);
        TrialUsage usage=new TrialUsage(
                COOKIE_KEY_PREFIX+trialId+":"+today,
                IP_KEY_PREFIX+hashIp(ip)+":"+today
        );
        String attemptKey=ATTEMPT_KEY_PREFIX+trialId+":"+today;

        Long result;

        try{
            result=redisTemplate.execute(
                    RESERVE_SCRIPT,
                    List.of(usage.cookieKey(),usage.ipKey(),attemptKey),
                    String.valueOf(cookieDailyLimit),
                    String.valueOf(ipDailyLimit),
                    String.valueOf(attemptDailyLimit),
                    String.valueOf(ttlSecondsUntilMidnight(now))
            );
        }catch(Exception e){
            log.error("[TRIAL-USAGE-LIMIT] 사용량 확인 실패 - trialId: {}", trialId, e);
            throw new GeneralException(TrialErrorCode.TRIAL_USAGE_CHECK_FAILED);
        }

        if(result==null){
            log.error("[TRIAL-USAGE-LIMIT] 사용량 확인 실패(Redis 응답 없음) - trialId: {}", trialId);
            throw new GeneralException(TrialErrorCode.TRIAL_USAGE_CHECK_FAILED);
        }

        if(result==-2){
            log.warn("[TRIAL-USAGE-LIMIT] 일일 체험 요청 한도 초과 - trialId:{}", trialId);
            throw new GeneralException(TrialErrorCode.TRIAL_DAILY_ATTEMPT_EXCEEDED);
        }

        if(result<0){
            log.info("[TRIAL-USAGE-LIMIT] 일일 체험 한도 초과 - trialId:{}", trialId);
            throw new GeneralException(TrialErrorCode.TRIAL_DAILY_LIMIT_EXCEEDED);
        }

        return usage;
    }

    public void release(TrialUsage usage) {
        if (usage == null) {
            return;
        }
        try {
            redisTemplate.execute(RELEASE_SCRIPT, List.of(usage.cookieKey(), usage.ipKey()));
        } catch (Exception e) {
            log.warn("[TRIAL-USAGE-LIMIT] 사용량 반납 실패 - usage: {}", usage, e);
        }
    }


    // 테스트에서 시도 키를 확인·정리하기 위한 용도
    String attemptKeyOf(String trialId){
        return ATTEMPT_KEY_PREFIX+trialId+":"+now().format(DATE_FORMAT);
    }

    private String hashIp(String ip){
        String value=(ip==null||ip.isBlank())?UNKNOWN_IP:ip.trim();
        try{
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            byte[] hashed=digest.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashed);
        }catch(NoSuchAlgorithmException e){
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", e);
        }
    }

    private ZonedDateTime now(){
        return ZonedDateTime.now(clock).withZoneSameInstant(ZONE);
    }

    // 자정까지 남은 시간을 초 단위로 올림하고, 최소 1초를 보장 (EXPIRE 0이면 키가 즉시 삭제됨)
    static long ttlSecondsUntilMidnight(ZonedDateTime now){
        ZonedDateTime midnight=now.toLocalDate().plusDays(1).atStartOfDay(ZONE);
        long millis=Duration.between(now, midnight).toMillis();
        return Math.max(1L, (millis+999)/1000);
    }
}
