package com.tinylink.config;


import com.tinylink.services.UrlShortenerService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class CleanupScheduler {

    private final UrlShortenerService urlShortenerService;


    @Scheduled(fixedRateString = "#{${URLShortener.cleanup.interval-minutes} * 60 * 1000}")
    public void cleanupExpiredUrls() {
        try {
            log.debug("Starting cleanup of expired URLs...");
            urlShortenerService.cleanupExpiredUrls();
            log.info("Cleanup of expired URLs completed.");
        } catch (Exception e) {
            log.error("Error occurred while cleaning up expired URLs.", e);
        }
    }

}
