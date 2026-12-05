package com.decisiondesk.common.web;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * In-memory token buckets keyed by a string (an IP, a token hash). Each bucket holds {@code capacity} requests
 * and refills continuously at {@code capacity} per minute, so short bursts are allowed and the average is capped.
 * Single-instance only (state is per JVM); idle buckets are dropped to bound memory.
 */
public final class RateLimiter {

    private static final int CLEANUP_THRESHOLD = 10_000;
    private static final long IDLE_NANOS = TimeUnit.MINUTES.toNanos(10);

    private final int capacity;
    private final double refillPerNano;
    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();

    public RateLimiter(int requestsPerMinute) {
        this.capacity = requestsPerMinute;
        this.refillPerNano = requestsPerMinute / (double) TimeUnit.MINUTES.toNanos(1);
    }

    /** @return 0 if allowed (and counted), otherwise the seconds to wait before the next request is allowed */
    public long tryAcquire(String key) {
        long now = System.nanoTime();
        if (buckets.size() > CLEANUP_THRESHOLD) {
            buckets.values().removeIf(bucket -> bucket.idleSince(now) > IDLE_NANOS);
        }
        return buckets.computeIfAbsent(key, k -> new Bucket(capacity, now)).take(now, capacity, refillPerNano);
    }

    private static final class Bucket {

        private double tokens;
        private long updatedAt;

        Bucket(int capacity, long now) {
            this.tokens = capacity;
            this.updatedAt = now;
        }

        synchronized long take(long now, int capacity, double refillPerNano) {
            tokens = Math.min(capacity, tokens + (now - updatedAt) * refillPerNano);
            updatedAt = now;
            if (tokens >= 1) {
                tokens -= 1;
                return 0;
            }
            double missingNanos = (1 - tokens) / refillPerNano;
            return Math.max(1, (long) Math.ceil(missingNanos / TimeUnit.SECONDS.toNanos(1)));
        }

        synchronized long idleSince(long now) {
            return now - updatedAt;
        }
    }
}
