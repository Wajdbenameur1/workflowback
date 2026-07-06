package tn.attijari.workflowback.dto;

import tn.attijari.workflowback.entity.RoleType;

public record CreateUserRequest(
        String nom,
        String prenom,
        String post,
        RoleType role
) {}
