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

    @PostMapping
    public ResponseEntity<DemandeDto> create(@RequestBody CreateDemandeRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(demandeService.create(req));
    }

    @GetMapping
    public List<DemandeDto> findAll() {
        return demandeService.findAll();
    }

    @GetMapping("/{id}")
    public DemandeDetailDto getDetail(@PathVariable Long id) {
        return demandeService.getDetail(id);
    }

    @GetMapping("/user/{userId}")
    public List<DemandeDto> findByUser(@PathVariable Long userId) {
        return demandeService.findByUser(userId);
    }

    /** Demandes visibles par un VALIDATEUR_STRUCTURE (ses profils métier liés) */
    @GetMapping("/verificateur/{verificateurId}")
    public List<DemandeDto> findByVerificateur(@PathVariable Long verificateurId) {
        return demandeService.findByVerificateur(verificateurId);
    }

    /** Demandes à traiter par l'ADMIN_VERIFICATEUR (statut = VALIDE_VERIFICATEUR) */
    @GetMapping("/admin-verif")
    public List<DemandeDto> findForAdminVerif() {
        return demandeService.findForAdminVerif();
    }

    /** Demandes à traiter par l'ADMIN_APPROBATEUR (statut = VALIDE_ADMIN_VERIFICATEUR) */
    @GetMapping("/admin-approb")
    public List<DemandeDto> findForAdminApprob() {
        return demandeService.findForAdminApprob();
    }

    /** Valider une demande par le VALIDATEUR_STRUCTURE */
    @PutMapping("/{id}/valider-verificateur")
    public DemandeDto validerParVerificateur(@PathVariable Long id) {
        return demandeService.validerParVerificateur(id);
    }

    /** Valider une demande par l'ADMIN_VERIFICATEUR */
    @PutMapping("/{id}/valider-admin-verif")
    public DemandeDto validerParAdminVerif(@PathVariable Long id) {
        return demandeService.validerParAdminVerif(id);
    }

    /** Valider une demande par l'ADMIN_APPROBATEUR (approbation finale → VALIDE) */
    @PutMapping("/{id}/valider-admin-approb")
    public DemandeDto validerParAdminApprob(@PathVariable Long id) {
        return demandeService.validerParAdminApprob(id);
    }

    /** Rejeter une demande */
    @PutMapping("/{id}/rejeter")
    public DemandeDto rejeter(@PathVariable Long id) {
        return demandeService.rejeter(id);
    }
}
