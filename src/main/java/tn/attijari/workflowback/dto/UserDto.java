package tn.attijari.workflowback.dto;

import tn.attijari.workflowback.entity.Enum.RoleType;

public record UserDto(
        Long id,
        String nom,
        String prenom,
        String post,
        String email,
        RoleType role
) {}
