
package com.krikbuzz.controller;

import com.krikbuzz.ai.GeminiService;
import com.krikbuzz.entity.Match;
import com.krikbuzz.repository.MatchRepository;
import com.krikbuzz.service.MatchService;
import com.krikbuzz.service.ScoreService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@RestController
@RequestMapping("/api/matches")
public class MatchController {

    private static final Logger log =
            LoggerFactory.getLogger(MatchController.class);

    private final MatchService matchService;
    private final ScoreService scoreService;
    private final GeminiService geminiService;
    private final MatchRepository matchRepository;

    private static final int DAILY_AI_LIMIT = 10;
    private static final long USER_COOLDOWN_MS = 60_000L;
    private static final long CACHE_TTL_MS = 10 * 60 * 1000L;

    private static final int MAX_OVERS = 20;
    private static final int MAX_WICKETS = 10;

    private static final ZoneId INDIA_ZONE =
            ZoneId.of("Asia/Kolkata");

    private static final Object USAGE_LOCK = new Object();

    private static LocalDate usageDate =
            LocalDate.now(INDIA_ZONE);

    private static int dailyAiRequests = 0;

    private static final Map<String, Long> lastUserRequest =
            new ConcurrentHashMap<>();

    private static final Map<String, CacheEntry> answerCache =
            new ConcurrentHashMap<>();

    private record CacheEntry(
            String answer,
            String source,
            long createdAt
    ) {}

    public MatchController(
            MatchService matchService,
            ScoreService scoreService,
            GeminiService geminiService,
            MatchRepository matchRepository) {

        this.matchService = matchService;
        this.scoreService = scoreService;
        this.geminiService = geminiService;
        this.matchRepository = matchRepository;
    }

    @GetMapping
    public List<Match> getAllMatches() {
        return matchService.getAllMatches();
    }

    @PostMapping("/demo")
    public Match createDemoMatch() {
        return matchService.createDemoMatch();
    }

    @GetMapping("/{id}/score")
    public Map<String, Object> getScore(
            @PathVariable String id,
            @RequestParam(defaultValue = "1") Integer innings) {

        return scoreService.getScore(id, innings);
    }

