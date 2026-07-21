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
            "users": ["utilisateur", "utilisateurs", "user", "users", "compte", "comptes"],
            "demande": ["demande", "demandes"],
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

        # Columns préférées par table - limités pour le chat
        table_preferences = {
            "demande": ["status", "type", "date_demande"],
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
        # Handle data/list/count/percentage FIRST, before help questions
        if table:
            # Check for percentage questions
            percentage_keywords = ["pourcentage", "taux", "%"]
            is_percentage = any(keyword in q_normalized for keyword in percentage_keywords)

            if table == "demande":
                if "attente" in q_normalized:
                    if is_percentage:
                        return self._answer_percentage(table, "status", "ATTENTE", "en attente")
                    return self._answer_with_query(table, "status", "ATTENTE")
                if "valide" in q_normalized and ("valide_admin_verificateur" not in q_normalized and "valide_admin_approbateur" not in q_normalized):
                    if is_percentage:
                        return self._answer_percentage(table, "status", "VALIDE", "validés")
                    return self._answer_with_query(table, "status", "VALIDE")
                if "rejete" in q_normalized or "rejeté" in q_normalized:
                    if is_percentage:
                        return self._answer_percentage(table, "status", "REJETE", "rejetés")
                    return self._answer_with_query(table, "status", "REJETE")
                if "valide_admin_verificateur" in q_normalized:
                    if is_percentage:
                        return self._answer_percentage(table, "status", "VALIDE_ADMIN_VERIFICATEUR", "validés par le vérificateur")
                    return self._answer_with_query(table, "status", "VALIDE_ADMIN_VERIFICATEUR")
                if "valide_admin_approbateur" in q_normalized:
                    if is_percentage:
                        return self._answer_percentage(table, "status", "VALIDE_ADMIN_APPROBATEUR", "validés par l'approbateur")
                    return self._answer_with_query(table, "status", "VALIDE_ADMIN_APPROBATEUR")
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

        # --- Guide complet d'utilisation de l'application (only if no data query matched) ---
        # Accès & Connexion
        if any(word in q_normalized for word in ["acceder", "accéder", "acces", "accès", "application", "ouvrir"]):
            return {
                "reponse": "Pour accéder à l'application : ouvrez-la dans votre navigateur à l'adresse fournie par votre organisation. Vous devrez vous connecter avec votre adresse e-mail et votre mot de passe 😊 ! Si vous avez oublié votre mot de passe, utilisez la fonction « Mot de passe oublié » disponible sur la page de connexion.",
                "table": None,
                "matched": None,
            }
        if any(word in q_normalized for word in ["connecter", "connexion", "se connecter", "login", "mot de passe", "mdp"]):
            return {
                "reponse": "Pour vous connecter : 1. Ouvrez la page de connexion. 2. Saisissez votre e-mail et votre mot de passe. 3. Cliquez sur le bouton de connexion. Selon votre rôle, vous serez redirigé vers l’espace approprié (administrateur, profil métier, validateur, etc.) ! 😊",
                "table": None,
                "matched": None,
            }
        # Rôles
        if any(word in q_normalized for word in ["role", "rôle", "roles", "rôles", "administrateur", "profil metier", "profil métier", "validateur"]):
            return {
                "reponse": "Chaque utilisateur a un rôle spécifique : \n• **Administrateur** : gère les utilisateurs et valide les demandes.\n• **Profil métier** : crée et suit les demandes liées à son activité.\n• **Validateur** : examine les demandes avant leur finalisation.\nChaque rôle voit des fonctionnalités adaptées à son travail ! 😊",
                "table": None,
                "matched": None,
            }
        # Tableau de bord
        if any(word in q_normalized for word in ["tableau de bord", "dashboard", "statistique", "statistiques", "accueil"]):
            return {
                "reponse": "Après la connexion, vous arrivez sur le **tableau de bord**. Il permet de : voir les demandes en cours, consulter les statistiques, accéder rapidement aux actions principales. C'est le point central pour suivre votre activité quotidienne ! 😊",
                "table": None,
                "matched": None,
            }
        # Créer une demande
        if any(word in q_normalized for word in ["creer", "créer", "faire une demande", "nouvelle demande", "nouveau demande"]):
            return {
                "reponse": "Pour créer une nouvelle demande : 1. Ouvrez la section « Nouvelle demande ». 2. Sélectionnez le type de demande. 3. Choisissez la partie concernée. 4. Remplissez les informations demandées. 5. Validez votre saisie. Une fois envoyée, la demande suit un parcours de validation ! 😊",
                "table": "demande",
                "matched": None,
            }
        # Suivre une demande
        if any(word in q_normalized for word in ["suivre", "suivre demande", "etat demande", "état demande", "mes demandes", "voir demande"]):
            return {
                "reponse": "Pour suivre vos demandes : consultez la section « Mes demandes » ! Vous pourrez voir : si la demande est en attente, si elle a été validée, si elle a été rejetée, et les commentaires associés 😊 !",
                "table": "demande",
                "matched": None,
            }
        # Valider une demande
        if any(word in q_normalized for word in ["valider", "approuver", "rejeter", "traiter demande", "approuver demande", "valider demande"]):
            return {
                "reponse": "Selon votre rôle, vous pouvez : approuver une demande, la rejeter, demander des corrections, suivre la progression jusqu’à la finalisation. Les actions disponibles dépendent de votre niveau d’accès ! 😊",
                "table": "demande",
                "matched": None,
            }
        # Gérer profil
        if any(word in q_normalized for word in ["profil", "modifier profil", "changer mot de passe", "informations personnelles", "contact"]):
            return {
                "reponse": "Vous pouvez modifier vos informations personnelles depuis la page de profil. Cela peut inclure : votre e-mail, votre mot de passe, vos informations de contact ! 😊",
                "table": None,
                "matched": None,
            }
        # Conseils d'utilisation
        if any(word in q_normalized for word in ["conseil", "conseils", "aide", "astuce", "astuces", "utilisation"]):
            return {
                "reponse": "Pour une utilisation fluide : vérifiez toujours les informations avant d’envoyer une demande, consultez régulièrement l’état de vos demandes, gardez votre mot de passe sécurisé, et contactez l’assistance si une erreur survient ! 😊",
                "table": None,
                "matched": None,
            }
        # Où trouver la liste des demandes (only if no list keyword present)
        list_keywords = ["liste", "lister", "afficher", "montre", "voir", "quelles", "quel", "quels"]
        has_list_keyword = any(keyword in q_normalized for keyword in list_keywords)
        if not has_list_keyword and any(word in q_normalized for word in ["où trouver demande", "ou trouver demande", "ou sont les demande", "où sont les demande"]):
            return {
                "reponse": "Vous trouverez la **liste des demandes** dans la section « Mes demandes » ou « Demandes » selon votre rôle ! 😊",
                "table": "demande",
                "matched": None,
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
            action, entity = self.detect_action_entity(q)
            if entity:
                text_resp = f"Je peux vous aider à gérer les {self._table_label(entity)} dans l’application. Demandez par exemple : 'liste des {entity}s' ou 'combien de {entity}s'. Vous pouvez aussi me demander comment accéder à l'application, vous connecter, utiliser le tableau de bord, suivre ou valider des demandes ! 😊"
                return {"reponse": text_resp, "reponse_html": text_resp, "table": entity, "matched": None}
            text_resp = "Je peux vous aider sur toute l'application ! Vous pouvez me demander : comment accéder à l'application, vous connecter, comprendre les rôles, utiliser le tableau de bord, créer/suivre/valider des demandes, gérer votre profil, ou consulter les données de la base ! 😊"
            return {"reponse": text_resp, "reponse_html": text_resp, "table": None, "matched": None}

        if not table:
            text_resp = "Je peux consulter les données de votre base sur les agences, demandes, utilisateurs, produits, opérations, spécialités et marchés."
            return {
                "reponse": text_resp,
                "reponse_html": text_resp,
                "table": None,
                "matched": None,
            }

        matched = self._count_rows(table)
        text_resp = f"{random.choice(INTRO_COUNT)}il y a **{matched}** {self._table_label(table)} dans la base 😊 !"
        html_resp = f"{random.choice(INTRO_COUNT)}il y a <strong>{matched}</strong> {self._table_label(table)} dans la base 😊 !"
        return {
            "reponse": text_resp,
            "reponse_html": html_resp,
            "table": table,
            "matched": matched,
        }

    def _answer_with_query(self, table: str, field: str, value: str) -> dict[str, Any]:
        if not self.connection:
            text_resp = "Connexion à la base indisponible."
            return {"reponse": text_resp, "reponse_html": text_resp, "table": table, "matched": 0}
        
        # Count matching rows
        sql_count = f'SELECT COUNT(*) FROM {self._quote_ident(table)} WHERE {self._quote_ident(field)} = %s'
        with self.connection.cursor() as cur:
            cur.execute(sql_count, (value,))
            row = cur.fetchone()
            matched = int(row[0]) if row else 0
        
        # Fetch actual rows
        columns = self._find_columns(table)
        sql = f'SELECT {", ".join(self._quote_ident(c) for c in columns)} FROM {self._quote_ident(table)} WHERE {self._quote_ident(field)} = %s LIMIT 1000'
        with self.connection.cursor() as cur:
            cur.execute(sql, (value,))
            rows = [dict(zip(columns, r)) for r in cur.fetchall()]
        
        nice_list = self._format_as_nice_list(rows) if rows else ""
        html_table = self._format_as_html_table(rows) if rows else ""
        
        intro = random.choice(INTRO_COUNT)
        text_resp = f"{intro}j’ai trouvé **{matched}** demande(s) avec le statut {value} 😊 !{nice_list}"
        html_resp = f"{intro}j’ai trouvé <strong>{matched}</strong> demande(s) avec le statut {value} 😊 !{html_table}"
        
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


def generate_natural_answer(question: str, spec: dict[str, Any], result: dict[str, Any]) -> str:
    if "error" in result:
        return result["error"]
    if result.get("rows"):
        return f"Voici les résultats : {result['rows']}"
    return result.get("reponse", "Je n’ai pas de réponse à fournir.")
