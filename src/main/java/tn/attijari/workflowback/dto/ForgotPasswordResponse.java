package tn.attijari.workflowback.dto;

public record ForgotPasswordResponse(
        String message,
        String temporaryPassword
) {}
