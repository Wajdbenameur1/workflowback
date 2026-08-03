package tn.attijari.workflowback.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tn.attijari.workflowback.entity.RendezVous;
import tn.attijari.workflowback.repository.RendezVousRepository;

import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class RendezVousService {

    private final RendezVousRepository rendezVousRepository;

    public RendezVous creerRendezVous(RendezVous rdv) {
        return rendezVousRepository.save(rdv);
    }

    public List<RendezVous> tousLesRendezVous() {
        return rendezVousRepository.findAllByOrderByCreatedAtDesc();
    }

    public List<RendezVous> getRendezVousParClient(Long clientId) {
        return rendezVousRepository.findByClientId(clientId);
    }

    public Optional<RendezVous> getRendezVousParId(Long id) {
        return rendezVousRepository.findById(id);
    }

    @Transactional
    public void annulerRendezVous(Long id) {
        rendezVousRepository.findById(id).ifPresent(rdv -> {
            rdv.setStatus("ANNULE");
            rendezVousRepository.save(rdv);
        });
    }
}
