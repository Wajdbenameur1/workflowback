package tn.attijari.workflowback.repository;

import tn.attijari.workflowback.entity.Operation;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OperationRepository extends JpaRepository<Operation, Long> {
}
