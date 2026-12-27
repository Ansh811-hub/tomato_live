package com.tomato.tomato_live.security;

import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.entity.User;
import com.tomato.tomato_live.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CustomUserDetailsServiceTest {

    @ParameterizedTest
    @EnumSource(Role.class)
    void customUserDetailsShouldMapRoleToSpringAuthority(Role role) {
        String hash = "$2a$10$supersecrethashvalue";
        User user = new User("user@tomato.local", hash, "Tomato User", role);

        CustomUserDetails details = new CustomUserDetails(user);

        assertEquals(1, details.getAuthorities().size());
        GrantedAuthority authority = details.getAuthorities().iterator().next();
        assertEquals("ROLE_" + role.name(), authority.getAuthority());
        assertEquals("user@tomato.local", details.getUsername());
        assertEquals("user@tomato.local", details.getEmail());
        assertEquals(hash, details.getPassword());
        assertEquals(role, details.getRole());
        assertTrue(details.isEnabled());
        assertFalse(details.toString().contains(hash));
    }

    @Test
    void loadUserByUsernameShouldNormalizeEmailAndReturnUserDetails() {
        UserRepository repository = mock(UserRepository.class);
        User user = new User("alice@tomato.local", "$2a$10$hashedpw", "Alice", Role.CUSTOMER);
        when(repository.findByEmail("alice@tomato.local")).thenReturn(Optional.of(user));

        CustomUserDetailsService service = new CustomUserDetailsService(repository);

        UserDetails loaded = service.loadUserByUsername("  Alice@Tomato.LOCAL  ");

        verify(repository).findByEmail("alice@tomato.local");
        CustomUserDetails details = assertInstanceOf(CustomUserDetails.class, loaded);
        assertEquals("alice@tomato.local", details.getEmail());
        assertEquals(Role.CUSTOMER, details.getRole());
        assertTrue(details.isEnabled());
    }

    @Test
    void loadUserByUsernameShouldPreserveDisabledStatus() {
        UserRepository repository = mock(UserRepository.class);
        User disabledUser = new User("blocked@tomato.local", "$2a$10$hashedpw", "Blocked", Role.RIDER);
        disabledUser.setEnabled(false);
        when(repository.findByEmail("blocked@tomato.local")).thenReturn(Optional.of(disabledUser));

        CustomUserDetailsService service = new CustomUserDetailsService(repository);

        UserDetails loaded = service.loadUserByUsername("blocked@tomato.local");

        assertFalse(loaded.isEnabled());
    }

    @Test
    void loadUserByUsernameShouldThrowWhenUserDoesNotExist() {
        UserRepository repository = mock(UserRepository.class);
        when(repository.findByEmail("missing@tomato.local")).thenReturn(Optional.empty());

        CustomUserDetailsService service = new CustomUserDetailsService(repository);

        assertThrows(
                UsernameNotFoundException.class,
                () -> service.loadUserByUsername("missing@tomato.local")
        );
    }
}
