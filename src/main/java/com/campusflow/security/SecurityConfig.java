package com.campusflow.security;

import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    private static final String[] PUBLIC_ENDPOINTS = {
            "/api/auth/**",
            // Called by payOS without a login; every request is checked by its HMAC signature
            "/api/payments/payos/webhook",
            "/uploads/**",
            "/actuator/health",
            // WebSocket handshake; the JWT is checked on the STOMP CONNECT frame instead
            "/ws",
            "/ws/**",
            "/error",
            "/v3/api-docs/**",
            "/swagger-ui/**",
            "/swagger-ui.html"
    };

    private static final String[] PUBLIC_GET_ENDPOINTS = {
            "/api/items/**",
            "/api/categories/**",
            "/api/universities",
            "/api/wanted-posts",
            "/api/wanted-posts/*",
            "/api/users/*",
            "/api/users/*/items",
            "/api/users/*/reviews",
            "/api/users/*/badges",
            "/api/leaderboard",
            "/api/leaderboard/titles",
            "/api/rewards/profile/*",
            "/api/rewards/showcase"
    };

    // The user's own account; must be matched before the public /api/users/* rules above
    private static final String[] OWN_ACCOUNT_ENDPOINTS = {
            "/api/users/me",
            "/api/users/me/**"
    };

    // Creating or changing listings, exchanges and chats requires a verified student email
    private static final String[] VERIFIED_WRITE_ENDPOINTS = {
            "/api/items/**",
            "/api/exchange-requests/**",
            "/api/conversations/**",
            "/api/reports/**",
            "/api/wanted-posts/**",
            "/api/reviews/**",
            "/api/urgent-requests/**",
            "/api/ai/**"
    };

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
            JwtAuthenticationConverter jwtAuthenticationConverter,
            SecurityErrorHandler securityErrorHandler,
            AccountStatusService accountStatusService) throws Exception {
        http
                // Tokens travel in the Authorization header, not cookies, so CSRF does not apply
                .csrf(AbstractHttpConfigurer::disable)
                .cors(cors -> { })
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(PUBLIC_ENDPOINTS).permitAll()
                        .requestMatchers(OWN_ACCOUNT_ENDPOINTS).authenticated()
                        .requestMatchers(HttpMethod.GET, PUBLIC_GET_ENDPOINTS).permitAll()
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/moderation/**").hasAnyRole("MODERATOR", "ADMIN")
                        .requestMatchers(HttpMethod.POST, VERIFIED_WRITE_ENDPOINTS).hasAuthority(JwtService.AUTHORITY_EMAIL_VERIFIED)
                        .requestMatchers(HttpMethod.PUT, VERIFIED_WRITE_ENDPOINTS).hasAuthority(JwtService.AUTHORITY_EMAIL_VERIFIED)
                        .requestMatchers(HttpMethod.PATCH, VERIFIED_WRITE_ENDPOINTS).hasAuthority(JwtService.AUTHORITY_EMAIL_VERIFIED)
                        .requestMatchers(HttpMethod.DELETE, VERIFIED_WRITE_ENDPOINTS).hasAuthority(JwtService.AUTHORITY_EMAIL_VERIFIED)
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter))
                        .authenticationEntryPoint(securityErrorHandler)
                        .accessDeniedHandler(securityErrorHandler))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(securityErrorHandler)
                        .accessDeniedHandler(securityErrorHandler))
                // Valid token but banned account: refuse immediately instead of waiting for token expiry
                .addFilterAfter(new ActiveAccountFilter(accountStatusService, securityErrorHandler),
                        BearerTokenAuthenticationFilter.class)
                // Admins manage the marketplace but do not trade on it
                .addFilterAfter(new AdminTradingFilter(securityErrorHandler), ActiveAccountFilter.class);
        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /** Used by the login endpoint to check email + password. */
    @Bean
    public AuthenticationManager authenticationManager(CustomUserDetailsService userDetailsService,
            PasswordEncoder passwordEncoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder);
        return new ProviderManager(provider);
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(CorsProperties corsProperties) {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(corsProperties.allowedOrigins());
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type"));
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", config);
        return source;
    }
}
