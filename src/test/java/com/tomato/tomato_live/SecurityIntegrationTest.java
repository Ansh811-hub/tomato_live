package com.tomato.tomato_live;

import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.entity.User;
import com.tomato.tomato_live.security.JwtProperties;
import com.tomato.tomato_live.security.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(SecurityIntegrationTest.TestSecurityConfig.class)
class SecurityIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private JwtEncoder jwtEncoder;

    @Autowired
    private JwtProperties jwtProperties;

    @Test
    void unauthenticatedAccessToProtectedEndpointShouldReturn401Json() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/orders/{id}", UUID.randomUUID()))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Unauthorized"))
                .andExpect(jsonPath("$.message").value("Authentication required or token is invalid"))
                .andReturn();

        assertNoSession(result);
    }

    @Test
    void invalidJwtShouldReturn401JsonWithoutLeakingToken() throws Exception {
        String invalidToken = "invalid.jwt.token-value";

        MvcResult result = mockMvc.perform(get("/test/security/whoami")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + invalidToken))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Unauthorized"))
                .andExpect(jsonPath("$.message").value("Authentication required or token is invalid"))
                .andReturn();

        assertFalse(result.getResponse().getContentAsString().contains(invalidToken));
        assertNoSession(result);
    }

    @Test
    void expiredJwtShouldReturn401Json() throws Exception {
        Instant issuedAt = Instant.now().minusSeconds(600);
        Instant expiresAt = Instant.now().minusSeconds(180);

        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(jwtProperties.getIssuer())
                .subject(UUID.randomUUID().toString())
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .claim("email", "expired@tomato.local")
                .claim("role", Role.CUSTOMER.name())
                .build();

        String expiredToken = jwtEncoder.encode(
                JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)
        ).getTokenValue();

        MvcResult result = mockMvc.perform(get("/test/security/whoami")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Unauthorized"))
                .andExpect(jsonPath("$.message").value("Authentication required or token is invalid"))
                .andReturn();

        assertNoSession(result);
    }

    @Test
    void validCustomerJwtShouldAuthenticateSuccessfullyWithoutSession() throws Exception {
        UUID userId = UUID.randomUUID();
        String token = jwtService.generateToken(testUser(userId, "customer@tomato.local", Role.CUSTOMER));

        MvcResult result = mockMvc.perform(get("/test/security/whoami")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subject").value(userId.toString()))
                .andExpect(jsonPath("$.authorities", hasItem("ROLE_CUSTOMER")))
                .andReturn();

        assertNoSession(result);
    }

    @Test
    void validRiderJwtShouldReceiveRoleRiderAuthority() throws Exception {
        UUID userId = UUID.randomUUID();
        String token = jwtService.generateToken(testUser(userId, "rider@tomato.local", Role.RIDER));

        MvcResult result = mockMvc.perform(get("/test/security/whoami")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subject").value(userId.toString()))
                .andExpect(jsonPath("$.authorities", hasItem("ROLE_RIDER")))
                .andReturn();

        assertNoSession(result);
    }

    @Test
    void wrongRoleShouldReturn403Json() throws Exception {
        String token = jwtService.generateToken(testUser(UUID.randomUUID(), "rider@tomato.local", Role.RIDER));

        MvcResult result = mockMvc.perform(get("/test/security/admin-only")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.error").value("Forbidden"))
                .andExpect(jsonPath("$.message").value("You do not have permission to access this resource"))
                .andReturn();

        assertNoSession(result);
    }

    @Test
    void actuatorHealthShouldBePubliclyAccessible() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    private void assertNoSession(MvcResult result) {
        assertNull(result.getResponse().getCookie("JSESSIONID"));
        assertNull(result.getRequest().getSession(false));
    }

    private User testUser(UUID id, String email, Role role) {
        User user = new User(email, "$2a$10$placeholderhash", "Test User", role);
        try {
            var idField = User.class.getDeclaredField("id");
            idField.setAccessible(true);
            idField.set(user, id);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Failed to assign test user ID", ex);
        }
        return user;
    }

    @TestConfiguration
    static class TestSecurityConfig {

        @Bean
        TestSecurityController testSecurityController() {
            return new TestSecurityController();
        }
    }

    @RestController
    @RequestMapping("/test/security")
    static class TestSecurityController {

        @GetMapping("/whoami")
        Map<String, Object> whoami(Authentication authentication) {
            List<String> authorities = authentication.getAuthorities().stream()
                    .map(GrantedAuthority::getAuthority)
                    .toList();
            return Map.of(
                    "subject", authentication.getName(),
                    "authorities", authorities
            );
        }

        @GetMapping("/admin-only")
        @PreAuthorize("hasRole('ADMIN')")
        Map<String, String> adminOnly() {
            return Map.of("access", "granted");
        }
    }
}
