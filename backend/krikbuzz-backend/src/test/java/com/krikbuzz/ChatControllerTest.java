
package com.krikbuzz;

import com.krikbuzz.ai.GeminiService;
import com.krikbuzz.controller.ChatController;
import com.krikbuzz.entity.AppUser;
import com.krikbuzz.entity.ChatMessage;
import com.krikbuzz.handler.CricketWebSocketHandler;
import com.krikbuzz.repository.ChatMessageRepository;
import com.krikbuzz.repository.MatchRepository;
import com.krikbuzz.repository.UserRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ChatControllerTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private ChatMessageRepository chatMessageRepository;

    @Mock
    private MatchRepository matchRepository;

    @Mock
    private GeminiService geminiService;

    @Mock
    private CricketWebSocketHandler webSocketHandler;

    @Mock
    private Authentication authentication;

    @InjectMocks
    private ChatController chatController;

    private AppUser user;

    @BeforeEach
    void setUp() {
        user = new AppUser();
        ReflectionTestUtils.setField(user, "id", 1L);
        user.setName("Rishabh");
        user.setEmail("rishabh@test.com");
        user.setPassword("encodedPassword");
    }

    private void mockValidUserAndMatch() {
        when(authentication.getName())
                .thenReturn("rishabh@test.com");

        when(userRepository.findByEmail("rishabh@test.com"))
                .thenReturn(Optional.of(user));

        when(matchRepository.existsById("demo"))
                .thenReturn(true);

        when(geminiService.isMessageSafe(anyString()))
                .thenReturn(true);
    }

    private ChatMessage createSavedMessage(String text) {
        ChatMessage message = new ChatMessage();
        ReflectionTestUtils.setField(message, "id", 100L);
        message.setMatchId("demo");
        message.setUserId(1L);
        message.setText(text);
        return message;
    }

    @Test
    void sendMessageShouldSaveValidMessage() {
        mockValidUserAndMatch();

        when(chatMessageRepository.save(any(ChatMessage.class)))
                .thenAnswer(invocation -> {
                    ChatMessage message = invocation.getArgument(0);
                    ReflectionTestUtils.setField(message, "id", 100L);
                    return message;
                });

        ResponseEntity<?> response = chatController.sendMessage(
                "demo",
                Map.of("text", "Hello everyone!"),
                authentication
        );

        assertEquals(HttpStatus.CREATED, response.getStatusCode());

        verify(chatMessageRepository).save(any(ChatMessage.class));
        verify(webSocketHandler).broadcastChat(
                any(ChatMessage.class),
                eq("Rishabh")
        );
    }

    @Test
    void sendMessageShouldRejectMissingAuthentication() {
        ResponseEntity<?> response = chatController.sendMessage(
                "demo",
                Map.of("text", "Hello"),
                null
        );

        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());

        verifyNoInteractions(userRepository);
        verifyNoInteractions(chatMessageRepository);
    }

    @Test
    void sendMessageShouldRejectEmptyMessage() {
        ResponseEntity<?> response = chatController.sendMessage(
                "demo",
                Map.of("text", "   "),
                authentication
        );

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());

        verifyNoInteractions(chatMessageRepository);
    }

    @Test
    void sendMessageShouldRejectMessageOver500Characters() {
        String longMessage = "a".repeat(501);

        ResponseEntity<?> response = chatController.sendMessage(
                "demo",
                Map.of("text", longMessage),
                authentication
        );

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());

        verifyNoInteractions(chatMessageRepository);
    }

    @Test
    void sendMessageShouldReturnNotFoundForUnknownMatch() {
        when(matchRepository.existsById("unknown")).thenReturn(false);

        ResponseEntity<?> response = chatController.sendMessage(
                "unknown",
                Map.of("text", "Hello"),
                authentication
        );

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());

        verifyNoInteractions(userRepository);
        verifyNoInteractions(chatMessageRepository);
        verifyNoInteractions(geminiService);
    }
    @Test
    void sendMessageShouldRejectUnknownUser() {
        when(authentication.getName())
                .thenReturn("unknown@test.com");

        when(matchRepository.existsById("demo"))
                .thenReturn(true);

        when(userRepository.findByEmail("unknown@test.com"))
                .thenReturn(Optional.empty());

        ResponseEntity<?> response = chatController.sendMessage(
                "demo",
                Map.of("text", "Hello"),
                authentication
        );

        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());

        verifyNoInteractions(chatMessageRepository);
        verifyNoInteractions(geminiService);
    }

    @Test
    void sendMessageShouldBlockUnsafeMessage() {
        when(authentication.getName())
                .thenReturn("rishabh@test.com");

        when(matchRepository.existsById("demo"))
                .thenReturn(true);

        when(userRepository.findByEmail("rishabh@test.com"))
                .thenReturn(Optional.of(user));

        when(geminiService.isMessageSafe(anyString()))
                .thenReturn(false);

        ResponseEntity<?> response = chatController.sendMessage(
                "demo",
                Map.of("text", "Unsafe message"),
                authentication
        );

        assertEquals(
                HttpStatus.UNPROCESSABLE_ENTITY,
                response.getStatusCode()
        );

        verify(chatMessageRepository, never())
                .save(any(ChatMessage.class));
    }

    @Test
    void sendMessageShouldReturn503WhenModerationFails() {
        when(authentication.getName())
                .thenReturn("rishabh@test.com");

        when(matchRepository.existsById("demo"))
                .thenReturn(true);

        when(userRepository.findByEmail("rishabh@test.com"))
                .thenReturn(Optional.of(user));

        when(geminiService.isMessageSafe(anyString()))
                .thenThrow(new RuntimeException("Moderation unavailable"));

        ResponseEntity<?> response = chatController.sendMessage(
                "demo",
                Map.of("text", "Hello"),
                authentication
        );

        assertEquals(
                HttpStatus.SERVICE_UNAVAILABLE,
                response.getStatusCode()
        );

        verify(chatMessageRepository, never())
                .save(any(ChatMessage.class));
    }

    @Test
    void sendMessageShouldEnforceRateLimitAfterFiveMessages() {
        mockValidUserAndMatch();

        when(chatMessageRepository.save(any(ChatMessage.class)))
                .thenAnswer(invocation -> {
                    ChatMessage message = invocation.getArgument(0);
                    ReflectionTestUtils.setField(message, "id", 100L);
                    return message;
                });

        ResponseEntity<?> lastResponse = null;

        for (int i = 1; i <= 6; i++) {
            lastResponse = chatController.sendMessage(
                    "demo",
                    Map.of("text", "Message " + i),
                    authentication
            );
        }

        assertNotNull(lastResponse);
        assertEquals(
                HttpStatus.TOO_MANY_REQUESTS,
                lastResponse.getStatusCode()
        );

        verify(chatMessageRepository, times(5))
                .save(any(ChatMessage.class));
    }

    @Test
    void getMessagesShouldReturnChatHistory() {
        List<ChatMessage> messages = List.of(
                createSavedMessage("Hello"),
                createSavedMessage("Welcome")
        );

        when(matchRepository.existsById("demo"))
                .thenReturn(true);

        when(chatMessageRepository.findByMatchIdOrderByCreatedAtAsc("demo"))
                .thenReturn(messages);

        List<ChatMessage> result = chatController.getMessages("demo");

        assertEquals(2, result.size());
        assertEquals("Hello", result.get(0).getText());
        assertEquals("Welcome", result.get(1).getText());
    }

    @Test
    void getMessagesShouldReturnEmptyListForUnknownMatch() {
        when(matchRepository.existsById("unknown"))
                .thenReturn(false);

        List<ChatMessage> result = chatController.getMessages("unknown");

        assertNotNull(result);
        assertTrue(result.isEmpty());

        verify(chatMessageRepository, never())
                .findByMatchIdOrderByCreatedAtAsc(anyString());
    }
}
