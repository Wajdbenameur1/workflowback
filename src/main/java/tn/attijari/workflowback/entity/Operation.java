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
public class Operation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String categorie;

    private String libelle;

    private String cannaux;

    @OneToMany(mappedBy = "operation")
    @JsonIgnore
    private List<Demande> demandes;
}
