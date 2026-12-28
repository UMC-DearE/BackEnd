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
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class TrialUsageLimiter {
    static final String COOKIE_KEY_PREFIX="AI_USAGE:TRIAL:COOKIE:";
    static final String IP_KEY_PREFIX="AI_USAGE:TRIAL:IP:";
    private static final String UNKNOWN_IP="unknown";
    private static final ZoneId ZONE=ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter DATE_FORMAT=DateTimeFormatter.ofPattern("yyyyMMdd");

    private final RedisTemplate<String, String> redisTemplate;

    @Value("${ai.trial.daily-limit-cookie:2}")
    private int cookieDailyLimit;


    @Value("${ai.trial.daily-limit-ip:2}")
    private int ipDailyLimit;

    private static final DefaultRedisScript<Long> RESERVE_SCRIPT = new DefaultRedisScript<>(
            """
            local cookieCount = tonumber(redis.call('GET', KEYS[1]) or '0')
            local ipCount = tonumber(redis.call('GET', KEYS[2]) or '0')
            if cookieCount >= tonumber(ARGV[1]) or ipCount >= tonumber(ARGV[2]) then
                return -1
            end
            for i = 1, #KEYS do
                redis.call('INCR', KEYS[i])
                if redis.call('TTL', KEYS[i]) == -1 then
                    redis.call('EXPIRE', KEYS[i], ARGV[3])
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
        String today= LocalDate.now(ZONE).format(DATE_FORMAT);
        TrialUsage usage=new TrialUsage(
                COOKIE_KEY_PREFIX+trialId+":"+today,
                IP_KEY_PREFIX+hashIp(ip)+":"+today
        );

        Long result;

        try{
            result=redisTemplate.execute(
                    RESERVE_SCRIPT,
                    List.of(usage.cookieKey(),usage.ipKey()),
                    String.valueOf(cookieDailyLimit),
                    String.valueOf(ipDailyLimit),
                    String.valueOf(ttlUntilMidnight().toSeconds())
            );
        }catch(Exception e){
            log.error("[TRIAL-USAGE-LIMIT] 사용량 확인 살패 - trialId: {}", trialId, e);
            throw new GeneralException(TrialErrorCode.TRIAL_USAGE_CHECK_FAILED);
        }

        if(result==null){
            log.error("[TRIAL-USAGE-LIMIT] 사용량 확인 실패(Redis 응답 없음) - trialId: {}", trialId);
            throw new GeneralException(TrialErrorCode.TRIAL_USAGE_CHECK_FAILED);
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

    private Duration ttlUntilMidnight(){
        LocalDateTime now=LocalDateTime.now(ZONE);
        LocalDateTime midnight=now.toLocalDate().plusDays(1).atStartOfDay();
        return Duration.between(now, midnight);
    }
}
