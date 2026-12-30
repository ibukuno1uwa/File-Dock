package com.cloudstoragesystem.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class RateLimiterTests {

    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");

    private final Clock clock = mock(Clock.class);
    private final RateLimiter limiter = new RateLimiter(2, Duration.ofMinutes(15), clock);

    @Test
    void allowsAttemptsAgainAfterThePeriod() {
        when(clock.instant()).thenReturn(START);
        assertTrue(limiter.tryAttempt("a"));
        assertTrue(limiter.tryAttempt("a"));
        assertFalse(limiter.tryAttempt("a"));
        assertTrue(limiter.tryAttempt("b"));

        when(clock.instant()).thenReturn(START.plus(Duration.ofMinutes(15)));
        assertTrue(limiter.tryAttempt("a"));
    }

    @Test
    void attemptsCanBeTakenBack() {
        when(clock.instant()).thenReturn(START);
        limiter.tryAttempt("a");
        limiter.giveBack("a");
        assertTrue(limiter.tryAttempt("a"));
        assertTrue(limiter.tryAttempt("a"));
        assertFalse(limiter.tryAttempt("a"));
        limiter.reset("a");
        assertTrue(limiter.tryAttempt("a"));
    }

    @Test
    void ipv6AddressesInOneBlockCountTogether() {
        assertEquals(address("2001:db8:1:2::1"), address("2001:db8:1:2:ffff::9"));
        assertNotEquals(address("2001:db8:1:2::1"), address("2001:db8:1:3::1"));
        assertNotEquals(address("192.0.2.1"), address("192.0.2.2"));
    }

    private static String address(String remote) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(remote);
        return RateLimiter.addressOf(request);
    }
}
