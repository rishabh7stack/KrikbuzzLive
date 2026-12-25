
package com.krikbuzz;

import com.krikbuzz.ai.GeminiService;
import com.krikbuzz.controller.MatchController;
import com.krikbuzz.entity.Match;
import com.krikbuzz.repository.MatchRepository;
import com.krikbuzz.service.MatchService;
import com.krikbuzz.service.ScoreService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.security.Principal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MatchControllerTest {

    @Mock
    private MatchService matchService;

    @Mock
    private ScoreService scoreService;

    @Mock
    private GeminiService geminiService;

    @Mock
    private MatchRepository matchRepository;

    @InjectMocks
    private MatchController matchController;

    private Map<String, Object> firstInnings;
    private Map<String, Object> secondInnings;

    @BeforeEach
    void setUp() {
        firstInnings = Map.of(
                "runs", 120,
                "wickets", 3,
                "legalBalls", 90,
                "overs", "15.0",
                "runRate", 8.0
        );

        secondInnings = Map.of(
                "runs", 50,
                "wickets", 2,
                "legalBalls", 36,
                "overs", "6.0",
                "runRate", 8.33
        );
    }

    private void mockMatchAndScores(String matchId) {
        when(matchRepository.existsById(matchId)).thenReturn(true);
        when(scoreService.getScore(matchId, 1)).thenReturn(firstInnings);
        when(scoreService.getScore(matchId, 2)).thenReturn(secondInnings);
    }

    private Principal principal(String username) {
        return () -> username;
    }

    @Test
    void getAllMatchesShouldReturnMatches() {
        List<Match> matches = List.of(new Match());

        when(matchService.getAllMatches()).thenReturn(matches);

        List<Match> result = matchController.getAllMatches();

        assertEquals(1, result.size());
        verify(matchService).getAllMatches();
    }

    @Test
    void createDemoMatchShouldReturnCreatedMatch() {
        Match match = new Match();

        when(matchService.createDemoMatch()).thenReturn(match);

        Match result = matchController.createDemoMatch();

        assertNotNull(result);
        verify(matchService).createDemoMatch();
    }

    @Test
    void getScoreShouldReturnScoreData() {
        when(scoreService.getScore("score-test", 1))
                .thenReturn(firstInnings);

        Map<String, Object> result =
                matchController.getScore("score-test", 1);

        assertEquals(120, result.get("runs"));
        assertEquals(3, result.get("wickets"));
        verify(scoreService).getScore("score-test", 1);
    }

    @Test
    void askMatchShouldRejectEmptyQuestion() {
        ResponseEntity<Map<String, String>> response =
                matchController.askMatch(
                        "empty-test",
                        Map.of("question", "   "),
                        principal("empty-user")
                );

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        verifyNoInteractions(matchRepository);
        verifyNoInteractions(geminiService);
    }

    @Test
    void askMatchShouldRejectQuestionOver500Characters() {
        String question = "a".repeat(501);

        ResponseEntity<Map<String, String>> response =
                matchController.askMatch(
                        "long-test",
                        Map.of("question", question),
                        principal("long-user")
                );

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        verifyNoInteractions(matchRepository);
        verifyNoInteractions(geminiService);
    }

    @Test
    void askMatchShouldReturnNotFoundForUnknownMatch() {
        when(matchRepository.existsById("missing-test"))
                .thenReturn(false);

        ResponseEntity<Map<String, String>> response =
                matchController.askMatch(
                        "missing-test",
                        Map.of("question", "What is the score?"),
                        principal("missing-user")
                );

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        verifyNoInteractions(scoreService);
        verifyNoInteractions(geminiService);
    }

    @Test
    void askMatchShouldRejectUnsupportedPlayerStatistics() {
        mockMatchAndScores("player-test");

        ResponseEntity<Map<String, String>> response =
                matchController.askMatch(
                        "player-test",
                        Map.of("question", "Who scored the most runs?"),
                        principal("player-user")
                );

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(
                "match-data",
                response.getBody().get("source")
        );
        assertTrue(
                response.getBody().get("answer")
                        .contains("Player-level statistics are not available")
        );

        verifyNoInteractions(geminiService);
    }

    @Test
    void askMatchShouldReturnGeminiAnswer() {
        mockMatchAndScores("gemini-test");

        when(geminiService.generateResponse(anyString()))
                .thenReturn("Current score is 50/2.");

        ResponseEntity<Map<String, String>> response =
                matchController.askMatch(
                        "gemini-test",
                        Map.of("question", "Explain the current score"),
                        principal("gemini-user")
                );

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("gemini", response.getBody().get("source"));
        assertEquals(
                "Current score is 50/2.",
                response.getBody().get("answer")
        );

        verify(geminiService).generateResponse(anyString());
    }

    @Test
    void askMatchShouldUseLocalFallbackWhenGeminiFails() {
        mockMatchAndScores("fallback-test");

        when(geminiService.generateResponse(anyString()))
                .thenThrow(new RuntimeException("Gemini unavailable"));

        ResponseEntity<Map<String, String>> response =
                matchController.askMatch(
                        "fallback-test",
                        Map.of("question", "What is the current score?"),
                        principal("fallback-user")
                );

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(
                "match-data-fallback",
                response.getBody().get("source")
        );

        assertTrue(
                response.getBody().get("answer").contains("50/2")
        );
    }
}
