package tn.attijari.workflowback.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tn.attijari.workflowback.entity.Client;
import tn.attijari.workflowback.service.ClientService;

import java.util.List;

@RestController
@RequestMapping("/api/clients")
@CrossOrigin(origins = "*")
@RequiredArgsConstructor
public class ClientController {

    private final ClientService clientService;

    @GetMapping
    public ResponseEntity<List<Client>> tousLesClients() {
        return ResponseEntity.ok(clientService.tousLesClients());
    }

    @GetMapping("/anomalies")
    public ResponseEntity<Object> analyserClientsBaseDeDonnees(
            @RequestParam(defaultValue = "0.05") float contamination) {
        return ResponseEntity.ok(clientService.analyserClientsBaseDeDonnees(contamination));
    }

    @PostMapping("/seed")
    public ResponseEntity<List<Client>> initialiserDonnees() {
        return ResponseEntity.ok(clientService.initialiserDonneesDemoBDD());
    }
}
