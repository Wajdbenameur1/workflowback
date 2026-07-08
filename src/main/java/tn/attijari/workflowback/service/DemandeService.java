package tn.attijari.workflowback.service;

import lombok.RequiredArgsConstructor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tn.attijari.workflowback.dto.CreateDemandeRequest;
import tn.attijari.workflowback.dto.DemandeDetailDto;
import tn.attijari.workflowback.dto.DemandeDto;
import tn.attijari.workflowback.dto.DemandeNotification;
import tn.attijari.workflowback.entity.*;
import tn.attijari.workflowback.entity.Enum.DemandeStatus;
import tn.attijari.workflowback.entity.Enum.TypeDemande;
import tn.attijari.workflowback.repository.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Transactional
public class DemandeService {

    private final DemandeRepository     demandeRepository;
    private final UserRepository        userRepository;
    private final AgenceRepository      agenceRepository;
    private final MarcheRepository      marcheRepository;
    private final OperationRepository   operationRepository;
    private final SpecialiteRepository  specialiteRepository;
    private final ProduitRepository     produitRepository;
    private final SegmentRepository     segmentRepository;
    private final TableRepository       tableRepository;
    private final AttributRepository    attributRepository;
    private final SousSegmentRepository sousSegmentRepository;
    private final SimpMessagingTemplate messagingTemplate;

    // ── Création ────────────────────────────────────────────────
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

        lierEntite(demande, req.partie(), resolvedPartieId);
        Demande saved = demandeRepository.save(demande);

        // MODIFICATION table : faire glisser les noms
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

