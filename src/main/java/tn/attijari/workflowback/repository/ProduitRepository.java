package tn.attijari.workflowback.repository;

import tn.attijari.workflowback.entity.Produit;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProduitRepository extends JpaRepository<Produit, Long> {
}
