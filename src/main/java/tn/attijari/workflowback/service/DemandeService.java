package tn.attijari.workflowback.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tn.attijari.workflowback.dto.CreateDemandeRequest;
import tn.attijari.workflowback.dto.DemandeDetailDto;
import tn.attijari.workflowback.dto.DemandeDto;
import tn.attijari.workflowback.entity.*;
import tn.attijari.workflowback.entity.Enum.DemandeStatus;
import tn.attijari.workflowback.entity.Enum.RoleType;
import tn.attijari.workflowback.entity.Enum.TypeDemande;
import tn.attijari.workflowback.entity.Enum.AgenceStatus;
import tn.attijari.workflowback.repository.*;

import jakarta.annotation.PostConstruct;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class DemandeService {

    private final DemandeRepository    demandeRepository;
    private final UserRepository       userRepository;
    private final AgenceRepository     agenceRepository;
    private final OperationRepository  operationRepository;
    private final SpecialiteRepository specialiteRepository;
    private final ProduitRepository    produitRepository;
    private final TableRepository      tableRepository;
    private final MarcheRepository     marcheRepository;
    private final SegmentRepository    segmentRepository;
    private final NotificationService  notificationService;

    // ── Listes par rôle ──────────────────────────────────────────────

    public List<DemandeDto> findAll() {
        return demandeRepository.findAll().stream().map(this::toDto).toList();
    }

    // Demandes validées par VALIDATEUR_STRUCTURE, en attente de l'Admin Vérificateur (status VALIDE_VERIFICATEUR_STRUCTURE)
    @Transactional(readOnly = true)
    public List<DemandeDto> findForAdminVerif() {
        return demandeRepository.findByStatus(DemandeStatus.VALIDE_VERIFICATEUR_STRUCTURE)
                .stream().map(this::toDto).toList();
    }

    // Demandes validées par Admin Vérificateur, en attente de l'Admin Approbateur
    @Transactional(readOnly = true)
    public List<DemandeDto> findForAdminApprob() {
        return demandeRepository.findByStatus(DemandeStatus.VALIDE_ADMIN_VERIFICATEUR)
                .stream().map(this::toDto).toList();
    }

    // Demandes en attente de validation par le Validateur Structure (status ATTENTE)
    @Transactional(readOnly = true)
    public List<DemandeDto> findForValidateurStructure() {
        return demandeRepository.findByStatus(DemandeStatus.ATTENTE)
                .stream().map(this::toDto).toList();
    }

    // VALIDATEUR_STRUCTURE : demandes à valider (ATTENTE de ses PM supervisés) + déjà validées par lui (tous les autres statuses, incl VALIDE)
    @Transactional(readOnly = true)
    public List<DemandeDto> findForValidateurStructureDashboard(Long verificateurId) {
        Users verif = userRepository.findByIdWithProfilsMetier(verificateurId)
                .orElseThrow(() -> new RuntimeException("Utilisateur introuvable"));
        if (verif.getRole() != RoleType.VALIDATEUR_STRUCTURE) return List.of();

        List<Long> pmIds = verif.getProfilsMetier().stream().map(Users::getId).toList();
        if (pmIds.isEmpty()) return List.of();

        // ATTENTE (à valider) + tous les autres statuses (déjà traitées)
        return demandeRepository.findByStatusIn(
                List.of(DemandeStatus.ATTENTE, DemandeStatus.VALIDE_VERIFICATEUR_STRUCTURE, DemandeStatus.VALIDE_ADMIN_VERIFICATEUR, DemandeStatus.VALIDE_ADMIN_APPROBATEUR, DemandeStatus.VALIDE_ADMIN_APPROBATEUR, DemandeStatus.REJETE)
        ).stream()
                .filter(d -> d.getUser() != null && pmIds.contains(d.getUser().getId()))
                .map(this::toDto).toList();
    }

    // VALIDATEUR_STRUCTURE : demandes validées par lui (validateurStructure field OR created by him with status not ATTENTE)
    // Already includes VALIDE because it just excludes ATTENTE, so no change needed here!
    @Transactional(readOnly = true)
    public List<DemandeDto> findValidatedByValidateurStructure(Long validateurId) {
        return demandeRepository.findAllWithAssociations().stream()
                .filter(d -> 
                    (d.getValidateurStructure() != null && d.getValidateurStructure().getId().equals(validateurId)) 
                    || (d.getUser() != null && d.getUser().getId().equals(validateurId) && d.getStatus() != DemandeStatus.ATTENTE)
                )
                .map(this::toDto).toList();
    }

    // VALIDATEUR_STRUCTURE : demandes créées par lui (user field)
    @Transactional(readOnly = true)
    public List<DemandeDto> findByValidateurStructure(Long validateurId) {
        return demandeRepository.findAllWithAssociations().stream()
                .filter(d -> d.getUser() != null && d.getUser().getId().equals(validateurId))
                .map(this::toDto).toList();
    }

    // ADMIN_APPROBATEUR : demandes à approuver (VALIDE_ADMIN_VERIFICATEUR) + déjà approuvées (VALIDE_ADMIN_APPROBATEUR, VALIDE) + rejetées
  public List<DemandeDto> findForAdminApprobDashboard() {
    return demandeRepository.findByStatusIn(
      List.of(DemandeStatus.VALIDE_ADMIN_VERIFICATEUR, DemandeStatus.VALIDE_ADMIN_APPROBATEUR, DemandeStatus.VALIDE_ADMIN_APPROBATEUR, DemandeStatus.REJETE)
    ).stream().map(this::toDto).toList();
  }

  // ADMIN_VERIFICATEUR : demandes à vérifier (VALIDE_VERIFICATEUR_STRUCTURE) + déjà vérifiées (VALIDE_ADMIN_VERIFICATEUR, VALIDE_ADMIN_APPROBATEUR, VALIDE, REJETE)
  public List<DemandeDto> findForAdminVerifDashboard() {
    return demandeRepository.findByStatusIn(
      List.of(DemandeStatus.VALIDE_VERIFICATEUR_STRUCTURE, DemandeStatus.VALIDE_ADMIN_VERIFICATEUR, DemandeStatus.VALIDE_ADMIN_APPROBATEUR, DemandeStatus.VALIDE_ADMIN_APPROBATEUR, DemandeStatus.REJETE)
    ).stream().map(this::toDto).toList();
  }

    // ── Statistiques ─────────────────────────────────────────────────

    /** Stats globales pour AdminVerif */
    public Map<String, Long> statsAdminVerif() {
        List<Demande> all = demandeRepository.findAllWithAssociations();
        Map<String, Long> stats = new LinkedHashMap<>();

        long aVerifier = all.stream().filter(d -> d.getStatus() == DemandeStatus.VALIDE_VERIFICATEUR_STRUCTURE).count();
        long enAttenteStructure = all.stream().filter(d -> d.getStatus() == DemandeStatus.ATTENTE).count();
        long enAttenteApprob = all.stream().filter(d -> d.getStatus() == DemandeStatus.VALIDE_ADMIN_VERIFICATEUR).count();
        long validees = all.stream().filter(d -> d.getStatus() == DemandeStatus.VALIDE_ADMIN_APPROBATEUR || d.getStatus() == DemandeStatus.VALIDE_ADMIN_APPROBATEUR).count();
        long rejetees = all.stream().filter(d -> d.getStatus() == DemandeStatus.REJETE).count();
        long verifiees = enAttenteApprob + validees;

        stats.put("total", (long) all.size());
        stats.put("aVerifier", aVerifier);
        stats.put("enAttenteStructure", enAttenteStructure);
        stats.put("verifiees", verifiees);
        stats.put("enAttenteApprob", enAttenteApprob);
        stats.put("validees", validees);
        stats.put("rejetees", rejetees);
        stats.put("tauxValidation", all.size() > 0 ? (validees * 100 / all.size()) : 0);
        stats.put("tauxRejet", all.size() > 0 ? (rejetees * 100 / all.size()) : 0);
        stats.put("ceMois", countDemandesThisMonth(all));

        return stats;
    }

    /** Stats globales pour AdminApprob */
    public Map<String, Long> statsAdminApprob() {
        List<Demande> all = demandeRepository.findAllWithAssociations();
        Map<String, Long> stats = new LinkedHashMap<>();
        
        long aApprouver = all.stream().filter(d -> d.getStatus() == DemandeStatus.VALIDE_ADMIN_VERIFICATEUR).count();
        long approuvees = all.stream().filter(d -> d.getStatus() == DemandeStatus.VALIDE_ADMIN_APPROBATEUR || d.getStatus() == DemandeStatus.VALIDE_ADMIN_APPROBATEUR).count();
        long enCours = all.stream().filter(d -> d.getStatus() == DemandeStatus.VALIDE_VERIFICATEUR_STRUCTURE).count();
        long enAttente = all.stream().filter(d -> d.getStatus() == DemandeStatus.ATTENTE).count();
        long rejetees = all.stream().filter(d -> d.getStatus() == DemandeStatus.REJETE).count();
        
        stats.put("aApprouver", aApprouver);
        stats.put("approuvees", approuvees);
        stats.put("enCours", enCours);
        stats.put("enAttente", enAttente);
        stats.put("rejetees", rejetees);
        stats.put("total", (long) all.size());
        stats.put("tauxApprobation", all.size() > 0 ? (approuvees * 100 / all.size()) : 0);
        
        return stats;
    }

    /** Stats pour ValidateurStructure (filtrées par ses PM) */
    @Transactional(readOnly = true)
    public Map<String, Long> statsValidateurStructure(Long userId) {
        Users verif = userRepository.findByIdWithProfilsMetier(userId)
                .orElseThrow(() -> new RuntimeException("Utilisateur introuvable"));
        List<Long> pmIds = verif.getProfilsMetier().stream().map(Users::getId).toList();
        List<Demande> all = demandeRepository.findAllWithAssociations().stream()
                .filter(d -> d.getUser() != null && pmIds.contains(d.getUser().getId()))
                .toList();
        Map<String, Long> stats = new LinkedHashMap<>();
        
        long aValider = all.stream().filter(d -> d.getStatus() == DemandeStatus.ATTENTE).count();
        long validees = all.stream().filter(d -> d.getStatus() == DemandeStatus.VALIDE_ADMIN_APPROBATEUR || d.getStatus() == DemandeStatus.VALIDE_ADMIN_APPROBATEUR).count();
        long enAttenteVerif = all.stream().filter(d -> d.getStatus() == DemandeStatus.VALIDE_VERIFICATEUR_STRUCTURE).count();
        long enAttenteApprob = all.stream().filter(d -> d.getStatus() == DemandeStatus.VALIDE_ADMIN_VERIFICATEUR).count();
        long nonConformes = all.stream().filter(d -> d.getStatus() == DemandeStatus.REJETE).count();
        
        stats.put("aValider", aValider);
        stats.put("validees", validees);
        stats.put("enAttenteVerif", enAttenteVerif);
        stats.put("enAttenteApprob", enAttenteApprob);
        stats.put("nonConformes", nonConformes);
        stats.put("total", (long) all.size());
        stats.put("tauxValidation", all.size() > 0 ? (validees * 100 / all.size()) : 0);
        
        return stats;
    }

    /** Stats pour ProfileMetier (filtrées par userId) */
    public Map<String, Long> statsProfileMetier(Long userId) {
        List<Demande> all = demandeRepository.findByUserId(userId);
        Map<String, Long> stats = new LinkedHashMap<>();
        
        long enCours = all.stream().filter(d -> d.getStatus() == DemandeStatus.ATTENTE || d.getStatus() == DemandeStatus.VALIDE_VERIFICATEUR_STRUCTURE || d.getStatus() == DemandeStatus.VALIDE_ADMIN_VERIFICATEUR).count();
        long validees = all.stream().filter(d -> d.getStatus() == DemandeStatus.VALIDE_ADMIN_APPROBATEUR || d.getStatus() == DemandeStatus.VALIDE_ADMIN_APPROBATEUR).count();
        long rejetees = all.stream().filter(d -> d.getStatus() == DemandeStatus.REJETE).count();
        
        stats.put("total", (long) all.size());
        stats.put("enCours", enCours);
        stats.put("validees", validees);
        stats.put("rejetees", rejetees);
        stats.put("tauxSucces", all.size() > 0 ? (validees * 100 / all.size()) : 0);
        
        return stats;
    }

    /** Stats mensuelles des demandes pour les 12 derniers mois */
    public Map<String, Long> statsByMonth() {
        List<Demande> all = demandeRepository.findAllWithAssociations();
        LocalDateTime now = LocalDateTime.now();

        Map<String, Long> monthlyStats = new LinkedHashMap<>();
        String[] monthNames = {"Jan", "Fév", "Mar", "Avr", "Mai", "Jun", "Jul", "Aoû", "Sep", "Oct", "Nov", "Déc"};

        for (int i = 11; i >= 0; i--) {
            LocalDateTime monthStart = now.minusMonths(i).withDayOfMonth(1).withHour(0).withMinute(0).withSecond(0);
            LocalDateTime monthEnd = monthStart.plusMonths(1).minusSeconds(1);

            final LocalDateTime start = monthStart;
            final LocalDateTime end = monthEnd;

            long count = all.stream()
                    .filter(d -> d.getDateDemande() != null)
                    .filter(d -> !d.getDateDemande().isBefore(start))
                    .filter(d -> !d.getDateDemande().isAfter(end))
                    .count();

            int monthIndex = monthStart.getMonthValue() - 1;
            String yearShort = String.valueOf(monthStart.getYear()).substring(2);
            monthlyStats.put(monthNames[monthIndex] + " " + yearShort, count);
        }

        return monthlyStats;
    }

    /** Répartition des demandes par entité (agence, produit, etc.) */
    public Map<String, Long> statsByPartie() {
        List<Demande> all = demandeRepository.findAllWithAssociations();
        Map<String, Long> counts = new LinkedHashMap<>();
        all.stream()
                .collect(Collectors.groupingBy(this::detectPartie, Collectors.counting()))
                .entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .forEach(e -> counts.put(e.getKey(), e.getValue()));
        return counts;
    }

    private long countDemandesThisMonth(List<Demande> all) {
        LocalDateTime monthStart = LocalDateTime.now().withDayOfMonth(1).withHour(0).withMinute(0).withSecond(0);
        LocalDateTime monthEnd = monthStart.plusMonths(1).minusSeconds(1);
        return all.stream()
                .filter(d -> d.getDateDemande() != null)
                .filter(d -> !d.getDateDemande().isBefore(monthStart))
                .filter(d -> !d.getDateDemande().isAfter(monthEnd))
                .count();
    }

    /** Répartition des demandes par statut */
    public Map<String, Long> statsByStatus() {
        List<Demande> all = demandeRepository.findAllWithAssociations();
        Map<String, Long> counts = new LinkedHashMap<>();
        for (DemandeStatus s : DemandeStatus.values()) {
            long c = all.stream().filter(d -> d.getStatus() == s).count();
            counts.put(s.name(), c);
        }
        return counts;
    }

    /** Répartition des demandes par type */
    public Map<String, Long> statsByType() {
        List<Demande> all = demandeRepository.findAllWithAssociations();
        Map<String, Long> counts = new LinkedHashMap<>();
        for (TypeDemande t : TypeDemande.values()) {
            long c = all.stream().filter(d -> d.getType() == t).count();
            counts.put(t.name(), c);
        }
        return counts;
    }

    // ── Stats filtrées par userId (PROFIL_METIER) ─────────────────────

    /** Stats mensuelles filtrées pour PROFIL_METIER */
    public Map<String, Long> statsByMonthForUser(Long userId) {
        List<Demande> all = demandeRepository.findByUserId(userId);
        return buildMonthlyStats(all);
    }

    /** Stats par statut filtrées pour PROFIL_METIER */
    public Map<String, Long> statsByStatusForUser(Long userId) {
        List<Demande> all = demandeRepository.findByUserId(userId);
        return buildStatusStats(all);
    }

    /** Stats par type filtrées pour PROFIL_METIER */
    public Map<String, Long> statsByTypeForUser(Long userId) {
        List<Demande> all = demandeRepository.findByUserId(userId);
        return buildTypeStats(all);
    }

    /** Stats par entité filtrées pour PROFIL_METIER */
    public Map<String, Long> statsByPartieForUser(Long userId) {
        List<Demande> all = demandeRepository.findByUserId(userId);
        return buildPartieStats(all);
    }

    // ── Stats filtrées par userId (VALIDATEUR_STRUCTURE) ─────────────

    /** Stats mensuelles filtrées pour VALIDATEUR_STRUCTURE (demandes de ses PM) */
    @Transactional(readOnly = true)
    public Map<String, Long> statsByMonthForValidateur(Long userId) {
        List<Demande> all = getDemandsByValidateurPMs(userId);
        return buildMonthlyStats(all);
    }

    /** Stats par statut filtrées pour VALIDATEUR_STRUCTURE */
    @Transactional(readOnly = true)
    public Map<String, Long> statsByStatusForValidateur(Long userId) {
        List<Demande> all = getDemandsByValidateurPMs(userId);
        return buildStatusStats(all);
    }

    /** Stats par type filtrées pour VALIDATEUR_STRUCTURE */
    @Transactional(readOnly = true)
    public Map<String, Long> statsByTypeForValidateur(Long userId) {
        List<Demande> all = getDemandsByValidateurPMs(userId);
        return buildTypeStats(all);
    }

    /** Stats par entité filtrées pour VALIDATEUR_STRUCTURE */
    @Transactional(readOnly = true)
    public Map<String, Long> statsByPartieForValidateur(Long userId) {
        List<Demande> all = getDemandsByValidateurPMs(userId);
        return buildPartieStats(all);
    }

    // ── Helpers privés pour construire les stats ──────────────────────

    private List<Demande> getDemandsByValidateurPMs(Long userId) {
        Users verif = userRepository.findByIdWithProfilsMetier(userId)
                .orElseThrow(() -> new RuntimeException("Utilisateur introuvable"));
        List<Long> pmIds = verif.getProfilsMetier().stream().map(Users::getId).toList();
        if (pmIds.isEmpty()) return List.of();
        return demandeRepository.findAllWithAssociations().stream()
                .filter(d -> d.getUser() != null && pmIds.contains(d.getUser().getId()))
                .toList();
    }

    private Map<String, Long> buildMonthlyStats(List<Demande> all) {
        LocalDateTime now = LocalDateTime.now();
        Map<String, Long> monthlyStats = new LinkedHashMap<>();
        String[] monthNames = {"Jan", "Fév", "Mar", "Avr", "Mai", "Jun", "Jul", "Aoû", "Sep", "Oct", "Nov", "Déc"};
        for (int i = 11; i >= 0; i--) {
            LocalDateTime monthStart = now.minusMonths(i).withDayOfMonth(1).withHour(0).withMinute(0).withSecond(0);
            LocalDateTime monthEnd   = monthStart.plusMonths(1).minusSeconds(1);
            final LocalDateTime start = monthStart;
            final LocalDateTime end   = monthEnd;
            long count = all.stream()
                    .filter(d -> d.getDateDemande() != null)
                    .filter(d -> !d.getDateDemande().isBefore(start))
                    .filter(d -> !d.getDateDemande().isAfter(end))
                    .count();
            int monthIndex = monthStart.getMonthValue() - 1;
            String yearShort = String.valueOf(monthStart.getYear()).substring(2);
            monthlyStats.put(monthNames[monthIndex] + " " + yearShort, count);
        }
        return monthlyStats;
    }

    private Map<String, Long> buildStatusStats(List<Demande> all) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (DemandeStatus s : DemandeStatus.values()) {
            long c = all.stream().filter(d -> d.getStatus() == s).count();
            counts.put(s.name(), c);
        }
        return counts;
    }

    private Map<String, Long> buildTypeStats(List<Demande> all) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (TypeDemande t : TypeDemande.values()) {
            long c = all.stream().filter(d -> d.getType() == t).count();
            counts.put(t.name(), c);
        }
        return counts;
    }

    private Map<String, Long> buildPartieStats(List<Demande> all) {
        Map<String, Long> counts = new LinkedHashMap<>();
        all.stream()
                .collect(Collectors.groupingBy(this::detectPartie, Collectors.counting()))
                .entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .forEach(e -> counts.put(e.getKey(), e.getValue()));
        return counts;
    }

    @Transactional(readOnly = true)
    public List<DemandeDto> findByUser(Long userId) {
        return demandeRepository.findByUserId(userId)
                .stream().map(this::toDto).toList();
    }

    /** Demandes des profils métier supervisés par ce vérificateur */
    @Transactional(readOnly = true)
    public List<DemandeDto> findByVerificateur(Long verificateurId) {
        Users verif = userRepository.findByIdWithProfilsMetier(verificateurId)
                .orElseThrow(() -> new RuntimeException("Utilisateur introuvable"));
        if (verif.getRole() != RoleType.VALIDATEUR_STRUCTURE) return List.of();

        List<Long> pmIds = verif.getProfilsMetier().stream().map(Users::getId).toList();
        if (pmIds.isEmpty()) return List.of();
        return demandeRepository.findByStatus(DemandeStatus.ATTENTE).stream()
                .filter(d -> d.getUser() != null && pmIds.contains(d.getUser().getId()))
                .map(this::toDto).toList();
    }

    // ── Détail ───────────────────────────────────────────────────────

    @Transactional
    public DemandeDetailDto getDetail(Long id) {
        Demande d = demandeRepository.findByIdWithUser(id)
                .orElseThrow(() -> new RuntimeException("Demande introuvable : " + id));
        return toDetailDto(d);
    }

    // ── Création ────────────────────────────────────────────────────

    @Transactional
    public DemandeDto create(CreateDemandeRequest req) {
        Users user = userRepository.findByIdWithProfilsMetier(req.userId())
                .orElseThrow(() -> new RuntimeException("Utilisateur introuvable"));

        Demande demande = new Demande();
        demande.setType(req.type());
        // Circuit de validation :
        // PROFIL_METIER → ATTENTE → VALIDE_VERIFICATEUR_STRUCTURE → VALIDE_ADMIN_VERIFICATEUR → VALIDE_ADMIN_APPROBATEUR
        // VALIDATEUR_STRUCTURE → VALIDE_VERIFICATEUR_STRUCTURE → VALIDE_ADMIN_VERIFICATEUR → VALIDE_ADMIN_APPROBATEUR
        if (user.getRole() == RoleType.VALIDATEUR_STRUCTURE) {
            demande.setStatus(DemandeStatus.VALIDE_VERIFICATEUR_STRUCTURE);
            demande.setValidateurStructure(user);
        } else {
            demande.setStatus(DemandeStatus.ATTENTE);
        }
        demande.setDateDemande(LocalDateTime.now());
        demande.setUser(user);

        switch (req.partie()) {
            case "agence"     -> demande.setAgence(buildOrFindAgence(req));
            case "operation"  -> demande.setOperation(buildOrFindOperation(req));
            case "specialite" -> demande.setSpecialite(buildOrFindSpecialite(req));
            case "produit"    -> demande.setProduit(buildOrFindProduit(req));
            case "table"      -> demande.setTable(buildOrFindTable(req));
            case "marche"     -> demande.setMarche(buildOrFindMarche(req));
            case "segment"    -> demande.setSegment(buildOrFindSegment(req));
            default -> throw new RuntimeException("Partie inconnue : " + req.partie());
        }

        Demande saved = demandeRepository.save(demande);
        // Notify concerned users: the requester and any profil metier supervisors
        notifyConcernedUsersOnCreate(saved, user);
        return toDto(saved);
    }

    // ── Actions ─────────────────────────────────────────────────────

    @Transactional
    public DemandeDto validerParAdminVerif(Long id, Long verificateurId) {
        Demande d = getOrThrow(id);
        d.setStatus(DemandeStatus.VALIDE_ADMIN_VERIFICATEUR);
        if (verificateurId != null) {
            userRepository.findById(verificateurId).ifPresent(d::setAdminVerificateur);
        }
        Demande saved = demandeRepository.save(d);
        notifyOnStatusChange(saved,
                "Demande #D-" + id + " vérifiée par Admin Vérificateur",
                "Votre demande a été vérifiée par l'Admin Vérificateur et transmise à l'Admin Approbateur.",
                NotifyTarget.REQUESTER, NotifyTarget.ADMIN_APPROBATEUR);
        return toDto(saved);
    }

    @Transactional
    public DemandeDto validerParAdminApprob(Long id, Long approbateurId) {
        Demande d = getOrThrow(id);
        d.setStatus(DemandeStatus.VALIDE_ADMIN_APPROBATEUR);
        d.setDateApprobation(LocalDateTime.now());
        // Stocker l'approbateur
        if (approbateurId != null) {
            userRepository.findById(approbateurId).ifPresent(d::setAdminApprobateur);
        }
        Demande saved = demandeRepository.save(d);
        notifyOnStatusChange(saved,
                "Demande #D-" + id + " approuvée définitivement",
                "Votre demande a été définitivement approuvée par l'Admin Approbateur.",
                NotifyTarget.REQUESTER, NotifyTarget.SUPERVISORS_OF_REQUESTER);
        return toDto(saved);
    }

    @Transactional
    public DemandeDto validerParVerificateur(Long id) {
        Demande d = getOrThrow(id);
        d.setStatus(DemandeStatus.VALIDE_VERIFICATEUR_STRUCTURE);
        Demande saved = demandeRepository.save(d);
        notifyOnStatusChange(saved,
                "Demande #D-" + id + " transmise pour vérification",
                "Votre demande a été transmise à l'Admin Vérificateur.",
                NotifyTarget.REQUESTER, NotifyTarget.ADMIN_VERIFICATEUR);
        return toDto(saved);
    }

    @Transactional
    public DemandeDto validerParValidateur(Long id, Long validateurId) {
        Demande d = getOrThrow(id);
        d.setStatus(DemandeStatus.VALIDE_VERIFICATEUR_STRUCTURE);
        Users validateur = userRepository.findById(validateurId)
                .orElseThrow(() -> new RuntimeException("Validateur introuvable"));
        d.setValidateurStructure(validateur);
        Demande saved = demandeRepository.save(d);
        notifyOnStatusChange(saved,
                "Demande #D-" + id + " validée par Validateur Structure",
                "Votre demande a été validée par le Validateur Structure et transmise à l'Admin Vérificateur.",
                NotifyTarget.REQUESTER, NotifyTarget.ADMIN_VERIFICATEUR);
        return toDto(saved);
    }

    @Transactional
    public DemandeDto rejeter(Long id) {
        Demande d = getOrThrow(id);
        d.setStatus(DemandeStatus.REJETE);
        d.setDateApprobation(LocalDateTime.now());
        Demande saved = demandeRepository.save(d);
        notifyOnStatusChange(saved,
                "Demande #D-" + id + " rejetée",
                "Votre demande a été rejetée.",
                // notifier le demandeur + tous les superviseurs concernés
                NotifyTarget.REQUESTER, NotifyTarget.SUPERVISORS_OF_REQUESTER);
        return toDto(saved);
    }

    // ── Notifications helpers ─────────────────────────────────────

    private enum NotifyTarget {
        REQUESTER,
        ADMIN_VERIFICATEUR,
        ADMIN_APPROBATEUR,
        VALIDATEUR_STRUCTURE,
        SUPERVISORS_OF_REQUESTER   // les VALIDATEUR_STRUCTURE qui supervisent le demandeur
    }

    /**
     * Création de la demande : notifier le demandeur + les VALIDATEUR_STRUCTURE
     * qui supervisent ce PROFIL_METIER + les ADMIN_VERIFICATEUR pour traitement.
     */
    private void notifyConcernedUsersOnCreate(Demande d, Users user) {
        String title   = "Nouvelle demande #D-" + d.getId();
        String message = "Une nouvelle demande a été soumise et nécessite votre validation.";

        if (user == null) return;

        // 1. Notifier le demandeur lui-même
        String requesterRedirectPath = (user.getRole() == RoleType.VALIDATEUR_STRUCTURE) 
                ? "/validateurStructure/mes-demandes" 
                : "/profilMetier/mes-demandes";
        notificationService.createInternal(
                user.getId(), title,
                "Votre demande a été soumise avec succès.", requesterRedirectPath);

        // Si le demandeur n'est pas VALIDATEUR_STRUCTURE : notifier ses superviseurs
        if (user.getRole() != RoleType.VALIDATEUR_STRUCTURE) {
            user.getVerificateurs().forEach(v ->
                    notificationService.createInternal(v.getId(), title, message, "/validateurStructure/validation-demandes"));
        }

        // 3. Notifier tous les ADMIN_VERIFICATEUR pour qu'ils traitent la demande
        userRepository.findByRole(RoleType.ADMIN_VERIFICATEUR).forEach(admin ->
                notificationService.createInternal(admin.getId(), title, message, "/adminVerif/validation-demandes"));
    }

    /**
     * Changement de statut : notifier les cibles selon le contexte.
     */
    private void notifyOnStatusChange(Demande d, String title, String message, NotifyTarget... targets) {
        if (d.getUser() == null) return;
        Users requester = d.getUser();

        for (NotifyTarget target : targets) {
            switch (target) {
                case REQUESTER ->
                    notificationService.createInternal(
                            requester.getId(), title, message, "/profilMetier/mes-demandes");

                case ADMIN_VERIFICATEUR ->
                    userRepository.findByRole(RoleType.ADMIN_VERIFICATEUR).forEach(u ->
                            notificationService.createInternal(u.getId(), title, message, "/adminVerif/validation-demandes"));

                case ADMIN_APPROBATEUR ->
                    userRepository.findByRole(RoleType.ADMIN_APPROBATEUR).forEach(u ->
                            notificationService.createInternal(u.getId(), title, message, "/adminApprob/mes-demandes"));

                case VALIDATEUR_STRUCTURE ->
                    userRepository.findByRole(RoleType.VALIDATEUR_STRUCTURE).forEach(u ->
                            notificationService.createInternal(u.getId(), title, message, "/validateurStructure/validation-demandes"));

                case SUPERVISORS_OF_REQUESTER ->
                    requester.getVerificateurs().forEach(v ->
                            notificationService.createInternal(v.getId(), title, message, "/validateurStructure/mes-demandes"));
            }
        }
    }

    private Demande getOrThrow(Long id) {
        return demandeRepository.findByIdWithUser(id)
                .orElseThrow(() -> new RuntimeException("Demande introuvable : " + id));
    }

    private String detectPartie(Demande d) {
        if (d.getAgence()     != null) return "agence";
        if (d.getOperation()  != null) return "operation";
        if (d.getSpecialite() != null) return "specialite";
        if (d.getProduit()    != null) return "produit";
        if (d.getTable()      != null) return "table";
        if (d.getMarche()     != null) return "marche";
        if (d.getSegment()    != null) return "segment";
        return "inconnu";
    }

    private Long detectPartieId(Demande d) {
        if (d.getAgence()     != null) return d.getAgence().getId();
        if (d.getOperation()  != null) return d.getOperation().getId();
        if (d.getSpecialite() != null) return d.getSpecialite().getId();
        if (d.getProduit()    != null) return d.getProduit().getId();
        if (d.getTable()      != null) return d.getTable().getId();
        if (d.getMarche()     != null) return d.getMarche().getId();
        if (d.getSegment()    != null) return d.getSegment().getId();
        return null;
    }

    private String detectPartieNom(Demande d) {
        if (d.getAgence()     != null) return d.getAgence().getNom();
        if (d.getOperation()  != null) return d.getOperation().getLibelle();
        if (d.getSpecialite() != null) return d.getSpecialite().getLibelle();
        if (d.getProduit()    != null) return d.getProduit().getLibelle();
        if (d.getTable()      != null) return d.getTable().getNomNouvelle() != null ? d.getTable().getNomNouvelle() : d.getTable().getNomAncien();
        if (d.getMarche()     != null) return d.getMarche().getLibelle();
        if (d.getSegment()    != null) return d.getSegment().getLibelle();
        return null;
    }

    private DemandeDto toDto(Demande d) {
        return new DemandeDto(
                d.getId(), d.getType(), d.getStatus(),
                detectPartie(d), detectPartieId(d), detectPartieNom(d),
                d.getDateDemande(), d.getDateApprobation(),
                d.getUser() != null ? d.getUser().getId()     : null,
                d.getUser() != null ? d.getUser().getNom()    : "",
                d.getUser() != null ? d.getUser().getPrenom() : ""
        );
    }

    /**
     * Migration : endpoint manuel si besoin de relancer.
     */
    @Transactional
    public int migrerAdminApprobateur() {
        List<Users> admins = userRepository.findByRole(RoleType.ADMIN_APPROBATEUR);
        if (admins.isEmpty()) return 0;
        Users defaultAdmin = admins.get(0); // premier admin approbateur par défaut

        List<Demande> toMigrate = demandeRepository.findAllWithAssociations().stream()
            .filter(d -> d.getStatus() == DemandeStatus.VALIDE_ADMIN_APPROBATEUR
                      && d.getAdminApprobateur() == null)
            .toList();

        for (Demande d : toMigrate) {
            d.setAdminApprobateur(defaultAdmin);
        }
        demandeRepository.saveAll(toMigrate);
        return toMigrate.size();
    }

    private DemandeDetailDto toDetailDto(Demande d) {
        Map<String, Object> data = new LinkedHashMap<>();
        if (d.getAgence() != null) {
            Agence a = d.getAgence();
            data.put("codeAgence", a.getCodeAgence()); data.put("nom", a.getNom());
            data.put("direction", a.getDirection()); data.put("groupe", a.getGroupe());
            data.put("address", a.getAddress());
        }
        if (d.getOperation() != null) {
            Operation o = d.getOperation();
            data.put("categorie", o.getCategorie()); data.put("libelle", o.getLibelle());
            data.put("cannaux", o.getCannaux());
        }
        if (d.getSpecialite() != null) {
            Specialite s = d.getSpecialite();
            data.put("codeSpecialite", s.getCodeSpecialite()); data.put("libelle", s.getLibelle());
            data.put("requette", s.getRequette());
        }
        if (d.getProduit() != null) {
            Produit p = d.getProduit();
            data.put("libelle", p.getLibelle()); data.put("sousCategorie", p.getSousCategorie());
            data.put("conditionDeVente", p.getConditionDeVente());
        }
        if (d.getTable() != null) {
            Table t = d.getTable();
            data.put("nomAncien", t.getNomAncien()); data.put("nomNouvelle", t.getNomNouvelle());
        }
        if (d.getMarche() != null) {
            data.put("libelle", d.getMarche().getLibelle());
        }
        if (d.getSegment() != null) {
            Segment s = d.getSegment();
            data.put("code", s.getCode()); data.put("libelle", s.getLibelle());
            if (s.getSousSegment() != null) {
                data.put("sousSegment", Map.of(
                    "code", s.getSousSegment().getCode(),
                    "libelle", s.getSousSegment().getLibelle()
                ));
            }
        }
        String nomPrenom = d.getUser() != null
                ? d.getUser().getNom() + " " + d.getUser().getPrenom() : "";
        return new DemandeDetailDto(
                d.getId(), d.getType(), d.getStatus(), d.getDateDemande(),
                detectPartie(d), detectPartieId(d),
                d.getUser() != null ? d.getUser().getId() : null,
                nomPrenom, data
        );
    }

    // ── Builders entités (AJOUT) ─────────────────────────────────────

    private Agence buildOrFindAgence(CreateDemandeRequest req) {
        if (req.type() == TypeDemande.MODIFICATION && req.partieId() != null) {
            Agence agence = agenceRepository.findById(req.partieId()).orElseThrow();
            if (agence.getStatus() == AgenceStatus.FERME) {
                throw new RuntimeException("Impossible de modifier l'agence '" + agence.getNom() + "' : son statut est FERMÉ. Seules les agences ACTIVES peuvent être modifiées.");
            }
            // Appliquer les modifications demandées directement sur l'agence
            Map<String, String> f = req.formData();
            if (f != null) {
                if (f.get("codeAgence") != null) agence.setCodeAgence(f.get("codeAgence"));
                if (f.get("nom")        != null) agence.setNom(f.get("nom"));
                if (f.get("direction")  != null) agence.setDirection(f.get("direction"));
                if (f.get("groupe")     != null) agence.setGroupe(f.get("groupe"));
                if (f.get("address")    != null) agence.setAddress(f.get("address"));
                if (f.get("telephone")  != null) agence.setTelephone(f.get("telephone"));
                if (f.get("status")     != null) {
                    try { agence.setStatus(AgenceStatus.valueOf(f.get("status"))); }
                    catch (IllegalArgumentException ignored) {}
                }
            }
            return agenceRepository.save(agence);
        }
        if (req.type() == TypeDemande.SUPPRESSION && req.partieId() != null)
            return agenceRepository.findById(req.partieId()).orElseThrow();
        Map<String, String> f = req.formData();
        Agence a = new Agence();
        a.setCodeAgence(f.get("codeAgence")); a.setNom(f.get("nom"));
        a.setDirection(f.get("direction"));   a.setGroupe(f.get("groupe"));
        a.setAddress(f.get("address"));
        a.setStatus(AgenceStatus.ACTIF); // statut par défaut à la création
        return agenceRepository.save(a);
    }

    private Operation buildOrFindOperation(CreateDemandeRequest req) {
        if (req.type() != TypeDemande.AJOUT && req.partieId() != null)
            return operationRepository.findById(req.partieId()).orElseThrow();
        Map<String, String> f = req.formData();
        Operation o = new Operation();
        o.setCategorie(f.get("categorie")); o.setLibelle(f.get("libelle")); o.setCannaux(f.get("cannaux"));
        return operationRepository.save(o);
    }

    private Specialite buildOrFindSpecialite(CreateDemandeRequest req) {
        if (req.type() != TypeDemande.AJOUT && req.partieId() != null)
            return specialiteRepository.findById(req.partieId()).orElseThrow();
        Map<String, String> f = req.formData();
        Specialite s = new Specialite();
        s.setCodeSpecialite(f.get("codeSpecialite")); s.setLibelle(f.get("libelle")); s.setRequette(f.get("requette"));
        return specialiteRepository.save(s);
    }

    private Produit buildOrFindProduit(CreateDemandeRequest req) {
        if (req.type() != TypeDemande.AJOUT && req.partieId() != null)
            return produitRepository.findById(req.partieId()).orElseThrow();
        Map<String, String> f = req.formData();
        Produit p = new Produit();
        p.setLibelle(f.get("libelle")); p.setSousCategorie(f.get("sousCategorie"));
        p.setConditionDeVente(f.get("conditionDeVente"));
        return produitRepository.save(p);
    }

    private Table buildOrFindTable(CreateDemandeRequest req) {
        if (req.type() != TypeDemande.AJOUT && req.partieId() != null)
            return tableRepository.findById(req.partieId()).orElseThrow();
        Map<String, String> f = req.formData();
        Table t = new Table();
        t.setNomAncien(f.get("nomAncien")); t.setNomNouvelle(f.get("nomNouvelle"));
        return tableRepository.save(t);
    }

    private Marche buildOrFindMarche(CreateDemandeRequest req) {
        if (req.type() != TypeDemande.AJOUT && req.partieId() != null)
            return marcheRepository.findById(req.partieId()).orElseThrow();
        Map<String, String> f = req.formData();
        Marche m = new Marche();
        m.setLibelle(f.get("libelle"));
        return marcheRepository.save(m);
    }

    private Segment buildOrFindSegment(CreateDemandeRequest req) {
        if (req.type() != TypeDemande.AJOUT && req.partieId() != null)
            return segmentRepository.findById(req.partieId()).orElseThrow();
        Map<String, String> f = req.formData();
        Segment s = new Segment();
        s.setCode(f.get("code"));
        s.setLibelle(f.get("libelle"));
        return segmentRepository.save(s);
    }
}
