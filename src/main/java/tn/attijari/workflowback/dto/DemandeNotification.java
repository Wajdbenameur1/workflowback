package tn.attijari.workflowback.dto;

import tn.attijari.workflowback.entity.Enum.DemandeStatus;
import tn.attijari.workflowback.entity.Enum.TypeDemande;

import java.time.LocalDateTime;

public record DemandeNotification(
        Long demandeId,
        TypeDemande type,
        DemandeStatus status,
        String partie,
        Long userId,
        LocalDateTime timestamp
) {}
