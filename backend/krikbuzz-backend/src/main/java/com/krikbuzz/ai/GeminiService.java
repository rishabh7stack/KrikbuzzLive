
package com.krikbuzz.ai;

import com.krikbuzz.entity.Ball;
import tools.jackson.databind.ObjectMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.time.Duration;

@Service
public class GeminiService {

    private static final Logger log =
            LoggerFactory.getLogger(GeminiService.class);

    private final WebClient webClient;
    private final ObjectMapper objectMapper;

    @Value("${app.gemini.api-key:}")
    private String apiKey;

    @Value("${app.gemini.model:gemini-2.5-flash}")
    private String model;

    @Value("${app.gemini.rate-limit-cooldown-ms:86400000}")
    private long rateLimitCooldownMs;

    private static final long SERVER_ERROR_COOLDOWN_MS = 30_000L;

    private volatile long geminiCooldownUntil = 0L;

    public GeminiService(
            WebClient.Builder builder,
            ObjectMapper objectMapper) {

        this.webClient = builder
                .baseUrl("https://generativelanguage.googleapis.com")
                .defaultHeader(
                        HttpHeaders.CONTENT_TYPE,
                        MediaType.APPLICATION_JSON_VALUE
                )
                .build();

        this.objectMapper = objectMapper;
    }

    public boolean isCoolingDown() {
        return System.currentTimeMillis() < geminiCooldownUntil;
    }

    public long getRemainingCooldownMs() {
        return Math.max(
                0L,
                geminiCooldownUntil - System.currentTimeMillis()
        );
    }

    public String generateResponse(String prompt) {

        long requestStartedAt = System.currentTimeMillis();
        try {

            if (isCoolingDown()) {
                throw new IllegalStateException(
                        "Gemini is cooling down. Remaining milliseconds: "
                                + getRemainingCooldownMs()
                );
            }

            if (apiKey == null || apiKey.isBlank()) {
                throw new IllegalStateException(
                        "Gemini API key is not configured."
                );
            }

            if (model == null || model.isBlank()) {
                throw new IllegalStateException(
                        "Gemini model is not configured."
                );
            }

            Map<String, Object> request = Map.of(
                    "contents", List.of(
                            Map.of(
                                    "parts", List.of(
                                            Map.of("text", prompt)
                                    )
                            )
                    ),
                    "generationConfig", Map.of(
                            "maxOutputTokens", 256,
                            "temperature", 0.2
                    )
            );

            Map<?, ?> response = requestGeminiWithRetry(request);

            if (response == null) {
                throw new IllegalStateException(
                        "Empty Gemini response."
                );
            }

            Object candidatesObject = response.get("candidates");

            if (!(candidatesObject instanceof List<?> candidates)
                    || candidates.isEmpty()) {
                throw new IllegalStateException(
                        "No Gemini candidates returned."
                );
            }

            Object candidateObject = candidates.get(0);

            if (!(candidateObject instanceof Map<?, ?> candidate)) {
                throw new IllegalStateException(
                        "Invalid Gemini candidate response."
                );
            }

            Object contentObject = candidate.get("content");

            if (!(contentObject instanceof Map<?, ?> content)) {
                throw new IllegalStateException(
                        "Gemini response has no content."
                );
            }

            Object partsObject = content.get("parts");

            if (!(partsObject instanceof List<?> parts)
                    || parts.isEmpty()) {
                throw new IllegalStateException(
                        "No Gemini text returned."
                );
            }

            StringBuilder result = new StringBuilder();

            for (Object partObject : parts) {
                if (partObject instanceof Map<?, ?> part) {
                    Object text = part.get("text");

                    if (text != null) {
                        result.append(text);
                    }
                }
            }

            if (result.isEmpty()) {
                throw new IllegalStateException(
                        "Gemini returned empty text."
                );
            }

            log.info("Gemini response generated successfully in {} ms.",
                    System.currentTimeMillis() - requestStartedAt);

            return result.toString().trim();

        } catch (WebClientResponseException.TooManyRequests e) {

            geminiCooldownUntil =
                    System.currentTimeMillis()
                            + Math.max(1L, rateLimitCooldownMs);

            log.warn(
                    "Gemini HTTP 429. Global cooldown activated for {} ms. Response: {}",
                    rateLimitCooldownMs,
                    safeErrorBody(e)
            );

            throw new GeminiRateLimitException(
                    "Gemini quota/rate limit reached. AI requests paused.",
                    e
            );

        } catch (WebClientResponseException e) {

            int status = e.getStatusCode().value();

            if (status == 502 || status == 503 || status == 504) {
                geminiCooldownUntil =
                        System.currentTimeMillis()
                                + SERVER_ERROR_COOLDOWN_MS;
            }

            log.error(
                    "Gemini API error. HTTP {}. Response: {}",
                    status,
                    safeErrorBody(e)
            );

            throw new IllegalStateException(
                    "Gemini API returned HTTP " + status,
                    e
            );

        } catch (RuntimeException e) {
            log.warn("Gemini request failed after {} ms: {}",
                    System.currentTimeMillis() - requestStartedAt,
                    e.getMessage());
            throw e;
        }
    }

