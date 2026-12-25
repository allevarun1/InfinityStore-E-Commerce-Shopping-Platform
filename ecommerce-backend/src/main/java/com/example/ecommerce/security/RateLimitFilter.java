package com.example.ecommerce.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/** Per-client-IP throttling of the unauthenticated endpoints (accounts, sign-ups, the shopping assistant). */
public class RateLimitFilter extends OncePerRequestFilter {
    private record Rule(String path, int limit, long windowMillis) {
    }

    /** For paths that carry an id, such as /api/orders/42/pay. */
    private record PatternRule(java.util.regex.Pattern path, String name, int limit, long windowMillis) {
    }

    private final RateLimiter limiter;
    private final List<PatternRule> patternRules;
    private final List<Rule> rules;

    private final boolean behindCloudflare;

    public RateLimitFilter(RateLimiter limiter, int multiplier) {
        this(limiter, multiplier, false);
    }

    /**
     * behindCloudflare: the origin lock is on, so every limited request came through Cloudflare and its
     * CF-Connecting-IP header is the real shopper. Without it, shoppers behind one Cloudflare address share a limit.
     */
    public RateLimitFilter(RateLimiter limiter, int multiplier, boolean behindCloudflare) {
        this.limiter = limiter;
        this.behindCloudflare = behindCloudflare;
        long minute = 60_000L;
        // Payments: a real shopper places a few orders; a script hammering checkout would create many Razorpay orders.
        this.patternRules = List.of(
                new PatternRule(java.util.regex.Pattern.compile("^/api/orders/checkout$"), "checkout", 20 * multiplier, 10 * minute),
                new PatternRule(java.util.regex.Pattern.compile("^/api/orders/\\d+/pay$"), "pay", 30 * multiplier, 10 * minute),
                new PatternRule(java.util.regex.Pattern.compile("^/api/orders/\\d+/pay/verify$"), "pay-verify", 30 * multiplier, 10 * minute));
        this.rules = List.of(
                new Rule("/api/auth/signin", 30 * multiplier, 5 * minute),
                new Rule("/api/auth/phone", 30 * multiplier, 5 * minute),
                new Rule("/api/auth/google", 30 * multiplier, 5 * minute),
                new Rule("/api/auth/otp/send", 10 * multiplier, 15 * minute),
                new Rule("/api/auth/otp/verify", 30 * multiplier, 15 * minute),
                new Rule("/api/auth/truecaller/start", 30 * multiplier, 5 * minute),
                new Rule("/api/auth/signup", 10 * multiplier, 60 * minute),
                new Rule("/api/auth/forgot-password", 5 * multiplier, 15 * minute),
                new Rule("/api/auth/reset-password", 10 * multiplier, 15 * minute),
                new Rule("/api/store/subscribe", 5 * multiplier, 60 * minute),
                new Rule("/api/store/leads", 10 * multiplier, 60 * minute),
                new Rule("/api/store/guest/checkout", 20 * multiplier, 10 * minute),
                new Rule("/api/store/guest/quote", 120 * multiplier, 10 * minute),
                new Rule("/api/store/track", 15 * multiplier, 15 * minute),
                new Rule("/api/assistant/chat", 40 * multiplier, 5 * minute));
    }

    private String client(HttpServletRequest request) {
        String ip = behindCloudflare ? request.getHeader("CF-Connecting-IP") : null;
        return ip == null || ip.isBlank() || ip.length() > 45 ? request.getRemoteAddr() : ip.trim();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if ("POST".equalsIgnoreCase(request.getMethod())) {
            String path = request.getServletPath();
            for (PatternRule rule : patternRules) {
                if (rule.path().matcher(path).matches()) {
                    long retryAfter = limiter.tryAcquire(rule.name() + "|" + client(request), rule.limit(), rule.windowMillis());
                    if (retryAfter > 0) {
                        response.setStatus(429);
                        response.setHeader("Retry-After", String.valueOf(retryAfter));
                        response.setContentType("application/json");
                        response.getWriter().write("{\"message\":\"Too many requests. Please try again later.\"}");
                        return;
                    }
                }
            }
            for (Rule rule : rules) {
                if (rule.path().equals(path)) {
                    long retryAfter = limiter.tryAcquire(path + "|" + client(request), rule.limit(),
                            rule.windowMillis());
                    if (retryAfter > 0) {
                        response.setStatus(429);
                        response.setHeader("Retry-After", String.valueOf(retryAfter));
                        response.setContentType("application/json");
                        response.getWriter().write("{\"message\":\"Too many requests. Please try again later.\"}");
                        return;
                    }
                }
            }
        }
        chain.doFilter(request, response);
    }
}
