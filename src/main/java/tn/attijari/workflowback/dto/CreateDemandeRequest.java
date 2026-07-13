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
        List<Map<String, String>> attributs,
        List<Map<String, String>> sousSegments,
        List<Long> segmentIds,
        List<Map<String, String>> nouveauxSegments
) {}
