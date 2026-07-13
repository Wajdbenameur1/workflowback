package tn.attijari.workflowback.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import tn.attijari.workflowback.entity.Notification;

import java.time.LocalDateTime;
import java.util.List;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

    // Toutes les notifications d'un utilisateur, plus récentes en premier
    List<Notification> findByUserIdOrderByCreatedAtDesc(Long userId);

    // Nombre de non lues
    long countByUserIdAndReadFalse(Long userId);

    // Suppression des expirées (appelé par le scheduler)
    @Modifying
    @Transactional
    @Query("DELETE FROM Notification n WHERE n.expiresAt < :now")
    void deleteExpired(LocalDateTime now);
}
