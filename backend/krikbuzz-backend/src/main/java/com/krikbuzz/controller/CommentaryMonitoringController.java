
package com.krikbuzz.controller;

import com.krikbuzz.entity.Ball.CommentaryStatus;
import com.krikbuzz.repository.BallRepository;
import com.krikbuzz.service.CommentaryQueueTransactionService;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/commentary")
public class CommentaryMonitoringController {

    private final BallRepository ballRepository;
    private final CommentaryQueueTransactionService transactionService;

    public CommentaryMonitoringController(
            BallRepository ballRepository,
            CommentaryQueueTransactionService transactionService) {

        this.ballRepository = ballRepository;
        this.transactionService = transactionService;
    }

    @GetMapping("/queue")
    public Map<String, Object> getQueueStatus() {

        Map<String, Object> status = new LinkedHashMap<>();

        status.put("pending",
                ballRepository.countByCommentaryStatus(
                        CommentaryStatus.PENDING));

        status.put("processing",
                ballRepository.countByCommentaryStatus(
                        CommentaryStatus.PROCESSING));

        status.put("completed",
                ballRepository.countByCommentaryStatus(
                        CommentaryStatus.COMPLETED));

        status.put("failed",
                ballRepository.countByCommentaryStatus(
                        CommentaryStatus.FAILED));

        status.put("queue", "AI_COMMENTARY");

        return status;
    }

    @PostMapping("/retry-failed")
    public ResponseEntity<Map<String, Object>> retryFailedCommentary() {

        int retried = transactionService.retryFailedCommentary();

        Map<String, Object> response = new LinkedHashMap<>();

        response.put("success", true);
        response.put("retried", retried);
        response.put("message",
                retried + " failed commentary jobs moved to pending queue.");

        return ResponseEntity.ok(response);
    }
}
