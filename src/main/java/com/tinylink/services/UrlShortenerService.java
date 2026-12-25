package com.tinylink.services;


import com.tinylink.dto.ShortenUrlRequest;
import com.tinylink.dto.ShortenUrlResponse;
import com.tinylink.dto.UrlAnalyticsResponse;
import com.tinylink.dto.UrlStatsResponse;
import com.tinylink.models.ClickEvent;
import com.tinylink.models.UrlData;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class UrlShortenerService {

    private final RedisTemplate<String, Object> redisTemplate;

    private final Map<String, UrlData> urlMapping = new ConcurrentHashMap<>();

    private final Map<String, List<ClickEvent>> clickAnalytics = new ConcurrentHashMap<>();

    @Value("${URLShortener.base-url}")
    private String baseUrl;
    @Value("${URLShortener.short-code.length}")
    private int shortCodeLength;
    @Value("${URLShortener.short-code.max-attempts}")
    private int maxGeneratedAttempts;
    @Value("${URLShortener.cache.ttl}")
    private int cacheTtlMinutes;

    private static final String BASE_62_CHARS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";

    public ShortenUrlResponse shortenUrl(ShortenUrlRequest request, String clientIp) {

        String shortCode = request.getCustomAlias();

        if (shortCode == null || shortCode.isEmpty()) {
            shortCode = generateUniqueShortCode();
        } else {
            shortCode = shortCode.trim();

            if (shortCodeExists(shortCode)) {
                throw new IllegalArgumentException("Custom alias already exists." + shortCode);
            }
        }
        UrlData urlData = UrlData.builder()
                .originalUrl(request.getOriginalUrl())
                .shortCode(shortCode)
                .createdAt(LocalDateTime.now())
                .expireAt(request.getExpireAt())
                .createdByIp(clientIp)
                .clickCount(0)
                .isActive(true)
                .clickEvents(new ArrayList<>())
                .build();

        urlMapping.put(shortCode, urlData);
        clickAnalytics.put(shortCode, new ArrayList<>());
        cacheUrl(shortCode, request.getOriginalUrl());

        log.info("Shortened URL created: {} -> {}", request.getOriginalUrl(), shortCode);

        return ShortenUrlResponse.builder()
                .shortUrl(buildShortUrl(shortCode))
                .shortCode(shortCode)
                .originalUrl(request.getOriginalUrl())
                .createdAt(urlData.getCreatedAt())
                .expireAt(urlData.getExpireAt())
                .build();
    }

    private String buildShortUrl(String shortCode) {
        String normalizedBaseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        return normalizedBaseUrl + "/api/" + shortCode;
    }

    private void cacheUrl(String shortCode, String originalUrl) {
        try {
            redisTemplate.opsForValue().set(
                    "url:" + shortCode,
                    originalUrl,
                    cacheTtlMinutes,
                    TimeUnit.MINUTES

            );
            log.info("Successfully cached URL: url:{}", shortCode);
        } catch (Exception e) {
            log.error("Error caching URL: {} : {} ", shortCode, e.getMessage());
        }
    }


    private String generateUniqueShortCode() {
        for (int attempt = 0; attempt < maxGeneratedAttempts; attempt++) {
            String shortCode = generateRandomBase62ShortCode();
            if (!shortCodeExists(shortCode)) {
                return shortCode;
            }
        }

        throw new RuntimeException("Failed to generate a unique short code after " + maxGeneratedAttempts + " attempts.");

    }

    private boolean shortCodeExists(String shortCode) {
        return urlMapping.containsKey(shortCode);
    }

    private String generateRandomBase62ShortCode() {
        StringBuilder sb = new StringBuilder(shortCodeLength);
        for (int i = 0; i < shortCodeLength; i++) {
            int randomIndex = ThreadLocalRandom.current().nextInt(0, BASE_62_CHARS.length());
            sb.append(BASE_62_CHARS.charAt(randomIndex));
        }


        return sb.toString();
    }

    public Optional<String> getOriginalUrl(String shortCode) {
        String cacheUrl = getCachedUrl(shortCode);
        if (cacheUrl != null) {
            return Optional.of(cacheUrl);
        }
        UrlData urlData = urlMapping.get(shortCode);
        if (urlData != null && urlData.isActive()) {
            if (isExpired(urlData)) {
                urlData.setActive(false);
                return Optional.empty();
            }
            cacheUrl(shortCode, urlData.getOriginalUrl());
            return Optional.of(urlData.getOriginalUrl());
        }

        return Optional.empty();
    }

    private boolean isExpired(UrlData urlData) {
        return urlData.getExpireAt() != null && urlData.getExpireAt().isBefore(LocalDateTime.now());
    }

    private String getCachedUrl(String shortCode) {
        try {
            return (String) redisTemplate.opsForValue().get("url:" + shortCode);
        } catch (Exception e) {
            log.warn("Error retrieving cached URL for short code: {} : {}", shortCode, e.getMessage());
            return null;
        }

    }

    public void recordClickEvent(String shortCode, String clientIp, String userAgent, String referer) {

        UrlData urlData = urlMapping.get(shortCode);
        if (urlData != null && urlData.isActive()) {
            urlData.setClickCount(urlData.getClickCount() + 1);
            ClickEvent clickEvent = ClickEvent.builder()
                    .timestamp(LocalDateTime.now())
                    .ipAddress(clientIp)
                    .userAgent(userAgent)
                    .referrer(referer)
                    .build();


            clickAnalytics.computeIfAbsent(shortCode, key -> new ArrayList<>()).add(clickEvent);

            log.debug("Recorded click event for short code: {}", shortCode);
        }
    }

    public Optional<UrlStatsResponse> getUrlStates(String shortCode) {
        UrlData urlData = urlMapping.get(shortCode);
        if (urlData != null) {
            UrlStatsResponse statsResponse = UrlStatsResponse.builder()
                    .shortCode(urlData.getShortCode())
                    .originalUrl(urlData.getOriginalUrl())
                    .clicksCount(urlData.getClickCount())
                    .createdAt(urlData.getCreatedAt())
                    .expiresAt(urlData.getExpireAt())
                    .isActive(urlData.isActive())
                    .createdBy(urlData.getCreatedByIp())
                    .build();
            return Optional.of(statsResponse);
        } else {
            return Optional.empty();
        }
    }

    public Optional<UrlAnalyticsResponse> getUrlAnalytics(String shortCode) {
        UrlData urlData = urlMapping.get(shortCode);
        if (urlData != null) {
            List<ClickEvent> clicks = clickAnalytics.getOrDefault(shortCode, new ArrayList<>());
            Map<String, Integer> clicksByReferrer = clicks.stream()
                    .filter(click -> click.getReferrer() != null)
                    .collect(Collectors.groupingBy(
                            ClickEvent::getReferrer,
                            Collectors.summingInt(click -> 1)
                    ));
            Map<String, Integer> clicksByHour = clicks.stream()
                    .collect(Collectors.groupingBy(
                            click -> click.getTimestamp().getHour() + ":00",
                            Collectors.summingInt(click -> 1)
                    ));
            Map<String, Integer> clicksByDay = clicks.stream()
                    .collect(Collectors.groupingBy(
                            click -> click.getTimestamp().toLocalDate().toString(),
                            Collectors.summingInt(click -> 1)
                    ));

            List<ClickEvent> recentClicks = clicks.stream()
                    .sorted((c1, c2) -> c2.getTimestamp().compareTo(c1.getTimestamp()))
                    .limit(10)
                    .toList();

            return Optional.of(UrlAnalyticsResponse.builder()
                    .shortCode(urlData.getShortCode())
                    .originalUrl(urlData.getOriginalUrl())
                    .clicksCount(urlData.getClickCount())
                    .createdAt(urlData.getCreatedAt())
                    .expiresAt(urlData.getExpireAt())
                    .recentClicks(recentClicks)
                    .clicksByReferrer(clicksByReferrer)
                    .clicksByHour(clicksByHour)
                    .clicksByDay(clicksByDay)
                    .build());


        } else {
            return Optional.empty();
        }
    }

    public boolean deleteUrl(String shortCode) {
        UrlData urlData = urlMapping.get(shortCode);
        if (urlData != null) {
            urlData.setActive(false);
            deleteCachedUrl(shortCode);
            log.info("Deleted short code: {}", shortCode);
            return true;
        } else {
            log.warn("Attempted to delete non-existent short code: {}", shortCode);
            return false;
        }
    }

    private void deleteCachedUrl(String shortCode) {
        try {
            redisTemplate.delete("url:" + shortCode);
        } catch (Exception e) {
            log.error("Error occurred while deleting cached URL: {} : {}", shortCode, e.getMessage());
        }
    }

    public void cleanupExpiredUrls() {
        int cleanedCount = 0;
        for (Map.Entry<String, UrlData> entry : urlMapping.entrySet()) {
            UrlData urlData = entry.getValue();
            if (urlData.getExpireAt() != null && urlData.getExpireAt().isBefore(LocalDateTime.now()) && urlData.isActive()) {
                urlData.setActive(false);
                deleteCachedUrl(entry.getKey());
                cleanedCount++;
            }

        }

        if (cleanedCount > 0) {
            log.info("Cleaned up expired URLs: {}", cleanedCount);
        }
    }
}
