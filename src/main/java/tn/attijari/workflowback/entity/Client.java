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
    Etat etat;
    Date dateNaissance;
    String Genre;
    String Nationalite;
    int cin;
    String profession;
    Boolean statutArrijariUp;
    Boolean EntreEnRelation;
    String segmentNMR;
    float CSP;
    @ManyToOne
    private Marche marche;
    @ManyToOne
    private SousSegment sousSegment;


}
