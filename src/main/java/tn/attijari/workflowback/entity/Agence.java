package tn.attijari.workflowback.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.*;
import tn.attijari.workflowback.entity.Enum.AgenceStatus;

import java.time.LocalDateTime;
import java.util.List;

@Entity
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Agence {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String codeAgence;

    private String nom;

    private String direction;

    private String groupe;

    private String address;

    private int villeCP;

    private String telephone;

    private LocalDateTime dateOuverture;

    private LocalDateTime dateFermeture;

    @Enumerated(EnumType.STRING)
    private AgenceStatus status;

    @OneToMany(mappedBy = "agence")
    @JsonIgnore
    private List<Demande> demandes;

    @OneToMany(mappedBy = "agence")
    @JsonIgnore
    private List<Gestionnaire> gestionnaires;
}