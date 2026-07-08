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
    private final SousSegmentRepository sousSegmentRepository;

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
            resolvedPartieId = createEntite(req.partie(), req.formData(), req.attributs(),
                    req.sousSegments(), req.segmentIds(), req.nouveauxSegments());
        }

        // Lier la demande à l'entité (nouvelle ou existante)
        lierEntite(demande, req.partie(), resolvedPartieId);

        Demande saved = demandeRepository.save(demande);

        // Pour MODIFICATION table : faire glisser nomNouvelle → nomAncien, nouveau nom → nomNouvelle
        if (req.type() == TypeDemande.MODIFICATION && "table".equals(req.partie()) && req.formData() != null) {
            tableRepository.findById(resolvedPartieId).ifPresent(t -> {
                String nouveauNom = req.formData().get("nomNouvelle");
                if (nouveauNom != null && !nouveauNom.isBlank()) {
                    t.setNomAncien(t.getNomNouvelle() != null ? t.getNomNouvelle() : t.getNomAncien());
                    t.setNomNouvelle(nouveauNom);
                    tableRepository.save(t);
                }
            });
        }

        return toDto(saved, req.partie(), resolvedPartieId);
    }

    /** Crée l'entité métier et retourne son id */
    private Long createEntite(String partie, Map<String, String> data,
                               java.util.List<Map<String, String>> attributs,
                               java.util.List<Map<String, String>> sousSegments,
                               java.util.List<Long> segmentIds,
                               java.util.List<Map<String, String>> nouveauxSegments) {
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
                Marche savedMarche = marcheRepository.save(m);

                // 1. Lier les segments existants sélectionnés
                if (segmentIds != null) {
                    for (Long segId : segmentIds) {
                        segmentRepository.findById(segId).ifPresent(seg -> {
                            seg.setMarche(savedMarche);
                            segmentRepository.save(seg);
                        });
                    }
                }

                // 2. Créer et lier les nouveaux segments (avec sous-segment optionnel)
                if (nouveauxSegments != null) {
                    for (Map<String, String> ns : nouveauxSegments) {
                        String codeS = ns.get("code");
                        if (codeS == null || codeS.isBlank()) continue;

                        Segment seg = new Segment();
                        seg.setCode(codeS);
                        seg.setLibelle(ns.get("libelle"));
                        seg.setMarche(savedMarche);
                        Segment savedSeg = segmentRepository.save(seg);

                        // Sous-segment optionnel
                        String codeSs = ns.get("sousCode");
                        if (codeSs != null && !codeSs.isBlank()) {
                            SousSegment ss = new SousSegment();
                            ss.setCode(codeSs);
                            ss.setLibelle(ns.get("sousLibelle"));
                            ss.setSegment(savedSeg);
                            sousSegmentRepository.save(ss);
                        }
                    }
                }

                yield savedMarche.getId();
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
                Segment savedSeg = segmentRepository.save(seg);
                // Créer le sous-segment lié si fourni
                if (sousSegments != null) {
                    for (Map<String, String> ss : sousSegments) {
                        String codeSs    = ss.get("code");
                        String libelleSs = ss.get("libelle");
                        if (codeSs != null && !codeSs.isBlank()) {
                            SousSegment sousSegment = new SousSegment();
                            sousSegment.setCode(codeSs);
                            sousSegment.setLibelle(libelleSs);
                            sousSegment.setSegment(savedSeg);
                            sousSegmentRepository.save(sousSegment);
                        }
                    }
                }
                yield savedSeg.getId();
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

    /** Retourne les demandes des profils métier liés au verificateur */
    public List<DemandeDto> findByVerificateur(Long verificateurId) {
        Users verificateur = userRepository.findById(verificateurId)
                .orElseThrow(() -> new RuntimeException("Vérificateur introuvable"));

        List<Long> pmIds = verificateur.getProfilsMetier().stream()
                .map(Users::getId).toList();

        return demandeRepository.findAll().stream()
                .filter(d -> d.getUser() != null && pmIds.contains(d.getUser().getId()))
                .map(d -> toDto(d, resolvePartie(d), resolvePartieId(d)))
                .toList();
    }

    public DemandeDto validerParVerificateur(Long demandeId) {
        Demande d = demandeRepository.findById(demandeId)
                .orElseThrow(() -> new RuntimeException("Demande introuvable"));
        d.setStatus(DemandeStatus.VALIDE_VERIFICATEUR);
        return toDto(demandeRepository.save(d), resolvePartie(d), resolvePartieId(d));
    }

    public DemandeDto rejeter(Long demandeId) {
        Demande d = demandeRepository.findById(demandeId)
                .orElseThrow(() -> new RuntimeException("Demande introuvable"));
        d.setStatus(DemandeStatus.REJETE);
        return toDto(demandeRepository.save(d), resolvePartie(d), resolvePartieId(d));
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
