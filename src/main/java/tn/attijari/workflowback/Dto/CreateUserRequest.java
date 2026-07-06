package tn.attijari.workflowback.dto;

import tn.attijari.workflowback.entity.Enum.RoleType;

public record CreateUserRequest(
        String nom,
        String prenom,
        String post,
        String email,
        String password,
        RoleType role
) {}
