package tn.attijari.workflowback.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tn.attijari.workflowback.dto.SendEmailRequest;
import tn.attijari.workflowback.service.EmailService;

import java.util.Map;

@RestController
@RequestMapping("/api/email")
@RequiredArgsConstructor
public class EmailController {

    private final EmailService emailService;

    @PostMapping("/send")
    public ResponseEntity<Map<String, String>> sendEmail(@RequestBody SendEmailRequest request) {
        if (request.to() == null || request.to().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Adresse email manquante"));
        }
        emailService.sendEmail(request.to(), request.subject(), request.body());
        return ResponseEntity.ok(Map.of("message", "Email envoyé avec succès à " + request.to()));
    }
}
