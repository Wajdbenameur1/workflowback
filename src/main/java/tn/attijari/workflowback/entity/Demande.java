package tn.attijari.workflowback.entity;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.SuperBuilder;
import tn.attijari.workflowback.entity.Enum.DemandeStatus;
import tn.attijari.workflowback.entity.Enum.TypeDemande;

import java.time.LocalDateTime;

@Entity
@Inheritance(strategy = InheritanceType.JOINED)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class Demande {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private LocalDateTime dateDemande;

    private LocalDateTime dateApprobation;

    @Enumerated(EnumType.STRING)
    private DemandeStatus status;

    @Enumerated(EnumType.STRING)
    private TypeDemande type;

    @ManyToOne(fetch = FetchType.LAZY)
    @JsonIgnore
    private Specialite specialite;

    @ManyToOne(fetch = FetchType.LAZY)
    @JsonIgnore
    private Produit produit;

    @ManyToOne(fetch = FetchType.LAZY)
    @JsonIgnore
    private Operation operation;

    @ManyToOne(fetch = FetchType.LAZY)
    @JsonIgnore
    private Table table;

    @ManyToOne(fetch = FetchType.LAZY)
    @JsonIgnore
    private Users user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JsonIgnore
    private Users validateurStructure;

    @ManyToOne(fetch = FetchType.LAZY)
    @JsonIgnore
    private Users adminVerificateur;

    @ManyToOne(fetch = FetchType.LAZY)
    @JsonIgnore
    private Users adminApprobateur;

    @ManyToOne(fetch = FetchType.LAZY)
    @JsonIgnore
    private Agence agence;
    @ManyToOne(fetch = FetchType.LAZY)
    @JsonIgnore
    private Marche marche;
    @ManyToOne(fetch = FetchType.LAZY)
    @JsonIgnore
    private Segment segment;
}

