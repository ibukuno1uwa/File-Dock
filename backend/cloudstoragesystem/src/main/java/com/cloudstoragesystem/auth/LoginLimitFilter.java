package com.cloudstoragesystem.auth;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;

import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import com.cloudstoragesystem.data.UserAccount;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

// Slows down password guessing. Limits are per address, so nobody can lock another person out of
// their account from somewhere else.
class LoginLimitFilter extends OncePerRequestFilter {

    private static final Duration PERIOD = Duration.ofMinutes(15);
    private static final int MAX_EMAIL_LENGTH = 254;

    // Matches the same requests as the login itself, however the path is written.
    private final RequestMatcher login = PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/auth/login");
    // Guessing one account's password.
    private final RateLimiter byAccount = new RateLimiter(10, PERIOD, Clock.systemUTC());
    // Trying many accounts. Higher, because people at a school or office can share an address.
    private final RateLimiter byAddress = new RateLimiter(50, PERIOD, Clock.systemUTC());

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!login.matches(request)) {
            chain.doFilter(request, response);
            return;
        }
        String address = RateLimiter.addressOf(request);
        String email = request.getParameter("email") == null ? "" : UserAccount.normalizeEmail(request.getParameter("email"));
        String account = address + " " + email.substring(0, Math.min(email.length(), MAX_EMAIL_LENGTH));

        if (!byAddress.tryAttempt(address) || !byAccount.tryAttempt(account)) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            return;
        }
        chain.doFilter(request, response);
        // Only failed logins should count.
        if (response.getStatus() == HttpStatus.NO_CONTENT.value()) {
            byAddress.giveBack(address);
            byAccount.reset(account);
        }
    }
}
