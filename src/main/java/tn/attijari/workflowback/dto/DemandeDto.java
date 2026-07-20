package tn.attijari.workflowback.dto;

import tn.attijari.workflowback.entity.Enum.DemandeStatus;
import tn.attijari.workflowback.entity.Enum.TypeDemande;

import java.time.LocalDateTime;

public record DemandeDto(
        Long id,
        TypeDemande type,
        DemandeStatus status,
        String partie,
        Long partieId,
        String partieNom,
        LocalDateTime dateDemande,
        LocalDateTime dateApprobation,
        Long userId,
        String userNom,
        String userPrenom
) {}
