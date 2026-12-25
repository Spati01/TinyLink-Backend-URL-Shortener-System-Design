package com.tinylink.services;

import com.tinylink.models.RateLimitData;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
@Slf4j

public class RateLimitService {

    private final RedisTemplate<String, Object> redisTemplate;
    @Value("${URLShortener.rate-limiting.requests-per-minute}")
    private int requestLimitPerMinute;



    @Value("${URLShortener.rate-limiting.requests-per-hour}")
    private int requestLimitPerHour;

    private static final String RATE_LIMIT_KEY_PREFIX = "rate_limit:";

    private final ConcurrentHashMap<String, RateLimitData> rateLimitCache = new ConcurrentHashMap<>();

    public boolean isAllowed(String clientIp) {
        String redisKey = RATE_LIMIT_KEY_PREFIX + clientIp;  // 192.168.1.10
        // rate limit ip is : 192.168.1.10

        LocalDateTime now = LocalDateTime.now();

        RateLimitData data = getRateLimitDataFromRedis(redisKey);

        if (data == null) {
            data = rateLimitCache.computeIfAbsent(clientIp, k -> RateLimitData.builder()
                    .minuteCount(0)
                    .hourCount(0)
                    .minuteWindowStart(now)
                    .hourWindowStart(now)
                    .build());

        }
        if (isWithinMinuteWindow(data, now)) {
            if (data.getMinuteCount() >= requestLimitPerMinute) {
                log.warn("Rate limit exceeded for IP {}: {} requests in the last minute", clientIp, data.getMinuteCount());
                return false;
            }
            data.setMinuteCount(data.getMinuteCount() + 1);
        } else {
            data.setMinuteCount(1);
            data.setMinuteWindowStart(now);
        }


        if (isWithinHourWindow(data, now)) {
            if (data.getHourCount() >= requestLimitPerHour) {
                log.warn("Rate limit exceeded for IP {}: {} requests in the last hour", clientIp, data.getHourCount());
                return false;
            }
            data.setHourCount(data.getHourCount() + 1);
        } else {
            data.setHourCount(1);
            data.setHourWindowStart(now);
        }

        saveRateLimitDataToRedis(redisKey, data);


        return true;
    }

    private boolean isWithinHourWindow(RateLimitData data, LocalDateTime now) {

        return data.getHourWindowStart() != null && ChronoUnit.HOURS.between(data.getHourWindowStart(), now) < 1;

    }

    private boolean isWithinMinuteWindow(RateLimitData data, LocalDateTime now) {
        return data.getMinuteWindowStart() != null && ChronoUnit.MINUTES.between(data.getMinuteWindowStart(), now) < 1;
    }

    private void saveRateLimitDataToRedis(String redisKey, RateLimitData data) {

        try {
            redisTemplate.opsForValue().set(redisKey, data, 1, TimeUnit.HOURS);
        } catch (Exception e) {
            log.warn("Failed to save rate limit data to Redis for key: {} : {}", redisKey, e.getMessage());

        }
    }

    private RateLimitData getRateLimitDataFromRedis(String redisKey) {

        try {
            return (RateLimitData) redisTemplate.opsForValue().get(redisKey);
        } catch (Exception ignored) {
            log.warn("Failed to retrieve rate limit data from Redis for key: {}", redisKey, ignored);
            return null;
        }

    }

    public int getRemainingRequests(String clientIp) {

        String redisKey = RATE_LIMIT_KEY_PREFIX + clientIp;
        RateLimitData data = getRateLimitDataFromRedis(redisKey);

        if (data == null) {
            return requestLimitPerMinute; // If no data, all requests are available
        }

        LocalDateTime now = LocalDateTime.now();

        if (!isWithinMinuteWindow(data, now)) {
            return requestLimitPerMinute; // If outside the minute window, all requests are available
        }

        return Math.max(0, requestLimitPerMinute - data.getMinuteCount());
    }

    public long getTimeUntilReset(String clientIp) {
        String redisKey = RATE_LIMIT_KEY_PREFIX + clientIp;
        RateLimitData data = getRateLimitDataFromRedis(redisKey);

        if (data == null || data.getMinuteWindowStart() == null) {
            return 0; // No data or no window start means no wait time
        }

        LocalDateTime now = LocalDateTime.now();
        if (data.getMinuteCount() >= requestLimitPerHour) {
            LocalDateTime nextMinute = data.getMinuteWindowStart().plusMinutes(1);
            return ChronoUnit.SECONDS.between(now, nextMinute);
        }

        if (data.getHourCount() >= requestLimitPerHour) {
            LocalDateTime nextHour = data.getHourWindowStart().plusHours(1);
            return ChronoUnit.SECONDS.between(now, nextHour);
        }


        return 0;
    }

}
