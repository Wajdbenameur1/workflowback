package tn.attijari.workflowback.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tn.attijari.workflowback.dto.ForgotPasswordResponse;
import tn.attijari.workflowback.dto.LoginRequest;
import tn.attijari.workflowback.dto.LoginResponse;
import tn.attijari.workflowback.service.AuthService;

import java.security.Principal;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody LoginRequest req) {
        try {
            LoginResponse response = authService.login(req);
            return ResponseEntity.ok(response);
        } catch (RuntimeException e) {
            return ResponseEntity.status(401).body(e.getMessage());
        }
    }

    @PostMapping("/login-username")
    public ResponseEntity<?> loginWithUsername(Principal principal, @RequestParam(required = false) String username) {
        try {
            String effectiveUsername;
            if (principal != null) {
                effectiveUsername = principal.getName();
                if (effectiveUsername.contains("\\")) {
                    effectiveUsername = effectiveUsername.split("\\\\")[1];
                }
                if (username != null && !username.equalsIgnoreCase(effectiveUsername)) {
                    return ResponseEntity.status(401).body("Accès refusé : le compte doit correspondre à la session Windows.");
                }
            } else if (username != null) {
                effectiveUsername = username;
            } else {
                throw new RuntimeException("Nom d'utilisateur non fourni et impossible d'obtenir la session Windows.");
            }

            String localUsername = System.getProperty("user.name");
            if (localUsername != null && !localUsername.equalsIgnoreCase(effectiveUsername)) {
                return ResponseEntity.status(401).body("Accès refusé : utilisateur différent de la session Windows.");
            }

            LoginResponse response = authService.loginWithUsername(effectiveUsername);
            return ResponseEntity.ok(response);
        } catch (RuntimeException e) {
            return ResponseEntity.status(401).body(e.getMessage());
        }
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<?> forgotPassword(@RequestParam String email) {
        try {
            ForgotPasswordResponse response = authService.forgotPassword(email);
            return ResponseEntity.ok(response);
        } catch (RuntimeException e) {
            return ResponseEntity.status(404).body(e.getMessage());
        }
    }
}
