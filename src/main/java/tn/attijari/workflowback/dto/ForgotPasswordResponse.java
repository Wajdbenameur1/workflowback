package tn.attijari.workflowback.dto;

public record ForgotPasswordResponse(
        String message,
        String temporaryPassword   // affiché en dev — à remplacer par envoi email en prod
) {}