    @PostMapping("/{id}/ask")
    public ResponseEntity<Map<String, String>> askMatch(
            @PathVariable String id,
            @RequestBody Map<String, String> request,
            Principal principal) {

        String question = request.get("question");

        if (question == null || question.isBlank()) {
            return ResponseEntity.badRequest().body(
                    Map.of("error", "Please enter a question.")
            );
        }

        question = question.trim();

        if (question.length() > 500) {
            return ResponseEntity.badRequest().body(
                    Map.of("error", "Question must be under 500 characters.")
            );
        }

        if (!matchRepository.existsById(id)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(
                    Map.of("error", "Match not found.")
            );
        }

        String userId = principal != null
                ? principal.getName()
                : "anonymous";

        try {
            Map<String, Object> firstInnings =
                    scoreService.getScore(id, 1);

            Map<String, Object> secondInnings =
                    scoreService.getScore(id, 2);

            int firstRuns = getInt(firstInnings, "runs");
            int firstWickets = getInt(firstInnings, "wickets");
            int firstLegalBalls = getInt(firstInnings, "legalBalls");

            int secondRuns = getInt(secondInnings, "runs");
            int secondLegalBalls = getInt(secondInnings, "legalBalls");
            int secondWickets = getInt(secondInnings, "wickets");

            boolean firstInningsComplete =
                    firstLegalBalls >= MAX_OVERS * 6
                            || firstWickets >= MAX_WICKETS;

            boolean secondInningsStarted =
                    secondLegalBalls > 0 || secondWickets > 0;

            int currentInnings =
                    secondInningsStarted || firstInningsComplete ? 2 : 1;

            String inningsStatus;

            if (currentInnings == 1) {
                inningsStatus = "FIRST_INNINGS_IN_PROGRESS";
            } else if (secondInningsStarted) {
                inningsStatus = "SECOND_INNINGS_IN_PROGRESS";
            } else {
                inningsStatus =
                        "FIRST_INNINGS_COMPLETE_SECOND_INNINGS_NOT_STARTED";
            }

            Map<String, Object> currentScore =
                    currentInnings == 1 ? firstInnings : secondInnings;

            String normalizedQuestion = question
                    .toLowerCase(Locale.ROOT)
                    .replaceAll("\\s+", " ")
                    .trim();

            // Handle simple greetings locally instead of spending Gemini quota.
            if (isSimpleGreeting(normalizedQuestion)) {
                return ResponseEntity.ok(
                        Map.of(
                                "answer",
                                "Hi! I'm Krikbuzz AI. Ask me about the current score, run rate, innings, or match situation.",
                                "source",
                                "local-greeting"
                        )
                );
            }

            // Do not invent player-level statistics.
            if (asksForUnsupportedPlayerData(normalizedQuestion)) {
                return unavailableResponse(
                        "Player-level statistics are not available in the current match data."
                );
            }

            // Do not provide a target before the chase starts.
            boolean asksForTarget =
                    normalizedQuestion.contains("target")
                            || normalizedQuestion.contains("chase")
                            || normalizedQuestion.contains("runs required")
                            || normalizedQuestion.contains("need to win")
                            || normalizedQuestion.contains("required to win");

            if (asksForTarget && !secondInningsStarted) {
                if (firstInningsComplete) {
                    return unavailableResponse(
                            "The first innings is complete, but the second innings has not started. The target is "
                                    + (firstRuns + 1) + " runs."
                    );
                }

                return unavailableResponse(
                        "The first innings is still in progress. The final target is not available yet."
                );
            }

            String cacheKey = id + "|"
                    + firstInnings + "|"
                    + secondInnings + "|"
                    + inningsStatus + "|"
                    + normalizedQuestion;

            long now = System.currentTimeMillis();

            CacheEntry cached = answerCache.get(cacheKey);

            if (cached != null
                    && now - cached.createdAt() < CACHE_TTL_MS) {

                return ResponseEntity.ok(
                        Map.of(
                                "answer", cached.answer(),
                                "source", cached.source()
                        )
                );
            }

            if (cached != null) {
                answerCache.remove(cacheKey);
            }

            synchronized (USAGE_LOCK) {
                LocalDate today = LocalDate.now(INDIA_ZONE);

                if (!today.equals(usageDate)) {
                    usageDate = today;
                    dailyAiRequests = 0;
                    lastUserRequest.clear();
                }

                if (dailyAiRequests >= DAILY_AI_LIMIT) {
                    return ResponseEntity.status(
                            HttpStatus.TOO_MANY_REQUESTS
                    ).body(
                            Map.of("error",
                                    "Daily AI limit reached. Please try tomorrow.")
                    );
                }

                Long lastRequest = lastUserRequest.get(userId);

                if (lastRequest != null
                        && now - lastRequest < USER_COOLDOWN_MS) {

                    long remainingSeconds =
                            (USER_COOLDOWN_MS - (now - lastRequest))
                                    / 1000 + 1;

                    return ResponseEntity.status(
                            HttpStatus.TOO_MANY_REQUESTS
                    ).body(
                            Map.of("error",
                                    "Please wait " + remainingSeconds
                                            + " seconds before asking another question.")
                    );
                }

                dailyAiRequests++;
                lastUserRequest.put(userId, now);
            }

            String prompt = """
                    You are Krikbuzz AI, a factual cricket match assistant.

                    Answer the user's question using ONLY the supplied database data.

                    MATCH ID: %s

                    INNINGS STATUS: %s
                    CURRENT INNINGS: %d

                    FIRST INNINGS:
                    %s

                    SECOND INNINGS:
                    %s

                    CURRENT SCORE:
                    %s

                    STRICT RULES:
                    1. Never invent player names, player statistics, events or scores.
                    2. Player-level data is not supplied. If asked about it, clearly say it is unavailable.
                    3. Never describe the second innings as started when it has not started.
                    4. Do not calculate a final target while the first innings is in progress.
                    5. Use only the supplied numbers for factual claims.
                    6. Explain cricket concepts simply when asked.
                    7. If data is missing, explicitly say it is unavailable.
                    8. This is simulated demo match data, not verified real-world data.
                    9. Keep the response concise and clear.

                    USER QUESTION:
                    %s
                    """.formatted(
                    id,
                    inningsStatus,
                    currentInnings,
                    firstInnings,
                    secondInnings,
                    currentScore,
                    question
            );

            String answer;
            String source;

            try {
                answer = geminiService.generateResponse(prompt);
                source = "gemini";

                if (answer == null || answer.isBlank()) {
                    throw new IllegalStateException("Empty AI answer");
                }

            } catch (RuntimeException geminiException) {
                log.warn("Gemini unavailable. Using local fallback.");

                answer = buildLocalMatchAnswer(
                        question,
                        firstInnings,
                        secondInnings,
                        currentInnings,
                        inningsStatus
                );

                source = "match-data-fallback";
            }

            answerCache.put(
                    cacheKey,
                    new CacheEntry(
                            answer,
                            source,
                            System.currentTimeMillis()
                    )
            );

            return ResponseEntity.ok(
                    Map.of(
                            "answer", answer,
                            "source", source
                    )
            );

        } catch (Exception exception) {
            log.error("Ask the Match failed: ", exception);

            return ResponseEntity.status(
                    HttpStatus.INTERNAL_SERVER_ERROR
            ).body(
                    Map.of(
                            "error",
                            "Unable to process your question right now."
                    )
            );
        }
    }