    private Map<?, ?> requestGeminiWithRetry(Map<String, Object> request) {
        final int maxAttempts = 3;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                return webClient.post()
                        .uri("/v1beta/models/" + model + ":generateContent")
                        .header("x-goog-api-key", apiKey)
                        .bodyValue(request)
                        .retrieve()
                        .bodyToMono(Map.class)
                        .block(Duration.ofSeconds(20));

            } catch (WebClientResponseException e) {
                int status = e.getStatusCode().value();
                boolean temporaryServerError =
                        status == 502 || status == 503 || status == 504;

                if (!temporaryServerError || attempt == maxAttempts) {
                    throw e;
                }

                long backoffMs = attempt * 750L;
                log.warn(
                        "Gemini temporary HTTP {} on attempt {}/{}. Retrying in {} ms.",
                        status, attempt, maxAttempts, backoffMs
                );

                try {
                    Thread.sleep(backoffMs);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(
                            "Interrupted while retrying Gemini request.",
                            interrupted
                    );
                }
            }
        }

        throw new IllegalStateException("Gemini retry attempts exhausted.");
    }

    public Map<Long, String> generateBallCommentaries(List<Ball> balls) {

        if (balls == null || balls.isEmpty()) {
            return Map.of();
        }

        StringBuilder deliveries = new StringBuilder();

        for (Ball ball : balls) {
            deliveries.append("ballId=").append(ball.getId())
                    .append(", matchId=").append(ball.getMatchId())
                    .append(", seq=").append(ball.getSeq())
                    .append(", innings=").append(ball.getInnings())
                    .append(", over=").append(ball.getOverNumber())
                    .append(", ball=").append(ball.getBallNumber())
                    .append(", runs=").append(ball.getRuns())
                    .append(", wicket=").append(ball.isWicket())
                    .append("\n");
        }

        String prompt = """
                You are a professional cricket live commentator.

                Generate one short, natural and exciting commentary sentence
                for EACH supplied cricket delivery.

                DELIVERY DATA:
                %s

                STRICT RULES:
                1. Use only the supplied delivery information.
                2. Do not invent player names, team names or match statistics.
                3. Do not change or invent ballId values.
                4. Every input ballId must appear exactly once.
                5. Wicket=true means a wicket fell.
                6. Keep each commentary under 25 words.
                7. Make every line natural and professional.
                8. Do not use markdown or explanations.
                9. Do not omit any supplied delivery.

                RESPONSE FORMAT:
                Return ONLY a valid JSON array:

                [
                  {
                    "ballId": 123,
                    "commentary": "A short commentary sentence."
                  }
                ]
                """.formatted(deliveries);

        String response = generateResponse(prompt);

        return parseBatchCommentary(response, balls);
    }

    private Map<Long, String> parseBatchCommentary(
            String response,
            List<Ball> requestedBalls) {

        try {
            int start = response.indexOf('[');
            int end = response.lastIndexOf(']');

            if (start < 0 || end < start) {
                throw new IllegalStateException(
                        "Gemini did not return a valid JSON array."
                );
            }

            String json = response.substring(start, end + 1);

            List<?> items = objectMapper.readValue(json, List.class);

            Map<Long, String> result = new LinkedHashMap<>();

            for (Object item : items) {
                if (!(item instanceof Map<?, ?> data)) {
                    continue;
                }

                Object idObject = data.get("ballId");
                Object commentaryObject = data.get("commentary");

                if (!(idObject instanceof Number number)
                        || commentaryObject == null) {
                    continue;
                }

                Long ballId = number.longValue();
                String commentary = commentaryObject.toString().trim();

                if (!commentary.isBlank()
                        && commentary.split("\\s+").length <= 25) {
                    result.put(ballId, commentary);
                }
            }

            Map<Long, String> validated = new LinkedHashMap<>();

            for (Ball ball : requestedBalls) {
                String commentary = result.get(ball.getId());

                if (commentary != null && !commentary.isBlank()) {
                    validated.put(ball.getId(), commentary);
                }
            }

            if (validated.isEmpty()) {
                throw new IllegalStateException(
                        "Gemini returned no usable ball commentary."
                );
            }

            log.info(
                    "Batch commentary parsed: {} of {} balls.",
                    validated.size(),
                    requestedBalls.size()
            );

            return validated;

        } catch (Exception e) {
            log.error(
                    "Could not parse Gemini batch commentary: {}",
                    e.getMessage()
            );

            throw new IllegalStateException(
                    "Invalid Gemini batch commentary response.",
                    e
            );
        }
    }

    private String safeErrorBody(WebClientResponseException e) {

        String body = e.getResponseBodyAsString();

        if (body == null || body.isBlank()) {
            return "No error body returned";
        }

        return body.substring(0, Math.min(body.length(), 1000));
    }

    public boolean isMessageSafe(String message) {

        if (message == null || message.isBlank()) {
            return false;
        }

        String normalized = message
                .toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[^a-z0-9\\s]", " ")
                .replaceAll("\\s+", " ")
                .trim();

        if (normalized.length() > 500) {
            return false;
        }

        String[] blockedPatterns = {
                "\\b(i will kill you|i am going to kill you|i'm going to kill you)\\b",
                "\\b(i will hurt you|i am going to hurt you|i'm going to hurt you)\\b",
                "\\b(kill yourself|go kill yourself)\\b",
                "\\b(fuck|fucking|shit|bitch|asshole)\\b",
                "\\b(shut up|hate you)\\b",
                "\\b(madarchod|bhenchod|behenchod|chutiya|gandu)\\b"
        };

        for (String pattern : blockedPatterns) {
            if (normalized.matches("(?s).*" + pattern + ".*")) {
                return false;
            }
        }

        return true;
    }

    public String generateBallCommentary(
            int runs,
            boolean wicket,
            int innings,
            int overNumber,
            int ballNumber) {

        String resultContext;

        if (wicket) {
            resultContext = "A wicket has fallen. Runs on this delivery: 0.";
        } else {
            resultContext = "Runs scored on this delivery: " + runs + ".";
        }

        String prompt = """
                You are a professional cricket live commentator.

                Generate one exciting, natural cricket commentary line.

                Match context:
                - Innings: %d
                - Over: %d
                - Ball: %d
                - Delivery result: %s

                Rules:
                1. Use only the supplied delivery information.
                2. Do not invent player names, team names or match statistics.
                3. Keep the commentary under 25 words.
                4. Sound natural, energetic and professional.
                5. Do not include markdown or quotation marks.
                6. Do not repeat the delivery result mechanically.

                Return only the commentary sentence.
                """.formatted(
                innings,
                overNumber,
                ballNumber,
                resultContext
        );

        return generateResponse(prompt);
    }

    public static class GeminiRateLimitException
            extends IllegalStateException {

        public GeminiRateLimitException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
