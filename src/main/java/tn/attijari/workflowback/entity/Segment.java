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
public class Segment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String code;

    private String libelle;

    @ManyToOne(fetch = FetchType.LAZY)
    @JsonIgnore
    private Marche marche;

    @OneToOne(mappedBy = "segment", cascade = CascadeType.ALL)
    private SousSegment sousSegment;
}
