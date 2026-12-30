package com.deare.backend.domain.trial.limit;

import com.deare.backend.domain.trial.exception.TrialErrorCode;
import com.deare.backend.global.common.exception.GeneralException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ActiveProfiles("test")
@SpringBootTest
class TrialUsageLimiterTest {

    @Autowired
    private TrialUsageLimiter trialUsageLimiter;

    @Autowired
    private RedisTemplate<String, String> redisTemplate;

    private static final ZoneId SEOUL=ZoneId.of("Asia/Seoul");

    private final Set<String> createdKeys=ConcurrentHashMap.newKeySet();

    @BeforeEach
    void setUp(){
        ReflectionTestUtils.setField(trialUsageLimiter, "cookieDailyLimit", 2);
        ReflectionTestUtils.setField(trialUsageLimiter, "ipDailyLimit",2);
        ReflectionTestUtils.setField(trialUsageLimiter, "attemptDailyLimit",3);
    }

    @AfterEach
    void cleanUp(){
        if(!createdKeys.isEmpty()){
            redisTemplate.delete(createdKeys);
        }
        createdKeys.clear();
    }

    @Test
    @DisplayName("같은 쿠키 IP로 2회까지 통과하고 3회째는 429 예외")
    void reserve_blocksThirdRequest(){
        String trialId=newTrialId();
        String ip=newIp();

        reserve(trialId, ip);
        reserve(trialId, ip);

        assertThatThrownBy(()-> trialUsageLimiter.reserve(trialId, ip))
                .isInstanceOf(GeneralException.class)
                .hasMessage(TrialErrorCode.TRIAL_DAILY_LIMIT_EXCEEDED.getMessage());
    }

    @Test
    @DisplayName("쿠키를 새로 발급받아도 같은 IP면 3회째 차단")
    void reserve_blocksBySameIp(){
        String ip=newIp();
        reserve(newTrialId(), ip);
        reserve(newTrialId(), ip);

        assertThatThrownBy(()-> trialUsageLimiter.reserve(newTrialId(), ip))
                .isInstanceOf(GeneralException.class)
                .hasMessage(TrialErrorCode.TRIAL_DAILY_LIMIT_EXCEEDED.getMessage());
    }

    @Test
    @DisplayName("IP가 바뀌어도 같은 쿠키면 3회째 차단")
    void  reserve_blocksBySameCookie(){
        String trialId=newTrialId();

        reserve(trialId, newIp());
        reserve(trialId, newIp());

        assertThatThrownBy(()-> trialUsageLimiter.reserve(trialId, newIp()))
                .isInstanceOf(GeneralException.class)
                .hasMessage(TrialErrorCode.TRIAL_DAILY_LIMIT_EXCEEDED.getMessage());
    }

    @Test
    @DisplayName("차단된 요청은 쿠키 IP 카운트를 올리지 않음")
    void blockedRequest_doesNotIncrement(){
        String trialId=newTrialId();
        String ip=newIp();

        reserve(trialId,ip);

        TrialUsage usage=reserve(trialId, ip);

        for(int i=0;i<3;i++){
            assertThatThrownBy(()->trialUsageLimiter.reserve(trialId, ip))
                    .isInstanceOf(GeneralException.class);
        }

        assertThat(redisTemplate.opsForValue().get(usage.cookieKey())).isEqualTo("2");
        assertThat(redisTemplate.opsForValue().get(usage.ipKey())).isEqualTo("2");
    }

    @Test
    @DisplayName("IP 한도에 막히면 쿠키 카운트도 올라가지 않음. (두 키를 함께 처리)")
    void blockedByIp_doesNotIncrementCookie() {
        String ip = newIp();
        reserve(newTrialId(), ip);
        reserve(newTrialId(), ip);

        String freshTrialId = newTrialId();
        assertThatThrownBy(() -> trialUsageLimiter.reserve(freshTrialId, ip))
                .isInstanceOf(GeneralException.class);

        reserve(freshTrialId, newIp());
        reserve(freshTrialId, newIp());
    }

