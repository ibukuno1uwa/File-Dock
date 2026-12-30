package com.cloudstoragesystem.auth;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.servlet.http.HttpServletRequest;

// Allows each key a number of attempts within a period. Kept in memory, so it starts again when the
// server restarts and would need a shared store if there were ever more than one server.
class RateLimiter {

    private static final int CLEAN_UP_SIZE = 10_000;

    private record Attempts(int count, Instant until) {}

    private final Map<String, Attempts> attempts = new ConcurrentHashMap<>();
    private final int maxAttempts;
    private final Duration period;
    private final Clock clock;

    RateLimiter(int maxAttempts, Duration period, Clock clock) {
        this.maxAttempts = maxAttempts;
        this.period = period;
        this.clock = clock;
    }

    // Counts an attempt and says whether it is allowed. Counting first means attempts made at the same
    // moment cannot all slip through.
    boolean tryAttempt(String key) {
        Instant now = clock.instant();
        if (attempts.size() > CLEAN_UP_SIZE) {
            attempts.values().removeIf(old -> !old.until().isAfter(now));
        }
        Attempts updated = attempts.compute(key, (same, old) -> old == null || !old.until().isAfter(now)
            ? new Attempts(1, now.plus(period))
            : new Attempts(Math.min(old.count() + 1, maxAttempts + 1), old.until()));
        return updated.count() <= maxAttempts;
    }

    // Takes back one attempt that turned out to be fine.
    void giveBack(String key) {
        attempts.computeIfPresent(key, (same, old) -> new Attempts(Math.max(0, old.count() - 1), old.until()));
    }

    void reset(String key) {
        attempts.remove(key);
    }

    // One home or server usually controls a whole block of IPv6 addresses, so the block counts as one.
    static String addressOf(HttpServletRequest request) {
        String address = request.getRemoteAddr();
        if (!address.contains(":")) {
            return address;
        }
        try {
            byte[] bytes = InetAddress.getByName(address).getAddress();
            return bytes.length == 16 ? Arrays.toString(Arrays.copyOf(bytes, 8)) : address;
        } catch (UnknownHostException e) {
            return address;
        }
    }
}
