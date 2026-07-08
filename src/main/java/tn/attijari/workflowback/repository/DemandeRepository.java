package tn.attijari.workflowback.repository;

import tn.attijari.workflowback.entity.Demande;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface DemandeRepository extends JpaRepository<Demande, Long> {

    /** Charge toutes les relations en une seule requête pour éviter LazyInitializationException */
    @Query("""
        SELECT DISTINCT d FROM Demande d
        LEFT JOIN FETCH d.user
        LEFT JOIN FETCH d.agence
        LEFT JOIN FETCH d.marche
        LEFT JOIN FETCH d.operation
        LEFT JOIN FETCH d.specialite
        LEFT JOIN FETCH d.produit
        LEFT JOIN FETCH d.table
        """)
    List<Demande> findAllWithRelations();

    @Query("""
        SELECT DISTINCT d FROM Demande d
        LEFT JOIN FETCH d.user
        LEFT JOIN FETCH d.agence
        LEFT JOIN FETCH d.marche
        LEFT JOIN FETCH d.operation
        LEFT JOIN FETCH d.specialite
        LEFT JOIN FETCH d.produit
        LEFT JOIN FETCH d.table
        WHERE d.id = :id
        """)
    Optional<Demande> findByIdWithRelations(Long id);
}
