package tn.attijari.workflowback.dto;

import tn.attijari.workflowback.entity.Enum.RoleType;

public record LoginResponse(
        Long id,
        String nom,
        String prenom,
        String email,
        RoleType role
) {}
