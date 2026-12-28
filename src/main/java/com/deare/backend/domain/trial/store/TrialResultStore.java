package com.deare.backend.domain.trial.store;

import com.deare.backend.domain.trial.dto.TrialResult;
import com.deare.backend.domain.trial.exception.TrialErrorCode;
import com.deare.backend.global.common.exception.GeneralException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

import javax.swing.text.html.Option;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class TrialResultStore {

    static final String KEY_PREFIX="TRIAL:RESULT:";
    static final Duration TTL=Duration.ofHours(24);

    private final RedisTemplate<String, String> redisTemplate;
    private final ObjectMapper objectMapper;

    public String newToken(){
        return UUID.randomUUID().toString();
    }

    public void save(String token, TrialResult result){
        String json;

        try{
            json=objectMapper.writeValueAsString(result);
        }catch(JsonProcessingException e){
            log.error("[TRIAL] 결과 직렬화 실패 - token: {}", token, e);
            throw new GeneralException(TrialErrorCode.TRIAL_RESULT_SAVE_FAILED);
        }

        try{
            redisTemplate.opsForValue().set(buildKey(token),json, TTL);
        }catch (Exception e){
            log.error("[TRIAL] Redis 저장 실패 - token: {}", token, e);
            throw new GeneralException(TrialErrorCode.TRIAL_RESULT_SAVE_FAILED);
        }
    }

    public Optional<TrialResult> find(String token){
        if(!isValidToken(token)){
            return Optional.empty();
        }
        return Optional.ofNullable(redisTemplate.opsForValue().get(buildKey(token)))
                .map(json->parse(token,json));
    }

    public Optional<TrialResult> consume(String token){
        if(!isValidToken(token)){
            return Optional.empty();
        }

        return Optional.ofNullable(redisTemplate.opsForValue().getAndDelete(buildKey(token)))
                .map(json->parse(token,json));
    }

    private TrialResult parse(String token, String json){
        try{
            return objectMapper.readValue(json, TrialResult.class);
        }catch(JsonProcessingException e){
            log.error("[TRIAL] 결과 역직렬화 실패 - token: {}", token, e);
            throw new GeneralException(TrialErrorCode.TRIAL_RESULT_CORRUPTED);
        }
    }

    private boolean isValidToken(String token){
        if(token==null||token.isBlank()){
            return false;
        }
        try{
            UUID.fromString(token);
            return true;
        }catch(IllegalArgumentException e){
            return false;
        }
    }

    private String buildKey(String token){
        return KEY_PREFIX+token;
    }
}
