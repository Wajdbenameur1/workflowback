package tn.attijari.workflowback.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tn.attijari.workflowback.dto.ChatRequest;
import tn.attijari.workflowback.dto.ChatResponse;
import tn.attijari.workflowback.service.ChatService;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/chat")
@RequiredArgsConstructor
public class ChatController {

    private final ChatService chatService;

    @PostMapping("/start")
    public ResponseEntity<ChatResponse> start(@RequestParam(required = false) String sessionId) {
        String sid = chatService.startConversation(sessionId);
        String welcome = "Bonjour 👋 Je suis votre assistant Attijari Bank. Je connais les données de votre application en temps réel. Comment puis-je vous aider ?";
        return ResponseEntity.ok(new ChatResponse(sid, welcome, welcome));
    }

    @PostMapping
    public ResponseEntity<ChatResponse> chat(@RequestBody ChatRequest request) {
        Map<String, String> result = chatService.chat(request.sessionId(), request.message(), request.userId(), request.userRole());
        String reply = result.get("reponse");
        return ResponseEntity.ok(new ChatResponse(result.get("sessionId"), reply, reply));
    }
}
