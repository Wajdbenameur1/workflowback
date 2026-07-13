package tn.attijari.workflowback.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tn.attijari.workflowback.dto.CreateNotificationRequest;
import tn.attijari.workflowback.dto.NotificationDto;
import tn.attijari.workflowback.entity.Notification;
import tn.attijari.workflowback.entity.Users;
import tn.attijari.workflowback.repository.NotificationRepository;
import tn.attijari.workflowback.repository.UserRepository;

import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationService {

    private final NotificationRepository notificationRepository;
    private final UserRepository         userRepository;

    // ── Usage interne (appelé par DemandeService) ────────────────────
    public void createInternal(Long userId, String title, String message, String link) {
        userRepository.findById(userId).ifPresent(user -> {
            Notification notif = Notification.builder()
                    .title(title).message(message).link(link).user(user)
                    .build();
            notificationRepository.save(notif);
        });
    }

    // ── Créer via API ────────────────────────────────────────────────
    public NotificationDto create(CreateNotificationRequest req) {
        Users user = userRepository.findById(req.userId())
                .orElseThrow(() -> new RuntimeException("Utilisateur introuvable : " + req.userId()));
        Notification notif = Notification.builder()
                .title(req.title()).message(req.message()).link(req.link()).user(user)
                .build();
        return toDto(notificationRepository.save(notif));
    }

    // ── Lecture ──────────────────────────────────────────────────────
    public List<NotificationDto> getByUser(Long userId) {
        return notificationRepository.findByUserIdOrderByCreatedAtDesc(userId)
                .stream().map(this::toDto).toList();
    }

    public long countUnread(Long userId) {
        return notificationRepository.countByUserIdAndReadFalse(userId);
    }

    // ── Marquer lue ──────────────────────────────────────────────────
    @Transactional
    public void markRead(Long notifId) {
        notificationRepository.findById(notifId).ifPresent(n -> {
            n.setRead(true);
            notificationRepository.save(n);
        });
    }

    @Transactional
    public void markAllRead(Long userId) {
        notificationRepository.findByUserIdOrderByCreatedAtDesc(userId).forEach(n -> {
            n.setRead(true);
            notificationRepository.save(n);
        });
    }

    // ── Supprimer ────────────────────────────────────────────────────
    public void delete(Long notifId) {
        notificationRepository.deleteById(notifId);
    }

    // ── Scheduler : suppression auto après 2 mois ────────────────────
    @Scheduled(cron = "0 0 0 * * *")
    @Transactional
    public void deleteExpiredNotifications() {
        notificationRepository.deleteExpired(LocalDateTime.now());
        log.info("Notifications expirées supprimées — {}", LocalDateTime.now());
    }

    // ── Mapper ───────────────────────────────────────────────────────
    private NotificationDto toDto(Notification n) {
        return new NotificationDto(
                n.getId(), n.getTitle(), n.getMessage(),
                n.getLink(), n.isRead(), n.getCreatedAt(), n.getExpiresAt()
        );
    }
}
