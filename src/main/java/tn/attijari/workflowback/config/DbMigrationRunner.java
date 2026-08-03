package tn.attijari.workflowback.config;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class DbMigrationRunner {

    private final JdbcTemplate jdbcTemplate;

    @PostConstruct
    public void fixDemandeStatusConstraint() {
        try {
            // Supprimer l'ancienne contrainte (ignore si elle n'existe pas)
            jdbcTemplate.execute(
                "ALTER TABLE demande DROP CONSTRAINT IF EXISTS demande_status_check"
            );
            // Recréer avec toutes les valeurs incluant VALIDE_VERIFICATEUR
            jdbcTemplate.execute(
                "ALTER TABLE demande ADD CONSTRAINT demande_status_check " +
                "CHECK (status IN ('ATTENTE','VALIDE_VERIFICATEUR_STRUCTURE','VALIDE_ADMIN_VERIFICATEUR','VALIDE_ADMIN_APPROBATEUR','VALIDE','REJETE'))"
            );
        } catch (Exception e) {
            // Log mais ne bloque pas le démarrage
            System.err.println("[DbMigration] Contrainte déjà à jour : " + e.getMessage());
        }
    }
}
