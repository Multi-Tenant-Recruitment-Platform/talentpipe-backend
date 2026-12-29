package com.talentpipe.security;

import com.talentpipe.common.util.SafeTextNormalizer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

/**
 * Throttles unauthenticated credential, token-verification, and registration
 * endpoints per client IP using a bounded {@link RateLimitStore} strategy.
 */
public class LoginRateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(LoginRateLimitFilter.class);
    private static final UrlPathHelper PATH_HELPER = new UrlPathHelper();

    private static final Set<String> LIMITED_PATHS = Set.of(
            "/api/v1/auth/login",
            "/api/v1/auth/login/select",
            "/api/v1/auth/register",
            "/api/v1/auth/refresh",
            "/api/v1/auth/verify-email",
            "/api/v1/auth/forgot-password",
            "/api/v1/auth/password-reset/confirm",
            "/api/v1/auth/resend-verification",
            "/api/v1/auth/accept-invite",
            "/api/v1/public/candidates/register",
            "/api/v1/public/candidates/email-change/confirm",
            "/api/v1/candidates/me/email-change");

    private final RateLimitStore rateLimitStore;
    private final SecurityErrorWriter errorWriter;

    public LoginRateLimitFilter(SecurityErrorWriter errorWriter, int maxPerMinute) {
        this(errorWriter, new BoundedInMemoryRateLimitStore(maxPerMinute, Duration.ofMinutes(1)));
    }

    public LoginRateLimitFilter(SecurityErrorWriter errorWriter, RateLimitStore rateLimitStore) {
        this.errorWriter = errorWriter;
        this.rateLimitStore = rateLimitStore;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String normalizedPath = PATH_HELPER.getPathWithinApplication(request);
        return !LIMITED_PATHS.contains(normalizedPath);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String clientIp = clientIp(request);
        Instant now = Instant.now();

        if (!rateLimitStore.tryAcquire(clientIp, now)) {
            long retryAfter = rateLimitStore.secondsUntilReset(clientIp, now);
            log.warn("Rate limit exceeded for {} on {}",
                    SafeTextNormalizer.forLog(clientIp),
                    SafeTextNormalizer.forLog(PATH_HELPER.getPathWithinApplication(request)));
            response.setHeader("Retry-After", String.valueOf(retryAfter));
            errorWriter.write(request, response, HttpStatus.TOO_MANY_REQUESTS,
                    "Too many attempts. Try again in " + retryAfter + " second(s).");
            return;
        }

        filterChain.doFilter(request, response);
    }

    private static String clientIp(HttpServletRequest request) {
        String remoteAddr = request.getRemoteAddr();
        return remoteAddr == null ? "unknown" : remoteAddr;
    }
}
