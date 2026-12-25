
package com.krikbuzz.controller;

import com.krikbuzz.entity.Prediction;
import com.krikbuzz.entity.AppUser;
import com.krikbuzz.repository.UserRepository;
import com.krikbuzz.service.PredictionService;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/matches/{matchId}/predictions")
public class PredictionController {

    private final PredictionService predictionService;
    private final UserRepository userRepository;

    public PredictionController(
            PredictionService predictionService,
            UserRepository userRepository) {

        this.predictionService = predictionService;
        this.userRepository = userRepository;
    }

    @PostMapping
    public ResponseEntity<?> createPrediction(
            @PathVariable String matchId,
            @RequestBody(required = false) Map<String, Object> request,
            Authentication authentication) {

        if (authentication == null || !authentication.isAuthenticated()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "Authentication required"));
        }

        if (request == null || request.isEmpty()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("message", "Prediction request is empty"));
        }

        try {
            Optional<AppUser> optionalUser =
                    userRepository.findByEmail(authentication.getName());

            if (optionalUser.isEmpty()) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(Map.of("message", "User not found"));
            }

            AppUser user = optionalUser.get();

            Integer innings = parseInteger(request.get("innings"));
            Integer over = parseInteger(request.get("over"));
            Object bucketValue = request.get("bucket");

            if (innings == null || over == null
                    || !(bucketValue instanceof String bucket)) {

                return ResponseEntity.badRequest()
                        .body(Map.of(
                                "message",
                                "Invalid prediction fields"
                        ));
            }

            Prediction prediction =
                    predictionService.createPrediction(
                            user.getId(),
                            matchId,
                            innings,
                            over,
                            bucket
                    );

            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(prediction);

        } catch (IllegalArgumentException e) {

            return ResponseEntity.badRequest()
                    .body(Map.of("message", e.getMessage()));

        } catch (DataIntegrityViolationException e) {

            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of(
                            "message",
                            "You have already predicted for this over."
                    ));
        }
    }

    private Integer parseInteger(Object value) {

        if (value instanceof Integer number) {
            return number;
        }

        if (value instanceof Long number) {
            if (number < Integer.MIN_VALUE
                    || number > Integer.MAX_VALUE) {
                return null;
            }
            return number.intValue();
        }

        if (value instanceof Number number) {
            double numericValue = number.doubleValue();

            if (!Double.isFinite(numericValue)
                    || numericValue != Math.rint(numericValue)
                    || numericValue < Integer.MIN_VALUE
                    || numericValue > Integer.MAX_VALUE) {
                return null;
            }

            return (int) numericValue;
        }

        if (value instanceof String string) {
            try {
                return Integer.parseInt(string.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }

        return null;
    }
}