        notify(saved);
        return toDto(saved, req.partie(), resolvedPartieId);
    }

    // ── Lecture ──────────────────────────────────────────────────
    public List<DemandeDto> findByUser(Long userId) {
        return demandeRepository.findAllWithRelations().stream()
                .filter(d -> d.getUser() != null && d.getUser().getId().equals(userId))
                .map(d -> toDto(d, resolvePartie(d), resolvePartieId(d)))
                .toList();
    }

    public List<DemandeDto> findByVerificateur(Long verificateurId) {
        Users verificateur = userRepository.findById(verificateurId)
                .orElseThrow(() -> new RuntimeException("Vérificateur introuvable"));

        List<Long> pmIds = verificateur.getProfilsMetier().stream()
                .map(Users::getId).toList();

        return demandeRepository.findAllWithRelations().stream()
                .filter(d -> d.getUser() != null && pmIds.contains(d.getUser().getId()))
                .map(d -> toDto(d, resolvePartie(d), resolvePartieId(d)))
                .toList();
    }

    /** Retourne les demandes avec statut VALIDE_VERIFICATEUR pour l'admin vérificateur */
    public List<DemandeDto> findForAdminVerif() {
        return demandeRepository.findAllWithRelations().stream()
                .filter(d -> d.getStatus() == DemandeStatus.VALIDE_VERIFICATEUR)
                .map(d -> toDto(d, resolvePartie(d), resolvePartieId(d)))
                .toList();
    }

    /** Retourne les demandes avec statut VALIDE_ADMIN_VERIFICATEUR pour l'admin approbateur */
    public List<DemandeDto> findForAdminApprob() {
        return demandeRepository.findAllWithRelations().stream()
                .filter(d -> d.getStatus() == DemandeStatus.VALIDE_ADMIN_VERIFICATEUR)
                .map(d -> toDto(d, resolvePartie(d), resolvePartieId(d)))
                .toList();
    }

    public List<DemandeDto> findAll() {
        return demandeRepository.findAllWithRelations().stream()
                .map(d -> toDto(d, resolvePartie(d), resolvePartieId(d)))
                .toList();
    }

    public DemandeDetailDto getDetail(Long demandeId) {
        Demande d = demandeRepository.findByIdWithRelations(demandeId)
                .orElseThrow(() -> new RuntimeException("Demande introuvable"));
        String nomPrenom = d.getUser() != null
                ? d.getUser().getPrenom() + " " + d.getUser().getNom() : "";
        return new DemandeDetailDto(
                d.getId(), d.getType(), d.getStatus(), d.getDateDemande(),
                resolvePartie(d), resolvePartieId(d),
                d.getUser() != null ? d.getUser().getId() : null,
                nomPrenom, buildEntiteData(d)
        );
    }

    // ── Validation / Rejet ───────────────────────────────────────
    public DemandeDto validerParVerificateur(Long demandeId) {
        Demande d = demandeRepository.findByIdWithRelations(demandeId)
                .orElseThrow(() -> new RuntimeException("Demande introuvable"));
        d.setStatus(DemandeStatus.VALIDE_VERIFICATEUR);
        demandeRepository.save(d);
        notify(d);
        return toDto(d, resolvePartie(d), resolvePartieId(d));
    }

    public DemandeDto validerParAdminVerif(Long demandeId) {
        Demande d = demandeRepository.findByIdWithRelations(demandeId)
                .orElseThrow(() -> new RuntimeException("Demande introuvable"));
        d.setStatus(DemandeStatus.VALIDE_ADMIN_VERIFICATEUR);
        demandeRepository.save(d);
        notify(d);
        return toDto(d, resolvePartie(d), resolvePartieId(d));
    }

    public DemandeDto validerParAdminApprob(Long demandeId) {
        Demande d = demandeRepository.findByIdWithRelations(demandeId)
                .orElseThrow(() -> new RuntimeException("Demande introuvable"));
        d.setStatus(DemandeStatus.VALIDE);
        d.setDateApprobation(LocalDateTime.now());
        demandeRepository.save(d);
        notify(d);
        return toDto(d, resolvePartie(d), resolvePartieId(d));
    }

    public DemandeDto rejeter(Long demandeId) {
        Demande d = demandeRepository.findByIdWithRelations(demandeId)
                .orElseThrow(() -> new RuntimeException("Demande introuvable"));
        d.setStatus(DemandeStatus.REJETE);
        demandeRepository.save(d);
        notify(d);
        return toDto(d, resolvePartie(d), resolvePartieId(d));
    }

    // ── Helpers ──────────────────────────────────────────────────
    private Long createEntite(String partie, Map<String, String> data,
                               List<Map<String, String>> attributs,
                               List<Map<String, String>> sousSegments,
                               List<Long> segmentIds,
                               List<Map<String, String>> nouveauxSegments) {
        if (data == null) return null;
        return switch (partie.toLowerCase()) {
            case "agence" -> {
                Agence a = new Agence();
                a.setCodeAgence(data.get("codeAgence")); a.setNom(data.get("nom"));
                a.setDirection(data.get("direction"));   a.setGroupe(data.get("groupe"));
                a.setAddress(data.get("address"));       a.setTelephone(data.get("telephone"));
                yield agenceRepository.save(a).getId();
            }
            case "marche" -> {
                Marche m = new Marche();
                m.setLibelle(data.get("libelle"));
                Marche saved = marcheRepository.save(m);
                if (segmentIds != null) {
                    for (Long sid : segmentIds) segmentRepository.findById(sid).ifPresent(s -> { s.setMarche(saved); segmentRepository.save(s); });
                }
                if (nouveauxSegments != null) {
                    for (Map<String, String> ns : nouveauxSegments) {
                        if (ns.get("code") == null || ns.get("code").isBlank()) continue;
                        Segment seg = new Segment(); seg.setCode(ns.get("code")); seg.setLibelle(ns.get("libelle")); seg.setMarche(saved);
                        Segment savedSeg = segmentRepository.save(seg);
                        if (ns.get("sousCode") != null && !ns.get("sousCode").isBlank()) {
                            SousSegment ss = new SousSegment(); ss.setCode(ns.get("sousCode")); ss.setLibelle(ns.get("sousLibelle")); ss.setSegment(savedSeg);
                            sousSegmentRepository.save(ss);
                        }
                    }
                }
                yield saved.getId();
            }
            case "operation" -> {
                Operation o = new Operation();
                o.setCategorie(data.get("categorie")); o.setLibelle(data.get("libelle")); o.setCannaux(data.get("cannaux"));
                yield operationRepository.save(o).getId();
            }
            case "specialite" -> {
                Specialite s = new Specialite();
                s.setCodeSpecialite(data.get("codeSpecialite")); s.setLibelle(data.get("libelle")); s.setRequette(data.get("requette"));
                yield specialiteRepository.save(s).getId();
            }
            case "produit" -> {
                Produit p = new Produit();
                p.setLibelle(data.get("libelle")); p.setSousCategorie(data.get("sousCategorie"));
                p.setConditionDeVente(data.get("conditionDeVente")); p.setCommentaire(data.get("commentaire"));
                yield produitRepository.save(p).getId();
            }
            case "segment" -> {
                Segment seg = new Segment(); seg.setCode(data.get("code")); seg.setLibelle(data.get("libelle"));
                Segment saved = segmentRepository.save(seg);
                if (sousSegments != null) {
                    for (Map<String, String> ss : sousSegments) {
                        if (ss.get("code") == null || ss.get("code").isBlank()) continue;
                        SousSegment s = new SousSegment(); s.setCode(ss.get("code")); s.setLibelle(ss.get("libelle")); s.setSegment(saved);
                        sousSegmentRepository.save(s);
                    }
                }
                yield saved.getId();
            }
            case "table" -> {
                Table t = new Table();
                t.setNomAncien(data.getOrDefault("nomAncien", data.get("nomNouvelle")));
                t.setNomNouvelle(data.get("nomNouvelle"));
                Table saved = tableRepository.save(t);
                if (attributs != null) {
                    for (Map<String, String> attr : attributs) {
                        if (attr.get("nom") == null || attr.get("nom").isBlank()) continue;
                        Attribut a = new Attribut(); a.setNom(attr.get("nom")); a.setType(attr.get("type")); a.setTable(saved);
                        attributRepository.save(a);
                    }
                }
                yield saved.getId();
            }
            case "metier" -> null;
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
            default           -> { /* segment, metier : pas de FK directe */ }
        }
    }

    private Map<String, Object> buildEntiteData(Demande d) {
        if (d.getAgence() != null) {
            var a = d.getAgence();
            return java.util.Map.of(
                "codeAgence", nvl(a.getCodeAgence()), "nom", nvl(a.getNom()),
                "direction",  nvl(a.getDirection()),  "groupe",    nvl(a.getGroupe()),
                "address",    nvl(a.getAddress()),    "telephone", nvl(a.getTelephone())
            );
        }
        if (d.getMarche()    != null) return java.util.Map.of("libelle", nvl(d.getMarche().getLibelle()));
        if (d.getOperation() != null) {
            var o = d.getOperation();
            return java.util.Map.of("categorie", nvl(o.getCategorie()), "libelle", nvl(o.getLibelle()), "cannaux", nvl(o.getCannaux()));
        }
        if (d.getSpecialite() != null) {
            var s = d.getSpecialite();
            return java.util.Map.of("codeSpecialite", nvl(s.getCodeSpecialite()), "libelle", nvl(s.getLibelle()), "requette", nvl(s.getRequette()));
        }
        if (d.getProduit() != null) {
            var p = d.getProduit();
            return java.util.Map.of("libelle", nvl(p.getLibelle()), "sousCategorie", nvl(p.getSousCategorie()),
                "conditionDeVente", nvl(p.getConditionDeVente()), "commentaire", nvl(p.getCommentaire()));
        }
        if (d.getTable() != null) {
            var t = d.getTable();
            return java.util.Map.of("nomAncien", nvl(t.getNomAncien()), "nomNouvelle", nvl(t.getNomNouvelle()));
        }
        return java.util.Map.of();
    }

    private String nvl(String s) { return s != null ? s : ""; }

    // ── Notification WebSocket ───────────────────────────────────
    private void notify(Demande d) {
        String partie = resolvePartie(d);
        DemandeNotification notif = new DemandeNotification(
                d.getId(), d.getType(), d.getStatus(), partie,
                d.getUser() != null ? d.getUser().getId() : null,
                LocalDateTime.now()
        );
        // Topic global (tous les rôles connectés)
        messagingTemplate.convertAndSend("/topic/demandes", notif);
        // Topics par statut pour cibler chaque rôle
        switch (d.getStatus()) {
            case ATTENTE                 -> messagingTemplate.convertAndSend("/topic/demandes/verificateur", notif);
            case VALIDE_VERIFICATEUR     -> messagingTemplate.convertAndSend("/topic/demandes/admin-verif", notif);
            case VALIDE_ADMIN_VERIFICATEUR -> messagingTemplate.convertAndSend("/topic/demandes/admin-approb", notif);
            case VALIDE                  -> messagingTemplate.convertAndSend("/topic/demandes/valide", notif);
            case REJETE                  -> messagingTemplate.convertAndSend("/topic/demandes/rejete", notif);
        }
        // Topic personnel pour le demandeur
        if (d.getUser() != null) {
            messagingTemplate.convertAndSend("/topic/demandes/user/" + d.getUser().getId(), notif);
        }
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
        return new DemandeDto(d.getId(), d.getType(), d.getStatus(),
                d.getDateDemande(), partie, partieId,
                d.getUser() != null ? d.getUser().getId() : null);
    }
}
