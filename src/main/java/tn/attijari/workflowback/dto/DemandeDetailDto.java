package tn.attijari.workflowback.dto;

import tn.attijari.workflowback.entity.Enum.DemandeStatus;
import tn.attijari.workflowback.entity.Enum.TypeDemande;

import java.time.LocalDateTime;
import java.util.Map;

public record DemandeDetailDto(
        Long id,
        TypeDemande type,
        DemandeStatus status,
        LocalDateTime dateDemande,
        String partie,
        Long partieId,
        Long userId,
        String userNomPrenom,
        Map<String, Object> entiteData
) {}
