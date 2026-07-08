-- Supprimer l'ancienne contrainte CHECK sur status
ALTER TABLE demande DROP CONSTRAINT IF EXISTS demande_status_check;

-- Recréer avec toutes les valeurs valides incluant VALIDE_VERIFICATEUR
ALTER TABLE demande ADD CONSTRAINT demande_status_check
    CHECK (status IN ('ATTENTE', 'VALIDE_VERIFICATEUR', 'VALIDE', 'REJETE'));
