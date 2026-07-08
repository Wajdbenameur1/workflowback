package tn.attijari.workflowback.repository;

import tn.attijari.workflowback.entity.Attribut;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface AttributRepository extends JpaRepository<Attribut, Long> {

    @Query("SELECT DISTINCT a.type FROM Attribut a WHERE a.type IS NOT NULL ORDER BY a.type")
    List<String> findDistinctTypes();
}
