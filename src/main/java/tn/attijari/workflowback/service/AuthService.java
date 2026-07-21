package tn.attijari.workflowback.service;

import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import tn.attijari.workflowback.dto.ForgotPasswordResponse;
import tn.attijari.workflowback.dto.LoginRequest;
import tn.attijari.workflowback.dto.LoginResponse;
import tn.attijari.workflowback.entity.Users;
import tn.attijari.workflowback.repository.UserRepository;

import java.security.SecureRandom;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository  userRepository;
    private final PasswordEncoder passwordEncoder;

    // ── Login with email/password ────────────────────────────────────
    public LoginResponse login(LoginRequest req) {
        Users user = userRepository.findByEmail(req.email())
                .orElseThrow(() -> new RuntimeException("Email ou mot de passe incorrect"));

        if (!passwordEncoder.matches(req.password(), user.getPassword())) {
            throw new RuntimeException("Email ou mot de passe incorrect");
        }

        return new LoginResponse(
                user.getId(),
                user.getNom(),
                user.getPrenom(),
                user.getEmail(),
                user.getRole()
        );
    }

    // ── Login with Windows username ──────────────────────────────────
    public LoginResponse loginWithUsername(String username) {
        Users user = userRepository.findByUsername(username)
                .orElseThrow(() -> new RuntimeException("Utilisateur introuvable pour ce username : " + username));

        return new LoginResponse(
                user.getId(),
                user.getNom(),
                user.getPrenom(),
                user.getEmail(),
                user.getRole()
        );
    }

    // ── Mot de passe oublié ──────────────────────────────────────────
    public ForgotPasswordResponse forgotPassword(String email) {
        Users user = userRepository.findByEmail(email)
                .orElseThrow(() -> new RuntimeException("Aucun compte associé à cet email"));

        String newPassword = generatePassword();
        user.setPassword(passwordEncoder.encode(newPassword));
        userRepository.save(user);

        return new ForgotPasswordResponse(
                "Mot de passe réinitialisé pour " + user.getPrenom() + " " + user.getNom(),
                newPassword
        );
    }

    // ── Générateur de mot de passe sécurisé ──────────────────────────
    private String generatePassword() {
        final String CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghjkmnpqrstuvwxyz23456789@#$!";
        SecureRandom random = new SecureRandom();
        StringBuilder sb = new StringBuilder(12);
        for (int i = 0; i < 12; i++) {
            sb.append(CHARS.charAt(random.nextInt(CHARS.length())));
        }
        return sb.toString();
    }
}
