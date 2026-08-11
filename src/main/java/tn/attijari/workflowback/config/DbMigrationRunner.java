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
    public void runMigrations() {
        fixDemandeStatusConstraint();
        migrateAdminApprobateur();
        addAdminApprobateurColumn();
    }

    private void fixDemandeStatusConstraint() {
        try {
            jdbcTemplate.execute(
                "ALTER TABLE demande DROP CONSTRAINT IF EXISTS demande_status_check"
            );
            jdbcTemplate.execute(
                "ALTER TABLE demande ADD CONSTRAINT demande_status_check " +
                "CHECK (status IN ('ATTENTE','VALIDE_VERIFICATEUR_STRUCTURE','VALIDE_ADMIN_VERIFICATEUR','VALIDE_ADMIN_APPROBATEUR','REJETE'))"
            );
        } catch (Exception e) {
            System.err.println("[DbMigration] Contrainte status: " + e.getMessage());
        }
    }

    private void addAdminApprobateurColumn() {
        try {
            jdbcTemplate.execute(
                "ALTER TABLE demande ADD COLUMN IF NOT EXISTS admin_approbateur_id BIGINT " +
                "REFERENCES users(id)"
            );
            jdbcTemplate.execute(
                "ALTER TABLE demande ADD COLUMN IF NOT EXISTS admin_verificateur_id BIGINT " +
                "REFERENCES users(id)"
            );
        } catch (Exception e) {
            System.err.println("[DbMigration] Colonnes admin: " + e.getMessage());
        }
    }

    private void migrateAdminApprobateur() {
        try {
            // ── Admin Approbateur ──────────────────────────────────────────────
            Long adminApprobId = null;
            try {
                adminApprobId = jdbcTemplate.queryForObject(
                    "SELECT id FROM users WHERE role = 'ADMIN_APPROBATEUR' ORDER BY id LIMIT 1",
                    Long.class
                );
            } catch (Exception ignored) {}

            if (adminApprobId != null) {
                int updated = jdbcTemplate.update(
                    "UPDATE demande SET admin_approbateur_id = ? " +
                    "WHERE status = 'VALIDE_ADMIN_APPROBATEUR' AND admin_approbateur_id IS NULL",
                    adminApprobId
                );
                if (updated > 0)
                    System.out.println("[DbMigration] " + updated + " demandes → admin_approbateur_id=" + adminApprobId);
            }

            // ── Admin Vérificateur ─────────────────────────────────────────────
            Long adminVerifId = null;
            try {
                adminVerifId = jdbcTemplate.queryForObject(
                    "SELECT id FROM users WHERE role = 'ADMIN_VERIFICATEUR' ORDER BY id LIMIT 1",
                    Long.class
                );
            } catch (Exception ignored) {}

            if (adminVerifId != null) {
                // Toutes les demandes qui ont dépassé l'étape de vérification
                int updated = jdbcTemplate.update(
                    "UPDATE demande SET admin_verificateur_id = ? " +
                    "WHERE status IN ('VALIDE_ADMIN_VERIFICATEUR','VALIDE_ADMIN_APPROBATEUR','REJETE') " +
                    "AND admin_verificateur_id IS NULL",
                    adminVerifId
                );
                if (updated > 0)
                    System.out.println("[DbMigration] " + updated + " demandes → admin_verificateur_id=" + adminVerifId);
            }
        } catch (Exception e) {
            System.err.println("[DbMigration] Migration admins: " + e.getMessage());
        }
    }
}
