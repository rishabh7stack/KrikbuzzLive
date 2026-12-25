
package com.krikbuzz;

import com.krikbuzz.entity.Ball;
import com.krikbuzz.entity.Prediction;
import com.krikbuzz.repository.BallRepository;
import com.krikbuzz.repository.PredictionRepository;
import com.krikbuzz.service.PredictionService;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PredictionServiceTest {

    @Mock
    private PredictionRepository predictionRepository;

    @Mock
    private BallRepository ballRepository;

    @InjectMocks
    private PredictionService predictionService;

    private Ball createBall(int over, int runs, boolean wicket) {
        Ball ball = new Ball();
        ball.setMatchId("demo");
        ball.setMatchCycle(1);
        ball.setInnings(1);
        ball.setOverNumber(over);
        ball.setRuns(runs);
        ball.setWicket(wicket);
        ball.setLegalDelivery(true);
        return ball;
    }

    private void mockEmptyCurrentInnings() {
        lenient().when(
                ballRepository.findFirstByMatchIdOrderBySeqDesc("demo")
        ).thenReturn(Optional.empty());

        lenient().when(
                ballRepository.findByMatchIdAndMatchCycleAndInningsOrderBySeqAsc(
                        "demo", 1, 1)
        ).thenReturn(new ArrayList<>());

        lenient().when(
                ballRepository.findByMatchIdAndMatchCycleAndInningsOrderBySeqAsc(
                        "demo", 1, 2)
        ).thenReturn(new ArrayList<>());
    }

    @Test
    void createPredictionShouldSaveValidPrediction() {

        mockEmptyCurrentInnings();

        when(predictionRepository
                .existsByUserIdAndMatchIdAndMatchCycleAndInningsAndOverNumber(
                        1L, "demo", 1, 1, 0))
                .thenReturn(false);

        when(predictionRepository.saveAndFlush(any(Prediction.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        Prediction result = predictionService.createPrediction(
                1L, "demo", 1, 0, "6-10"
        );

        assertNotNull(result);
        assertEquals(1L, result.getUserId());
        assertEquals("demo", result.getMatchId());
        assertEquals(1, result.getMatchCycle());
        assertEquals(1, result.getInnings());
        assertEquals(0, result.getOverNumber());
        assertEquals("6-10", result.getBucket());
        assertEquals(0, result.getPoints());
        assertFalse(result.isScored());

        verify(predictionRepository).saveAndFlush(any(Prediction.class));
    }

    @Test
    void createPredictionShouldRejectInvalidBucket() {

        assertThrows(
                IllegalArgumentException.class,
                () -> predictionService.createPrediction(
                        1L, "demo", 1, 0, "invalid"
                )
        );

        verify(predictionRepository, never())
                .saveAndFlush(any(Prediction.class));
    }

    @Test
    void createPredictionShouldRejectInvalidOver() {

        assertThrows(
                IllegalArgumentException.class,
                () -> predictionService.createPrediction(
                        1L, "demo", 1, 20, "6-10"
                )
        );

        verify(predictionRepository, never())
                .saveAndFlush(any(Prediction.class));
    }

    @Test
    void createPredictionShouldRejectDuplicatePrediction() {

        mockEmptyCurrentInnings();

        when(predictionRepository
                .existsByUserIdAndMatchIdAndMatchCycleAndInningsAndOverNumber(
                        1L, "demo", 1, 1, 0))
                .thenReturn(true);

        assertThrows(
                IllegalArgumentException.class,
                () -> predictionService.createPrediction(
                        1L, "demo", 1, 0, "6-10"
                )
        );

        verify(predictionRepository, never())
                .saveAndFlush(any(Prediction.class));
    }

    @Test
    void scoreOverShouldGive10PointsForExactPrediction() {

        List<Ball> balls = new ArrayList<>();

        for (int i = 0; i < 6; i++) {
            balls.add(createBall(0, 2, false));
        }

        // Total runs = 12, actual bucket = 11+
        Prediction prediction = new Prediction();
        prediction.setBucket("11+");
        prediction.setOverNumber(0);
        prediction.setPoints(0);
        prediction.setScored(false);

        when(ballRepository.findByMatchIdAndMatchCycleAndInningsOrderBySeqAsc(
                "demo", 1, 1))
                .thenReturn(balls);

        when(predictionRepository.findByMatchIdAndMatchCycleAndInnings(
                "demo", 1, 1))
                .thenReturn(List.of(prediction));

        predictionService.scoreOver("demo", 1, 1, 0);

        assertEquals(10, prediction.getPoints());
        assertTrue(prediction.isScored());

        verify(predictionRepository).saveAllAndFlush(anyList());
    }

    @Test
    void scoreOverShouldGive3PointsForAdjacentBucket() {

        List<Ball> balls = new ArrayList<>();

        for (int i = 0; i < 6; i++) {
            balls.add(createBall(0, 2, false));
        }

        // Total runs = 12, actual bucket = 11+
        // Predicted bucket = 6-10, adjacent bucket
        Prediction prediction = new Prediction();
        prediction.setBucket("6-10");
        prediction.setOverNumber(0);
        prediction.setPoints(0);
        prediction.setScored(false);

        when(ballRepository.findByMatchIdAndMatchCycleAndInningsOrderBySeqAsc(
                "demo", 1, 1))
                .thenReturn(balls);

        when(predictionRepository.findByMatchIdAndMatchCycleAndInnings(
                "demo", 1, 1))
                .thenReturn(List.of(prediction));

        predictionService.scoreOver("demo", 1, 1, 0);

        assertEquals(3, prediction.getPoints());
        assertTrue(prediction.isScored());
    }

    @Test
    void scoreOverShouldGive0PointsForWrongPrediction() {

        List<Ball> balls = new ArrayList<>();

        for (int i = 0; i < 6; i++) {
            balls.add(createBall(0, 2, false));
        }

        // Total runs = 12, actual bucket = 11+
        // Predicted bucket = 0-5, not adjacent
        Prediction prediction = new Prediction();
        prediction.setBucket("0-5");
        prediction.setOverNumber(0);
        prediction.setPoints(0);
        prediction.setScored(false);

        when(ballRepository.findByMatchIdAndMatchCycleAndInningsOrderBySeqAsc(
                "demo", 1, 1))
                .thenReturn(balls);

        when(predictionRepository.findByMatchIdAndMatchCycleAndInnings(
                "demo", 1, 1))
                .thenReturn(List.of(prediction));

        predictionService.scoreOver("demo", 1, 1, 0);

        assertEquals(0, prediction.getPoints());
        assertTrue(prediction.isScored());
    }

    @Test
    void scoreOverShouldNotScoreIncompleteOver() {

        List<Ball> balls = List.of(
                createBall(0, 2, false),
                createBall(0, 1, false)
        );

        when(ballRepository.findByMatchIdAndMatchCycleAndInningsOrderBySeqAsc(
                "demo", 1, 1))
                .thenReturn(balls);

        predictionService.scoreOver("demo", 1, 1, 0);

        verify(predictionRepository, never())
                .findByMatchIdAndMatchCycleAndInnings("demo", 1, 1);

        verify(predictionRepository, never())
                .saveAllAndFlush(anyList());
    }
}
