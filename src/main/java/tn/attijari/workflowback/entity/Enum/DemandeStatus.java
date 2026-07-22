package tn.attijari.workflowback.entity.Enum;

public enum DemandeStatus {
    ATTENTE,
    VALIDE_VERIFICATEUR_STRUCTURE,
    VALIDE_ADMIN_VERIFICATEUR,
    VALIDE_ADMIN_APPROBATEUR,
    VALIDE, // Keep for existing data
    REJETE
}
