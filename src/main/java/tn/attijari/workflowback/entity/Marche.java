package tn.attijari.workflowback.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.*;

import java.util.List;

@Entity

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Marche {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String libelle;

    @OneToMany(mappedBy = "marche")
    @JsonIgnore
    private List<Demande> demandes;

    @OneToMany(mappedBy = "marche")
    @JsonIgnore
    private List<Segment> segments;
    @OneToMany
    @JsonIgnore
    private List<Client> clients;

}

