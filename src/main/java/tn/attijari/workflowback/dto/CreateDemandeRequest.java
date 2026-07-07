package tn.attijari.workflowback.dto;

import tn.attijari.workflowback.entity.Enum.TypeDemande;

import java.util.List;
import java.util.Map;

public record CreateDemandeRequest(
        TypeDemande type,
        String partie,
        Long partieId,
        Long userId,
        Map<String, String> formData,
        List<Map<String, String>> attributs   // pour partie=table uniquement : [{nom, type}, ...]
) {}
