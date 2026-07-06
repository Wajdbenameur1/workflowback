package tn.attijari.workflowback.repository;

import tn.attijari.workflowback.entity.Table;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TableRepository extends JpaRepository<Table, Long> {
}
