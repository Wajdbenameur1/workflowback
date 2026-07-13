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

@RestController
@RequestMapping("/api/demandes")
@RequiredArgsConstructor
public class DemandeController {

    private final DemandeService demandeService;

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

    @GetMapping("/admin-approb/mes-demandes")
    public List<DemandeDto> forAdminApprobMesDemandes() {
        return demandeService.findForAdminApprobDashboard();
    }

    @GetMapping("/user/{userId}")
    public List<DemandeDto> forUser(@PathVariable Long userId) { return demandeService.findByUser(userId); }

    @GetMapping("/verificateur/{userId}")
    public List<DemandeDto> forVerificateur(@PathVariable Long userId) { return demandeService.findByVerificateur(userId); }

    @GetMapping("/{id}/detail")
    public DemandeDetailDto detail(@PathVariable Long id) { return demandeService.getDetail(id); }

    @PostMapping
    public ResponseEntity<DemandeDto> create(@RequestBody CreateDemandeRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(demandeService.create(req));
    }

    @PatchMapping("/{id}/valider-verif")
    public ResponseEntity<DemandeDto> validerVerif(@PathVariable Long id) {
        return ResponseEntity.ok(demandeService.validerParAdminVerif(id));
    }

    @PatchMapping("/{id}/valider-approb")
    public ResponseEntity<DemandeDto> validerApprob(@PathVariable Long id) {
        return ResponseEntity.ok(demandeService.validerParAdminApprob(id));
    }

    @PatchMapping("/{id}/valider-verificateur")
    public ResponseEntity<DemandeDto> validerVerificateur(@PathVariable Long id) {
        return ResponseEntity.ok(demandeService.validerParVerificateur(id));
    }

    @PatchMapping("/{id}/valider-structure")
    public ResponseEntity<DemandeDto> validerStructure(@PathVariable Long id) {
        return ResponseEntity.ok(demandeService.validerParValidateur(id));
    }

    @PatchMapping("/{id}/rejeter")
    public ResponseEntity<DemandeDto> rejeter(@PathVariable Long id) {
        return ResponseEntity.ok(demandeService.rejeter(id));
    }
}