    @Test
    @DisplayName("release하면 두 키 모두 반납되어 다시 요청할 수 있다")
    void release_restoresBothKeys() {
        String trialId = newTrialId();
        String ip = newIp();
        reserve(trialId, ip);
        TrialUsage second = reserve(trialId, ip);

        trialUsageLimiter.release(second);

        assertThat(redisTemplate.opsForValue().get(second.cookieKey())).isEqualTo("1");
        assertThat(redisTemplate.opsForValue().get(second.ipKey())).isEqualTo("1");
        reserve(trialId, ip);
    }

    @Test
    @DisplayName("release를 여러 번 해도 0 아래로 내려가지 않는다")
    void release_doesNotGoBelowZero() {
        TrialUsage usage = reserve(newTrialId(), newIp());

        trialUsageLimiter.release(usage);
        trialUsageLimiter.release(usage);

        assertThat(redisTemplate.opsForValue().get(usage.cookieKey())).isEqualTo("0");
        assertThat(redisTemplate.opsForValue().get(usage.ipKey())).isEqualTo("0");
    }

    @Test
    @DisplayName("두 키 모두 자정까지 TTL이 설정된다")
    void reserve_setsTtlUntilMidnight() {
        TrialUsage usage = reserve(newTrialId(), newIp());

        Long cookieTtl = redisTemplate.getExpire(usage.cookieKey(), TimeUnit.SECONDS);
        Long ipTtl = redisTemplate.getExpire(usage.ipKey(), TimeUnit.SECONDS);

        assertThat(cookieTtl).isBetween(1L, 86_400L);
        assertThat(ipTtl).isBetween(1L, 86_400L);
    }

    @Test
    @DisplayName("체험 키는 로그인 사용량 키와 분리되고, IP 원문이 키에 남지 않는다")
    void keys_areSeparatedAndIpIsHashed() {
        String ip = newIp();
        TrialUsage usage = reserve(newTrialId(), ip);

        assertThat(usage.cookieKey()).startsWith(TrialUsageLimiter.COOKIE_KEY_PREFIX);
        assertThat(usage.ipKey()).startsWith(TrialUsageLimiter.IP_KEY_PREFIX);
        assertThat(usage.cookieKey()).doesNotStartWith("AI_USAGE:LETTER_ANALYZE:");
        assertThat(usage.ipKey()).doesNotContain(ip);
    }


    @Test
    @DisplayName("release해도 요청 횟수는 반납되지 않아, 같은 쿠키로 요청 한도에 닿으면 TRIAL_42902로 차단")
    void attemptLimit_isNotReleased(){
        String trialId=newTrialId();

        for(int i=0;i<3;i++){
            TrialUsage usage=reserve(trialId, newIp());
            trialUsageLimiter.release(usage);
            assertThat(redisTemplate.opsForValue().get(usage.cookieKey())).isEqualTo("0");
        }

        assertThatThrownBy(()->trialUsageLimiter.reserve(trialId, newIp()))
                .isInstanceOf(GeneralException.class)
                .hasMessage(TrialErrorCode.TRIAL_DAILY_ATTEMPT_EXCEEDED.getMessage());
        assertThat(redisTemplate.opsForValue().get(trialUsageLimiter.attemptKeyOf(trialId))).isEqualTo("3");
    }

    @Test
    @DisplayName("요청 한도에 막힌 요청은 쿠키 IP 카운트를 올리지 않음")
    void attemptLimit_blockedRequestDoesNotIncrementOthers(){
        String trialId=newTrialId();
        for(int i=0;i<3;i++){
            trialUsageLimiter.release(reserve(trialId, newIp()));
        }
        String freshIp=newIp();
        String cookieKey=trialUsageLimiter.attemptKeyOf(trialId)
                .replace(TrialUsageLimiter.ATTEMPT_KEY_PREFIX, TrialUsageLimiter.COOKIE_KEY_PREFIX);

        assertThatThrownBy(()->trialUsageLimiter.reserve(trialId, freshIp))
                .isInstanceOf(GeneralException.class)
                .hasMessage(TrialErrorCode.TRIAL_DAILY_ATTEMPT_EXCEEDED.getMessage());

        assertThat(redisTemplate.opsForValue().get(cookieKey)).isEqualTo("0");
        assertThat(redisTemplate.opsForValue().get(trialUsageLimiter.attemptKeyOf(trialId))).isEqualTo("3");
    }

