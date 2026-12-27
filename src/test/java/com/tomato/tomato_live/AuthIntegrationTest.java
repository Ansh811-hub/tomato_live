package com.tomato.tomato_live;

import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.entity.User;
import com.tomato.tomato_live.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AuthIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtDecoder jwtDecoder;

    @Test
    void registerShouldCreateCustomerWithBcryptHashedPassword() throws Exception {
        String email = uniqueEmail();
        String rawPassword = "StrongPassword123!";
        String fullName = "Aarav Sharma";

        String payload = objectMapper.writeValueAsString(Map.of(
                "email", email,
                "password", rawPassword,
                "fullName", fullName
        ));

        MvcResult result = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").isNumber())
                .andExpect(jsonPath("$.userId").isNotEmpty())
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.role").value("CUSTOMER"))
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertFalse(body.contains("passwordHash"));
        assertFalse(body.contains(rawPassword));
        assertNoSession(result);

        User stored = userRepository.findByEmail(email).orElseThrow();
        assertEquals(Role.CUSTOMER, stored.getRole());
        assertEquals(fullName, stored.getFullName());
        assertTrue(stored.isEnabled());
        assertNotEquals(rawPassword, stored.getPasswordHash());
        assertTrue(stored.getPasswordHash().startsWith("$2a$")
                || stored.getPasswordHash().startsWith("$2b$")
                || stored.getPasswordHash().startsWith("$2y$"));
        assertTrue(passwordEncoder.matches(rawPassword, stored.getPasswordHash()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"RESTAURANT", "RIDER", "ADMIN"})
    void publicRegistrationMustNotAssignPrivilegedRoles(String attemptedRole) throws Exception {
        String email = uniqueEmail();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", email);
        body.put("password", "StrongPassword123!");
        body.put("fullName", "Role Test User");
        body.put("role", attemptedRole);

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("CUSTOMER"));

        User stored = userRepository.findByEmail(email).orElseThrow();
        assertEquals(Role.CUSTOMER, stored.getRole());
    }

    @Test
    void duplicateEmailShouldReturn409Conflict() throws Exception {
        String email = uniqueEmail();
        String payload = objectMapper.writeValueAsString(Map.of(
                "email", email,
                "password", "StrongPassword123!",
                "fullName", "First User"
        ));

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated());

        String duplicatePayload = objectMapper.writeValueAsString(Map.of(
                "email", "  " + email.toUpperCase() + "  ",
                "password", "AnotherPassword123!",
                "fullName", "Second User"
        ));

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(duplicatePayload))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("Conflict"))
                .andExpect(jsonPath("$.message").value("Email is already registered"));
    }

    @Test
    void invalidRegistrationDataShouldReturn400BadRequest() throws Exception {
        String payload = objectMapper.writeValueAsString(Map.of(
                "email", "not-an-email",
                "password", "short",
                "fullName", "   "
        ));

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Validation Failed"))
                .andExpect(jsonPath("$.messages.email").exists())
                .andExpect(jsonPath("$.messages.password").exists())
                .andExpect(jsonPath("$.messages.fullName").exists());
    }

    @Test
    void loginWithValidCredentialsShouldReturn200AndValidJwt() throws Exception {
        String email = uniqueEmail();
        String rawPassword = "StrongPassword123!";
        String userId = registerUser(email, rawPassword, "Login User");

        String loginPayload = objectMapper.writeValueAsString(Map.of(
                "email", "  " + email.toUpperCase() + "  ",
                "password", rawPassword
        ));

        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginPayload))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.userId").value(userId))
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.role").value("CUSTOMER"))
                .andReturn();

        assertNoSession(result);

        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        Jwt decoded = jwtDecoder.decode(json.get("accessToken").asString());
        assertEquals(userId, decoded.getSubject());
        assertEquals(email, decoded.getClaimAsString("email"));
        assertEquals("CUSTOMER", decoded.getClaimAsString("role"));
    }

    @Test
    void loginWithWrongPasswordOrUnknownEmailShouldReturnGeneric401() throws Exception {
        String email = uniqueEmail();
        registerUser(email, "StrongPassword123!", "Auth User");

        String wrongPasswordPayload = objectMapper.writeValueAsString(Map.of(
                "email", email,
                "password", "WrongPassword123!"
        ));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(wrongPasswordPayload))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Unauthorized"))
                .andExpect(jsonPath("$.message").value("Invalid email or password"));

        String unknownEmailPayload = objectMapper.writeValueAsString(Map.of(
                "email", uniqueEmail(),
                "password", "WrongPassword123!"
        ));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(unknownEmailPayload))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Unauthorized"))
                .andExpect(jsonPath("$.message").value("Invalid email or password"));
    }

    @Test
    void meWithValidTokenShouldReturnProfileWithoutPasswordFields() throws Exception {
        String email = uniqueEmail();
        String rawPassword = "StrongPassword123!";
        String fullName = "Profile User";

        String registerBody = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", email,
                                "password", rawPassword,
                                "fullName", fullName
                        ))))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();

        JsonNode registerJson = objectMapper.readTree(registerBody);
        String token = registerJson.get("accessToken").asString();
        String userId = registerJson.get("userId").asString();

        MvcResult result = mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(userId))
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.fullName").value(fullName))
                .andExpect(jsonPath("$.role").value("CUSTOMER"))
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andReturn();

        String profileBody = result.getResponse().getContentAsString();
        assertFalse(profileBody.contains("passwordHash"));
        assertFalse(profileBody.contains("password"));
        assertFalse(profileBody.contains(rawPassword));
        assertNoSession(result);
    }

    @Test
    void meWithoutTokenShouldReturn401Json() throws Exception {
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Unauthorized"))
                .andExpect(jsonPath("$.message").value("Authentication required or token is invalid"));
    }

    @Test
    void meWithInvalidTokenShouldReturn401Json() throws Exception {
        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid.token.value"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Unauthorized"))
                .andExpect(jsonPath("$.message").value("Authentication required or token is invalid"));
    }

    private String registerUser(String email, String password, String fullName) throws Exception {
        String body = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", email,
                                "password", password,
                                "fullName", fullName
                        ))))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();

        return objectMapper.readTree(body).get("userId").asString();
    }

    private void assertNoSession(MvcResult result) {
        assertNull(result.getResponse().getCookie("JSESSIONID"));
        assertNull(result.getRequest().getSession(false));
    }

    private String uniqueEmail() {
        return "auth-" + UUID.randomUUID() + "@tomato.local";
    }
}
