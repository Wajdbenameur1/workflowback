package tn.attijari.workflowback.service;

import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import tn.attijari.workflowback.dto.ForgotPasswordResponse;
import tn.attijari.workflowback.dto.LoginRequest;
import tn.attijari.workflowback.dto.LoginResponse;
import tn.attijari.workflowback.entity.Users;
import tn.attijari.workflowback.repository.UserRepository;
import java.security.SecureRandom;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository  userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuthenticationManager authenticationManager;
    private final LdapUserService ldapUserService;

    // ── Login with email/password ────────────────────────────────────
    public LoginResponse login(LoginRequest req) {
        String email = req.email() == null ? "" : req.email().trim();

        Users user = userRepository.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new RuntimeException("Email ou mot de passe incorrect"));

        boolean authenticated = false;

        // 1. Tentative d'authentification LDAP
        try {
            authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(email, req.password())
            );
            authenticated = true;
            log.info("Authentification LDAP réussie pour {}", email);
        } catch (Exception e) {
            log.warn("LDAP auth non aboutie pour {} ({}), tentative de fallback BDD...", email, e.getMessage());
        }

        // 2. Fallback BDD (BCrypt) si LDAP échoue ou n'est pas synchronisé
        if (!authenticated) {
            if (user.getPassword() != null && passwordEncoder.matches(req.password(), user.getPassword())) {
                authenticated = true;
                log.info("Authentification BDD réussie (fallback) pour {}", email);
                // Synchroniser le mot de passe dans LDAP pour les prochains accès
                try {
                    ldapUserService.updatePassword(email, req.password());
                } catch (Exception ignored) {
                }
            }
        }

        if (!authenticated) {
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

    // ── Mot de passe oublié ──────────────────────────────────────────
    public ForgotPasswordResponse forgotPassword(String email) {
        Users user = userRepository.findByEmail(email)
                .orElseThrow(() -> new RuntimeException("Aucun compte associé à cet email"));

        String newPassword = generatePassword();
        user.setPassword(passwordEncoder.encode(newPassword));
        userRepository.save(user);

        // Sync nouveau mot de passe dans LDAP
        ldapUserService.updatePassword(email, newPassword);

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
