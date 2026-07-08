package tn.attijari.workflowback.dto;

import tn.attijari.workflowback.entity.Enum.RoleType;

import java.util.List;

public record CreateUserRequest(
        String nom,
        String prenom,
        String post,
        String email,
        String password,
        RoleType role,
        List<Long> profilsMetierIds   // pour VALIDATEUR_STRUCTURE uniquement
) {}
