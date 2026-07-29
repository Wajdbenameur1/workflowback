package tn.attijari.workflowback.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RendezVous {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long clientId;
    private String clientNom;
    private String clientPrenom;
    private String clientEmail;
    private String clientPhone;

    private String dateRendezVous;
    private String heureRendezVous;
    private String motif;
    private String typeRendezVous; // e.g. "EN_AGENCE", "TELEPHONIQUE", "VISIO"
    
    @Column(length = 1000)
    private String notes;

    private String status; // e.g. "PROGRAMME", "TERMINE", "ANNULE"

    private String createdBy;
    private LocalDateTime createdAt;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
        if (status == null) {
            status = "PROGRAMME";
        }
    }
}
