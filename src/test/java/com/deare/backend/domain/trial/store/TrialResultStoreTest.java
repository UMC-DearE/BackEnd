package com.deare.backend.domain.trial.store;

import com.deare.backend.domain.trial.dto.TrialResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.test.context.ActiveProfiles;
import static org.assertj.core.api.Assertions.assertThat;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

@ActiveProfiles("test")
@SpringBootTest
class TrialResultStoreTest {
    @Autowired
    private TrialResultStore trialResultStore;

    @Autowired
    private RedisTemplate<String, String> redisTemplate;

    private final List<String> createdTokens=new ArrayList<>();

    @AfterEach
    void cleanUp(){
        createdTokens.forEach(t->redisTemplate.delete(TrialResultStore.KEY_PREFIX+t));
        createdTokens.clear();
    }

    @Test
    @DisplayName("저장한 결과를 같은 token으로 조회하면 동일한 값이 나옴")
    void saveAndFind(){
        String token=newToken();
        TrialResult result=imageResult();

        trialResultStore.save(token,result);
        assertThat(trialResultStore.find(token)).contains(result);
    }

    @Test
    @DisplayName("저장 시 TTL이 24시간으로 설정된다.")
    void save_setsTtl24h(){
        String token=newToken();
        trialResultStore.save(token, imageResult());

        Long ttl= redisTemplate.getExpire(TrialResultStore.KEY_PREFIX+token, TimeUnit.SECONDS);

        assertThat(ttl).isBetween(TrialResultStore.TTL.toSeconds()-10, TrialResultStore.TTL.toSeconds());
    }

    @Test
    @DisplayName("find는 조회만 하고 삭제하지 않는다.")
    void find_doesNotDelete(){
        String token=newToken();
        trialResultStore.save(token, imageResult());
        trialResultStore.find(token);
        assertThat(trialResultStore.find(token)).isPresent();
    }

    @Test
    @DisplayName("consume은 결과를 반환하고 삭제해서 두 번째 consume은 비어있음")
    void consume_onlyOnce(){
        String token=newToken();
        TrialResult result=imageResult();
        trialResultStore.save(token, result);

        assertThat(trialResultStore.consume(token)).contains(result);
        assertThat(trialResultStore.consume(token)).isEmpty();
        assertThat(trialResultStore.find(token)).isEmpty();
    }

    @Test
    @DisplayName("텍스트 체험 결과(ocrText null, 이미지 없음)도 저장·조회된다")
    void textResult_roundTrip() {
        String token = newToken();
        TrialResult result = new TrialResult(
                "편지 원문", null, "고마움을 담은 편지",
                List.of(1L, 2L), List.of(), System.currentTimeMillis()
        );

        trialResultStore.save(token, result);

        TrialResult found = trialResultStore.find(token).orElseThrow();
        assertThat(found.ocrText()).isNull();
        assertThat(found.imageKeys()).isEmpty();
    }

    @Test
    @DisplayName("저장되지 않은 token은 비어있다")
    void unknownToken_isEmpty() {
        String token = newToken();

        assertThat(trialResultStore.find(token)).isEmpty();
        assertThat(trialResultStore.consume(token)).isEmpty();
    }

    @Test
    @DisplayName("UUID 형식이 아닌 token은 Redis 조회 없이 비어있다")
    void invalidToken_isEmpty() {
        assertThat(trialResultStore.find("not-a-uuid")).isEmpty();
        assertThat(trialResultStore.consume("../../etc")).isEmpty();
        assertThat(trialResultStore.find(null)).isEmpty();
        assertThat(trialResultStore.consume(" ")).isEmpty();
    }


    private String newToken(){
        String token= trialResultStore.newToken();
        createdTokens.add(token);
        return token;
    }

    private TrialResult imageResult(){
        return new TrialResult(
                "OCR 본문","OCR 본문","응원+격리 편지 테스트 편지 내용",
                List.of(21L, 22L), List.of("trial/abc/1.jpg"), System.currentTimeMillis()
        );
    }
}