package tn.attijari.workflowback.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import tn.attijari.workflowback.entity.RendezVous;

import java.util.List;

@Repository
public interface RendezVousRepository extends JpaRepository<RendezVous, Long> {
    List<RendezVous> findByClientId(Long clientId);
    List<RendezVous> findByCreatedByOrderByCreatedAtDesc(String createdBy);
    List<RendezVous> findAllByOrderByCreatedAtDesc();
}
