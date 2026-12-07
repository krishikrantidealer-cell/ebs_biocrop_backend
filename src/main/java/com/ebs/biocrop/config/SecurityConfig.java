package com.ebs.biocrop.config;

import com.ebs.biocrop.security.jwt.JwtAuthenticationEntryPoint;
import com.ebs.biocrop.security.jwt.JwtAuthenticationFilter;
import com.ebs.biocrop.security.jwt.JsonAccessDeniedHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.http.HttpMethod;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import org.springframework.beans.factory.annotation.Value;
import java.util.Arrays;
import java.util.List;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private final JwtAuthenticationEntryPoint unauthorizedHandler;
    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final JsonAccessDeniedHandler accessDeniedHandler;
    private final List<String> allowedOrigins;

    public SecurityConfig(
            JwtAuthenticationEntryPoint unauthorizedHandler,
            JwtAuthenticationFilter jwtAuthenticationFilter,
            JsonAccessDeniedHandler accessDeniedHandler,
            @Value("${app.cors.allowed-origins:}") String allowedOrigins) {
        this.unauthorizedHandler = unauthorizedHandler;
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.accessDeniedHandler = accessDeniedHandler;
        this.allowedOrigins = Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .toList();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration authConfig) throws Exception {
        return authConfig.getAuthenticationManager();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .exceptionHandling(exception -> exception.authenticationEntryPoint(unauthorizedHandler)
                        .accessDeniedHandler(accessDeniedHandler))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/v1/admin/sales-agents/**").hasRole("ADMIN")
                        .requestMatchers("/api/v1/admin/reviews/**").hasRole("ADMIN")
                        .requestMatchers("/api/v1/admin/blogs/**").hasRole("ADMIN")
                        .requestMatchers("/api/v1/admin/marketing/**").hasAnyRole("ADMIN", "MARKETING")
                        .requestMatchers("/api/v1/admin/partner-leads/**", "/api/v1/admin/bulk-enquiries/**").hasAnyRole("ADMIN", "SALES_AGENT", "MARKETING")
                        .requestMatchers("/api/v1/admin/orders/**").hasAnyRole("ADMIN", "SALES_AGENT", "MARKETING")
                        .requestMatchers("/api/v1/admin/users/**").hasAnyRole("ADMIN", "SALES_AGENT")
                        .requestMatchers("/api/v1/admin/collections/**").hasAnyRole("ADMIN", "SALES_AGENT", "MARKETING")
                        .requestMatchers("/api/v1/admin/merchandising/**").hasAnyRole("ADMIN", "SALES_AGENT", "MARKETING")
                        .requestMatchers("/api/v1/admin/categories/**", "/api/v1/admin/products/**", "/api/v1/admin/technical-names/**").hasAnyRole("ADMIN", "SALES_AGENT", "MARKETING")
                        .requestMatchers(HttpMethod.GET, "/api/v1/seller/technical-names/**").hasAnyRole("SELLER", "ADMIN", "SALES_AGENT")
                        .requestMatchers(HttpMethod.POST, "/api/v1/variant-labels/**").hasAnyRole("SELLER", "ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/v1/variant-labels/**").hasAnyRole("SELLER", "ADMIN")
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/variant-labels/**").hasAnyRole("SELLER", "ADMIN")
                        .requestMatchers("/api/v1/seller/**").hasRole("SELLER")
                        .requestMatchers(HttpMethod.GET, "/api/v1/checkout/serviceability").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/checkout/webhook", "/api/v1/partner-leads", "/api/v1/bulk-enquiries", "/api/v1/tracking/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/tracking/**").permitAll()
                        .requestMatchers("/api/v1/cart/**").hasRole("CUSTOMER")
                        .requestMatchers("/api/v1/wishlist/**").hasRole("CUSTOMER")
                        .requestMatchers("/api/v1/checkout/**").hasRole("CUSTOMER")
                        .requestMatchers("/api/v1/products/*/reviews/eligibility", "/api/v1/products/*/reviews/my-review").hasRole("CUSTOMER")
                        .requestMatchers(HttpMethod.POST, "/api/v1/products/*/reviews").hasRole("CUSTOMER")


                        .requestMatchers("/api/v1/auth/password/setup").hasAnyRole("ADMIN", "SELLER", "SALES_AGENT", "MARKETING")
                        .requestMatchers(HttpMethod.GET,
                                "/api/v1/products/**",
                                "/api/v1/categories/**",
                                "/api/v1/collections/**",
                                "/api/v1/merchandising/**",
                                "/api/v1/banners",
                                "/api/v1/banners/**",
                                "/api/v1/technical-names/**",
                                "/api/v1/variant-labels/**",
                                "/api/v1/blogs",
                                "/api/v1/blogs/**",
                                "/api/v1/checkout/serviceability",
                                "/api/v1/locations/**",
                                "/api/v1/health")
                        .permitAll()
                        .requestMatchers(
                                "/api/v1/auth/**",
                                "/api/v1/translate/**",
                                "/api/v1/fastrr/**",
                                "/api/v1/carrier/tracking/webhook",
                                "/api/v1/shiprocket/**",
                                "/v3/api-docs/**",
                                "/swagger-ui/**",
                                "/swagger-ui.html",
                                "/error",
                                "/ws",
                                "/ws/**"
                        ).permitAll()
                        .anyRequest().authenticated()
                );

        http.addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        java.util.List<String> originPatterns = new java.util.ArrayList<>();
        if (allowedOrigins != null && !allowedOrigins.isEmpty()) {
            originPatterns.addAll(allowedOrigins);
        }
        originPatterns.add("http://localhost:*");
        originPatterns.add("http://127.0.0.1:*");
        originPatterns.add("https://*.run.app");
        originPatterns.add("https://*.firebaseapp.com");
        originPatterns.add("https://*.web.app");
        originPatterns.add("https://ebskrishidukaan.com");
        originPatterns.add("https://*.ebskrishidukaan.com");
        configuration.setAllowedOriginPatterns(originPatterns);
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("*"));
        configuration.setExposedHeaders(List.of("Authorization"));
        configuration.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
