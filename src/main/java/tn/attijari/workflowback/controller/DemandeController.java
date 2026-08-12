package tn.attijari.workflowback.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tn.attijari.workflowback.dto.CreateDemandeRequest;
import tn.attijari.workflowback.dto.DemandeDetailDto;
import tn.attijari.workflowback.dto.DemandeDto;
import tn.attijari.workflowback.service.DemandeService;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/demandes")
@RequiredArgsConstructor
public class DemandeController {

    private final DemandeService demandeService;

    @GetMapping
    public List<DemandeDto> getAll() {
        return demandeService.findAll();
    }

    @GetMapping("/stats/admin-verif")
    public Map<String, Long> statsAdminVerif() { return demandeService.statsAdminVerif(); }

    @GetMapping("/stats/admin-approb")
    public Map<String, Long> statsAdminApprob() { return demandeService.statsAdminApprob(); }

    @GetMapping("/stats/validateur-structure/{userId}")
    public Map<String, Long> statsValidateurStructure(@PathVariable Long userId) {
        return demandeService.statsValidateurStructure(userId);
    }

    @GetMapping("/stats/profil-metier/{userId}")
    public Map<String, Long> statsProfileMetier(@PathVariable Long userId) {
        return demandeService.statsProfileMetier(userId);
    }

    /** Endpoint unifié : retourne les stats selon le rôle du user connecté */
    @GetMapping("/stats/me")
    public Map<String, Long> statsMe(@RequestParam Long userId, @RequestParam String role) {
        return switch (role) {
            case "ADMIN_APPROBATEUR"    -> demandeService.statsAdminApprob();
            case "ADMIN_VERIFICATEUR"   -> demandeService.statsAdminVerif();
            case "VALIDATEUR_STRUCTURE" -> demandeService.statsValidateurStructure(userId);
            case "PROFIL_METIER"        -> demandeService.statsProfileMetier(userId);
            default                     -> demandeService.statsAdminApprob();
        };
    }

    @GetMapping("/stats/monthly")
    public Map<String, Long> statsByMonth() {
        return demandeService.statsByMonth();
    }

    @GetMapping("/stats/status")
    public Map<String, Long> statsByStatus() { return demandeService.statsByStatus(); }

    @GetMapping("/stats/types")
    public Map<String, Long> statsByType() { return demandeService.statsByType(); }

    @GetMapping("/stats/parties")
    public Map<String, Long> statsByPartie() { return demandeService.statsByPartie(); }

    // ── Stats filtrées par userId (PROFIL_METIER) ──────────────────────

    @GetMapping("/stats/monthly/user/{userId}")
    public Map<String, Long> statsByMonthForUser(@PathVariable Long userId) {
        return demandeService.statsByMonthForUser(userId);
    }

    @GetMapping("/stats/status/user/{userId}")
    public Map<String, Long> statsByStatusForUser(@PathVariable Long userId) {
        return demandeService.statsByStatusForUser(userId);
    }

    @GetMapping("/stats/types/user/{userId}")
    public Map<String, Long> statsByTypeForUser(@PathVariable Long userId) {
        return demandeService.statsByTypeForUser(userId);
    }

    @GetMapping("/stats/parties/user/{userId}")
    public Map<String, Long> statsByPartieForUser(@PathVariable Long userId) {
        return demandeService.statsByPartieForUser(userId);
    }

    // ── Stats filtrées par userId (VALIDATEUR_STRUCTURE) ──────────────

    @GetMapping("/stats/monthly/validateur/{userId}")
    public Map<String, Long> statsByMonthForValidateur(@PathVariable Long userId) {
        return demandeService.statsByMonthForValidateur(userId);
    }

    @GetMapping("/stats/status/validateur/{userId}")
    public Map<String, Long> statsByStatusForValidateur(@PathVariable Long userId) {
        return demandeService.statsByStatusForValidateur(userId);
    }

    @GetMapping("/stats/types/validateur/{userId}")
    public Map<String, Long> statsByTypeForValidateur(@PathVariable Long userId) {
        return demandeService.statsByTypeForValidateur(userId);
    }

