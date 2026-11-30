package com.mnotiass.security;

import com.mnotiass.config.AppProperties;
import com.mnotiass.service.SecurityAuditService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private static final int MAX_TRACKED_BUCKETS = 250_000;

    private final AppProperties props;
    private final SecurityAuditService auditService;
    private final ConcurrentHashMap<String, TokenBucket> buckets = new ConcurrentHashMap<>();
    private final AtomicLong cleanupCounter = new AtomicLong(0);

    public RateLimitFilter(AppProperties props, SecurityAuditService auditService) {
        this.props = props;
        this.auditService = auditService;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String uri = request.getRequestURI();
        if ("/actuator/health".equals(uri)) {
            filterChain.doFilter(request, response);
            return;
        }

        var rlConfig = props.getSecurity().getRateLimit();
        String sourceIp = resolveSourceIp(request);

        // 1. Payload size guard (protecao contra payload bomb / exaustao de memoria)
        long contentLength = request.getContentLengthLong();
        if (contentLength > rlConfig.getMaxPayloadBytes()) {
            auditService.record(
                    "PAYLOAD_TOO_LARGE",
                    "HIGH",
                    currentActor(),
                    sourceIp,
                    uri,
                    "Requisicao bloqueada por exceder limite de payload (" + contentLength + " bytes > " + rlConfig.getMaxPayloadBytes() + " bytes)"
            );
            response.setStatus(HttpStatus.PAYLOAD_TOO_LARGE.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write("""
                    {"error":"PAYLOAD_TOO_LARGE","message":"Payload excede o tamanho maximo permitido pela politica de seguranca","maxBytes":%d,"timestamp":"%s"}
                    """.formatted(rlConfig.getMaxPayloadBytes(), Instant.now()));
            return;
        }

        if (!rlConfig.isEnabled()) {
            filterChain.doFilter(request, response);
            return;
        }

        // 2. Token Bucket Rate Limiting por cliente/endpoint
        boolean isAuthEndpoint = uri.startsWith("/api/auth/");
        int rpm = isAuthEndpoint ? rlConfig.getAuthRequestsPerMinute() : rlConfig.getRequestsPerMinute();
        int capacity = isAuthEndpoint ? Math.max(5, rpm) : Math.max(rlConfig.getBurstCapacity(), rpm);
        double refillPerSecond = rpm / 60.0;

        String bucketKey = resolveBucketKey(request, sourceIp, isAuthEndpoint, rlConfig.isTrustClientSimHeader());
        TokenBucket bucket = buckets.computeIfAbsent(bucketKey, k -> new TokenBucket(capacity, refillPerSecond));

        long nowNanos = System.nanoTime();
        BucketResult result = bucket.tryConsume(nowNanos);

        response.setHeader("X-RateLimit-Limit", String.valueOf(rpm));
        response.setHeader("X-RateLimit-Remaining", String.valueOf(result.remaining()));

        if (!result.allowed()) {
            long retryAfterSec = Math.max(1L, result.retryAfterSeconds());
            response.setHeader("Retry-After", String.valueOf(retryAfterSec));
            auditService.record(
                    "RATE_LIMIT_EXCEEDED",
                    "HIGH",
                    currentActor(),
                    sourceIp,
                    uri,
                    "Sobrecarga detectada para chave=" + bucketKey + " (limite=" + rpm + " req/min)"
            );
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write("""
                    {"error":"RATE_LIMIT_EXCEEDED","message":"Limite de requisicoes excedido. Protecao contra sobrecarga ativa.","retryAfterSeconds":%d,"timestamp":"%s"}
                    """.formatted(retryAfterSec, Instant.now()));
            return;
        }

        // Limpeza periodica de buckets antigos para evitar crescimento ilimitado de memoria
        if (cleanupCounter.incrementAndGet() % 2048 == 0 && buckets.size() > 5000) {
            evictStaleBuckets(nowNanos);
        }

        filterChain.doFilter(request, response);
    }

    private String resolveBucketKey(HttpServletRequest request, String ip, boolean isAuth, boolean trustSimHeader) {
        if (isAuth) {
            if (trustSimHeader) {
                String simClient = request.getHeader("X-Load-Client");
                if (simClient != null && !simClient.isBlank() && simClient.length() <= 64) {
                    return "auth-sim:" + simClient;
                }
            }
            return "auth:" + ip;
        }
        if (trustSimHeader) {
            String simClient = request.getHeader("X-Load-Client");
            if (simClient != null && !simClient.isBlank() && simClient.length() <= 64) {
                return "sim:" + simClient;
            }
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && !"anonymousUser".equals(auth.getPrincipal())) {
            return "user:" + auth.getName() + ":" + ip;
        }
        return "ip:" + ip;
    }

    private String resolveSourceIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }

    private String currentActor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated()) {
            return auth.getName();
        }
        return "anonymous";
    }

    private void evictStaleBuckets(long nowNanos) {
        long staleThresholdNanos = 120_000_000_000L; // 2 minutos sem uso
        Iterator<Map.Entry<String, TokenBucket>> it = buckets.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, TokenBucket> entry = it.next();
            if (nowNanos - entry.getValue().lastAccessNanos > staleThresholdNanos || buckets.size() > MAX_TRACKED_BUCKETS) {
                it.remove();
            }
        }
    }

    private record BucketResult(boolean allowed, int remaining, long retryAfterSeconds) {}

    private static class TokenBucket {
        private final double capacity;
        private final double refillPerSecond;
        private double tokens;
        private long lastRefillNanos;
        private volatile long lastAccessNanos;

        TokenBucket(int capacity, double refillPerSecond) {
            this.capacity = capacity;
            this.refillPerSecond = refillPerSecond;
            this.tokens = capacity;
            this.lastRefillNanos = System.nanoTime();
            this.lastAccessNanos = this.lastRefillNanos;
        }

        synchronized BucketResult tryConsume(long nowNanos) {
            double elapsedSeconds = (nowNanos - lastRefillNanos) / 1_000_000_000.0;
            if (elapsedSeconds > 0) {
                tokens = Math.min(capacity, tokens + elapsedSeconds * refillPerSecond);
                lastRefillNanos = nowNanos;
            }
            lastAccessNanos = nowNanos;

            if (tokens >= 1.0) {
                tokens -= 1.0;
                return new BucketResult(true, (int) Math.floor(tokens), 0L);
            }
            long waitSec = (long) Math.ceil((1.0 - tokens) / Math.max(0.01, refillPerSecond));
            return new BucketResult(false, 0, waitSec);
        }
    }
}
