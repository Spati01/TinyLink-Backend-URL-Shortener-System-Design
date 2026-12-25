package com.tinylink.controllers;

import com.tinylink.dto.ShortenUrlRequest;
import com.tinylink.dto.ShortenUrlResponse;
import com.tinylink.dto.UrlAnalyticsResponse;
import com.tinylink.dto.UrlStatsResponse;
import com.tinylink.services.RateLimitService;
import com.tinylink.services.UrlShortenerService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api")
@Slf4j
@RequiredArgsConstructor
public class UrtShortenerController {

    private final UrlShortenerService urlShortenerService;
    private final RateLimitService rateLimitService;

    @PostMapping("/shorten")
    public ResponseEntity<?> shortenUrl(@Valid @RequestBody ShortenUrlRequest request, HttpServletRequest httpRequest) {
        String clientIp = getClientIp(httpRequest);
        if (!rateLimitService.isAllowed(clientIp)) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(Map.of(
                    "error", "Rate limit exceeded. Please try again later.",
                    "remainingRequests", rateLimitService.getRemainingRequests(clientIp),
                    "timeUntilReset", rateLimitService.getTimeUntilReset(clientIp)
            ));
        }
        // Continue with URL shortening logic

        try {
            ShortenUrlResponse response = urlShortenerService.shortenUrl(request, clientIp);
            return ResponseEntity.ok(response);
        } catch (IllegalArgumentException e) {
            log.error("Error occurred while shortening URL", e);
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            log.error("Unexpected error occurred while shortening URL", e);
            return ResponseEntity
                    .status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("error", "An unexpected error occurred. Please try again later."));
        }
    }

    @GetMapping("/{shortCode}")
    public ResponseEntity<Void> redirectToOriginalUrl(@PathVariable("shortCode") String shortCode, HttpServletRequest request, HttpServletResponse response) {

        String clientIp = getClientIp(request);
        String userAgent = request.getHeader("User-Agent");
        String referer = request.getHeader("Referer");

        Optional<String> originalUrl = urlShortenerService.getOriginalUrl(shortCode);

        if (originalUrl.isPresent()) {
            urlShortenerService.recordClickEvent(shortCode, clientIp, userAgent, referer);
            response.setHeader("Location", originalUrl.get());
            return ResponseEntity.status(HttpStatus.FOUND).build();
        } else {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }


    }


    @GetMapping("/stats/{shortCode}")
    public ResponseEntity<?> getClickStats(@PathVariable("shortCode") String shortCode) {

        Optional<UrlStatsResponse> stats = urlShortenerService.getUrlStates(shortCode);
        if (stats.isPresent()) {
            return ResponseEntity.ok(stats.get());
        } else {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "Short code not found."));
        }
    }

    @GetMapping("/analytics/{shortCode}")
    public ResponseEntity<?> getClickAnalytics(@PathVariable("shortCode") String shortCode) {

        Optional<UrlAnalyticsResponse> analytics = urlShortenerService.getUrlAnalytics(shortCode);
        if (analytics.isPresent()) {
            return ResponseEntity.ok(analytics.get());
        } else {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "Short code not found."));
        }
    }


    @DeleteMapping("/{shortCode}")
    public ResponseEntity<?> deleteUrl(@PathVariable("shortCode") String shortCode) {
        boolean deleted = urlShortenerService.deleteUrl(shortCode);
        if (deleted) {
            return ResponseEntity.ok(Map.of("message", "Short code deleted successfully."));
        } else {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "Short code not found."));
        }
    }

    private String getClientIp(HttpServletRequest httpRequest) {
        String xforwardedFor = httpRequest.getHeader("X-Forwarded-For");
        if (xforwardedFor != null && !xforwardedFor.isEmpty()) {
            return xforwardedFor.split(",")[0].trim();
        }

        String xRealIp = httpRequest.getHeader("X-Real-IP");
        if (xRealIp != null && !xRealIp.isEmpty()) {
            return xRealIp;
        }

        return httpRequest.getRemoteAddr();
    }


}