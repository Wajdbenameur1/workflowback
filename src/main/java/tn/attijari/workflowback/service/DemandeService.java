package tn.attijari.workflowback.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tn.attijari.workflowback.dto.CreateDemandeRequest;
import tn.attijari.workflowback.dto.DemandeDto;
import tn.attijari.workflowback.entity.*;
import tn.attijari.workflowback.entity.Enum.DemandeStatus;
import tn.attijari.workflowback.entity.Enum.TypeDemande;
import tn.attijari.workflowback.repository.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class DemandeService {

    private final DemandeRepository    demandeRepository;
    private final UserRepository       userRepository;
    private final AgenceRepository     agenceRepository;
    private final MarcheRepository     marcheRepository;
    private final OperationRepository  operationRepository;
    private final SpecialiteRepository specialiteRepository;
    private final ProduitRepository    produitRepository;
    private final SegmentRepository    segmentRepository;
    private final TableRepository      tableRepository;
    private final AttributRepository   attributRepository;

    public DemandeDto create(CreateDemandeRequest req) {
        Users user = userRepository.findById(req.userId())
                .orElseThrow(() -> new RuntimeException("Utilisateur introuvable"));

        Demande demande = new Demande();
        demande.setDateDemande(LocalDateTime.now());
        demande.setStatus(DemandeStatus.ATTENTE);
        demande.setType(req.type());
        demande.setUser(user);

        Long resolvedPartieId = req.partieId();

        if (req.type() == TypeDemande.AJOUT) {
            resolvedPartieId = createEntite(req.partie(), req.formData(), req.attributs());
        }

        // Lier la demande à l'entité (nouvelle ou existante)
        lierEntite(demande, req.partie(), resolvedPartieId);

        Demande saved = demandeRepository.save(demande);
        return toDto(saved, req.partie(), resolvedPartieId);
    }

    /** Crée l'entité métier et retourne son id */
    private Long createEntite(String partie, Map<String, String> data, java.util.List<Map<String, String>> attributs) {
        if (data == null) return null;
        return switch (partie.toLowerCase()) {
            case "agence" -> {
                Agence a = new Agence();
                a.setCodeAgence(data.get("codeAgence"));
                a.setNom(data.get("nom"));
                a.setDirection(data.get("direction"));
                a.setGroupe(data.get("groupe"));
                a.setAddress(data.get("address"));
                a.setTelephone(data.get("telephone"));
                yield agenceRepository.save(a).getId();
            }
            case "marche" -> {
                Marche m = new Marche();
                m.setLibelle(data.get("libelle"));
                yield marcheRepository.save(m).getId();
            }
            case "operation" -> {
                Operation o = new Operation();
                o.setCategorie(data.get("categorie"));
                o.setLibelle(data.get("libelle"));
                o.setCannaux(data.get("cannaux"));
                yield operationRepository.save(o).getId();
            }
            case "specialite" -> {
                Specialite s = new Specialite();
                s.setCodeSpecialite(data.get("codeSpecialite"));
                s.setLibelle(data.get("libelle"));
                s.setRequette(data.get("requette"));
                yield specialiteRepository.save(s).getId();
            }
            case "produit" -> {
                Produit p = new Produit();
                p.setLibelle(data.get("libelle"));
                p.setSousCategorie(data.get("sousCategorie"));
                p.setConditionDeVente(data.get("conditionDeVente"));
                p.setCommentaire(data.get("commentaire"));
                yield produitRepository.save(p).getId();
            }
            case "segment" -> {
                Segment seg = new Segment();
                seg.setCode(data.get("code"));
                seg.setLibelle(data.get("libelle"));
                yield segmentRepository.save(seg).getId();
            }
            case "table" -> {
                Table t = new Table();
                // AJOUT : seulement nomNouvelle. MODIFICATION : nomAncien + nomNouvelle
                t.setNomAncien(data.getOrDefault("nomAncien", data.get("nomNouvelle")));
                t.setNomNouvelle(data.get("nomNouvelle"));
                Table savedTable = tableRepository.save(t);
                if (attributs != null) {
                    for (Map<String, String> attr : attributs) {
                        String nomAttr  = attr.get("nom");
                        String typeAttr = attr.get("type");
                        if (nomAttr != null && !nomAttr.isBlank()) {
                            Attribut attribut = new Attribut();
                            attribut.setNom(nomAttr);
                            attribut.setType(typeAttr);
                            attribut.setTable(savedTable);
                            attributRepository.save(attribut);
                        }
                    }
                }
                yield savedTable.getId();
            }
            case "metier" -> null; // pas d'entité à créer
            default -> throw new RuntimeException("Partie inconnue : " + partie);
        };
    }

    private void lierEntite(Demande demande, String partie, Long id) {
        if (id == null) return;
        switch (partie.toLowerCase()) {
            case "agence"     -> demande.setAgence(agenceRepository.findById(id).orElseThrow());
            case "marche"     -> demande.setMarche(marcheRepository.findById(id).orElseThrow());
            case "operation"  -> demande.setOperation(operationRepository.findById(id).orElseThrow());
            case "specialite" -> demande.setSpecialite(specialiteRepository.findById(id).orElseThrow());
            case "produit"    -> demande.setProduit(produitRepository.findById(id).orElseThrow());
            case "table"      -> demande.setTable(tableRepository.findById(id).orElseThrow());
            case "segment", "metier" -> { /* pas de FK directe */ }
        }
    }

    public List<DemandeDto> findByUser(Long userId) {
        return demandeRepository.findAll().stream()
                .filter(d -> d.getUser() != null && d.getUser().getId().equals(userId))
                .map(d -> toDto(d, resolvePartie(d), resolvePartieId(d)))
                .toList();
    }

    public List<DemandeDto> findAll() {
        return demandeRepository.findAll().stream()
                .map(d -> toDto(d, resolvePartie(d), resolvePartieId(d)))
                .toList();
    }

    private String resolvePartie(Demande d) {
        if (d.getAgence()     != null) return "agence";
        if (d.getMarche()     != null) return "marche";
        if (d.getOperation()  != null) return "operation";
        if (d.getSpecialite() != null) return "specialite";
        if (d.getProduit()    != null) return "produit";
        if (d.getTable()      != null) return "table";
        return "metier";
    }

    private Long resolvePartieId(Demande d) {
        if (d.getAgence()     != null) return d.getAgence().getId();
        if (d.getMarche()     != null) return d.getMarche().getId();
        if (d.getOperation()  != null) return d.getOperation().getId();
        if (d.getSpecialite() != null) return d.getSpecialite().getId();
        if (d.getProduit()    != null) return d.getProduit().getId();
        if (d.getTable()      != null) return d.getTable().getId();
        return null;
    }

    private DemandeDto toDto(Demande d, String partie, Long partieId) {
        return new DemandeDto(
                d.getId(), d.getType(), d.getStatus(),
                d.getDateDemande(), partie, partieId,
                d.getUser() != null ? d.getUser().getId() : null
        );
    }
}
