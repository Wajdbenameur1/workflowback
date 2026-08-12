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
    private final ClientService        clientService;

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
        return chat(sessionId, userMessage, null, null);
    }

    public Map<String, String> chat(String sessionId, String userMessage, Long userId, String userRole) {
        if (sessionId == null || !sessions.containsKey(sessionId)) {
            sessionId = UUID.randomUUID().toString();
            sessions.put(sessionId, new ArrayList<>());
        }
        List<Map<String, String>> history = sessions.get(sessionId);
        String q = userMessage.toLowerCase().trim();

        // ── PROFIL_METIER : accès restreint à ses propres demandes ──────────
        if ("PROFIL_METIER".equals(userRole)) {
            return handleProfilMetierChat(sessionId, history, q, userMessage, userId);
        }

        // ── VALIDATEUR_STRUCTURE : ses demandes + demandes à valider ─────────
        if ("VALIDATEUR_STRUCTURE".equals(userRole)) {
            return handleValidateurStructureChat(sessionId, history, q, userMessage, userId);
        }

        // ── ADMIN_VERIFICATEUR : demandes à vérifier uniquement ──────────────
        if ("ADMIN_VERIFICATEUR".equals(userRole)) {
            return handleAdminVerificateurChat(sessionId, history, q, userMessage, userId);
        }

        // ── "mes demandes" → filtre par userId connecté ──────────────────────
        boolean isMesDemandes = userId != null && (
            q.startsWith("mes demande") || q.startsWith("ma demande") ||
            q.contains(" mes demandes") || q.contains(" ma demande")
        ) && !matches(q, "par ") && !matches(q, "admin") && !matches(q, "approbateur") && !matches(q, "verificateur");

        if (isMesDemandes) {
            String statusFilter = null;
            if (matches(q, "attente"))                              statusFilter = "ATTENTE";
            else if (matches(q, "rejet") || matches(q, "refus"))   statusFilter = "REJETE";
            else if (matches(q, "valid") || matches(q, "approuv")) statusFilter = "VALIDE_ADMIN_APPROBATEUR";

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

    /** Chat restreint pour VALIDATEUR_STRUCTURE */
    private Map<String, String> handleValidateurStructureChat(String sessionId,
            List<Map<String, String>> history, String q, String userMessage, Long userId) {

        String reply;

        if (matches(q, "demande")) {
            String statusFilter = null;
            if (matches(q, "attente"))                              statusFilter = "ATTENTE";
            else if (matches(q, "rejet") || matches(q, "refus"))   statusFilter = "REJETE";
            else if (matches(q, "valid") || matches(q, "approuv")) statusFilter = "VALIDE_ADMIN_APPROBATEUR";

            if (matches(q, "combien") || matches(q, "nombre") || matches(q, "stats")) {
                reply = buildMesDemandesStats(userId);
            } else if (matches(q, "mes ") || q.startsWith("mes ") || matches(q, "ma ")) {
                String dateFilter = extractDateFromQuestion(q);
                String dateField  = (matches(q, "approuv") || matches(q, "approbation")) ? "approbation" : "demande";
                reply = buildMesDemandesTable(userId, statusFilter, dateFilter, dateField);
            } else {
                // Accès aux demandes à valider (ATTENTE)
                String dateFilter = extractDateFromQuestion(q);
                String dateField  = (matches(q, "approuv") || matches(q, "approbation")) ? "approbation" : "demande";
                reply = buildDemandesTable(statusFilter != null ? statusFilter : "ATTENTE",
                        null, null, false, dateFilter, dateField);
            }
        } else if (matches(q, "comment") || matches(q, "aide") || matches(q, "circuit")) {
            List<Map<String, String>> msgs = new ArrayList<>();
            msgs.add(Map.of("role", "system", "content",
                "Tu es l'assistant pour un Validateur Structure de l'application Workflow Attijari Bank. " +
                "Réponds UNIQUEMENT sur : valider des demandes, créer des demandes, suivre ses demandes, le circuit de validation. " +
                "Réponds en français de façon concise."));
            msgs.add(Map.of("role", "user", "content", userMessage));
            reply = callOpenRouter(msgs);
        } else {
            reply = "<p>En tant que Validateur Structure, je peux vous aider sur :<br>" +
                    "• <strong>Vos demandes</strong> : « mes demandes », « demandes en attente »<br>" +
                    "• <strong>Statistiques</strong> : « combien de demandes j'ai »<br>" +
                    "• <strong>Guide</strong> : « comment valider une demande »</p>";
        }

        history.add(Map.of("role", "user", "content", userMessage));
        history.add(Map.of("role", "assistant", "content", reply));
        return Map.of("sessionId", sessionId, "reponse", reply);
    }

    /** Chat restreint pour ADMIN_VERIFICATEUR */
    private Map<String, String> handleAdminVerificateurChat(String sessionId,
            List<Map<String, String>> history, String q, String userMessage, Long userId) {

        String reply;

        if (matches(q, "demande")) {
            // Admin vérificateur voit les demandes à vérifier + ses stats
            String statusFilter = null;
            if (matches(q, "attente") || matches(q, "verif") || matches(q, "à vérifier"))
                statusFilter = "VALIDE_VERIFICATEUR_STRUCTURE";
            else if (matches(q, "rejet") || matches(q, "refus"))
                statusFilter = "REJETE";
            else if (matches(q, "valid") || matches(q, "approuv"))
                statusFilter = "VALIDE_ADMIN_VERIFICATEUR";

            if (matches(q, "combien") || matches(q, "nombre") || matches(q, "stats")) {
                reply = buildDemandesStats();
            } else {
                String name = extractNameFromQuestion(q);
                String dateFilter = extractDateFromQuestion(q);
                String dateField  = (matches(q, "approuv") || matches(q, "approbation")) ? "approbation" : "demande";
                reply = buildDemandesTable(statusFilter, null, name, false, dateFilter, dateField);
            }
        } else if (matches(q, "comment") || matches(q, "aide") || matches(q, "circuit")) {
            List<Map<String, String>> msgs = new ArrayList<>();
            msgs.add(Map.of("role", "system", "content",
                "Tu es l'assistant pour un Admin Vérificateur de l'application Workflow Attijari Bank. " +
                "Réponds UNIQUEMENT sur : vérifier des demandes, le circuit de validation, les demandes à traiter. " +
                "Réponds en français de façon concise."));
            msgs.add(Map.of("role", "user", "content", userMessage));
            reply = callOpenRouter(msgs);
        } else {
            reply = "<p>En tant qu'Admin Vérificateur, je peux vous aider sur :<br>" +
                    "• <strong>Demandes à vérifier</strong> : « demandes à vérifier », « demandes en attente de vérification »<br>" +
                    "• <strong>Statistiques</strong> : « combien de demandes »<br>" +
                    "• <strong>Filtres</strong> : « demandes rejetées », « demandes validées »</p>";
        }

        history.add(Map.of("role", "user", "content", userMessage));
        history.add(Map.of("role", "assistant", "content", reply));
        return Map.of("sessionId", sessionId, "reponse", reply);
    }
    private Map<String, String> handleProfilMetierChat(String sessionId,
            List<Map<String, String>> history, String q, String userMessage, Long userId) {

        String reply;

        if (matches(q, "demande")) {
            if (matches(q, "combien") || matches(q, "nombre") || matches(q, "stats")) {
                reply = buildMesDemandesStats(userId);
            } else {
                String statusFilter = null;
                if (matches(q, "attente"))                              statusFilter = "ATTENTE";
                else if (matches(q, "rejet") || matches(q, "refus"))   statusFilter = "REJETE";
                else if (matches(q, "valid") || matches(q, "approuv")) statusFilter = "VALIDE_ADMIN_APPROBATEUR";
                String dateFilter = extractDateFromQuestion(q);
                String dateField  = (matches(q, "approuv") || matches(q, "approbation")) ? "approbation" : "demande";
                reply = buildMesDemandesTable(userId, statusFilter, dateFilter, dateField);
            }
        } else if (matches(q, "comment") || matches(q, "aide") || matches(q, "circuit") || matches(q, "créer") || matches(q, "creer")) {
            List<Map<String, String>> msgs = new ArrayList<>();
            msgs.add(Map.of("role", "system", "content",
                "Tu es l'assistant de l'application Workflow Attijari Bank pour un Profil Métier. " +
                "Réponds UNIQUEMENT sur : créer une demande, suivre ses demandes, le circuit de validation. " +
                "Ne donne PAS d'info sur d'autres utilisateurs, agences, clients ou données admin. " +
                "Réponds en français, de façon concise."));
            msgs.add(Map.of("role", "user", "content", userMessage));
            reply = callOpenRouter(msgs);
        } else {
            reply = "<p>En tant que Profil Métier, je peux vous aider sur :<br>" +
                    "• <strong>Vos demandes</strong> : « mes demandes », « mes demandes en attente »<br>" +
                    "• <strong>Statistiques</strong> : « combien de demandes j'ai »<br>" +
                    "• <strong>Guide</strong> : « comment créer une demande »</p>";
        }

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

            // ── Détection du type (AJOUT / MODIFICATION / SUPPRESSION) ────────
            String typeFilter = null;
            if (matches(q, "ajout") || matches(q, "d'ajout") || matches(q, "creation") || matches(q, "création"))
                typeFilter = "AJOUT";
            else if (matches(q, "modification") || matches(q, "modif"))
                typeFilter = "MODIFICATION";
            else if (matches(q, "suppression") || matches(q, "supprim"))
                typeFilter = "SUPPRESSION";

            // ── Détection du statut ────────────────────────────────────────────
            String statusFilter = null;
            if (matches(q, "attente"))                              statusFilter = "ATTENTE";
            else if (matches(q, "rejet") || matches(q, "refus"))   statusFilter = "REJETE";
            else if (matches(q, "valid") || matches(q, "approuv")) statusFilter = "VALIDE";

            // ── Détection rôle validateur ────────────────────────────────────
            boolean filtreParRole = false;
            if (q.contains("admin approbateur") || q.contains("approbateur")) {
                statusFilter = "VALIDE_ADMIN_APPROBATEUR"; filtreParRole = true;
            } else if (q.contains("admin verificateur") || q.contains("vérificateur") || q.contains("verificateur")) {
                statusFilter = "VALIDE_ADMIN_VERIFICATEUR"; filtreParRole = true;
            } else if (q.contains("validateur structure") || (q.contains("structure") && matches(q, "valid"))) {
                statusFilter = "VALIDE_VERIFICATEUR_STRUCTURE"; filtreParRole = true;
            }

            // ── Extraction nom personne ───────────────────────────────────────
            String name = filtreParRole ? null : extractNameFromQuestion(q);
            String dateFilter = extractDateFromQuestion(q);
            String dateField  = (matches(q, "approuv") || matches(q, "approbation")) ? "approbation" : "demande";

            // "validées/approuvées par X" → filtre sur adminApprobateur ou validateurStructure
            // "de X" / "créées par X" → filtre sur le créateur
            boolean validatedBy = !filtreParRole && name != null &&
                (matches(q, "valid") || matches(q, "approuv")) &&
                q.contains("par " + name.toLowerCase());

            return buildDemandesTable(statusFilter, typeFilter, name, validatedBy, dateFilter, dateField);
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

        // ── ANOMALIES D'UN CLIENT SPÉCIFIQUE ────────────────────────────────────
        if (matches(q, "anomalie")) {
            // Extraire le nom après mots-clés
            String name = null;
            // Chercher dans l'ordre de priorité
            String[][] triggerPairs = {
                {"anomalie de ", ""},
                {"anomalies de ", ""},
                {"anomalie du client ", ""},
                {"anomalies du client ", ""},
                {"anomalie pour ", ""},
                {"anomalies pour ", ""},
                {" de ", "anomalie"}, // "les anomalies de X" → vérifier que "anomalie" est avant "de"
            };
            for (String[] pair : triggerPairs) {
                String trigger = pair[0];
                int idx = q.indexOf(trigger);
                if (idx != -1) {
                    // Vérifier que le contexte est bon (ex: "anomalie" doit précéder "de")
                    if (pair.length > 1 && !pair[1].isEmpty()) {
                        int ctxIdx = q.indexOf(pair[1]);
                        if (ctxIdx == -1 || ctxIdx >= idx) continue;
                    }
                    String candidate = q.substring(idx + trigger.length()).trim()
                        .replaceAll("[?!.]$", "").trim();
                    if (candidate.length() >= 2) { name = candidate; break; }
                }
            }
            if (name != null) return buildClientAnomaliesTable(name);
            return buildAllAnomaliesSummary();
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

    private String buildDemandesTable(String statusFilter, String typeFilter, String nameFilter, boolean validatedBy, String dateFilter, String dateField) {
        try {
            var all = demandeRepository.findAllWithAssociations();

            if (statusFilter != null) {
                final String sf = statusFilter;
                all = all.stream().filter(d -> d.getStatus() != null &&
                    (sf.contains("_") ? d.getStatus().name().equals(sf) : d.getStatus().name().contains(sf))
                ).toList();
            }

            if (typeFilter != null) {
                final String tf = typeFilter;
                all = all.stream().filter(d -> d.getType() != null && d.getType().name().equals(tf)).toList();
            }

            if (nameFilter != null && !nameFilter.isBlank()) {
                final String nf = nameFilter.toLowerCase();
                if (validatedBy) {
                    String[] nameParts = nf.split("\\s+");

                    // Chercher les admin approbateurs dont le nom correspond (fallback anciennes demandes)
                    var matchingApprobateurIds = userRepository.findAll()
                        .stream()
                        .filter(u -> u.getRole() == tn.attijari.workflowback.entity.Enum.RoleType.ADMIN_APPROBATEUR)
                        .filter(u -> {
                            String full = ((u.getNom() != null ? u.getNom() : "") + " "
                                + (u.getPrenom() != null ? u.getPrenom() : "")).toLowerCase();
                            for (String p : nameParts) { if (!full.contains(p)) return false; }
                            return true;
                        })
                        .map(u -> u.getId())
                        .toList();

                    all = all.stream().filter(d -> {
                        String[] parts = nf.split("\\s+");

                        // Helper : vérifie que tous les mots du nom sont dans le nom complet
                        java.util.function.BiFunction<String, String, Boolean> nameMatch = (nom, prenom) -> {
                            String full = ((nom != null ? nom : "") + " " + (prenom != null ? prenom : "")).toLowerCase();
                            for (String p : parts) { if (!full.contains(p)) return false; }
                            return true;
                        };

                        // 1. adminApprobateur renseigné
                        if (d.getAdminApprobateur() != null &&
                            nameMatch.apply(d.getAdminApprobateur().getNom(), d.getAdminApprobateur().getPrenom()))
                            return true;

                        // 2. adminVerificateur renseigné
                        if (d.getAdminVerificateur() != null &&
                            nameMatch.apply(d.getAdminVerificateur().getNom(), d.getAdminVerificateur().getPrenom()))
                            return true;

                        // 3. validateurStructure renseigné
                        if (d.getValidateurStructure() != null &&
                            nameMatch.apply(d.getValidateurStructure().getNom(), d.getValidateurStructure().getPrenom()))
                            return true;

                        // 4. Fallback anciennes demandes VALIDE_ADMIN_APPROBATEUR sans approbateur renseigné
                        if (d.getAdminApprobateur() == null &&
                            d.getStatus() == tn.attijari.workflowback.entity.Enum.DemandeStatus.VALIDE_ADMIN_APPROBATEUR &&
                            !matchingApprobateurIds.isEmpty())
                            return true;

                        return false;
                    }).toList();
                } else {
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
                    case "VALIDE_ADMIN_APPROBATEUR"      -> "Approuvées par Admin Approbateur";
                    case "VALIDE_ADMIN_VERIFICATEUR"     -> "Vérifiées par Admin Vérificateur";
                    case "VALIDE_VERIFICATEUR_STRUCTURE" -> "Validées par Validateur Structure";
                    default        -> statusFilter;
                };

            String personLabel = nameFilter != null
                ? (validatedBy ? "validées par " + nameFilter : "de " + nameFilter)
                : null;

            String title = (personLabel != null ? "Demandes " + personLabel : "Toutes les demandes")
                + (typeFilter   != null ? " — type " + typeFilter : "")
                + (statusLabel  != null ? " — " + statusLabel : "")
                + (dateFilter   != null ? " — " + ("approbation".equals(dateField) ? "approuvées le " : "créées le ") + dateFilter : "")
                + " (" + all.size() + ")";

            StringBuilder html = new StringBuilder();
            html.append("<p><strong>").append(title).append("</strong></p>");
            html.append("<div style='overflow-x:auto'><table style='width:100%;border-collapse:collapse;font-size:12px'>");
            html.append("<thead><tr style='background:#E63020;color:#fff'>");
            for (String h : new String[]{"ID","Type","Statut","Partie","Créé par","Validé par","Vérifié par","Approuvé par","Date demande","Date approbation"})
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
                String validator  = d.getValidateurStructure() != null
                    ? d.getValidateurStructure().getPrenom() + " " + d.getValidateurStructure().getNom() : "-";
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(validator).append("</td>");
                String verif = d.getAdminVerificateur() != null
                    ? d.getAdminVerificateur().getPrenom() + " " + d.getAdminVerificateur().getNom() : "-";
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(verif).append("</td>");
                String approb = d.getAdminApprobateur() != null
                    ? d.getAdminApprobateur().getPrenom() + " " + d.getAdminApprobateur().getNom() : "-";
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(approb).append("</td>");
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

    private String buildMesDemandesStats(Long userId) {
        try {
            List<Demande> all = userId != null ? demandeRepository.findByUserId(userId) : List.of();
            if (all.isEmpty()) return "<p>Vous n'avez aucune demande.</p>";
            Map<String,Long> byStatus = new LinkedHashMap<>();
            for (Demande d : all) byStatus.merge(d.getStatus() != null ? d.getStatus().name() : "INCONNU", 1L, Long::sum);
            StringBuilder html = new StringBuilder();
            html.append("<p><strong>Mes demandes (").append(all.size()).append(" au total)</strong></p>");
            html.append("<table style='border-collapse:collapse;font-size:12px'>");
            byStatus.forEach((k,v) -> html.append("<tr>").append("<td style='padding:4px 8px;border-bottom:1px solid #f0f0ec'>")
                .append(statusBadge(k)).append("</td><td style='padding:4px 8px;font-weight:700;border-bottom:1px solid #f0f0ec'>")
                .append(v).append("</td></tr>"));
            html.append("</table>");
            return html.toString();
        } catch (Exception e) { return "<p>Erreur statistiques.</p>"; }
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
            html.append("<p><strong>Clients (").append(all.size()).append(" au total — ").append(limit).append(" affichés)</strong></p>");
            html.append("<div style='overflow-x:auto'><table style='width:100%;border-collapse:collapse;font-size:12px'>");
            html.append("<thead><tr style='background:#E63020;color:#fff'>");
            for (String h : new String[]{"Nom","Prénom","Email","Téléphone","Genre","Nationalité","CIN","Profession","État"})
                html.append("<th style='padding:6px 8px;white-space:nowrap'>").append(h).append("</th>");
            html.append("</tr></thead><tbody>");
            for (int i = 0; i < limit; i++) {
                var c = all.get(i);
                String bg = i % 2 == 0 ? "#fff" : "#fff8f7";
                html.append("<tr style='background:").append(bg).append("'>");
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(c.getNom() != null ? c.getNom() : "-").append("</td>");
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(c.getPrenom() != null ? c.getPrenom() : "-").append("</td>");
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(c.getEmail() != null ? c.getEmail() : "-").append("</td>");
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(c.getTelephone() != null ? c.getTelephone() : "-").append("</td>");
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(c.getGenre() != null ? c.getGenre() : "-").append("</td>");
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(c.getNationalite() != null ? c.getNationalite() : "-").append("</td>");
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(c.getCin()).append("</td>");
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(c.getProfession() != null ? c.getProfession() : "-").append("</td>");
                html.append("<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>").append(c.getEtat() != null ? c.getEtat().name() : "-").append("</td>");
                html.append("</tr>");
            }
            html.append("</tbody></table></div>");
            return html.toString();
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

    @SuppressWarnings("unchecked")
    private String buildClientAnomaliesTable(String name) {
        try {
            String nf = name.toLowerCase().trim();
            String[] nameParts = nf.split("\\s+");

            // 1. Trouver les clients correspondants en BDD
            var matchingClients = clientRepository.findAll().stream().filter(c -> {
                String nom    = (c.getNom()    != null ? c.getNom()    : "").toLowerCase();
                String prenom = (c.getPrenom() != null ? c.getPrenom() : "").toLowerCase();
                for (String part : nameParts) {
                    if (!nom.contains(part) && !prenom.contains(part)) return false;
                }
                return true;
            }).toList();

            if (matchingClients.isEmpty())
                return "<p>Aucun client trouvé avec le nom <strong>" + name + "</strong>.</p>";

            // 2. Appeler l'API de détection d'anomalies
            Map<String, Object> data = null;
            try {
                RestTemplate rt = new RestTemplate();
                data = rt.getForObject("http://localhost:8081/api/clients/anomalies?contamination=0.05", Map.class);
            } catch (Exception ex) {
                log.warn("API anomalies indisponible, fallback local: {}", ex.getMessage());
            }

            // Fallback : calculer localement si API indisponible
            if (data == null) {
                data = (Map<String, Object>) clientService.analyserClientsBaseDeDonnees(0.05f);
            }

            List<Map<String, Object>> allClients = (List<Map<String, Object>>) data.get("clients");

            StringBuilder html = new StringBuilder();

            for (var client : matchingClients) {
                String clientFullName = (client.getNom() != null ? client.getNom() : "") + " "
                    + (client.getPrenom() != null ? client.getPrenom() : "");

                // Chercher anomalies par ID client
                List<Map<String, Object>> anomalies = new ArrayList<>();
                if (allClients != null) {
                    for (var ac : allClients) {
                        Object idObj = ac.get("ID");
                        if (idObj != null && client.getId() != null) {
                            long acId = Long.parseLong(idObj.toString());
                            if (acId == client.getId()) {
                                Object detail = ac.get("anomalies_detail");
                                if (detail instanceof List) {
                                    anomalies = (List<Map<String, Object>>) detail;
                                }
                                break;
                            }
                        }
                    }
                }

                html.append("<p><strong>Anomalies de ").append(clientFullName.trim()).append("</strong> ");
                if (anomalies.isEmpty()) {
                    html.append("<span style='background:#22c55e;color:#fff;padding:2px 8px;border-radius:12px;font-size:11px'>✅ Aucune anomalie</span></p>");
                    continue;
                }
                html.append("<span style='background:#E63020;color:#fff;padding:2px 8px;border-radius:12px;font-size:11px'>")
                    .append(anomalies.size()).append(" anomalie(s)</span></p>");

                html.append("<div style='overflow-x:auto'><table style='width:100%;border-collapse:collapse;font-size:12px'>");
                html.append("<thead><tr style='background:linear-gradient(135deg,#1A1A1A,#E63020)'>");
                html.append("<th style='padding:7px 10px;color:#fff;font-weight:600'>Champ</th>");
                html.append("<th style='padding:7px 10px;color:#fff;font-weight:600'>Valeur</th>");
                html.append("<th style='padding:7px 10px;color:#fff;font-weight:600'>Problème détecté</th>");
                html.append("</tr></thead><tbody>");
                for (int i = 0; i < anomalies.size(); i++) {
                    var a = anomalies.get(i);
                    String bg = i % 2 == 0 ? "#fff" : "#fff8f7";
                    html.append("<tr style='background:").append(bg).append("'>");
                    html.append("<td style='padding:6px 10px;border-bottom:1px solid #f0f0ec;font-weight:600;white-space:nowrap'>")
                        .append(String.valueOf(a.getOrDefault("Colonne", "-"))).append("</td>");
                    html.append("<td style='padding:6px 10px;border-bottom:1px solid #f0f0ec;color:#E63020'>")
                        .append(String.valueOf(a.getOrDefault("Valeur", "-"))).append("</td>");
                    html.append("<td style='padding:6px 10px;border-bottom:1px solid #f0f0ec'>")
                        .append(String.valueOf(a.getOrDefault("Raison", "-"))).append("</td>");
                    html.append("</tr>");
                }
                html.append("</tbody></table></div>");
            }
            return html.toString();
        } catch (Exception e) {
            log.error("buildClientAnomaliesTable", e);
            return "<p>Erreur lors de la récupération des anomalies : " + e.getMessage() + "</p>";
        }
    }

    @SuppressWarnings("unchecked")
    private String buildAllAnomaliesSummary() {
        try {
            Object result = clientService.analyserClientsBaseDeDonnees(0.05f);
            if (!(result instanceof Map)) return "<p>Impossible de récupérer les anomalies.</p>";
            Map<String, Object> data = (Map<String, Object>) result;
            int total    = ((Number) data.getOrDefault("nb_clients", 0)).intValue();
            int withAnom = ((Number) data.getOrDefault("nb_clients_avec_anomalie", 0)).intValue();
            int nbAnom   = ((Number) data.getOrDefault("nb_anomalies_total", 0)).intValue();
            return "<p>Sur <strong>" + total + "</strong> clients analysés, "
                + "<strong style='color:#E63020'>" + withAnom + "</strong> ont des anomalies "
                + "(<strong>" + nbAnom + "</strong> anomalies au total). "
                + "Précisez un nom pour voir les anomalies d'un client spécifique.</p>";
        } catch (Exception e) {
            return "<p>Erreur lors de la récupération des anomalies.</p>";
        }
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
