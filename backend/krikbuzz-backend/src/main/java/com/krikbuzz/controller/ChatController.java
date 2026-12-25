
package com.krikbuzz.controller;

import com.krikbuzz.ai.GeminiService;
import com.krikbuzz.entity.AppUser;
import com.krikbuzz.entity.ChatMessage;
import com.krikbuzz.handler.CricketWebSocketHandler;
import com.krikbuzz.repository.ChatMessageRepository;
import com.krikbuzz.repository.MatchRepository;
import com.krikbuzz.repository.UserRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@RestController
@RequestMapping("/api/matches/{matchId}/chat")
public class ChatController {

    private static final Logger log =
            LoggerFactory.getLogger(ChatController.class);

    private final UserRepository userRepository;
    private final ChatMessageRepository chatMessageRepository;
    private final MatchRepository matchRepository;
    private final GeminiService geminiService;
    private final CricketWebSocketHandler webSocketHandler;

    private final ConcurrentHashMap<Long, Deque<Long>> messageTimes =
            new ConcurrentHashMap<>();

    public ChatController(
            UserRepository userRepository,
            ChatMessageRepository chatMessageRepository,
            MatchRepository matchRepository,
            GeminiService geminiService,
            CricketWebSocketHandler webSocketHandler) {

        this.userRepository = userRepository;
        this.chatMessageRepository = chatMessageRepository;
        this.matchRepository = matchRepository;
        this.geminiService = geminiService;
        this.webSocketHandler = webSocketHandler;
    }

    @PostMapping
    public ResponseEntity<?> sendMessage(
            @PathVariable String matchId,
            @RequestBody Map<String, String> request,
            Authentication authentication) {

        if (authentication == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "Authentication required"));
        }

        String text = request.get("text");

        if (text == null || text.isBlank() || text.length() > 500) {
            return ResponseEntity.badRequest()
                    .body(Map.of(
                            "message",
                            "Message must contain 1-500 characters"
                    ));
        }

        text = text.trim();

        if (!matchRepository.existsById(matchId)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("message", "Match not found"));
        }

        AppUser user = userRepository.findByEmail(authentication.getName())
                .orElse(null);

        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "User not found"));
        }

        // Moderate before consuming a rate-limit slot.
        try {
            if (!geminiService.isMessageSafe(text)) {
                return ResponseEntity.unprocessableEntity()
                        .body(Map.of(
                                "message",
                                "Your message was blocked by AI moderation."
                        ));
            }

        } catch (Exception e) {
            log.error("Chat moderation unavailable", e);

            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of(
                            "message",
                            "AI moderation is temporarily unavailable. Please try again."
                    ));
        }

        Deque<Long> times = messageTimes.computeIfAbsent(
                user.getId(),
                key -> new ArrayDeque<>()
        );

        synchronized (times) {

            long now = System.currentTimeMillis();

            while (!times.isEmpty()
                    && now - times.peekFirst() >= 10_000) {
                times.pollFirst();
            }

            if (times.size() >= 5) {
                return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                        .body(Map.of(
                                "message",
                                "Rate limit exceeded. Try again after 10 seconds."
                        ));
            }

            times.addLast(now);

            log.info(
                    "Chat rate limit userId={}, count={}",
                    user.getId(),
                    times.size()
            );
        }

        ChatMessage message = new ChatMessage();
        message.setMatchId(matchId);
        message.setUserId(user.getId());
        message.setText(text);

        ChatMessage saved;

        try {
            saved = chatMessageRepository.save(message);

        } catch (Exception e) {
            log.error("Could not save chat message", e);

            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("message", "Could not save message"));
        }

        try {
            webSocketHandler.broadcastChat(saved, user.getName());

        } catch (Exception e) {
            // Message is already persisted; do not report it as unsaved.
            log.error("Chat WebSocket broadcast failed for messageId={}",
                    saved.getId(), e);
        }

        return ResponseEntity.status(HttpStatus.CREATED).body(
                Map.of(
                        "id", saved.getId(),
                        "matchId", saved.getMatchId(),
                        "userId", saved.getUserId(),
                        "name", user.getName(),
                        "text", saved.getText(),
                        "createdAt", saved.getCreatedAt().toString()
                )
        );
    }

    @GetMapping
    public List<ChatMessage> getMessages(
            @PathVariable String matchId) {

        if (!matchRepository.existsById(matchId)) {
            return List.of();
        }

        return chatMessageRepository
                .findByMatchIdOrderByCreatedAtAsc(matchId);
    }
}
