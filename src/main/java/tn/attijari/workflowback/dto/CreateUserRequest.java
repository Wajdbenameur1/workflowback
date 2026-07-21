package tn.attijari.workflowback.dto;

import tn.attijari.workflowback.entity.Enum.RoleType;

import java.util.List;

public record CreateUserRequest(
        String nom,
        String prenom,
        String post,
        String email,
        String password,
        String username,
        RoleType role,
        List<Long> profilsMetierIds
) {}
