import difflib
import os
import re
import random
import unicodedata
from typing import Any

import psycopg2


INTRO_COUNT = [
    "D'après les données, ",
    "Après vérification, ",
    "Voici la réponse : ",
]
INTRO_LIST = [
    "Voici ce que j'ai trouvé :",
    "Voilà les résultats :",
    "J'ai trouvé ceci :",
    "Voici le détail :",
]

OUT_OF_SCOPE_REPLY = (
    "Je réponds uniquement aux questions concernant l'application Workflow Attijari. "
    "Je peux t'aider sur la connexion, les rôles, les écrans, les demandes, le circuit de validation, "
    "les utilisateurs et les référentiels de l'application."
)

APP_SCOPE_KEYWORDS = [
    "application", "app", "workflow", "connexion", "connecter", "login", "auth", "authentification",
    "mot de passe", "dashboard", "tableau de bord", "page", "ecran", "écran", "menu", "onglet",
    "role", "rôle", "roles", "rôles", "profil", "profil metier", "profil métier",
    "admin verificateur", "admin vérificateur", "admin approbateur", "validateur structure",
    "utilisateur", "utilisateurs", "demande", "demandes", "mes demandes", "validation",
    "valider", "rejeter", "approuver", "statut", "statuts", "notification", "notifications",
    "agence", "agences", "produit", "produits", "operation", "opération", "operations", "opérations",
    "specialite", "spécialité", "specialites", "spécialités", "marche", "marché", "segment",
    "sous segment", "table referentielle", "table référentielle", "chatbot", "assistant",
    # Ajouts pour les questions du guide
    "comment", "comment faire", "aide", "guide", "tutoriel",
    "resume", "résumé", "pourquoi utiliser", "que fait",
    "acceder", "accéder", "ouvrir", "demarrer", "démarrer", "url",
    "se connecter", "reset password", "mot de passe oublie", "mot de passe oublié",
    "quels sont les roles", "quels sont les rôles", "permission", "permissions",
    "page d accueil", "page d'accueil", "stats", "statistiques",
    "creer demande", "créer demande", "nouvelle demande", "faire une demande", "envoyer une demande",
    "suivre demande", "suivi", "historique", "voir etat demande", "voir l'état de ma demande",
    "valider demande", "traiter demande", "rejeter demande", "approuver demande", "demander correction", "correction",
    "modifier profil", "changer mot de passe", "info personnelles", "informations personnelles", "contact",
    "conseil", "conseils", "astuce", "astuces", "utiliser mieux", "meilleur pratique",
    "que peut faire le chatbot", "utiliser le chatbot"
]


def strip_accents(s: str) -> str:
    return "".join(c for c in unicodedata.normalize("NFD", s) if unicodedata.category(c) != "Mn")


def normalize(text: str) -> str:
    return strip_accents(text.lower().strip()).replace("_", " ")


def fuzzy_contains(phrase: str, text: str, threshold: float = 0.82) -> bool:
    phrase_n = normalize(phrase)
    text_n = normalize(text)
    if phrase_n in text_n:
        return True
    phrase_words = phrase_n.split()
    text_words = text_n.split()
    n = len(phrase_words)
    if n == 0 or len(text_words) < n:
        return False
    for i in range(len(text_words) - n + 1):
        window = text_words[i:i + n]
        if all(difflib.SequenceMatcher(None, pw, tw).ratio() >= threshold for pw, tw in zip(phrase_words, window)):
            return True
    return False


