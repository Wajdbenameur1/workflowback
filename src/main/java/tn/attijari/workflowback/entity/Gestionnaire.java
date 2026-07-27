package tn.attijari.workflowback.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.*;

@Entity
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Gestionnaire {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String codeGestionnaire;
    private String nomGestionnaire;
    private String mission;

    @ManyToOne(fetch = FetchType.LAZY)
    @JsonIgnore
    private Agence agence;
}