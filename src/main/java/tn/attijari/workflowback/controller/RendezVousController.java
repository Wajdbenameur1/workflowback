package tn.attijari.workflowback.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tn.attijari.workflowback.entity.RendezVous;
import tn.attijari.workflowback.service.RendezVousService;

import java.util.List;

@RestController
@RequestMapping("/api/rendez-vous")
@CrossOrigin(origins = "*")
@RequiredArgsConstructor
public class RendezVousController {

    private final RendezVousService rendezVousService;

    @PostMapping
    public ResponseEntity<RendezVous> creerRendezVous(@RequestBody RendezVous rdv) {
        return ResponseEntity.ok(rendezVousService.creerRendezVous(rdv));
    }

    @GetMapping
    public ResponseEntity<List<RendezVous>> tousLesRendezVous() {
        return ResponseEntity.ok(rendezVousService.tousLesRendezVous());
    }

    @GetMapping("/client/{clientId}")
    public ResponseEntity<List<RendezVous>> getParClient(@PathVariable Long clientId) {
        return ResponseEntity.ok(rendezVousService.getRendezVousParClient(clientId));
    }

    @PutMapping("/{id}/annuler")
    public ResponseEntity<Void> annulerRendezVous(@PathVariable Long id) {
        rendezVousService.annulerRendezVous(id);
        return ResponseEntity.ok().build();
    }
}