class ChatbotEngine:
    def __init__(self, connection=None):
        self.tables = []
        self.connection_error = None
        self._table_aliases = {
            "agence": ["agence", "agences"],
            "marche": ["marche", "marches", "marche", "marches"],
            "operation": ["operation", "operations", "opération", "opérations"],
            "produit": ["produit", "produits"],
            "specialite": ["specialite", "specialites", "spécialité", "spécialités"],
            "demande": ["demande", "demandes"],  # Moved before users to prioritize demande
            "users": ["utilisateur", "utilisateurs", "user", "users", "compte", "comptes"],
            "gestionnaire": ["gestionnaire", "gestionnaires"],
            "notification": ["notification", "notifications"],
            "segment": ["segment", "segments"],
            "sous_segment": ["sous segment", "sous-segment", "sous_segment", "sous segments"],
            "table": ["table", "tables", "table referentielle", "tables référentielles"],
        }
        
        # Check if connection is a valid connection object (not a string or other type)
        if connection is not None and hasattr(connection, 'cursor'):
            self.connection = connection
        else:
            self.connection = self._connect()
            
        if self.connection and hasattr(self.connection, 'cursor'):
            self.tables = self._discover_tables()

    def _connect(self):
        try:
            cfg = self._load_db_config_from_properties()
            conn = psycopg2.connect(**cfg)
            conn.autocommit = True
            return conn
        except Exception as exc:
            self.connection_error = str(exc)
            return None

    def _load_db_config_from_properties(self) -> dict[str, Any]:
        env = os.environ
        if all(env.get(k) for k in ["DB_HOST", "DB_NAME", "DB_USER", "DB_PASSWORD"]):
            return {
                "host": env["DB_HOST"],
                "port": int(env.get("DB_PORT", "5432")),
                "dbname": env["DB_NAME"],
                "user": env["DB_USER"],
                "password": env["DB_PASSWORD"],
                "sslmode": env.get("DB_SSLMODE", "require"),
            }

        prop_path = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "src", "main", "resources", "application.properties"))
        if not os.path.exists(prop_path):
            raise FileNotFoundError(prop_path)

        props: dict[str, str] = {}
        with open(prop_path, "r", encoding="utf-8") as fh:
            for line in fh:
                line = line.strip()
                if not line or line.startswith("#") or "=" not in line:
                    continue
                key, value = line.split("=", 1)
                props[key.strip()] = value.strip()

        jdbc_url = props.get("spring.datasource.url", "")
        if not jdbc_url.startswith("jdbc:postgresql://"):
            raise ValueError(f"Unsupported datasource URL: {jdbc_url}")

        raw = jdbc_url[len("jdbc:postgresql://"):]
        host_port, dbname = raw.split("/", 1)
        if ":" in host_port:
            host, port = host_port.rsplit(":", 1)
        else:
            host, port = host_port, "5432"

        return {
            "host": host,
            "port": int(port),
            "dbname": dbname,
            "user": props.get("spring.datasource.username", "postgres"),
            "password": props.get("spring.datasource.password", ""),
            "sslmode": "require",
        }

    def _discover_tables(self) -> list[str]:
        if not self.connection:
            return []
        with self.connection.cursor() as cur:
            cur.execute(
                """
                SELECT table_name
                FROM information_schema.tables
                WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
                ORDER BY table_name
                """
            )
            return [row[0] for row in cur.fetchall()]

    def _resolve_table(self, question: str) -> str | None:
        q_norm = normalize(question)
        for table, aliases in self._table_aliases.items():
            if any(alias in q_norm for alias in aliases):
                return table
        for table in self.tables:
            if table in q_norm:
                return table
        return None

    def _find_columns(self, table: str) -> list[str]:
        if not self.connection:
            return []
        with self.connection.cursor() as cur:
            cur.execute(
                """
                SELECT column_name
                FROM information_schema.columns
                WHERE table_schema = 'public' AND table_name = %s
                ORDER BY ordinal_position
                """,
                (table,)
            )
            cols = [row[0] for row in cur.fetchall()]

        # Pour la table demande, afficher les colonnes pertinentes (SAUF 'id' et les colonnes de foreign key brutes)
        if table == "demande":
            preferred_demande = ["status", "type", "date_demande", "date_approbation"]
            ordered = [c for c in preferred_demande if c in cols]
            return ordered
            
        # Columns préférées par table - limités pour le chat
        table_preferences = {
            "users": ["prenom", "nom", "email", "role"],
            "agence": ["code_agence", "nom"],
            "produit": ["libelle", "sous_categorie"],
            "operation": ["libelle", "categorie"],
            "specialite": ["code", "libelle"],
            "marche": ["libelle"],
            "segment": ["libelle"],
            "sous_segment": ["libelle"]
        }
        
        if table in table_preferences:
            preferred = table_preferences[table]
        else:
            preferred = ["nom", "libelle", "email", "prenom", "code_agence"]
            
        ordered = [c for c in preferred if c in cols]
        return ordered

    def _fetch_rows(self, table: str, limit: int = 20) -> list[dict[str, Any]]:
        if not self.connection:
            return []
        columns = self._find_columns(table)
        if not columns:
            return []
        sql = f'SELECT {", ".join(self._quote_ident(c) for c in columns)} FROM {self._quote_ident(table)} LIMIT %s'
        with self.connection.cursor() as cur:
            cur.execute(sql, (limit,))
            return [dict(zip(columns, row)) for row in cur.fetchall()]
    
    def _format_as_nice_list(self, rows: list[dict[str, Any]]) -> str:
        if not rows:
            return ""
            
        # Map column names to more user-friendly, nicer labels
        column_labels = {
            "status": "Statut",
            "type": "Type",
            "date_demande": "Date Demande",
            "date_approbation": "Date Approbation",
            "agence_nom": "Agence",
            "marche_libelle": "Marché",
            "operation_libelle": "Opération",
            "produit_libelle": "Produit",
            "specialite_libelle": "Spécialité",
            "user_nom_complet": "Utilisateur",
            "user_role": "Rôle",
            "table_categorie": "Catégorie",
            "code_agence": "Code Agence",
            "nom": "Nom",
            "address": "Adresse",
            "telephone": "Téléphone",
            "email": "Email",
            "prenom": "Prénom",
            "libelle": "Libellé",
            "sous_categorie": "Sous-Catégorie",
            "categorie": "Catégorie",
            "code": "Code",
            "mission": "Mission"
        }
        
        items = []
        for row in rows:
            parts = []
            for key, val in row.items():
                if val is not None and str(val).strip() != "":
                    label = column_labels.get(key, key)
                    parts.append(f"**{label}**: {val}")
            if parts:
                items.append(f"- {', '.join(parts)}")
        
        return "\n" + "\n".join(items) + "\n"

    def _format_as_html_table(self, rows: list[dict[str, Any]]) -> str:
        if not rows:
            return ""
            
        # Map column names to more user-friendly, nicer labels
        column_labels = {
            "status": "Statut",
            "type": "Type",
            "date_demande": "Date Demande",
            "date_approbation": "Date Approbation",
            "agence_nom": "Agence",
            "marche_libelle": "Marché",
            "operation_libelle": "Opération",
            "produit_libelle": "Produit",
            "specialite_libelle": "Spécialité",
            "user_nom_complet": "Utilisateur",
            "user_role": "Rôle",
            "table_categorie": "Catégorie",
            "code_agence": "Code Agence",
            "nom": "Nom",
            "address": "Adresse",
            "telephone": "Téléphone",
            "email": "Email",
            "prenom": "Prénom",
            "libelle": "Libellé",
            "sous_categorie": "Sous-Catégorie",
            "categorie": "Catégorie",
            "code": "Code",
            "mission": "Mission"
        }
        
        headers = list(rows[0].keys())
        display_headers = [column_labels.get(h, h) for h in headers]
        
        # Build clean HTML table with simple styling
        html_parts = []
        html_parts.append('<div class="chat-table-container">')
        html_parts.append('<table>')
        
        # Header
        html_parts.append('<thead>')
        html_parts.append('<tr>')
        for h in display_headers:
            html_parts.append(f'<th>{h}</th>')
        html_parts.append('</tr>')
        html_parts.append('</thead>')
        
        # Body
        html_parts.append('<tbody>')
        for i, row in enumerate(rows):
            html_parts.append('<tr>')
            for key in headers:
                val = row[key]
                if val is None:
                    val_str = ""
                else:
                    val_str = str(val)
                html_parts.append(f'<td>{val_str}</td>')
            html_parts.append('</tr>')
        html_parts.append('</tbody>')
        
        html_parts.append('</table>')
        html_parts.append('</div>')
        
        return "".join(html_parts)

    def _count_rows(self, table: str) -> int:
        if not self.connection:
            return 0
        sql = f'SELECT COUNT(*) FROM {self._quote_ident(table)}'
        with self.connection.cursor() as cur:
            cur.execute(sql)
            row = cur.fetchone()
            return int(row[0]) if row else 0

    def _table_label(self, table: str) -> str:
        labels = {
            "agence": "agence(s)",
            "marche": "marché(s)",
            "operation": "opération(s)",
            "produit": "produit(s)",
            "specialite": "spécialité(s)",
            "users": "utilisateur(s)",
            "demande": "demande(s)",
            "gestionnaire": "gestionnaire(s)",
            "notification": "notification(s)",
            "segment": "segment(s)",
            "sous_segment": "sous-segment(s)",
            "table": "table(s)",
        }
        return labels.get(table, table)

    def _quote_ident(self, identifier: str) -> str:
        return '"' + identifier.replace('"', '""') + '"'

    def _matches_any(self, q_normalized: str, keywords: list[str]) -> bool:
        return any(keyword in q_normalized for keyword in keywords)

    def _is_app_scope_question(self, q_normalized: str, table: str | None) -> bool:
        # Always return true for any guide/help question
        guide_keywords = [
            "comment suivre", "comment valider", "comment creer", "comment créer",
            "comment acceder", "comment accéder", "comment se connecter", "comment gerer",
            "comment gérer", "à quoi sert", "quels sont les roles", "quels sont les rôles",
            "comment", "guide", "aide", "tutoriel", "que peux tu faire", "que peux-tu faire",
            "conseil", "conseils", "astuce", "astuces", "utiliser mieux", "meilleur pratique"
        ]
        if any(keyword in q_normalized for keyword in guide_keywords):
            return True
        return bool(table) or self._matches_any(q_normalized, APP_SCOPE_KEYWORDS)

    def _answer_application_question(self, q_normalized: str) -> dict[str, Any]:
        # ==== Section 11 du guide : résumé ====
        if self._matches_any(q_normalized, ["resume", "résumé", "pourquoi utiliser l application", "que fait l application"]):
            text_resp = (
                "L’application permet de : se connecter en toute sécurité, créer et suivre des demandes, "
                "collaborer selon son rôle, consulter l’état des traitements et utiliser l’assistant si celui-ci est activé."
            )
            return {"reponse": text_resp, "reponse_html": text_resp, "table": None, "matched": None}
        # ==== Section 1 du guide : accéder à l’application ====
        if self._matches_any(q_normalized, ["acceder a l application", "accéder à l application", "ouvrir l application", "comment demarrer", "url"]):
            text_resp = (
                "Pour accéder à l’application, ouvrez-la dans votre navigateur à l’adresse fournie par votre organisation. "
                "Vous devrez vous connecter avec votre adresse e-mail et votre mot de passe. Si vous avez oublié votre mot de passe, "
                "utilisez la fonction « Mot de passe oublié » disponible sur la page de connexion."
            )
            return {"reponse": text_resp, "reponse_html": text_resp, "table": None, "matched": None}
        # ==== Section 2 du guide : se connecter ====
        if self._matches_any(q_normalized, ["se connecter", "connexion", "login", "mot de passe oublie", "mot de passe oublié", "reset password"]):
            text_resp = (
                "Pour vous connecter : 1. Ouvrez la page de connexion. 2. Saisissez votre e-mail et votre mot de passe. "
                "3. Cliquez sur le bouton de connexion. Selon votre rôle, vous serez redirigé vers l’espace approprié "
                "(administrateur, profil métier, validateur, autre utilisateur du workflow). Si vous avez oublié votre mot de passe, "
                "utilisez la fonction « Mot de passe oublié » sur la page de connexion."
            )
            return {"reponse": text_resp, "reponse_html": text_resp, "table": None, "matched": None}
        # ==== Section 3 du guide : comprendre les rôles ====
        if self._matches_any(q_normalized, ["role", "rôle", "roles", "rôles", "quels sont les rôles", "permission", "permissions"]):
            text_resp = (
                "Chaque utilisateur a un rôle spécifique :\n"
                "- Administrateur (Admin Vérificateur / Admin Approbateur) : gère les utilisateurs et valide les demandes.\n"
                "- Profil métier : crée et suit les demandes liées à son activité.\n"
                "- Validateur (Validateur Structure) : examine les demandes avant leur finalisation.\n"
                "Chaque rôle voit des fonctionnalités adaptées à son travail."
            )
            return {"reponse": text_resp, "reponse_html": text_resp, "table": None, "matched": None}
        # ==== Section 4 du guide : utiliser le tableau de bord ====
        if self._matches_any(q_normalized, ["tableau de bord", "dashboard", "accueil", "page d accueil", "page d'accueil", "stats", "statistiques"]):
            text_resp = (
                "Après la connexion, vous arrivez sur le tableau de bord. Il permet de : voir les demandes en cours, "
                "consulter les statistiques, accéder rapidement aux actions principales. Le tableau de bord est le point central "
                "pour suivre votre activité quotidienne."
            )
            return {"reponse": text_resp, "reponse_html": text_resp, "table": None, "matched": None}
        # ==== Section 5 du guide : créer une demande ====
        if self._matches_any(q_normalized, ["creer demande", "créer demande", "nouvelle demande", "faire une demande", "envoyer une demande", "creer", "créer"]):
            text_resp = (
                "Pour créer une nouvelle demande : 1. Ouvrez la section « Nouvelle demande ». 2. Sélectionnez le type de demande. "
                "3. Choisissez la partie concernée. 4. Remplissez les informations demandées. 5. Validez votre saisie. "
                "Une fois envoyée, la demande suit un parcours de validation."
            )
            return {"reponse": text_resp, "reponse_html": text_resp, "table": "demande", "matched": None}
        # ==== Section 6 du guide : suivre une demande ====
        if self._matches_any(q_normalized, ["mes demandes", "suivre demande", "suivi", "historique", "voir etat demande", "voir l'état de ma demande", "suivre"]):
            text_resp = (
                "Vous pouvez consulter l’état de vos demandes dans la section « Mes demandes ». Vous pourrez voir : "
                "si la demande est en attente, si elle a été validée, si elle a été rejetée, les commentaires associés."
            )
            return {"reponse": text_resp, "reponse_html": text_resp, "table": "demande", "matched": None}
        # ==== Section 7 du guide : valider ou traiter une demande ====
        if self._matches_any(q_normalized, ["valider demande", "traiter demande", "rejeter demande", "approuver demande", "demander correction", "correction", "valider", "rejeter", "approuver"]):
            text_resp = (
                "Selon votre rôle, vous pouvez : approuver une demande, la rejeter, demander des corrections, "
                "suivre la progression jusqu’à la finalisation. Les actions disponibles dépendent de votre niveau d’accès."
            )
            return {"reponse": text_resp, "reponse_html": text_resp, "table": "demande", "matched": None}
        # ==== Section 8 du guide : gérer son profil ====
        if self._matches_any(q_normalized, ["profil", "modifier profil", "changer mot de passe", "info personnelles", "informations personnelles", "contact"]):
            text_resp = (
                "Vous pouvez modifier vos informations personnelles depuis la page de profil. Cela peut inclure : votre e-mail, "
                "votre mot de passe, vos informations de contact."
            )
            return {"reponse": text_resp, "reponse_html": text_resp, "table": None, "matched": None}
        # ==== Section 9 du guide : conseils d'utilisation ====
        if self._matches_any(q_normalized, ["conseil", "conseils", "astuce", "astuces", "utiliser mieux", "meilleur pratique"]):
            text_resp = (
                "Pour une utilisation fluide : vérifiez toujours les informations avant d’envoyer une demande, "
                "consultez régulièrement l’état de vos demandes, gardez votre mot de passe sécurisé, "
                "contactez l’assistance si une erreur survient."
            )
            return {"reponse": text_resp, "reponse_html": text_resp, "table": None, "matched": None}
        # ==== Section 10 du guide : utiliser le chatbot ====
        if self._matches_any(q_normalized, ["chatbot", "assistant", "utiliser le chatbot", "que peut faire le chatbot"]):
            text_resp = (
                "Grâce à l’assistant, vous pouvez : poser des questions en langage naturel, demander des explications sur une demande, "
                "obtenir des aides sur les prochaines étapes, recevoir des suggestions selon votre rôle. Le chatbot sert à simplifier "
                "l’accès aux informations et à guider l’utilisateur dans le processus."
            )
            return {"reponse": text_resp, "reponse_html": text_resp, "table": None, "matched": None}
        # ==== Questions génériques ====
        if self._matches_any(q_normalized, ["que peux tu faire", "que peux-tu faire", "aide", "comment tu peux m aider"]):
            text_resp = (
                "Je suis l’assistant de l’application Workflow Attijari. Je peux vous aider à : accéder à l’application, "
                "vous connecter, comprendre les rôles, utiliser le tableau de bord, créer et suivre des demandes, "
                "valider ou traiter des demandes, gérer votre profil, consulter les référentiels (agences, produits, etc.) "
                "et suivre les conseils d’utilisation."
            )
            return {"reponse": text_resp, "reponse_html": text_resp, "table": None, "matched": None}
        # ==== Réponse de secours pour tout le reste ====
        if self._matches_any(q_normalized, ["agence", "produit", "operation", "opération", "specialite", "spécialité", "marche", "marché", "segment"]):
            text_resp = (
                "Je peux aussi vous aider sur les référentiels de l'application : agences, produits, opérations, "
                "spécialités, marchés, segments et autres données associées. Vous pouvez demander une liste, un nombre "
                "ou un filtre précis."
            )
            return {"reponse": text_resp, "reponse_html": text_resp, "table": None, "matched": None}

        return {"reponse": OUT_OF_SCOPE_REPLY, "reponse_html": OUT_OF_SCOPE_REPLY, "table": None, "matched": None}

    def is_help_question(self, q: str) -> bool:
        return any(fuzzy_contains(t, q) for t in ["comment", "comment faire", "aide", "guide", "tutoriel"])

    def detect_action_entity(self, q: str):
        action = None
        entity = None
        if any(fuzzy_contains(word, q) for word in ["ajouter", "creer", "nouveau"]):
            action = "ajouter"
        elif any(fuzzy_contains(word, q) for word in ["modifier", "changer", "editer"]):
            action = "modifier"
        elif any(fuzzy_contains(word, q) for word in ["supprimer", "retirer"]):
            action = "supprimer"
        elif any(fuzzy_contains(word, q) for word in ["valider", "approuver"]):
            action = "valider"

        table = self._resolve_table(q)
        if table:
            entity = table
        return action, entity

    def answer(self, question: str) -> dict[str, Any]:
        if self.connection_error:
            text_resp = "Le chatbot ne peut pas se connecter à la base de données. Vérifiez les paramètres de connexion PostgreSQL."
            return {
                "reponse": text_resp,
                "reponse_html": text_resp,
                "table": None,
                "matched": None,
            }

        q = question.strip()
        if not q:
            text_resp = "Veuillez poser une question sur la base."
            return {"reponse": text_resp, "reponse_html": text_resp, "table": None, "matched": None}

        q_normalized = normalize(q)

        table = self._resolve_table(q)
        if not self._is_app_scope_question(q_normalized, table):
            return {
                "reponse": OUT_OF_SCOPE_REPLY,
                "reponse_html": OUT_OF_SCOPE_REPLY,
                "table": None,
                "matched": None,
            }

        # ==== PRIORITY 1 : Handle help/guide questions FIRST ====
        guide_keywords = [
            "comment suivre", "comment valider", "comment creer", "comment créer",
            "comment acceder", "comment accéder", "comment se connecter", "comment gerer",
            "comment gérer", "à quoi sert", "quels sont les roles", "quels sont les rôles",
            "comment", "guide", "aide", "tutoriel", "que peux tu faire", "que peux-tu faire",
            "conseil", "conseils", "astuce", "astuces", "utiliser mieux", "meilleur pratique"
        ]
        if any(keyword in q_normalized for keyword in guide_keywords):
            return self._answer_application_question(q_normalized)

        # Handle data/list/count/percentage
        if table:
            # Check for percentage questions
            percentage_keywords = ["pourcentage", "taux", "%"]
            is_percentage = any(keyword in q_normalized for keyword in percentage_keywords)

            if table == "demande":
                # Parse date from question (format dd/mm or dd/mm/yyyy)
                import re
                from datetime import datetime
                date_str = None
                date_match = re.search(r'(\d{1,2})[/-](\d{1,2})(?:[/-](\d{4}))?', q)
                if date_match:
                    day = int(date_match.group(1))
                    month = int(date_match.group(2))
                    year = int(date_match.group(3)) if date_match.group(3) else datetime.now().year
                    try:
                        date_obj = datetime(year, month, day)
                        date_str = date_obj.date().isoformat()
                    except ValueError:
                        date_str = None
                
                # Extract name from question (for filtering by user)
                # Strategy: find the LAST occurrence of a name-introducing keyword
                # ("de", "par", etc.) and take everything after it as the name.
                # This correctly handles "liste de demande de feryel" → "feryel".
                name_keywords = ["de user", "crees par", "cree par", "créés par", "cree par", "par"]
                name = None
                words = q_normalized.split()

                # First pass: try multi-word keywords (longest match last in list order)
                for kw in name_keywords:
                    kw_parts = kw.split()
                    # Find the LAST occurrence of this keyword sequence
                    last_pos = -1
                    for i in range(len(words) - len(kw_parts) + 1):
                        if words[i:i+len(kw_parts)] == kw_parts:
                            last_pos = i
                    if last_pos >= 0:
                        possible_name = ' '.join(words[last_pos + len(kw_parts):])
                        if possible_name.strip():
                            name = possible_name.strip()
                            break

                # Second pass: find the LAST standalone "de" and take word(s) after it
                if not name:
                    last_de_pos = -1
                    for i, w in enumerate(words):
                        if w == "de":
                            last_de_pos = i
                    if last_de_pos >= 0 and last_de_pos + 1 < len(words):
                        possible_name = ' '.join(words[last_de_pos + 1:])
                        # Make sure it doesn't look like a table/entity keyword
                        entity_words = {"demande", "demandes", "user", "users",
                                        "utilisateur", "utilisateurs", "liste",
                                        "agence", "produit", "operation"}
                        first_word = words[last_de_pos + 1]
                        if first_word not in entity_words and possible_name.strip():
                            name = possible_name.strip()

                # If we have a name, handle user-based filtering
                if name:
                    if not self.connection:
                        text_resp = "Connexion à la base indisponible."
                        return {"reponse": text_resp, "reponse_html": text_resp, "table": table, "matched": 0}

                    # Build SQL query joining demande and users
                    name_lower = name.lower().strip()

                    # Count matching rows
                    # Filter by username (exact), prenom/nom (contains), or full name
                    sql_count = """
                        SELECT COUNT(*)
                        FROM demande
                        JOIN users ON demande.user_id = users.id
                        WHERE LOWER(users.username) = %s
                           OR LOWER(users.username) LIKE %s
                           OR LOWER(users.prenom) LIKE %s
                           OR LOWER(users.nom) LIKE %s
                           OR LOWER(CONCAT(users.prenom, ' ', users.nom)) LIKE %s
                           OR LOWER(CONCAT(users.nom, ' ', users.prenom)) LIKE %s
                    """
                    params = (
                        name_lower,
                        f'%{name_lower}%',
                        f'%{name_lower}%',
                        f'%{name_lower}%',
                        f'%{name_lower}%',
                        f'%{name_lower}%',
                    )

                    with self.connection.cursor() as cur:
                        cur.execute(sql_count, params)
                        row = cur.fetchone()
                        matched = int(row[0]) if row else 0

                    # Fetch actual rows, adding user info
                    columns = ["status", "type", "date_demande", "date_approbation", "prenom", "nom", "email", "role"]
                    sql_select = """
                        SELECT demande.status, demande.type, demande.date_demande, demande.date_approbation,
                               users.prenom, users.nom, users.email, users.role
                        FROM demande
                        JOIN users ON demande.user_id = users.id
                        WHERE LOWER(users.username) = %s
                           OR LOWER(users.username) LIKE %s
                           OR LOWER(users.prenom) LIKE %s
                           OR LOWER(users.nom) LIKE %s
                           OR LOWER(CONCAT(users.prenom, ' ', users.nom)) LIKE %s
                           OR LOWER(CONCAT(users.nom, ' ', users.prenom)) LIKE %s
                        LIMIT 1000
                    """
                    with self.connection.cursor() as cur:
                        cur.execute(sql_select, params)
                        rows = [dict(zip(columns, r)) for r in cur.fetchall()]

                    nice_list = self._format_as_nice_list(rows) if rows else ""
                    html_table = self._format_as_html_table(rows) if rows else ""

                    intro = random.choice(INTRO_COUNT)
                    text_resp = f"{intro}j’ai trouvé **{matched}** demande(s) pour l'utilisateur '{name}' 😊 !{nice_list}"
                    html_resp = f"{intro}j’ai trouvé <strong>{matched}</strong> demande(s) pour l'utilisateur '{name}' 😊 !{html_table}"

                    return {"reponse": text_resp, "reponse_html": html_resp, "table": table, "matched": matched}

                # If we have a date but no specific status, return all demandes on that date
                if date_str and not any(keyword in q_normalized for keyword in ["attente", "valide", "approuve", "approuvé", "rejete", "rejeté", "ajout", "modification", "suppression", "valide_admin_verificateur", "valide_admin_approbateur", "admin verificateur", "admin vérificateur", "admin approbateur"]):
                    # Create a custom answer for date-only query
                    if not self.connection:
                        text_resp = "Connexion à la base indisponible."
                        return {"reponse": text_resp, "reponse_html": text_resp, "table": table, "matched": 0}
                    
                    # Count matching rows
                    sql_count = f'SELECT COUNT(*) FROM {self._quote_ident(table)} WHERE DATE(date_demande) = %s'
                    with self.connection.cursor() as cur:
                        cur.execute(sql_count, (date_str,))
                        row = cur.fetchone()
                        matched = int(row[0]) if row else 0
                    
                    # Fetch actual rows
                    columns = self._find_columns(table)
                    sql = f'SELECT {", ".join(self._quote_ident(c) for c in columns)} FROM {self._quote_ident(table)} WHERE DATE(date_demande) = %s LIMIT 1000'
                    with self.connection.cursor() as cur:
                        cur.execute(sql, (date_str,))
                        rows = [dict(zip(columns, r)) for r in cur.fetchall()]
                    
                    nice_list = self._format_as_nice_list(rows) if rows else ""
                    html_table = self._format_as_html_table(rows) if rows else ""
                    
                    date_display = datetime.strptime(date_str, "%Y-%m-%d").strftime("%d/%m/%Y")
                    intro = random.choice(INTRO_COUNT)
                    text_resp = f"{intro}j’ai trouvé **{matched}** demande(s) le {date_display} 😊 !{nice_list}"
                    html_resp = f"{intro}j’ai trouvé <strong>{matched}</strong> demande(s) le {date_display} 😊 !{html_table}"
                    
                    return {"reponse": text_resp, "reponse_html": html_resp, "table": table, "matched": matched}

                if "attente" in q_normalized:
                    if is_percentage:
                        return self._answer_percentage(table, "status", "ATTENTE", "en attente")
                    return self._answer_with_query(table, "status", "ATTENTE", date_filter=date_str, date_field="date_demande")
                if any(kw in q_normalized for kw in ["validateur structure", "valide verificateur structure", "valide par validateur structure", "validé par validateur structure"]):
                    if is_percentage:
                        return self._answer_percentage(table, "status", "VALIDE_VERIFICATEUR_STRUCTURE", "validées par le validateur structure")
                    return self._answer_with_query(table, "status", "VALIDE_VERIFICATEUR_STRUCTURE", date_filter=date_str, date_field="date_demande")
                # Check for admin verificateur or admin approbateur first
                if any(kw in q_normalized for kw in ["valide_admin_verificateur", "admin verificateur", "admin vérificateur", "validé par admin vérificateur", "valide par admin verificateur", "validé par moi", "valider par moi", "valide par moi"]):
                    if is_percentage:
                        return self._answer_percentage(table, "status", "VALIDE_ADMIN_VERIFICATEUR", "validés par le vérificateur")
                    return self._answer_with_query(table, "status", "VALIDE_ADMIN_VERIFICATEUR", date_filter=date_str, date_field="date_approbation")
                if any(kw in q_normalized for kw in ["valide_admin_approbateur", "admin approbateur", "approuvé par admin approbateur", "approuve par admin approbateur"]):
                    if is_percentage:
                        return self._answer_percentage_multi(table, "status", ["VALIDE_ADMIN_APPROBATEUR", "VALIDE"], "approuvées par l'admin approbateur")
                    return self._answer_with_query_multi(table, "status", ["VALIDE_ADMIN_APPROBATEUR", "VALIDE"], "approuvées par l'admin approbateur", date_filter=date_str, date_field="date_approbation")
                if ("valide" in q_normalized or "approuve" in q_normalized or "approuvé" in q_normalized):
                    if is_percentage:
                        return self._answer_percentage_multi(table, "status", ["VALIDE_ADMIN_APPROBATEUR", "VALIDE"], "approuvées")
                    return self._answer_with_query_multi(table, "status", ["VALIDE_ADMIN_APPROBATEUR", "VALIDE"], "approuvées", date_filter=date_str, date_field="date_approbation")
                if "rejete" in q_normalized or "rejeté" in q_normalized:
                    if is_percentage:
                        return self._answer_percentage(table, "status", "REJETE", "rejetés")
                    return self._answer_with_query(table, "status", "REJETE", date_filter=date_str, date_field="date_approbation")
                # Check for type of demand (ajout, modification, suppression)
                if "ajout" in q_normalized:
                    if is_percentage:
                        return self._answer_percentage(table, "type", "AJOUT", "d'ajout")
                    return self._answer_with_query(table, "type", "AJOUT")
                if "modification" in q_normalized:
                    if is_percentage:
                        return self._answer_percentage(table, "type", "MODIFICATION", "de modification")
                    return self._answer_with_query(table, "type", "MODIFICATION")
                if "suppression" in q_normalized:
                    if is_percentage:
                        return self._answer_percentage(table, "type", "SUPPRESSION", "de suppression")
                    return self._answer_with_query(table, "type", "SUPPRESSION")

            count_keywords = ["combien", "nombre", "total", "count"]
            list_keywords = ["liste", "lister", "afficher", "montre", "voir", "quelles", "quel", "quels"]
            is_count = any(keyword in normalize(q) for keyword in count_keywords)
            is_list = any(keyword in normalize(q) for keyword in list_keywords)

            if is_count:
                matched = self._count_rows(table)
                return {
                    "reponse": f"{random.choice(INTRO_COUNT)}il y a **{matched}** {self._table_label(table)} dans la base 😊 !",
                    "table": table,
                    "matched": matched,
                }

            if is_list or table in {"agence", "demande", "users", "produit", "operation", "specialite", "marche"}:
                rows = self._fetch_rows(table, limit=1000)
                total = self._count_rows(table)
                if not rows:
                    return {
                        "reponse": f"Aucune donnée n’a été trouvée pour {table} dans la base.",
                        "reponse_html": f"Aucune donnée n’a été trouvée pour {table} dans la base.",
                        "table": table,
                        "matched": 0,
                    }
                nice_list = self._format_as_nice_list(rows)
                html_table = self._format_as_html_table(rows)
                suffix_text = f"\n… et {total - len(rows)} autres résultats !" if total > len(rows) else ""
                suffix_html = f"\n<p style='margin-top: 1rem; font-style: italic; color: #4b5563;'>… et {total - len(rows)} autres résultats !</p>" if total > len(rows) else ""
                return {
                    "reponse": f"J'ai trouvé **{total}** résultats 😊 !{nice_list}{suffix_text}",
                    "reponse_html": f"J'ai trouvé <strong>{total}</strong> résultats 😊 !{html_table}{suffix_html}",
                    "table": table,
                    "matched": total,
                }

        # Answers for creating specific entities (existing ones)
        how_to_answers = {
            "agence": "Pour créer une agence : 1. Connectez-vous avec un rôle admin ou validateur. 2. Accédez à la section Agences. 3. Cliquez sur 'Nouvelle agence' et remplissez les informations (code agence, nom, direction, etc.). 4. Sauvegardez la demande, elle sera traitée selon le workflow.",
            "marche": "Pour créer un marché : 1. Connectez-vous avec un rôle approprié. 2. Accédez à la section Marchés. 3. Cliquez sur 'Nouveau marché' et saisissez le libellé. 4. Validez la demande.",
            "operation": "Pour créer une opération : 1. Allez dans la section Opérations. 2. Cliquez sur 'Nouvelle opération'. 3. Remplissez la catégorie, le libellé et les canaux. 4. Soumettez la demande.",
            "produit": "Pour créer un produit : 1. Ouvrez la section Produits. 2. Cliquez sur 'Nouveau produit'. 3. Saisissez le libellé, la sous-catégorie et les conditions de vente. 4. Créez la demande.",
            "specialite": "Pour créer une spécialité : 1. Accédez à la section Spécialités. 2. Cliquez sur 'Nouvelle spécialité'. 3. Remplissez le code, le libellé et la requête. 4. Enregistrez la demande.",
            "table": "Pour créer une table référentielle : 1. Allez dans la section Tables. 2. Cliquez sur 'Nouvelle table'. 3. Remplissez l'ancien et le nouveau nom. 4. Soumettez la demande."
        }

        for entity, answer in how_to_answers.items():
            if entity in q_normalized and any(keyword in q_normalized for keyword in ["creer", "créer", "ajouter", "nouveau", "nouvelle"]):
                return {"reponse": answer, "reponse_html": answer, "table": entity, "matched": None}

        if self.is_help_question(q):
            return self._answer_application_question(q_normalized)

        if not table:
            return self._answer_application_question(q_normalized)

        matched = self._count_rows(table)
        text_resp = f"{random.choice(INTRO_COUNT)}il y a **{matched}** {self._table_label(table)} dans la base 😊 !"
        html_resp = f"{random.choice(INTRO_COUNT)}il y a <strong>{matched}</strong> {self._table_label(table)} dans la base 😊 !"
        return {
            "reponse": text_resp,
            "reponse_html": html_resp,
            "table": table,
            "matched": matched,
        }

    def _answer_with_query(self, table: str, field: str, value: str, date_filter: str | None = None, date_field: str = "date_demande") -> dict[str, Any]:
        if not self.connection:
            text_resp = "Connexion à la base indisponible."
            return {"reponse": text_resp, "reponse_html": text_resp, "table": table, "matched": 0}
        
        # Build WHERE clause
        where_conditions = [f"{self._quote_ident(field)} = %s"]
        params = [value]
        
        if date_filter:
            where_conditions.append(f"DATE({self._quote_ident(date_field)}) = %s")
            params.append(date_filter)
        
        where_clause = " AND ".join(where_conditions)
        
        # Debug: Print ALL columns of the table (not just preferred)
        if not self.connection:
            all_cols = []
        else:
            with self.connection.cursor() as cur:
                cur.execute(
                    """
                    SELECT column_name
                    FROM information_schema.columns
                    WHERE table_schema = 'public' AND table_name = %s
                    ORDER BY ordinal_position
                    """,
                    (table,)
                )
                all_cols = [row[0] for row in cur.fetchall()]
        print(f"DEBUG: All columns in {table}:", all_cols)
        
        # Count matching rows
        sql_count = f'SELECT COUNT(*) FROM {self._quote_ident(table)} WHERE {where_clause}'
        print(f"DEBUG: SQL Count: {sql_count}, Params: {tuple(params)}")
        with self.connection.cursor() as cur:
            cur.execute(sql_count, tuple(params))
            row = cur.fetchone()
            matched = int(row[0]) if row else 0
            print(f"DEBUG: Matched count:", matched)
        
        # Fetch actual rows
        columns = self._find_columns(table)
        sql = f'SELECT {", ".join(self._quote_ident(c) for c in columns)} FROM {self._quote_ident(table)} WHERE {where_clause} LIMIT 1000'
        print(f"DEBUG: SQL Select: {sql}, Params: {tuple(params)}")
        with self.connection.cursor() as cur:
            cur.execute(sql, tuple(params))
            rows = [dict(zip(columns, r)) for r in cur.fetchall()]
            print(f"DEBUG: Rows found:", rows)
            
            # Also print ALL rows without date filter to see data
            if date_filter:
                cur.execute(f'SELECT * FROM {self._quote_ident(table)}')
                print(f"DEBUG: ALL rows (no filter):", [dict(zip([desc[0] for desc in cur.description], r)) for r in cur.fetchall()])
        
        nice_list = self._format_as_nice_list(rows) if rows else ""
        html_table = self._format_as_html_table(rows) if rows else ""
        
        intro = random.choice(INTRO_COUNT)
        if date_filter:
            # Format date for display as dd/mm/yyyy
            from datetime import datetime
            date_display = datetime.strptime(date_filter, "%Y-%m-%d").strftime("%d/%m/%Y")
            text_resp = f"{intro}j’ai trouvé **{matched}** demande(s) avec le statut {value} le {date_display} 😊 !{nice_list}"
            html_resp = f"{intro}j’ai trouvé <strong>{matched}</strong> demande(s) avec le statut {value} le {date_display} 😊 !{html_table}"
        else:
            text_resp = f"{intro}j’ai trouvé **{matched}** demande(s) avec le statut {value} 😊 !{nice_list}"
            html_resp = f"{intro}j’ai trouvé <strong>{matched}</strong> demande(s) avec le statut {value} 😊 !{html_table}"
        
        return {"reponse": text_resp, "reponse_html": html_resp, "table": table, "matched": matched}

    def _answer_with_query_multi(self, table: str, field: str, values: list[str], label: str, date_filter: str | None = None, date_field: str = "date_demande") -> dict[str, Any]:
        if not self.connection:
            text_resp = "Connexion à la base indisponible."
            return {"reponse": text_resp, "reponse_html": text_resp, "table": table, "matched": 0}

        placeholders = ", ".join(["%s"] * len(values))
        where_conditions = [f"{self._quote_ident(field)} IN ({placeholders})"]
        params: list[Any] = list(values)

        if date_filter:
            where_conditions.append(f"DATE({self._quote_ident(date_field)}) = %s")
            params.append(date_filter)

        where_clause = " AND ".join(where_conditions)
        sql_count = f'SELECT COUNT(*) FROM {self._quote_ident(table)} WHERE {where_clause}'
        with self.connection.cursor() as cur:
            cur.execute(sql_count, tuple(params))
            row = cur.fetchone()
            matched = int(row[0]) if row else 0

        columns = self._find_columns(table)
        sql = f'SELECT {", ".join(self._quote_ident(c) for c in columns)} FROM {self._quote_ident(table)} WHERE {where_clause} LIMIT 1000'
        with self.connection.cursor() as cur:
            cur.execute(sql, tuple(params))
            rows = [dict(zip(columns, r)) for r in cur.fetchall()]

        nice_list = self._format_as_nice_list(rows) if rows else ""
        html_table = self._format_as_html_table(rows) if rows else ""
        intro = random.choice(INTRO_COUNT)

        if date_filter:
            from datetime import datetime
            date_display = datetime.strptime(date_filter, "%Y-%m-%d").strftime("%d/%m/%Y")
            text_resp = f"{intro}j’ai trouvé **{matched}** demande(s) {label} le {date_display} 😊 !{nice_list}"
            html_resp = f"{intro}j’ai trouvé <strong>{matched}</strong> demande(s) {label} le {date_display} 😊 !{html_table}"
        else:
            text_resp = f"{intro}j’ai trouvé **{matched}** demande(s) {label} 😊 !{nice_list}"
            html_resp = f"{intro}j’ai trouvé <strong>{matched}</strong> demande(s) {label} 😊 !{html_table}"

        return {"reponse": text_resp, "reponse_html": html_resp, "table": table, "matched": matched}

    def _answer_percentage(self, table: str, field: str, value: str, label: str) -> dict[str, Any]:
        if not self.connection:
            text_resp = "Connexion à la base indisponible."
            return {"reponse": text_resp, "reponse_html": text_resp, "table": table, "matched": 0}
        # Count matching rows
        sql_count = f'SELECT COUNT(*) FROM {self._quote_ident(table)} WHERE {self._quote_ident(field)} = %s'
        with self.connection.cursor() as cur:
            cur.execute(sql_count, (value,))
            row = cur.fetchone()
            matched = int(row[0]) if row else 0
        # Count total rows
        sql_total = f'SELECT COUNT(*) FROM {self._quote_ident(table)}'
        with self.connection.cursor() as cur:
            cur.execute(sql_total)
            row = cur.fetchone()
            total = int(row[0]) if row else 0
        # Calculate percentage
        if total > 0:
            percentage = round((matched / total) * 100, 1)
        else:
            percentage = 0.0
        text_resp = f"{random.choice(INTRO_COUNT)}**{percentage}%** des {self._table_label(table)} sont {label} ({matched} sur {total} au total) 😊 !"
        html_resp = f"{random.choice(INTRO_COUNT)}<strong>{percentage}%</strong> des {self._table_label(table)} sont {label} ({matched} sur {total} au total) 😊 !"
        return {
            "reponse": text_resp,
            "reponse_html": html_resp,
            "table": table,
            "matched": matched,
        }

    def _answer_percentage_multi(self, table: str, field: str, values: list[str], label: str) -> dict[str, Any]:
        if not self.connection:
            text_resp = "Connexion à la base indisponible."
            return {"reponse": text_resp, "reponse_html": text_resp, "table": table, "matched": 0}

        placeholders = ", ".join(["%s"] * len(values))
        sql_count = f'SELECT COUNT(*) FROM {self._quote_ident(table)} WHERE {self._quote_ident(field)} IN ({placeholders})'
        with self.connection.cursor() as cur:
            cur.execute(sql_count, tuple(values))
            row = cur.fetchone()
            matched = int(row[0]) if row else 0

        sql_total = f'SELECT COUNT(*) FROM {self._quote_ident(table)}'
        with self.connection.cursor() as cur:
            cur.execute(sql_total)
            row = cur.fetchone()
            total = int(row[0]) if row else 0

        percentage = round((matched / total) * 100, 1) if total > 0 else 0.0
        text_resp = f"{random.choice(INTRO_COUNT)}**{percentage}%** des {self._table_label(table)} sont {label} ({matched} sur {total} au total) 😊 !"
        html_resp = f"{random.choice(INTRO_COUNT)}<strong>{percentage}%</strong> des {self._table_label(table)} sont {label} ({matched} sur {total} au total) 😊 !"
        return {
            "reponse": text_resp,
            "reponse_html": html_resp,
            "table": table,
            "matched": matched,
        }


def generate_natural_answer(question: str, spec: dict[str, Any], result: dict[str, Any]) -> str:
    if "error" in result:
        return result["error"]
    if result.get("rows"):
        return f"Voici les résultats : {result['rows']}"
    return result.get("reponse", "Je n’ai pas de réponse à fournir.")
