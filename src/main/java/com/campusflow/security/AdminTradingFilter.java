package com.campusflow.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import org.springframework.http.server.PathContainer;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * Admin accounts run the platform; they do not trade on it. An admin who could buy, sell or chat
 * would be judging complaints and reports about their own deals, so every marketplace write is
 * refused for {@code ROLE_ADMIN}. Reading stays open (an admin must be able to look at a listing
 * that was reported), and so do the admin's own account settings and notifications.
 * Moderators are students who also trade; for them the conflict is handled per case instead
 * (they cannot decide disputes or reports that involve themselves).
 */
public class AdminTradingFilter extends OncePerRequestFilter {

    static final String ADMIN_ROLE = "ROLE_ADMIN";
    private static final Set<String> READ_METHODS = Set.of("GET", "HEAD", "OPTIONS");
    private static final List<PathPattern> MARKETPLACE_WRITES = parse(
            "/api/items/**",                // listings, photos, bump, comments
            "/api/exchange-requests/**",    // requests, offers, meetups, payments, reviews, evidence, complaints
            "/api/payments/**",
            "/api/conversations/**",        // buyer-seller chat
            "/api/wanted-posts/**",
            "/api/reviews/**",
            "/api/urgent-requests/**",
            "/api/reports/**",              // admins act on content directly instead of reporting it
            "/api/ai/**",
            "/api/users/me/favorites/**",
            "/api/users/{id}/follow",
            "/api/blocks/**",
            "/api/users/me/payout-account"); // admins are never paid

    private final SecurityErrorHandler securityErrorHandler;

    public AdminTradingFilter(SecurityErrorHandler securityErrorHandler) {
        this.securityErrorHandler = securityErrorHandler;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (isAdmin(SecurityContextHolder.getContext().getAuthentication()) && isMarketplaceWrite(request)) {
            securityErrorHandler.handle(request, response, new AdminTradingDeniedException());
            return;
        }
        chain.doFilter(request, response);
    }

    static boolean isMarketplaceWrite(HttpServletRequest request) {
        if (READ_METHODS.contains(request.getMethod())) {
            return false;
        }
        PathContainer path = PathContainer.parsePath(request.getRequestURI().substring(request.getContextPath().length()));
        return MARKETPLACE_WRITES.stream().anyMatch(pattern -> pattern.matches(path));
    }

    private static boolean isAdmin(Authentication authentication) {
        return authentication != null && authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(ADMIN_ROLE::equals);
    }

    private static List<PathPattern> parse(String... patterns) {
        PathPatternParser parser = PathPatternParser.defaultInstance;
        return java.util.Arrays.stream(patterns).map(parser::parse).toList();
    }

    /** Refusal with its own message, so the web app can explain it instead of a generic "forbidden". */
    public static class AdminTradingDeniedException extends AccessDeniedException {

        public AdminTradingDeniedException() {
            super("Admin accounts manage the platform and cannot buy, sell or chat with users");
        }
    }
}
