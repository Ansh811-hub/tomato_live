package com.tomato.tomato_live.service;

import com.tomato.tomato_live.dto.AuthResponse;
import com.tomato.tomato_live.dto.LoginRequest;
import com.tomato.tomato_live.dto.RegisterRequest;
import com.tomato.tomato_live.dto.UserProfileResponse;
import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.entity.User;
import com.tomato.tomato_live.repository.UserRepository;
import com.tomato.tomato_live.security.CustomUserDetails;
import com.tomato.tomato_live.security.CustomUserDetailsService;
import com.tomato.tomato_live.security.JwtService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class AuthService {

    private static final String TOKEN_TYPE = "Bearer";

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuthenticationManager authenticationManager;
    private final JwtService jwtService;

    public AuthService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            AuthenticationManager authenticationManager,
            JwtService jwtService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.authenticationManager = authenticationManager;
        this.jwtService = jwtService;
    }

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        String normalizedEmail = CustomUserDetailsService.normalizeEmail(request.getEmail());

        if (userRepository.existsByEmail(normalizedEmail)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email is already registered");
        }

        String encodedPassword = passwordEncoder.encode(request.getPassword());
        String fullName = request.getFullName().trim();

        // Public registration always assigns CUSTOMER regardless of any extra request fields.
        User user = new User(normalizedEmail, encodedPassword, fullName, Role.CUSTOMER);

        User savedUser;
        try {
            savedUser = userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email is already registered");
        }

        String accessToken = jwtService.generateToken(savedUser);

        return new AuthResponse(
                accessToken,
                TOKEN_TYPE,
                jwtService.getExpirationSeconds(),
                savedUser.getId(),
                savedUser.getEmail(),
                savedUser.getRole()
        );
    }

    public AuthResponse login(LoginRequest request) {
        String normalizedEmail = CustomUserDetailsService.normalizeEmail(request.getEmail());

        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(normalizedEmail, request.getPassword())
            );
        } catch (AuthenticationException ex) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid email or password");
        }

        if (!(authentication.getPrincipal() instanceof CustomUserDetails userDetails)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid email or password");
        }

        String accessToken = jwtService.generateToken(userDetails);

        return new AuthResponse(
                accessToken,
                TOKEN_TYPE,
                jwtService.getExpirationSeconds(),
                userDetails.getId(),
                userDetails.getEmail(),
                userDetails.getRole()
        );
    }

    @Transactional(readOnly = true)
    public UserProfileResponse getCurrentUser(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Authentication required or token is invalid"
                ));

        return new UserProfileResponse(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getRole(),
                user.isEnabled(),
                user.getCreatedAt()
        );
    }
}
