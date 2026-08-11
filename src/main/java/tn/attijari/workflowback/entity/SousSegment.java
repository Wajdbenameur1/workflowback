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
public class SousSegment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String code;

    private String libelle;

    @OneToOne(fetch = FetchType.LAZY)
    @JsonIgnore
    private Segment segment;

    @OneToMany
    @JsonIgnore
    private List<Client> clients;
}