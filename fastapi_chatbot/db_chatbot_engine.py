import difflib
import os
import re
import unicodedata
from typing import Any

import psycopg2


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
        self.connection = connection or self._connect()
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
        if self.connection:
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

        preferred = ["nom", "libelle", "email", "prenom", "code_agence", "status", "type", "date_demande", "date_approbation", "role", "address", "telephone", "mission"]
        ordered = [c for c in preferred if c in cols]
        remaining = [c for c in cols if c not in ordered]
        return ordered + remaining

    def _fetch_rows(self, table: str, limit: int = 8) -> list[dict[str, Any]]:
        if not self.connection:
            return []
        columns = self._find_columns(table)
        if not columns:
            return []
        selected = [c for c in columns if c not in {"password", "id"}][:4]
        if not selected:
            selected = ["id"]
        sql = f'SELECT {", ".join(self._quote_ident(c) for c in selected)} FROM {self._quote_ident(table)} LIMIT %s'
        with self.connection.cursor() as cur:
            cur.execute(sql, (limit,))
            return [dict(zip(selected, row)) for row in cur.fetchall()]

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
            return {
                "reponse": "Le chatbot ne peut pas se connecter à la base de données. Vérifiez les paramètres de connexion PostgreSQL.",
                "table": None,
                "matched": None,
            }

        q = question.strip()
        if not q:
            return {"reponse": "Veuillez poser une question sur la base.", "table": None, "matched": None}

        if self.is_help_question(q):
            action, entity = self.detect_action_entity(q)
            if entity:
                return {"reponse": f"Je peux vous aider à gérer les {self._table_label(entity)} dans l’application. Demandez par exemple : 'liste des {entity}s' ou 'combien de {entity}s'.", "table": entity, "matched": None}
            return {"reponse": "Je peux vous aider à consulter les données de votre base (agences, demandes, utilisateurs, produits, opérations, spécialités, etc.).", "table": None, "matched": None}

        table = self._resolve_table(q)
        if not table:
            return {
                "reponse": "Je peux consulter les données de votre base sur les agences, demandes, utilisateurs, produits, opérations, spécialités et marchés.",
                "table": None,
                "matched": None,
            }

        count_keywords = ["combien", "nombre", "total", "count"]
        list_keywords = ["liste", "lister", "afficher", "montre", "voir", "quelles", "quel", "quels"]
        is_count = any(keyword in normalize(q) for keyword in count_keywords)
        is_list = any(keyword in normalize(q) for keyword in list_keywords)

        if table == "demande":
            if "attente" in normalize(q):
                return self._answer_with_query(table, "status", "ATTENTE")
            if "valide" in normalize(q):
                return self._answer_with_query(table, "status", "VALIDE")
            if "rejete" in normalize(q) or "rejeté" in normalize(q):
                return self._answer_with_query(table, "status", "REJETE")
            if "valide_admin_verificateur" in normalize(q):
                return self._answer_with_query(table, "status", "VALIDE_ADMIN_VERIFICATEUR")
            if "valide_admin_approbateur" in normalize(q):
                return self._answer_with_query(table, "status", "VALIDE_ADMIN_APPROBATEUR")

        if is_count:
            matched = self._count_rows(table)
            return {
                "reponse": f"J’ai trouvé {matched} {self._table_label(table)} dans la base.",
                "table": table,
                "matched": matched,
            }

        if is_list or table in {"agence", "demande", "users", "produit", "operation", "specialite", "marche"}:
            rows = self._fetch_rows(table, limit=6)
            if not rows:
                return {
                    "reponse": f"Aucune donnée n’a été trouvée pour {table} dans la base.",
                    "table": table,
                    "matched": 0,
                }
            rendered = []
            for row in rows:
                parts = [f"{k}={v}" for k, v in row.items() if v is not None]
                rendered.append(" | ".join(parts))
            return {
                "reponse": f"Voici quelques résultats pour {self._table_label(table)} : " + " ; ".join(rendered),
                "table": table,
                "matched": self._count_rows(table),
            }

        matched = self._count_rows(table)
        return {
            "reponse": f"J’ai trouvé {matched} {self._table_label(table)} dans la base.",
            "table": table,
            "matched": matched,
        }

    def _answer_with_query(self, table: str, field: str, value: str) -> dict[str, Any]:
        if not self.connection:
            return {"reponse": "Connexion à la base indisponible.", "table": table, "matched": 0}
        sql = f'SELECT COUNT(*) FROM {self._quote_ident(table)} WHERE {self._quote_ident(field)} = %s'
        with self.connection.cursor() as cur:
            cur.execute(sql, (value,))
            row = cur.fetchone()
            matched = int(row[0]) if row else 0
        return {"reponse": f"J’ai trouvé {matched} demande(s) avec le statut {value}.", "table": table, "matched": matched}


def generate_natural_answer(question: str, spec: dict[str, Any], result: dict[str, Any]) -> str:
    if "error" in result:
        return result["error"]
    if result.get("rows"):
        return f"Voici les résultats : {result['rows']}"
    return result.get("reponse", "Je n’ai pas de réponse à fournir.")
