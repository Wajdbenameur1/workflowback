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
        List<Map<String, String>> attributs,       // table   : [{nom, type}, ...]
        List<Map<String, String>> sousSegments,    // segment : [{code, libelle}, ...]
        List<Long> segmentIds,                     // marche  : ids des segments existants à lier
        List<Map<String, String>> nouveauxSegments // marche  : nouveaux segments [{code, libelle, sousCode, sousLibelle}]
) {}
