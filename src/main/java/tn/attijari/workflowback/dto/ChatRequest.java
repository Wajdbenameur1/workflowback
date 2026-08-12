package tn.attijari.workflowback.dto;

public record ChatRequest(String message, String sessionId, Long userId, String userRole) {}
