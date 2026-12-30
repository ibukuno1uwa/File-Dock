package com.cloudstoragesystem.auth;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.cloudstoragesystem.data.UserAccount;
import com.cloudstoragesystem.data.UserRepository;

import jakarta.servlet.http.HttpServletRequest;

// Login and logout are handled by Spring Security; see SecurityConfig.
@RestController
@RequestMapping("/auth")
public class AuthController {

    private static final int MAX_EMAIL_LENGTH = 254;
    private static final int MIN_PASSWORD_LENGTH = 8;
    // bcrypt cannot hash more than this.
    private static final int MAX_PASSWORD_BYTES = 72;

    // Every account gets free storage, so one address can only make a few a day.
    private final RateLimiter signups = new RateLimiter(5, Duration.ofDays(1), Clock.systemUTC());
    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;

    public AuthController(UserRepository users, PasswordEncoder passwordEncoder) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
    }

    public record SignupRequest(String email, String password) {}

    public record UserResponse(String email) {}

    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse signup(@RequestBody SignupRequest request, HttpServletRequest httpRequest) {
        if (request.email() == null || request.password() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Email and password are required");
        }
        String email = UserAccount.normalizeEmail(request.email());
        if (email.length() > MAX_EMAIL_LENGTH || !email.matches("[^\\s@]+@[^\\s@]+")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a valid email");
        }
        if (request.password().length() < MIN_PASSWORD_LENGTH
                || request.password().getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password must be 8 to 72 characters");
        }
        // Checked after the details, so typing mistakes do not count.
        if (!signups.tryAttempt(RateLimiter.addressOf(httpRequest))) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many accounts created");
        }
        if (users.findByEmail(email).isPresent()) {
            throw emailTaken();
        }
        try {
            users.saveAndFlush(new UserAccount(email, passwordEncoder.encode(request.password())));
        } catch (DataIntegrityViolationException e) {
            // Someone signed up with the same email at the same moment.
            throw emailTaken();
        }
        return new UserResponse(email);
    }

    // Tells the frontend who is signed in; answers 401 when nobody is.
    @GetMapping("/me")
    public UserResponse me(@AuthenticationPrincipal CurrentUser user) {
        return new UserResponse(user.getUsername());
    }

    private static ResponseStatusException emailTaken() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "An account with this email already exists");
    }
}
