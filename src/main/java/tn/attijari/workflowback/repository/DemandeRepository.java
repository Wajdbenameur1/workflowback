package tn.attijari.workflowback.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import tn.attijari.workflowback.entity.Demande;
import tn.attijari.workflowback.entity.Enum.DemandeStatus;

import java.util.List;
import java.util.Optional;

public interface DemandeRepository extends JpaRepository<Demande, Long> {

    @Query("SELECT d FROM Demande d LEFT JOIN FETCH d.user LEFT JOIN FETCH d.agence LEFT JOIN FETCH d.produit LEFT JOIN FETCH d.operation LEFT JOIN FETCH d.specialite LEFT JOIN FETCH d.table LEFT JOIN FETCH d.marche LEFT JOIN FETCH d.segment LEFT JOIN FETCH d.segment.sousSegment WHERE d.status = :status")
    List<Demande> findByStatus(@Param("status") DemandeStatus status);

    @Query("SELECT d FROM Demande d LEFT JOIN FETCH d.user LEFT JOIN FETCH d.agence LEFT JOIN FETCH d.produit LEFT JOIN FETCH d.operation LEFT JOIN FETCH d.specialite LEFT JOIN FETCH d.table LEFT JOIN FETCH d.marche LEFT JOIN FETCH d.segment LEFT JOIN FETCH d.segment.sousSegment WHERE d.user.id = :userId")
    List<Demande> findByUserId(@Param("userId") Long userId);

    @Query("SELECT d FROM Demande d LEFT JOIN FETCH d.user LEFT JOIN FETCH d.agence LEFT JOIN FETCH d.produit LEFT JOIN FETCH d.operation LEFT JOIN FETCH d.specialite LEFT JOIN FETCH d.table LEFT JOIN FETCH d.marche LEFT JOIN FETCH d.segment LEFT JOIN FETCH d.segment.sousSegment WHERE d.status IN :statuses")
    List<Demande> findByStatusIn(@Param("statuses") List<DemandeStatus> statuses);

    @Query("SELECT d FROM Demande d "
        + "LEFT JOIN FETCH d.user "
        + "LEFT JOIN FETCH d.specialite "
        + "LEFT JOIN FETCH d.produit "
        + "LEFT JOIN FETCH d.operation "
        + "LEFT JOIN FETCH d.table "
        + "LEFT JOIN FETCH d.agence "
        + "LEFT JOIN FETCH d.marche "
        + "LEFT JOIN FETCH d.segment "
        + "LEFT JOIN FETCH d.segment.sousSegment "
        + "WHERE d.id = :id")
    Optional<Demande> findByIdWithUser(@Param("id") Long id);

    @Query("SELECT DISTINCT d FROM Demande d "
        + "LEFT JOIN FETCH d.user "
        + "LEFT JOIN FETCH d.specialite "
        + "LEFT JOIN FETCH d.produit "
        + "LEFT JOIN FETCH d.operation "
        + "LEFT JOIN FETCH d.table "
        + "LEFT JOIN FETCH d.agence "
        + "LEFT JOIN FETCH d.marche "
        + "LEFT JOIN FETCH d.segment "
        + "LEFT JOIN FETCH d.segment.sousSegment "
        + "LEFT JOIN FETCH d.validateurStructure "
        + "LEFT JOIN FETCH d.adminVerificateur "
        + "LEFT JOIN FETCH d.adminApprobateur")
    List<Demande> findAllWithAssociations();
}
