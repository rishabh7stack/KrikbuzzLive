package com.krikbuzz.controller;

import com.krikbuzz.entity.AppUser;
import com.krikbuzz.service.AuthService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping({"/signup", "/register"})
    public ResponseEntity<?> signup(@RequestBody Map<String, String> request) {
        try {
            AppUser user = authService.register(
                    request.get("name"),
                    request.get("email"),
                    request.get("password")
            );

            String token = authService.generateToken(user);

            return ResponseEntity.status(HttpStatus.CREATED).body(
                    Map.of(
                            "token", token,
                            "user", Map.of(
                                    "id", user.getId(),
                                    "name", user.getName(),
                                    "email", user.getEmail(),
                                    "role", user.getRole().name()
                            )
                    )
            );

        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest()
                    .body(Map.of("message", e.getMessage()));
        }
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody Map<String, String> request) {
        try {
            AppUser user = authService.login(
                    request.get("email"),
                    request.get("password")
            );

            String token = authService.generateToken(user);

            return ResponseEntity.ok(
                    Map.of(
                            "token", token,
                            "user", Map.of(
                                    "id", user.getId(),
                                    "name", user.getName(),
                                    "email", user.getEmail(),
                                    "role", user.getRole().name()
                            )
                    )
            );

        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", e.getMessage()));
        }
    }
}