    @GetMapping("/stats/parties/validateur/{userId}")
    public Map<String, Long> statsByPartieForValidateur(@PathVariable Long userId) {
        return demandeService.statsByPartieForValidateur(userId);
    }

    @GetMapping("/admin-verif")
    public List<DemandeDto> forAdminVerif() { return demandeService.findForAdminVerif(); }

    @GetMapping("/admin-approb")
    public List<DemandeDto> forAdminApprob() { return demandeService.findForAdminApprob(); }

    @GetMapping("/validateur-structure")
    public List<DemandeDto> forValidateur() { return demandeService.findForValidateurStructure(); }

    @GetMapping("/validateur-structure/{userId}/mes-demandes")
    public List<DemandeDto> forValidateurMesDemandes(@PathVariable Long userId) {
        return demandeService.findForValidateurStructureDashboard(userId);
    }

    @GetMapping("/validateur-structure/{userId}/validated")
    public List<DemandeDto> validatedByValidateurStructure(@PathVariable Long userId) {
        return demandeService.findValidatedByValidateurStructure(userId);
    }

    @GetMapping("/validateur-structure/{userId}/created")
    public List<DemandeDto> createdByValidateurStructure(@PathVariable Long userId) {
        return demandeService.findByValidateurStructure(userId);
    }

    @GetMapping("/admin-approb/mes-demandes")
  public List<DemandeDto> forAdminApprobMesDemandes() {
    return demandeService.findForAdminApprobDashboard();
  }

  @GetMapping("/admin-verif/mes-demandes")
  public List<DemandeDto> forAdminVerifMesDemandes() {
    return demandeService.findForAdminVerifDashboard();
  }

    @GetMapping("/user/{userId}")
    public List<DemandeDto> forUser(@PathVariable Long userId) { return demandeService.findByUser(userId); }

    @GetMapping("/verificateur/{userId}")
    public List<DemandeDto> forVerificateur(@PathVariable Long userId) { return demandeService.findByVerificateur(userId); }

    @GetMapping("/{id}/detail")
    public DemandeDetailDto detail(@PathVariable Long id) { return demandeService.getDetail(id); }

    @PostMapping("/migrate-approbateur")
    public ResponseEntity<String> migrateApprobateur() {
        int count = demandeService.migrerAdminApprobateur();
        return ResponseEntity.ok(count + " demandes migrées avec adminApprobateur.");
    }

    @PostMapping
    public ResponseEntity<?> create(@RequestBody CreateDemandeRequest req) {
        try {
            return ResponseEntity.status(HttpStatus.CREATED).body(demandeService.create(req));
        } catch (RuntimeException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
        }
    }

    @PatchMapping("/{id}/valider-verif")
    public ResponseEntity<DemandeDto> validerVerif(@PathVariable Long id,
                                                    @RequestBody(required = false) Map<String, Object> body) {
        Long verificateurId = null;
        if (body != null && body.get("verificateurId") instanceof Number n) {
            verificateurId = n.longValue();
        }
        return ResponseEntity.ok(demandeService.validerParAdminVerif(id, verificateurId));
    }

    @PatchMapping("/{id}/valider-approb")
    public ResponseEntity<DemandeDto> validerApprob(@PathVariable Long id,
                                                     @RequestBody(required = false) Map<String, Object> body) {
        Long approbateurId = null;
        if (body != null && body.get("approbateurId") instanceof Number n) {
            approbateurId = n.longValue();
        }
        return ResponseEntity.ok(demandeService.validerParAdminApprob(id, approbateurId));
    }

    @PatchMapping("/{id}/valider-verificateur")
    public ResponseEntity<DemandeDto> validerVerificateur(@PathVariable Long id) {
        return ResponseEntity.ok(demandeService.validerParVerificateur(id));
    }

    @PatchMapping("/{id}/valider-structure")
    public ResponseEntity<DemandeDto> validerStructure(@PathVariable Long id, @RequestBody Map<String, Long> request) {
        Long validateurId = request.get("validateurId");
        return ResponseEntity.ok(demandeService.validerParValidateur(id, validateurId));
    }

    @PatchMapping("/{id}/rejeter")
    public ResponseEntity<DemandeDto> rejeter(@PathVariable Long id) {
        return ResponseEntity.ok(demandeService.rejeter(id));
    }
}
