package tn.attijari.workflowback.entity;

import jakarta.persistence.*;
import lombok.*;
import tn.attijari.workflowback.entity.Enum.Etat;

import java.util.Date;
@Entity

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder

public class Client {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    String nom;
    String prenom;
    String adresse;
    String telephone;
    String email;
    @Enumerated(EnumType.STRING)
    Etat etat;
    Date dateNaissance;
    String genre;
    String nationalite;
    int cin;
    String profession;
    Boolean statutArrijariUp;
    Boolean entreEnRelation;
    String segmentNMR;
    float csp;
    @ManyToOne
    private Marche marche;
    @ManyToOne
    private SousSegment sousSegment;


}
