package tn.attijari.workflowback.repository;

import tn.attijari.workflowback.entity.Demande;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DemandeRepository extends JpaRepository<Demande, Long> {
}
