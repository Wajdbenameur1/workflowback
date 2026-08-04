package tn.attijari.workflowback.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import tn.attijari.workflowback.entity.*;
import tn.attijari.workflowback.repository.*;

import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class ChatService {

    private final DemandeRepository    demandeRepository;
    private final UserRepository       userRepository;
    private final AgenceRepository     agenceRepository;
    private final ClientRepository     clientRepository;
    private final RendezVousRepository rendezVousRepository;
    private final SegmentRepository    segmentRepository;
    private final MarcheRepository     marcheRepository;
    private final ProduitRepository    produitRepository;
    private final OperationRepository  operationRepository;
    private final SpecialiteRepository specialiteRepository;

    private static final String OPENROUTER_URL = "https://openrouter.ai/api/v1/chat/completions";
    private static final String API_KEY        = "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";
    private static final List<String> MODELS   = List.of(
        "google/gemma-4-31b-it:free",
        "google/gemma-4-26b-a4b-it:free",
        "nvidia/nemotron-3-nano-30b-a3b:free",
        "openai/gpt-oss-20b:free"
    );
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final DateTimeFormatter DATE_ONLY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final Map<String, List<Map<String, String>>> sessions = new HashMap<>();

    public String startConversation(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) sessionId = UUID.randomUUID().toString();
        sessions.put(sessionId, new ArrayList<>());
        return sessionId;
    }

    public Map<String, String> chat(String sessionId, String userMessage) {
        return chat(sessionId, userMessage, null);
    }

    public Map<String, String> chat(String sessionId, String userMessage, Long userId) {
        if (sessionId == null || !sessions.containsKey(sessionId)) {
            sessionId = UUID.randomUUID().toString();
            sessions.put(sessionId, new ArrayList<>());
        }
        List<Map<String, String>> history = sessions.get(sessionId);
        String q = userMessage.toLowerCase().trim();

        // ── "mes demandes" → filtre par userId connecté ──────────────────────
        // Détection stricte : seulement si la question commence par "mes" ou contient "mes demandes"
        // et ne contient PAS de référence à une autre personne ("par X", "de X", "admin", etc.)
        boolean isMesDemandes = userId != null && (
            q.startsWith("mes demande") ||
            q.startsWith("ma demande") ||
            q.contains(" mes demandes") ||
            q.contains(" ma demande")
        ) && !matches(q, "par ") && !matches(q, "admin") && !matches(q, "approbateur") && !matches(q, "verificateur");

        if (isMesDemandes) {
            String statusFilter = null;
            if (matches(q, "attente"))                              statusFilter = "ATTENTE";
            else if (matches(q, "rejet") || matches(q, "refus"))   statusFilter = "REJETE";
            else if (matches(q, "valid") || matches(q, "approuv")) statusFilter = "VALIDE";

            String dateFilter = extractDateFromQuestion(q);
            String dateField  = (matches(q, "approuv") || matches(q, "approbation")) ? "approbation" : "demande";

            String directReply = buildMesDemandesTable(userId, statusFilter, dateFilter, dateField);
            history.add(Map.of("role", "user", "content", userMessage));
            history.add(Map.of("role", "assistant", "content", directReply));
            return Map.of("sessionId", sessionId, "reponse", directReply);
        }

        String directReply = handleDirectQuery(q);
        if (directReply != null) {
            history.add(Map.of("role", "user", "content", userMessage));
            history.add(Map.of("role", "assistant", "content", directReply));
            return Map.of("sessionId", sessionId, "reponse", directReply);
        }

        List<Map<String, String>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", buildSystemPrompt()));
        int start = Math.max(0, history.size() - 16);
        messages.addAll(history.subList(start, history.size()));
        messages.add(Map.of("role", "user", "content", userMessage));

        String reply = callOpenRouter(messages);
        history.add(Map.of("role", "user", "content", userMessage));
        history.add(Map.of("role", "assistant", "content", reply));
        return Map.of("sessionId", sessionId, "reponse", reply);
    }

    // ════════════════════════════════════════════════════════════════════════════
    // DÉTECTION ET TRAITEMENT DIRECT DES REQUÊTES DONNÉES
    // ════════════════════════════════════════════════════════════════════════════

    private String handleDirectQuery(String q) {

        // ── DEMANDES ────────────────────────────────────────────────────────────
        if (matches(q, "demande") && !matches(q, "comment") && !matches(q, "faire") && !matches(q, "créer")) {

            if (matches(q, "combien") || matches(q, "nombre") || matches(q, "stats") || matches(q, "statistique")) {
                return buildDemandesStats();
            }

            // ── Détection du statut ────────────────────────────────────────────
            String statusFilter = null;
            if (matches(q, "attente"))                              statusFilter = "ATTENTE";
            else if (matches(q, "rejet") || matches(q, "refus"))   statusFilter = "REJETE";
            else if (matches(q, "valid") || matches(q, "approuv")) statusFilter = "VALIDE";

            // ── Détection rôle validateur (admin approbateur, admin verificateur...) ──
            // "par admin approbateur" → filtre sur statut exact, PAS un nom de personne
            boolean filtreParRole = false;
            if (q.contains("admin approbateur") || q.contains("approbateur")) {
                statusFilter = "VALIDE_ADMIN_APPROBATEUR";
                filtreParRole = true;
            } else if (q.contains("admin verificateur") || q.contains("vérificateur") || q.contains("verificateur")) {
                statusFilter = "VALIDE_ADMIN_VERIFICATEUR";
                filtreParRole = true;
            } else if (q.contains("validateur structure") || q.contains("structure")) {
                statusFilter = "VALIDE_VERIFICATEUR_STRUCTURE";
                filtreParRole = true;
            }

            // ── Extraction nom personne (seulement si pas un rôle) ────────────
            String name = filtreParRole ? null : extractNameFromQuestion(q);
            String dateFilter = extractDateFromQuestion(q);
            String dateField  = (matches(q, "approuv") || matches(q, "approbation")) ? "approbation" : "demande";

            boolean validatedBy = !filtreParRole && name != null &&
                (matches(q, "valid") || matches(q, "approuv")) &&
                q.contains("par " + name.toLowerCase());

            return buildDemandesTable(statusFilter, name, validatedBy, dateFilter, dateField);
        }

        // ── UTILISATEURS ────────────────────────────────────────────────────────
        if (matches(q, "utilisateur") || matches(q, "user")) {
            if (matches(q, "combien") || matches(q, "nombre")) return buildUsersStats();
            if (matches(q, "liste") || matches(q, "tous") || matches(q, "voir")) return buildUsersTable(null);
        }

        // ── AGENCES ─────────────────────────────────────────────────────────────
        if (matches(q, "agence")) {
            if (matches(q, "combien") || matches(q, "nombre")) return buildSimpleStat("agences", agenceRepository.count());
            String name = extractNameFromQuestion(q);
            if (name != null && (q.contains("par") || q.contains("cre") || q.contains("de")))
                return buildAgencesByUser(name);
            if (any(q, "liste", "toutes", "voir", "donner")) return buildAgencesTable();
        }

        // ── CLIENTS ─────────────────────────────────────────────────────────────
        if (matches(q, "client")) {
            if (matches(q, "combien") || matches(q, "nombre")) return buildSimpleStat("clients", clientRepository.count());
            if (matches(q, "liste") || matches(q, "tous") || matches(q, "voir")) return buildClientsTable();
        }

        // ── RENDEZ-VOUS ─────────────────────────────────────────────────────────
        if (matches(q, "rendez") || matches(q, "rdv")) {
            if (matches(q, "combien") || matches(q, "nombre")) return buildSimpleStat("rendez-vous", rendezVousRepository.count());
            if (any(q, "liste", "tous", "voir")) return buildRendezVousTable();
        }

        // ── SEGMENTS ────────────────────────────────────────────────────────────
        if (matches(q, "segment") && !matches(q, "sous")) {
            if (matches(q, "combien") || matches(q, "nombre")) return buildSimpleStat("segments", segmentRepository.count());
            if (any(q, "liste", "tous", "voir", "donner")) return buildRefTable("Segments", segmentRepository.findAll(),
                new String[]{"Code","Libellé"}, e -> new String[]{((Segment)e).getCode(), ((Segment)e).getLibelle()});
        }

        // ── MARCHÉS ─────────────────────────────────────────────────────────────
        if (matches(q, "march")) {
            if (matches(q, "combien") || matches(q, "nombre")) return buildSimpleStat("marchés", marcheRepository.count());
            if (any(q, "liste", "tous", "voir", "donner")) return buildRefTable("Marchés", marcheRepository.findAll(),
                new String[]{"Libellé"}, e -> new String[]{((Marche)e).getLibelle()});
        }

        // ── PRODUITS ────────────────────────────────────────────────────────────
        if (matches(q, "produit")) {
            if (matches(q, "combien") || matches(q, "nombre")) return buildSimpleStat("produits", produitRepository.count());
            if (any(q, "liste", "tous", "voir", "donner")) return buildRefTable("Produits", produitRepository.findAll(),
                new String[]{"Libellé","Sous-catégorie","Condition de vente"},
                e -> { Produit p = (Produit)e; return new String[]{p.getLibelle(), p.getSousCategorie(), p.getConditionDeVente()}; });
        }

        // ── OPÉRATIONS ──────────────────────────────────────────────────────────
        if (matches(q, "operat") || matches(q, "opérat")) {
            if (matches(q, "combien") || matches(q, "nombre")) return buildSimpleStat("opérations", operationRepository.count());
            if (any(q, "liste", "tous", "voir", "donner")) return buildRefTable("Opérations", operationRepository.findAll(),
                new String[]{"Libellé","Catégorie","Canaux"},
                e -> { Operation o = (Operation)e; return new String[]{o.getLibelle(), o.getCategorie(), o.getCannaux()}; });
        }

        // ── SPÉCIALITÉS ─────────────────────────────────────────────────────────
        if (matches(q, "special") || matches(q, "spécial")) {
            if (matches(q, "combien") || matches(q, "nombre")) return buildSimpleStat("spécialités", specialiteRepository.count());
            if (any(q, "liste", "tous", "voir", "donner")) return buildRefTable("Spécialités", specialiteRepository.findAll(),
                new String[]{"Code","Libellé"},
                e -> { Specialite s = (Specialite)e; return new String[]{s.getCodeSpecialite(), s.getLibelle()}; });
        }

        return null;
    }

    private boolean matches(String q, String... keywords) {
        for (String kw : keywords) {
            if (!q.contains(kw)) return false;
        }
        return true;
    }

    /** Vérifie si q contient AU MOINS UN des keywords */
    private boolean any(String q, String... keywords) {
        for (String kw : keywords) {
            if (q.contains(kw)) return true;
        }
        return false;
    }

    /**
     * Tableau HTML générique pour les entités référentielles.
     * @param title  Titre affiché
     * @param items  Liste des entités
     * @param headers Noms des colonnes
     * @param extractor Fonction qui extrait les valeurs de chaque entité
     */
    private <T> String buildRefTable(String title, List<T> items, String[] headers,
                                      java.util.function.Function<Object, String[]> extractor) {
        if (items.isEmpty()) return "<p>Aucun(e) " + title.toLowerCase() + " trouvé(e).</p>";
        StringBuilder html = new StringBuilder();
        html.append("<p><strong>").append(title).append(" (").append(items.size()).append(")</strong></p>");
        html.append("<div style='overflow-x:auto'><table style='width:100%;border-collapse:collapse;font-size:12px'>");
        html.append("<thead><tr style='background:#E63020;color:#fff'>");
        for (String h : headers) html.append("<th style='padding:6px 8px;white-space:nowrap'>").append(h).append("</th>");
        html.append("</tr></thead><tbody>");
        for (int i = 0; i < items.size(); i++) {
            String bg = i % 2 == 0 ? "#fff" : "#fff8f7";
            html.append("<tr style='background:").append(bg).append("'>");
            String[] vals = extractor.apply(items.get(i));
            for (String v : vals) {
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(v != null ? v : "-").append("</td>");
            }
            html.append("</tr>");
        }
        html.append("</tbody></table></div>");
        return html.toString();
    }

    /** Extrait un prénom/nom depuis "demandes de X" / "pour X" */
    private String extractNameFromQuestion(String q) {
        Matcher m = Pattern.compile(
            "(?:de|pour|par|d')\\s+([a-zàâäéèêëîïôöùûüç][a-zàâäéèêëîïôöùûüç\\s]{1,25}?)(?:\\s*$|\\s+(?:en|avec|statut|type|le|du|au))",
            Pattern.CASE_INSENSITIVE).matcher(q);
        if (m.find()) {
            String candidate = m.group(1).trim();
            Set<String> stop = Set.of("demande","liste","agence","attente","type","statut","tous","toutes","voir","approuv","rejet");
            if (!stop.contains(candidate.toLowerCase()) && candidate.length() >= 3) return candidate;
        }
        // fallback : mot après "de/pour/par" qui n'est pas un mot clé
        List<String> stopList = List.of("liste","des","les","de","la","le","du","demande","demandes","pour","par",
            "tous","toutes","voir","affiche","montre","statut","attente","rejet","valid","approuv","type","agence",
            "utilisateur","en","avec","le","au","la","les","du","rendez","rdv","client","user");
        String[] parts = q.split("\\s+");
        boolean nextIsName = false;
        for (String part : parts) {
            String lower = part.toLowerCase();
            if (lower.equals("de") || lower.equals("pour") || lower.equals("par") || lower.equals("d")) {
                nextIsName = true; continue;
            }
            if (nextIsName && !stopList.contains(lower) && part.length() >= 3) return part;
            nextIsName = false;
        }
        return null;
    }

    /** Extrait une date : "08/07", "08/07/2025", "8 juillet", "8 juillet 2025" */
    private String extractDateFromQuestion(String q) {
        Matcher m1 = Pattern.compile("(\\d{1,2})/(\\d{1,2})(?:/(\\d{4}))?").matcher(q);
        if (m1.find()) {
            String day = String.format("%02d", Integer.parseInt(m1.group(1)));
            String mon = String.format("%02d", Integer.parseInt(m1.group(2)));
            return m1.group(3) != null ? day+"/"+mon+"/"+m1.group(3) : day+"/"+mon;
        }
        Map<String,String> months = Map.ofEntries(
            Map.entry("janvier","01"), Map.entry("février","02"), Map.entry("fevrier","02"),
            Map.entry("mars","03"),    Map.entry("avril","04"),   Map.entry("mai","05"),
            Map.entry("juin","06"),    Map.entry("juillet","07"), Map.entry("août","08"),
            Map.entry("aout","08"),    Map.entry("septembre","09"),Map.entry("octobre","10"),
            Map.entry("novembre","11"),Map.entry("décembre","12"),Map.entry("decembre","12")
        );
        Matcher m2 = Pattern.compile(
            "(\\d{1,2})\\s+(" + String.join("|", months.keySet()) + ")(?:\\s+(\\d{4}))?",
            Pattern.CASE_INSENSITIVE).matcher(q);
        if (m2.find()) {
            String day = String.format("%02d", Integer.parseInt(m2.group(1)));
            String mon = months.get(m2.group(2).toLowerCase());
            return m2.group(3) != null ? day+"/"+mon+"/"+m2.group(3) : day+"/"+mon;
        }
        return null;
    }

    // ════════════════════════════════════════════════════════════════════════════
    // BUILDERS DE TABLEAUX HTML
    // ════════════════════════════════════════════════════════════════════════════

    private String buildDemandesTable(String statusFilter, String nameFilter, boolean validatedBy, String dateFilter, String dateField) {
        try {
            var all = demandeRepository.findAllWithAssociations();

            if (statusFilter != null) {
                final String sf = statusFilter;
                // Statut exact (ex: VALIDE_ADMIN_APPROBATEUR) → equals, sinon contains
                all = all.stream().filter(d -> d.getStatus() != null &&
                    (sf.contains("_") ? d.getStatus().name().equals(sf) : d.getStatus().name().contains(sf))
                ).toList();
            }

            if (nameFilter != null && !nameFilter.isBlank()) {
                final String nf = nameFilter.toLowerCase();
                if (validatedBy) {
                    // "validées par maya" → maya est validateurStructure
                    all = all.stream().filter(d -> d.getValidateurStructure() != null && (
                        (d.getValidateurStructure().getNom()    != null && d.getValidateurStructure().getNom().toLowerCase().contains(nf)) ||
                        (d.getValidateurStructure().getPrenom() != null && d.getValidateurStructure().getPrenom().toLowerCase().contains(nf))
                    )).toList();
                } else {
                    // "demandes de maya" / "créées par maya" → maya est le créateur
                    all = all.stream().filter(d -> d.getUser() != null && (
                        (d.getUser().getNom()    != null && d.getUser().getNom().toLowerCase().contains(nf)) ||
                        (d.getUser().getPrenom() != null && d.getUser().getPrenom().toLowerCase().contains(nf))
                    )).toList();
                }
            }

            if (dateFilter != null && !dateFilter.isBlank()) {
                final String df = dateFilter;
                final boolean useApprobation = "approbation".equals(dateField);
                all = all.stream().filter(d -> {
                    var dt = useApprobation ? d.getDateApprobation() : d.getDateDemande();
                    if (dt == null) return false;
                    return dt.format(DATE_ONLY).startsWith(df);
                }).toList();
            }

            if (all.isEmpty()) return "<p>Aucune demande trouvée pour ces critères.</p>";

            String statusLabel = statusFilter == null ? null :
                switch (statusFilter) {
                    case "ATTENTE" -> "En attente";
                    case "REJETE"  -> "Rejetées";
                    case "VALIDE"  -> "Validées/Approuvées";
                    default        -> statusFilter;
                };

            String personLabel = nameFilter != null
                ? (validatedBy ? "validées par " + nameFilter : "de " + nameFilter)
                : null;

            String title = (personLabel != null ? "Demandes " + personLabel : "Toutes les demandes")
                + (statusLabel  != null ? " — " + statusLabel : "")
                + (dateFilter   != null ? " — " + ("approbation".equals(dateField) ? "approuvées le " : "créées le ") + dateFilter : "")
                + " (" + all.size() + ")";

            StringBuilder html = new StringBuilder();
            html.append("<p><strong>").append(title).append("</strong></p>");
            html.append("<div style='overflow-x:auto'><table style='width:100%;border-collapse:collapse;font-size:12px'>");
            html.append("<thead><tr style='background:#E63020;color:#fff'>");
            for (String h : new String[]{"ID","Type","Statut","Partie","Créé par","Validé par","Date demande","Date approbation"})
                html.append("<th style='padding:6px 8px;white-space:nowrap'>").append(h).append("</th>");
            html.append("</tr></thead><tbody>");

            for (int i = 0; i < all.size(); i++) {
                var d = all.get(i);
                String bg = i % 2 == 0 ? "#fff" : "#fff8f7";
                html.append("<tr style='background:").append(bg).append("'>");
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(d.getId()).append("</td>");
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(d.getType() != null ? d.getType().name() : "-").append("</td>");
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(statusBadge(d.getStatus() != null ? d.getStatus().name() : "-")).append("</td>");
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(resolvePartie(d)).append("</td>");
                String creator = d.getUser() != null ? d.getUser().getPrenom() + " " + d.getUser().getNom() : "-";
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(creator).append("</td>");
                String validator = d.getValidateurStructure() != null
                    ? d.getValidateurStructure().getPrenom() + " " + d.getValidateurStructure().getNom() : "-";
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(validator).append("</td>");
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(d.getDateDemande() != null ? d.getDateDemande().format(DATE_ONLY) : "-").append("</td>");
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(d.getDateApprobation() != null ? d.getDateApprobation().format(DATE_ONLY) : "-").append("</td>");
                html.append("</tr>");
            }
            html.append("</tbody></table></div>");
            return html.toString();
        } catch (Exception e) {
            log.error("buildDemandesTable", e);
            return "<p>Erreur lors de la récupération des demandes.</p>";
        }
    }

    private String buildMesDemandesTable(Long userId, String statusFilter, String dateFilter, String dateField) {
        try {
            var all = demandeRepository.findByUserId(userId);

            if (statusFilter != null) {
                final String sf = statusFilter;
                all = all.stream().filter(d -> d.getStatus() != null && d.getStatus().name().contains(sf)).toList();
            }
            if (dateFilter != null && !dateFilter.isBlank()) {
                final String df = dateFilter;
                final boolean useApprobation = "approbation".equals(dateField);
                all = all.stream().filter(d -> {
                    var dt = useApprobation ? d.getDateApprobation() : d.getDateDemande();
                    if (dt == null) return false;
                    return dt.format(DATE_ONLY).startsWith(df);
                }).toList();
            }

            if (all.isEmpty()) return "<p>Vous n'avez aucune demande" +
                (statusFilter != null ? " avec le statut " + statusFilter : "") + ".</p>";

            String title = "Mes demandes"
                + (statusFilter != null ? " — " + statusFilter : "")
                + (dateFilter   != null ? " — le " + dateFilter : "")
                + " (" + all.size() + ")";

            StringBuilder html = new StringBuilder();
            html.append("<p><strong>").append(title).append("</strong></p>");
            html.append("<div style='overflow-x:auto'><table style='width:100%;border-collapse:collapse;font-size:12px'>");
            html.append("<thead><tr style='background:#E63020;color:#fff'>");
            for (String h : new String[]{"ID","Type","Statut","Partie","Date demande","Date approbation"})
                html.append("<th style='padding:6px 8px;white-space:nowrap'>").append(h).append("</th>");
            html.append("</tr></thead><tbody>");
            for (int i = 0; i < all.size(); i++) {
                var d = all.get(i);
                String bg = i % 2 == 0 ? "#fff" : "#fff8f7";
                html.append("<tr style='background:").append(bg).append("'>");
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(d.getId()).append("</td>");
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(d.getType() != null ? d.getType().name() : "-").append("</td>");
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(statusBadge(d.getStatus() != null ? d.getStatus().name() : "-")).append("</td>");
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(resolvePartie(d)).append("</td>");
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(d.getDateDemande() != null ? d.getDateDemande().format(DATE_ONLY) : "-").append("</td>");
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(d.getDateApprobation() != null ? d.getDateApprobation().format(DATE_ONLY) : "-").append("</td>");
                html.append("</tr>");
            }
            html.append("</tbody></table></div>");
            return html.toString();
        } catch (Exception e) {
            log.error("buildMesDemandesTable", e);
            return "<p>Erreur lors de la récupération de vos demandes.</p>";
        }
    }

    private String buildDemandesStats() {
        try {
            var all = demandeRepository.findAllWithAssociations();
            Map<String,Long> byStatus = new LinkedHashMap<>(), byType = new LinkedHashMap<>();
            for (var d : all) {
                byStatus.merge(d.getStatus() != null ? d.getStatus().name() : "INCONNU", 1L, Long::sum);
                byType.merge(d.getType()   != null ? d.getType().name()   : "INCONNU", 1L, Long::sum);
            }
            StringBuilder html = new StringBuilder();
            html.append("<p><strong>Statistiques des demandes (").append(all.size()).append(" au total)</strong></p>");
            html.append("<div style='display:flex;gap:16px;flex-wrap:wrap'>");
            html.append("<div><p style='font-weight:600;margin-bottom:6px'>Par statut</p><table style='border-collapse:collapse;font-size:12px'>");
            byStatus.forEach((k,v) -> html.append("<tr><td style='padding:4px 8px;border-bottom:1px solid #f0f0ec'>").append(statusBadge(k))
                .append("</td><td style='padding:4px 8px;font-weight:700;border-bottom:1px solid #f0f0ec'>").append(v).append("</td></tr>"));
            html.append("</table></div>");
            html.append("<div><p style='font-weight:600;margin-bottom:6px'>Par type</p><table style='border-collapse:collapse;font-size:12px'>");
            byType.forEach((k,v) -> html.append("<tr><td style='padding:4px 8px;border-bottom:1px solid #f0f0ec'>").append(k)
                .append("</td><td style='padding:4px 8px;font-weight:700;border-bottom:1px solid #f0f0ec'>").append(v).append("</td></tr>"));
            html.append("</table></div></div>");
            return html.toString();
        } catch (Exception e) { return "<p>Erreur statistiques.</p>"; }
    }

    private String buildUsersTable(String roleFilter) {
        try {
            var all = userRepository.findAll();
            if (roleFilter != null) all = all.stream().filter(u -> u.getRole() != null && u.getRole().name().equals(roleFilter)).toList();
            if (all.isEmpty()) return "<p>Aucun utilisateur trouvé.</p>";
            StringBuilder html = new StringBuilder();
            html.append("<p><strong>Utilisateurs (").append(all.size()).append(")</strong></p>");
            html.append("<div style='overflow-x:auto'><table style='width:100%;border-collapse:collapse;font-size:12px'>");
            html.append("<thead><tr style='background:#E63020;color:#fff'><th style='padding:6px 8px'>Nom</th><th style='padding:6px 8px'>Prénom</th><th style='padding:6px 8px'>Email</th><th style='padding:6px 8px'>Rôle</th></tr></thead><tbody>");
            for (int i = 0; i < all.size(); i++) {
                var u = all.get(i); String bg = i%2==0?"#fff":"#fff8f7";
                html.append("<tr style='background:").append(bg).append("'>")
                    .append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(u.getNom()!=null?u.getNom():"-").append("</td>")
                    .append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(u.getPrenom()!=null?u.getPrenom():"-").append("</td>")
                    .append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(u.getEmail()!=null?u.getEmail():"-").append("</td>")
                    .append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(u.getRole()!=null?u.getRole().name():"-").append("</td></tr>");
            }
            html.append("</tbody></table></div>");
            return html.toString();
        } catch (Exception e) { return "<p>Erreur utilisateurs.</p>"; }
    }

    private String buildUsersStats() {
        try {
            var all = userRepository.findAll();
            Map<String,Long> byRole = new LinkedHashMap<>();
            all.forEach(u -> byRole.merge(u.getRole()!=null?u.getRole().name():"INCONNU",1L,Long::sum));
            StringBuilder html = new StringBuilder();
            html.append("<p><strong>").append(all.size()).append(" utilisateurs au total</strong></p>");
            html.append("<table style='border-collapse:collapse;font-size:12px'>");
            byRole.forEach((k,v)->html.append("<tr><td style='padding:4px 8px;border-bottom:1px solid #f0f0ec'>").append(k)
                .append("</td><td style='padding:4px 8px;font-weight:700;border-bottom:1px solid #f0f0ec'>").append(v).append("</td></tr>"));
            html.append("</table>"); return html.toString();
        } catch (Exception e) { return "<p>Erreur.</p>"; }
    }

    private String buildAgencesTable() {
        try {
            var all = agenceRepository.findAll();
            if (all.isEmpty()) return "<p>Aucune agence trouvée.</p>";
            return buildRefTable("Agences", all,
                new String[]{"Code","Nom","Direction","Statut"},
                e -> { Agence a = (Agence)e; return new String[]{a.getCodeAgence(), a.getNom(), a.getDirection(), a.getStatus() != null ? a.getStatus().name() : "-"}; });
        } catch (Exception e) { return "<p>Erreur agences.</p>"; }
    }

    private String buildAgencesByUser(String name) {
        try {
            String nf = name.toLowerCase();
            var agences = demandeRepository.findAllWithAssociations().stream()
                .filter(d -> d.getUser() != null && d.getAgence() != null && (
                    (d.getUser().getNom()    != null && d.getUser().getNom().toLowerCase().contains(nf)) ||
                    (d.getUser().getPrenom() != null && d.getUser().getPrenom().toLowerCase().contains(nf))
                ))
                .map(d -> d.getAgence())
                .distinct()
                .toList();
            if (agences.isEmpty())
                return "<p>Aucune agence trouvée pour les demandes créées par <strong>" + name + "</strong>.</p>";
            return buildRefTable("Agences des demandes de " + name, agences,
                new String[]{"Code","Nom","Direction","Statut"},
                e -> { Agence a = (Agence)e; return new String[]{a.getCodeAgence(), a.getNom(), a.getDirection(), a.getStatus() != null ? a.getStatus().name() : "-"}; });
        } catch (Exception e) { return "<p>Erreur : " + e.getMessage() + "</p>"; }
    }

    private String buildClientsTable() {
        try {
            var all = clientRepository.findAll();
            if (all.isEmpty()) return "<p>Aucun client trouvé.</p>";
            int limit = Math.min(all.size(), 20);
            StringBuilder html = new StringBuilder();
            html.append("<p><strong>Clients (").append(all.size()).append(" au total — ").append(limit).append(" premiers)</strong></p>");
            html.append("<div style='overflow-x:auto'><table style='width:100%;border-collapse:collapse;font-size:12px'>");
            html.append("<thead><tr style='background:#E63020;color:#fff'><th style='padding:6px 8px'>Nom</th><th style='padding:6px 8px'>Prénom</th><th style='padding:6px 8px'>Email</th><th style='padding:6px 8px'>Téléphone</th><th style='padding:6px 8px'>Profession</th></tr></thead><tbody>");
            for (int i = 0; i < limit; i++) {
                var c = all.get(i); String bg = i%2==0?"#fff":"#fff8f7";
                html.append("<tr style='background:").append(bg).append("'>")
                    .append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(c.getNom()!=null?c.getNom():"-").append("</td>")
                    .append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(c.getPrenom()!=null?c.getPrenom():"-").append("</td>")
                    .append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(c.getEmail()!=null?c.getEmail():"-").append("</td>")
                    .append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(c.getTelephone()!=null?c.getTelephone():"-").append("</td>")
                    .append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(c.getProfession()!=null?c.getProfession():"-").append("</td></tr>");
            }
            html.append("</tbody></table></div>"); return html.toString();
        } catch (Exception e) { return "<p>Erreur clients.</p>"; }
    }

    private String buildRendezVousTable() {
        try {
            var all = rendezVousRepository.findAll();
            if (all.isEmpty()) return "<p>Aucun rendez-vous trouvé.</p>";
            StringBuilder html = new StringBuilder();
            html.append("<p><strong>Rendez-vous (").append(all.size()).append(")</strong></p>");
            html.append("<div style='overflow-x:auto'><table style='width:100%;border-collapse:collapse;font-size:12px'>");
            html.append("<thead><tr style='background:#E63020;color:#fff'><th style='padding:6px 8px'>Client</th><th style='padding:6px 8px'>Date</th><th style='padding:6px 8px'>Heure</th><th style='padding:6px 8px'>Type</th><th style='padding:6px 8px'>Statut</th></tr></thead><tbody>");
            for (int i = 0; i < all.size(); i++) {
                var r = all.get(i); String bg = i%2==0?"#fff":"#fff8f7";
                html.append("<tr style='background:").append(bg).append("'>")
                    .append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(r.getClientNom()+" "+r.getClientPrenom()).append("</td>")
                    .append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(r.getDateRendezVous()!=null?r.getDateRendezVous():"-").append("</td>")
                    .append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(r.getHeureRendezVous()!=null?r.getHeureRendezVous():"-").append("</td>")
                    .append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(r.getTypeRendezVous()!=null?r.getTypeRendezVous():"-").append("</td>")
                    .append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(r.getStatus()!=null?r.getStatus():"-").append("</td></tr>");
            }
            html.append("</tbody></table></div>"); return html.toString();
        } catch (Exception e) { return "<p>Erreur rendez-vous.</p>"; }
    }

    private String buildSimpleStat(String entity, long count) {
        return "<p>Il y a actuellement <strong>" + count + " " + entity + "</strong> dans la base de données.</p>";
    }

    private String statusBadge(String status) {
        String color;
        if (status.equals("ATTENTE"))          color = "#F5A800";
        else if (status.equals("REJETE"))      color = "#E63020";
        else if (status.startsWith("VALIDE"))  color = "#22c55e";
        else                                   color = "#6b7280";
        return "<span style='background:"+color+";color:#fff;padding:2px 6px;border-radius:4px;font-size:11px;white-space:nowrap'>"+status+"</span>";
    }

    private String resolvePartie(Demande d) {
        if (d.getAgence()     != null) return "Agence: "     + d.getAgence().getNom();
        if (d.getProduit()    != null) return "Produit: "    + d.getProduit().getLibelle();
        if (d.getOperation()  != null) return "Opération: "  + d.getOperation().getLibelle();
        if (d.getSpecialite() != null) return "Spécialité: " + d.getSpecialite().getLibelle();
        if (d.getMarche()     != null) return "Marché: "     + d.getMarche().getLibelle();
        if (d.getSegment()    != null) return "Segment: "    + d.getSegment().getLibelle();
        return "-";
    }

    // ════════════════════════════════════════════════════════════════════════════
    // OPENROUTER (fallback)
    // ════════════════════════════════════════════════════════════════════════════

    private String buildSystemPrompt() {
        return "Tu es l'assistant de l'application Workflow Attijari Bank.\n"
            + "Tu réponds UNIQUEMENT aux questions sur l'application (rôles, circuit validation, fonctionnement).\n"
            + "Si la question n'est pas liée à l'application réponds : 'Je suis spécialisé uniquement pour l'application Workflow Attijari Bank.'\n"
            + "Rôles : PROFIL_METIER, VALIDATEUR_STRUCTURE, ADMIN_VERIFICATEUR, ADMIN_APPROBATEUR.\n"
            + "Circuit : ATTENTE → VALIDE_VERIFICATEUR_STRUCTURE → VALIDE_ADMIN_VERIFICATEUR → VALIDE_ADMIN_APPROBATEUR → VALIDE.\n"
            + "Réponds en français, de façon concise et professionnelle.";
    }

    @SuppressWarnings("unchecked")
    private String callOpenRouter(List<Map<String, String>> messages) {
        RestTemplate restTemplate = new RestTemplate();
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Authorization", "Bearer " + API_KEY);
        headers.set("HTTP-Referer", "http://localhost:4200");
        headers.set("X-Title", "Attijari Workflow Chatbot");
        for (String model : MODELS) {
            try {
                Map<String, Object> body = Map.of("model", model, "messages", messages, "max_tokens", 512, "temperature", 0.7);
                HttpEntity<Map<String, Object>> req = new HttpEntity<>(body, headers);
                ResponseEntity<Map> res = restTemplate.postForEntity(OPENROUTER_URL, req, Map.class);
                if (res.getStatusCode().is2xxSuccessful() && res.getBody() != null) {
                    var choices = (List<Map<String,Object>>) res.getBody().get("choices");
                    if (choices != null && !choices.isEmpty()) {
                        var msg = (Map<String,String>) choices.get(0).get("message");
                        return msg.get("content").trim();
                    }
                }
            } catch (Exception e) { log.warn("Modèle {} échoué: {}", model, e.getMessage()); }
        }
        return "Je suis temporairement indisponible. Veuillez réessayer.";
    }
}
