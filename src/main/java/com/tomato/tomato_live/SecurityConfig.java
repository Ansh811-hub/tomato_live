package com.tomato.tomato_live;

import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.security.JsonAccessDeniedHandler;
import com.tomato.tomato_live.security.JsonAuthenticationEntryPoint;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

@Configuration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public AuthenticationManager authenticationManager(
            AuthenticationConfiguration authenticationConfiguration) throws Exception {
        return authenticationConfiguration.getAuthenticationManager();
    }

    @Bean
    public JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            String roleClaim = jwt.getClaimAsString("role");
            if (roleClaim == null || roleClaim.isBlank()) {
                return List.of();
            }
            try {
                Role role = Role.valueOf(roleClaim);
                return List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
            } catch (IllegalArgumentException ex) {
                return List.of();
            }
        });
        return converter;
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(
            @Value("${security.cors.allowed-origins:http://localhost:5173,http://127.0.0.1:5173}")
            String allowedOriginsRaw) {
        List<String> allowedOrigins = Arrays.stream(allowedOriginsRaw.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .peek(origin -> {
                    if ("*".equals(origin)) {
                        throw new IllegalStateException("Wildcard CORS origin '*' is not permitted");
                    }
                })
                .toList();

        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(allowedOrigins);
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of(
                "Authorization",
                "Content-Type",
                "Idempotency-Key",
                "X-Request-Id",
                "Accept"
        ));
        configuration.setExposedHeaders(List.of("X-Request-Id"));
        configuration.setAllowCredentials(false);
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", configuration);
        return source;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            JwtDecoder jwtDecoder,
            JwtAuthenticationConverter jwtAuthenticationConverter,
            JsonAuthenticationEntryPoint authenticationEntryPoint,
            JsonAccessDeniedHandler accessDeniedHandler,
            @Value("${eval.actors.enabled:false}") boolean evalActorsEnabled) throws Exception {

        http
                .cors(Customizer.withDefaults())
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                )
                .formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable())
                .requestCache(cache -> cache.disable())
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler)
                )
                .oauth2ResourceServer(oauth2 -> oauth2
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler)
                        .jwt(jwt -> jwt
                                .decoder(jwtDecoder)
                                .jwtAuthenticationConverter(jwtAuthenticationConverter)
                        )
                )
                .authorizeHttpRequests(auth -> {
                    auth
                            .requestMatchers(HttpMethod.POST, "/api/auth/register", "/api/auth/login").permitAll()
                            .requestMatchers(HttpMethod.POST, "/api/payments/webhook").permitAll()
                            .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll()
                            .requestMatchers(HttpMethod.GET, "/docs", "/api/openapi.json").permitAll()
                            .requestMatchers(HttpMethod.GET, "/api/restaurants", "/api/restaurants/**").permitAll();
                    if (evalActorsEnabled) {
                        auth.requestMatchers(HttpMethod.POST, "/api/eval/actors").permitAll();
                    }
                    auth
                            .requestMatchers(HttpMethod.POST, "/api/restaurants", "/api/restaurants/*/menu").hasAnyRole("RESTAURANT", "ADMIN")
                            .requestMatchers(HttpMethod.POST, "/api/orders").hasRole("CUSTOMER")
                            .requestMatchers(HttpMethod.GET, "/api/orders/**").hasAnyRole("CUSTOMER", "RESTAURANT", "RIDER", "ADMIN")
                            .requestMatchers(HttpMethod.POST, "/api/orders/*/status").hasAnyRole("CUSTOMER", "RESTAURANT", "RIDER", "ADMIN")
                            .requestMatchers(HttpMethod.POST, "/api/riders/*/location").hasRole("RIDER")
                            .requestMatchers(HttpMethod.GET, "/api/riders/*/offers").hasRole("RIDER")
                            .requestMatchers(HttpMethod.POST, "/api/riders/*/offers/*/accept").hasRole("RIDER")
                            .requestMatchers(HttpMethod.POST, "/api/riders/*/offers/*/reject").hasRole("RIDER")
                            .requestMatchers(HttpMethod.POST, "/api/payments").hasRole("CUSTOMER")
                            .requestMatchers(HttpMethod.POST, "/api/payments/*/mock-complete").hasAnyRole("CUSTOMER", "ADMIN")
                            .requestMatchers(HttpMethod.GET, "/api/payments/**").hasAnyRole("CUSTOMER", "RESTAURANT", "ADMIN")
                            .requestMatchers(HttpMethod.POST, "/api/support/chat", "/api/support/ask").authenticated()
                            .requestMatchers("/api/admin/**").hasRole("ADMIN")
                            .anyRequest().authenticated();
                });

        return http.build();
    }
}


// Code	Purpose
//@Configuration	Marks this as a Spring configuration class.
//@Bean	Registers the security filter chain in Spring.
//csrf.disable()	Disables CSRF protection for our temporary API testing setup.
//permitAll()	Allows requests without authentication.
//http.build()	Creates the security filter chain.
//Important: This is temporary development security, not production security.