-- Supprimer l'ancienne contrainte CHECK sur status
ALTER TABLE demande DROP CONSTRAINT IF EXISTS demande_status_check;

-- Recréer avec toutes les valeurs valides
ALTER TABLE demande ADD CONSTRAINT demande_status_check
    CHECK (status IN ('ATTENTE', 'VALIDE_VERIFICATEUR_STRUCTURE', 'VALIDE_ADMIN_VERIFICATEUR', 'VALIDE_ADMIN_APPROBATEUR', 'VALIDE', 'REJETE'));
