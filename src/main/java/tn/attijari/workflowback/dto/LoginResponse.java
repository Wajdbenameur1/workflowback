package tn.attijari.workflowback.Dto;

import tn.attijari.workflowback.entity.Enum.RoleType;

public record LoginResponse(
        Long id,
        String nom,
        String prenom,
        String email,
        RoleType role
) {}