    @Test
    @DisplayName("일반 한도에 막힌 요청은 요청 횟수를 올리지 않음")
    void dailyLimit_blockedRequestDoesNotIncrementAttempt(){
        String trialId=newTrialId();
        String ip=newIp();
        reserve(trialId, ip);
        reserve(trialId, ip);

        assertThatThrownBy(()->trialUsageLimiter.reserve(trialId, ip))
                .isInstanceOf(GeneralException.class)
                .hasMessage(TrialErrorCode.TRIAL_DAILY_LIMIT_EXCEEDED.getMessage());
        assertThat(redisTemplate.opsForValue().get(trialUsageLimiter.attemptKeyOf(trialId))).isEqualTo("2");
    }

    @Test
    @DisplayName("요청 횟수 키도 자정까지 TTL이 설정되고, 로그인 사용량 키와 분리된다")
    void attemptKey_hasTtlAndSeparatePrefix(){
        String trialId=newTrialId();
        reserve(trialId, newIp());
        String attemptKey=trialUsageLimiter.attemptKeyOf(trialId);

        Long ttl=redisTemplate.getExpire(attemptKey, TimeUnit.SECONDS);
        assertThat(ttl).isBetween(1L, 86_400L);
        assertThat(attemptKey).startsWith(TrialUsageLimiter.ATTEMPT_KEY_PREFIX);
        assertThat(attemptKey).doesNotStartWith("AI_USAGE:LETTER_ANALYZE:");
    }

    @Test
    @DisplayName("자정까지 1초 미만이 남아도 TTL은 최소 1초로 보장된다")
    void ttl_isAtLeastOneSecondJustBeforeMidnight(){
        assertThat(TrialUsageLimiter.ttlSecondsUntilMidnight(seoul("2026-12-30T23:59:59.500"))).isEqualTo(1L);
        assertThat(TrialUsageLimiter.ttlSecondsUntilMidnight(seoul("2026-12-30T23:59:59.999"))).isEqualTo(1L);
    }

    @Test
    @DisplayName("TTL은 초 단위로 올림하여 계산된다")
    void ttl_isRoundedUp(){
        assertThat(TrialUsageLimiter.ttlSecondsUntilMidnight(seoul("2026-12-30T23:59:58.300"))).isEqualTo(2L);
        assertThat(TrialUsageLimiter.ttlSecondsUntilMidnight(seoul("2026-12-30T12:00:00"))).isEqualTo(43_200L);
        assertThat(TrialUsageLimiter.ttlSecondsUntilMidnight(seoul("2026-12-30T00:00:00"))).isEqualTo(86_400L);
    }

    @Test
    @DisplayName("자정 직전 예약 시 날짜 키와 TTL이 같은 시각 기준으로 계산되고, 키가 즉시 삭제되지 않는다")
    void reserve_justBeforeMidnight_keepsKeysWithSameDate(){
        TrialUsageLimiter limiter=limiterAt("2026-12-30T23:59:58.300");
        String trialId=newTrialId();
        String ip=newIp();

        TrialUsage usage=limiter.reserve(trialId, ip);
        String attemptKey=limiter.attemptKeyOf(trialId);
        createdKeys.add(usage.cookieKey());
        createdKeys.add(usage.ipKey());
        createdKeys.add(attemptKey);

        assertThat(usage.cookieKey()).endsWith(":20261230");
        assertThat(usage.ipKey()).endsWith(":20261230");
        assertThat(attemptKey).endsWith(":20261230");
        assertThat(redisTemplate.opsForValue().get(usage.cookieKey())).isEqualTo("1");
        assertThat(redisTemplate.getExpire(usage.cookieKey(), TimeUnit.SECONDS)).isBetween(1L, 2L);
        assertThat(redisTemplate.getExpire(usage.ipKey(), TimeUnit.SECONDS)).isBetween(1L, 2L);
        assertThat(redisTemplate.getExpire(attemptKey, TimeUnit.SECONDS)).isBetween(1L, 2L);
    }

