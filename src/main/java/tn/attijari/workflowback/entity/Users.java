package tn.attijari.workflowback.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.*;
import tn.attijari.workflowback.entity.Enum.RoleType;

import java.util.ArrayList;
import java.util.List;

@Entity
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Users {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String nom;
    private String prenom;
    private String post;
    private String email;
    private String password;
    private String username;

    @Enumerated(EnumType.STRING)
    private RoleType role;

    @OneToMany(mappedBy = "user")
    @JsonIgnore
    private List<Demande> demandes;

    /**
     * Pour VALIDATEUR_STRUCTURE : liste des PROFIL_METIER qu'il supervise.
     * La table de jointure s'appelle "verificateur_profilmetier".
     */
    @ManyToMany
    @JoinTable(
        name = "verificateur_profilmetier",
        joinColumns = @JoinColumn(name = "verificateur_id"),
        inverseJoinColumns = @JoinColumn(name = "profilmetier_id")
    )
    @JsonIgnore
    @Builder.Default
    private List<Users> profilsMetier = new ArrayList<>();

    /**
     * Pour PROFIL_METIER : liste des VALIDATEUR_STRUCTURE qui le supervisent (côté inverse).
     */
    @ManyToMany(mappedBy = "profilsMetier")
    @JsonIgnore
    @Builder.Default
    private List<Users> verificateurs = new ArrayList<>();
}
