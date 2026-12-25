
package com.krikbuzz;

import com.krikbuzz.entity.AppUser;
import com.krikbuzz.entity.UserRole;
import com.krikbuzz.repository.UserRepository;
import com.krikbuzz.security.JwtService;
import com.krikbuzz.service.AuthService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private JwtService jwtService;

    @InjectMocks
    private AuthService authService;

    private AppUser user;

    @BeforeEach
    void setUp() {
        user = new AppUser();
        user.setName("Rishabh");
        user.setEmail("rishabh@test.com");
        user.setPassword("encodedPassword");
        user.setRole(UserRole.FAN);
    }

    @Test
    void registerShouldCreateNewFanUser() {
        when(userRepository.existsByEmail("rishabh@test.com"))
                .thenReturn(false);

        when(passwordEncoder.encode("password123"))
                .thenReturn("encodedPassword");

        when(userRepository.save(any(AppUser.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        AppUser result = authService.register(
                "Rishabh",
                "rishabh@test.com",
                "password123"
        );

        assertNotNull(result);
        assertEquals("Rishabh", result.getName());
        assertEquals("rishabh@test.com", result.getEmail());
        assertEquals("encodedPassword", result.getPassword());
        assertEquals(UserRole.FAN, result.getRole());

        verify(userRepository).save(any(AppUser.class));
        verify(passwordEncoder).encode("password123");
    }

    @Test
    void registerShouldRejectDuplicateEmail() {
        when(userRepository.existsByEmail("rishabh@test.com"))
                .thenReturn(true);

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> authService.register(
                        "Rishabh",
                        "rishabh@test.com",
                        "password123"
                )
        );

        assertEquals("Email already registered", exception.getMessage());

        verify(userRepository, never()).save(any(AppUser.class));
        verify(passwordEncoder, never()).encode(anyString());
    }

    @Test
    void registerShouldNotStorePlainTextPassword() {
        when(userRepository.existsByEmail("rishabh@test.com"))
                .thenReturn(false);

        when(passwordEncoder.encode("password123"))
                .thenReturn("hashedPassword");

        when(userRepository.save(any(AppUser.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        AppUser result = authService.register(
                "Rishabh",
                "rishabh@test.com",
                "password123"
        );

        assertNotEquals("password123", result.getPassword());
        assertEquals("hashedPassword", result.getPassword());
    }

    @Test
    void loginShouldReturnUserWithCorrectPassword() {
        when(userRepository.findByEmail("rishabh@test.com"))
                .thenReturn(Optional.of(user));

        when(passwordEncoder.matches("password123", "encodedPassword"))
                .thenReturn(true);

        AppUser result = authService.login(
                "rishabh@test.com",
                "password123"
        );

        assertNotNull(result);
        assertEquals("rishabh@test.com", result.getEmail());

        verify(passwordEncoder).matches(
                "password123",
                "encodedPassword"
        );
    }

    @Test
    void loginShouldRejectWrongPassword() {
        when(userRepository.findByEmail("rishabh@test.com"))
                .thenReturn(Optional.of(user));

        when(passwordEncoder.matches("wrongPassword", "encodedPassword"))
                .thenReturn(false);

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> authService.login(
                        "rishabh@test.com",
                        "wrongPassword"
                )
        );

        assertEquals(
                "Invalid email or password",
                exception.getMessage()
        );
    }

    @Test
    void loginShouldRejectUnknownEmail() {
        when(userRepository.findByEmail("unknown@test.com"))
                .thenReturn(Optional.empty());

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> authService.login(
                        "unknown@test.com",
                        "password123"
                )
        );

        assertEquals(
                "Invalid email or password",
                exception.getMessage()
        );

        verify(passwordEncoder, never()).matches(
                anyString(),
                anyString()
        );
    }

    @Test
    void generateTokenShouldReturnJwtToken() {
        when(jwtService.generateToken(user))
                .thenReturn("test-jwt-token");

        String token = authService.generateToken(user);

        assertEquals("test-jwt-token", token);

        verify(jwtService).generateToken(user);
    }
}