    private boolean isSimpleGreeting(String question) {
        return switch (question) {
            case "hi", "hii", "hiii", "hello", "hey", "hey there",
                    "good morning", "good afternoon", "good evening",
                    "thanks", "thank you", "thx" -> true;
            default -> false;
        };
    }

    private boolean asksForUnsupportedPlayerData(String question) {

        String[] keywords = {
                "top scorer",
                "highest scorer",
                "most runs",
                "batsman",
                "batter",
                "bowler",
                "best bowler",
                "wicket taker",
                "player of the match",
                "strike rate",
                "individual score",
                "player stats",
                "player statistics"
        };

        for (String keyword : keywords) {
            if (question.contains(keyword)) {
                return true;
            }
        }

        return false;
    }

    private ResponseEntity<Map<String, String>> unavailableResponse(
            String message) {

        return ResponseEntity.ok(
                Map.of(
                        "answer", message,
                        "source", "match-data"
                )
        );
    }

    private String buildLocalMatchAnswer(
            String question,
            Map<String, Object> firstInnings,
            Map<String, Object> secondInnings,
            int currentInnings,
            String inningsStatus) {

        String normalized = question.toLowerCase(Locale.ROOT);

        int firstRuns = getInt(firstInnings, "runs");
        int firstWickets = getInt(firstInnings, "wickets");

        int secondRuns = getInt(secondInnings, "runs");
        int secondWickets = getInt(secondInnings, "wickets");

        String firstOvers = getValue(firstInnings, "overs");
        String secondOvers = getValue(secondInnings, "overs");

        double firstRunRate = getDouble(firstInnings, "runRate");
        double secondRunRate = getDouble(secondInnings, "runRate");

        StringBuilder answer = new StringBuilder();

        if (currentInnings == 1) {
            answer.append("Current first innings score is ")
                    .append(firstRuns).append("/")
                    .append(firstWickets)
                    .append(" after ").append(firstOvers)
                    .append(" overs. Current run rate is ")
                    .append(formatRate(firstRunRate))
                    .append(". ");

        } else if (inningsStatus.equals(
                "FIRST_INNINGS_COMPLETE_SECOND_INNINGS_NOT_STARTED")) {

            answer.append("First innings is complete. First innings score was ")
                    .append(firstRuns).append("/")
                    .append(firstWickets)
                    .append(" after ").append(firstOvers)
                    .append(" overs. Second innings has not started yet. ");

        } else {
            answer.append("Current second innings score is ")
                    .append(secondRuns).append("/")
                    .append(secondWickets)
                    .append(" after ").append(secondOvers)
                    .append(" overs. Current run rate is ")
                    .append(formatRate(secondRunRate))
                    .append(". ");
        }

        if (normalized.contains("first innings")
                || normalized.contains("first inning")) {

            answer.append("First innings score: ")
                    .append(firstRuns).append("/")
                    .append(firstWickets)
                    .append(" after ").append(firstOvers)
                    .append(" overs. Run rate: ")
                    .append(formatRate(firstRunRate))
                    .append(". ");
        }

        if (normalized.contains("second innings")
                || normalized.contains("second inning")) {

            answer.append("Second innings score: ")
                    .append(secondRuns).append("/")
                    .append(secondWickets)
                    .append(" after ").append(secondOvers)
                    .append(" overs. Run rate: ")
                    .append(formatRate(secondRunRate))
                    .append(". ");
        }

        if (normalized.contains("target")
                || normalized.contains("chase")
                || normalized.contains("runs required")
                || normalized.contains("need to win")
                || normalized.contains("required to win")) {

            if (inningsStatus.equals(
                    "SECOND_INNINGS_IN_PROGRESS")) {

                int target = firstRuns + 1;
                int required = Math.max(0, target - secondRuns);

                answer.append("Target is ")
                        .append(target)
                        .append(" runs. Runs required to win: ")
                        .append(required)
                        .append(". ");
            }
        }

        answer.append(
                "Calculated from stored Krikbuzz demo match data."
        );

        return answer.toString();
    }

    private int getInt(Map<String, Object> data, String key) {
        Object value = data.get(key);
        return value instanceof Number number ? number.intValue() : 0;
    }

    private double getDouble(Map<String, Object> data, String key) {
        Object value = data.get(key);
        return value instanceof Number number ? number.doubleValue() : 0.0;
    }

    private String getValue(Map<String, Object> data, String key) {
        Object value = data.get(key);
        return value != null ? value.toString() : "0.0";
    }

    private String formatRate(double rate) {
        return String.format(Locale.ROOT, "%.2f", rate);
    }
}
