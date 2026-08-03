package tn.attijari.workflowback.entity;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.*;

import java.util.List;
@Entity(name = "TableRef")
@jakarta.persistence.Table(name = "table_referentielle")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Table {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        private Long id;

        private String nomAncien;

        private String nomNouvelle;

        @OneToMany(mappedBy = "table")
        @JsonIgnore
        private List<Demande> demandes;

        @OneToMany(mappedBy = "table", fetch = FetchType.EAGER)
        private List<Attribut> attributs;
}

