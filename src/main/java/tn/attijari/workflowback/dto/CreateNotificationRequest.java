package tn.attijari.workflowback.dto;

public record CreateNotificationRequest(
        Long userId,
        String title,
        String message,
        String link
) {}