    @Test
    @DisplayName("자정이 지나면 새 날짜 키를 사용한다")
    void reserve_afterMidnight_usesNextDateKey(){
        TrialUsageLimiter limiter=limiterAt("2026-12-31T00:00:00.000");
        String trialId=newTrialId();

        TrialUsage usage=limiter.reserve(trialId, newIp());
        createdKeys.add(usage.cookieKey());
        createdKeys.add(usage.ipKey());
        createdKeys.add(limiter.attemptKeyOf(trialId));

        assertThat(usage.cookieKey()).endsWith(":20261231");
        assertThat(redisTemplate.getExpire(usage.cookieKey(), TimeUnit.SECONDS)).isBetween(86_000L, 86_400L);
    }

    @Test
    @DisplayName("같은 IP로 서로 다른 쿠키 요청이 동시에 몰려도 IP 한도(2회)만큼만 통과한다")
    void concurrentRequestsFromSameIp_passOnlyUpToLimit() throws InterruptedException{
        String ip=newIp();
        int threads=20;
        ExecutorService executor=Executors.newFixedThreadPool(threads);
        CountDownLatch ready=new CountDownLatch(threads);
        CountDownLatch start=new CountDownLatch(1);
        CountDownLatch done=new CountDownLatch(threads);
        AtomicInteger success=new AtomicInteger();
        AtomicInteger limited=new AtomicInteger();
        AtomicInteger unexpected=new AtomicInteger();

        for(int i=0;i<threads;i++){
            String trialId=newTrialId();
            createdKeys.add(trialUsageLimiter.attemptKeyOf(trialId));
            createdKeys.add(TrialUsageLimiter.COOKIE_KEY_PREFIX+trialId+":"+todayKeySuffix(trialId));
            executor.submit(()->{
                ready.countDown();
                try{
                    start.await();
                    TrialUsage usage=trialUsageLimiter.reserve(trialId, ip);
                    createdKeys.add(usage.ipKey());
                    success.incrementAndGet();
                }catch(GeneralException e){
                    if(TrialErrorCode.TRIAL_DAILY_LIMIT_EXCEEDED.getMessage().equals(e.getMessage())){
                        limited.incrementAndGet();
                    }else{
                        unexpected.incrementAndGet();
                    }
                }catch(Exception e){
                    unexpected.incrementAndGet();
                }finally{
                    done.countDown();
                }
            });
        }

        ready.await();
        start.countDown();
        assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
        executor.shutdown();

        assertThat(success.get()).isEqualTo(2);
        assertThat(limited.get()).isEqualTo(threads-2);
        assertThat(unexpected.get()).isZero();
    }

    private String todayKeySuffix(String trialId){
        String attemptKey=trialUsageLimiter.attemptKeyOf(trialId);
        return attemptKey.substring(attemptKey.lastIndexOf(':')+1);
    }

    private TrialUsageLimiter limiterAt(String seoulDateTime){
        Instant instant=seoul(seoulDateTime).toInstant();
        TrialUsageLimiter limiter=new TrialUsageLimiter(redisTemplate);
        ReflectionTestUtils.setField(limiter, "clock", Clock.fixed(instant, SEOUL));
        ReflectionTestUtils.setField(limiter, "cookieDailyLimit", 2);
        ReflectionTestUtils.setField(limiter, "ipDailyLimit", 2);
        ReflectionTestUtils.setField(limiter, "attemptDailyLimit", 3);
        return limiter;
    }

    private static ZonedDateTime seoul(String localDateTime){
        return LocalDateTime.parse(localDateTime).atZone(SEOUL);
    }

    private TrialUsage reserve(String trialId, String ip){
        TrialUsage usage=trialUsageLimiter.reserve(trialId, ip);
        createdKeys.add(usage.cookieKey());
        createdKeys.add(usage.ipKey());
        createdKeys.add(trialUsageLimiter.attemptKeyOf(trialId));

        return usage;
    }

    private String newTrialId(){
        return UUID.randomUUID().toString();
    }

    private String newIp(){
        return "test-"+UUID.randomUUID();
    }
}