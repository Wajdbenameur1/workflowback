"""
Moteur du chatbot référentiel bancaire — extrait et adapté du notebook Colab
pour tourner dans un service FastAPI (sans dépendance à google.colab).

Ce module reprend telles quelles la compréhension de questions (règles + mots-clés)
et l'exécution pandas du notebook, et ajoute :
  - une génération de réponses en français plus naturelle (variantes de formulation,
    évite les réponses robotiques et répétitives)
  - une couche de "petite conversation" (bonjour, merci, au revoir, etc.)
  - une notion de session pour que la première réponse commence toujours par saluer
    l'utilisateur, et que la suite de l'échange reste cohérente.
"""

import re
import random
import unicodedata
import difflib
from pathlib import Path

import pandas as pd
from pandas.api.types import is_numeric_dtype, is_datetime64_any_dtype, is_bool_dtype


# --------------------------------------------------------------------------------------
# 1) Chargement des données
# --------------------------------------------------------------------------------------

def load_data(xlsx_path: str) -> dict:
    """Charge le classeur Excel (14 tables) exactement comme dans le notebook."""
    data = pd.read_excel(xlsx_path, sheet_name=None)
    return data


def enrich_demande(data: dict) -> dict:
    """Reproduit la vue enrichie de `demande` construite dans le notebook (cellule 6)."""
    demande = data["demande"].copy()

    demande = demande.merge(
        data["agence"][["id", "nom"]].rename(columns={"id": "agence_id", "nom": "agence_nom"}),
        on="agence_id", how="left",
    )
    demande = demande.merge(
        data["marche"][["id", "libelle"]].rename(columns={"id": "marche_id", "libelle": "marche_libelle"}),
        on="marche_id", how="left",
    )
    demande = demande.merge(
        data["operation"][["id", "libelle"]].rename(columns={"id": "operation_id", "libelle": "operation_libelle"}),
        on="operation_id", how="left",
    )
    demande = demande.merge(
        data["produit"][["id", "libelle"]].rename(columns={"id": "produit_id", "libelle": "produit_libelle"}),
        on="produit_id", how="left",
    )
    demande = demande.merge(
        data["specialite"][["id", "libelle"]].rename(columns={"id": "specialite_id", "libelle": "specialite_libelle"}),
        on="specialite_id", how="left",
    )

    users_small = data["users"][["id", "prenom", "nom", "role"]].copy()
    users_small["user_nom_complet"] = users_small["prenom"] + " " + users_small["nom"]
    demande = demande.merge(
        users_small[["id", "user_nom_complet", "role"]].rename(columns={"id": "user_id", "role": "user_role"}),
        on="user_id", how="left",
    )

    demande = demande.merge(
        data["table_referentielle"][["id", "nom_nouvelle"]].rename(
            columns={"id": "table_id", "nom_nouvelle": "table_categorie"}
        ),
        on="table_id", how="left",
    )

    data["demande"] = demande
    return data


# --------------------------------------------------------------------------------------
# 2) Compréhension de la question (règles + mots-clés) — logique du notebook
# --------------------------------------------------------------------------------------

def strip_accents(s: str) -> str:
    return "".join(c for c in unicodedata.normalize("NFD", s) if unicodedata.category(c) != "Mn")


STOPWORDS = {
    "donner", "donne", "moi", "le", "la", "les", "l", "de", "du", "des", "un", "une", "d", "est", "sont",
    "quel", "quelle", "quels", "quelles", "qui", "que", "son", "sa", "ses", "pour", "avec", "sur", "dans",
    "a", "au", "aux", "stp", "svp", "peux", "tu", "peut", "on", "nous", "je", "montre", "montrer", "affiche",
    "afficher", "liste", "lister", "trouve", "trouver", "cherche", "chercher", "combien", "nombre", "total",
    "somme", "moyenne", "top", "meilleurs", "meilleur", "premiers", "premier", "repartition", "par", "et",
    "ou", "en", "ces", "cette", "ce", "cet", "s", "2025", "2026", "num", "numero", "n",
}

TABLE_KEYWORDS = {
    "sous_segment": ["sous-segment", "sous segment", "sous_segment"],
    "segment": ["segment"],
    "marche": ["marche", "marché"],
    "table_referentielle": ["table referentielle", "table référentielle", "table_referentielle"],
    "attribut": ["attribut"],
    "agence": ["agence", "agences"],
    "gestionnaire": ["gestionnaire"],
    "operation": ["operation", "opération", "operations", "opérations"],
    "produit": ["produit", "produits"],
    "specialite": ["specialite", "spécialité", "specialites", "spécialités"],
    "verificateur_profilmetier": ["verificateur", "vérificateur", "profil metier", "profil métier"],
    "notifications": ["notification", "notifications"],
    "users": ["utilisateur", "utilisateurs", "user", "users"],
    "demande": ["demande", "demandes"],
}

FIELD_HINTS = {
    "email": ("users", ["prenom", "nom", "email"]),
    "mail": ("users", ["prenom", "nom", "email"]),
    "telephone": ("agence", ["nom", "telephone"]),
    "téléphone": ("agence", ["nom", "telephone"]),
    "adresse": ("agence", ["nom", "address"]),
    "address": ("agence", ["nom", "address"]),
    "mission": ("gestionnaire", ["code_gestionnaire", "mission", "agence_id"]),
    "poste": ("users", ["prenom", "nom", "post"]),
}

ENUM_VALUES = {
    "ATTENTE": "status", "VALIDE_ADMIN_VERIFICATEUR": "status", "VALIDE_ADMIN_APPROBATEUR": "status",
    "VALIDE": "status", "REJETE": "status",
    "MODIFICATION": "type", "AJOUT": "type", "SUPPRESSION": "type",
    "ADMIN_VERIFICATEUR": "role", "ADMIN_APPROBATEUR": "role",
    "PROFIL_METIER": "role", "VALIDATEUR_STRUCTURE": "role",
    "ACTIF": "status", "FERME": "status",
}

GROUPBY_SYNONYMS = {
    "statut": "status", "status": "status", "type": "type", "role": "role",
    "agence": "agence_nom", "marche": "marche_libelle", "marché": "marche_libelle",
    "produit": "produit_libelle", "operation": "operation_libelle", "opération": "operation_libelle",
    "specialite": "specialite_libelle", "spécialité": "specialite_libelle",
    "categorie": "categorie", "catégorie": "categorie", "direction": "direction",
    "groupe": "groupe", "ville": "villecp", "sous_categorie": "sous_categorie",
    "sous-categorie": "sous_categorie", "canaux": "cannaux", "canal": "cannaux",
}

REF_ENTITIES = {
    "agence": {"triggers": ["de l'agence", "de l agence", "de la agence", "d'agence", "de agence"],
               "id_field": "agence_id", "table": "agence", "text_fields": ["nom", "address", "code_agence"]},
    "produit": {"triggers": ["du produit", "de produit", "d'un produit"],
                "id_field": "produit_id", "table": "produit", "text_fields": ["libelle"]},
    "operation": {"triggers": ["de l'operation", "de l operation", "de l'opération", "de operation"],
                  "id_field": "operation_id", "table": "operation", "text_fields": ["libelle"]},
    "specialite": {"triggers": ["de la specialite", "de la spécialité", "de specialite"],
                   "id_field": "specialite_id", "table": "specialite", "text_fields": ["libelle"]},
    "marche": {"triggers": ["du marche", "du marché"],
               "id_field": "marche_id", "table": "marche", "text_fields": ["libelle"]},
    "utilisateur": {"triggers": ["de l'utilisateur", "de l utilisateur"],
                    "id_field": "user_id", "table": "users", "text_fields": ["nom", "prenom", "email"]},
}

HELP_TRIGGERS = ["comment", "comment faire", "comment puis-je", "comment peut-on", "guide",
                 "tutoriel", "aide-moi", "explique-moi", "explique moi", "aide"]

ACTION_ALIASES = {
    "ajouter": ["ajouter", "creer", "crée", "nouveau", "nouvelle", "enregistrer", "faire"],
    "créer": ["créer", "creer", "faire", "ajouter", "nouveau", "nouvelle"],
    "modifier": ["modifier", "changer", "mettre a jour", "editer", "éditer"],
    "supprimer": ["supprimer", "effacer", "retirer", "suspendre"],
    "valider": ["valider", "approuver", "confirmer"],
    "rechercher": ["rechercher", "chercher", "trouver", "consulter", "voir"],
}

ENTITY_ALIASES = {
    "agence": ["agence"],
    "produit": ["produit"],
    "operation": ["operation", "opération"],
    "specialite": ["specialite", "spécialité"],
    "utilisateur": ["utilisateur", "user", "compte"],
    "demande": ["demande"],
    "gestionnaire": ["gestionnaire"],
    "notification": ["notification"],
}

# À personnaliser avec les vraies étapes de ton application Angular/Spring Boot.
GUIDE_ANSWERS = {
    ("ajouter", "agence"): (
        "Ah, pour ajouter une agence c'est super simple 😊 ! Ouvre la section « Agences », clique sur « Nouvelle agence », "
        "remplis les champs (code, adresse, direction, groupe...), puis valide. "
        "La demande va ensuite suivre le processus normal (vérifiée par un vérificateur puis approuvée par un approbateur)."
    ),
    ("ajouter", "produit"): (
        "Pour ajouter un produit, direction la section « Produits », clique sur « Nouveau produit », "
        "remplis le libellé, la sous-catégorie et la condition de vente, puis soumets la demande !"
    ),
    ("ajouter", "utilisateur"): (
        "Pour ajouter un utilisateur, vas dans « Utilisateurs », clique sur « Nouvel utilisateur », "
        "remplis son nom, prénom, email et rôle (Profil métier, Vérificateur, Approbateur ou Validateur structure) !"
    ),
    ("valider", "demande"): (
        "Pour valider une demande, ouvre « Demandes en attente », sélectionne celle que tu veux vérifier, "
        "vérifie toutes les informations, puis clique sur « Valider ». Selon ton rôle, elle ira à l'étape suivante (ex: vérificateur -> approbateur)."
    ),
    ("rechercher", "demande"): (
        "Pour retrouver une demande, va dans « Demandes », utilise les filtres par statut, type ou agence ! "
        "Tu peux aussi me demander directement, comme « montre-moi les demandes en statut ATTENTE » !"
    ),
    ("ajouter", "demande"): (
        "Pour créer une demande, c'est super simple 😊 ! Ouvre la section « Nouvelle demande », "
        "choisis le type et la partie concernée, remplis les informations demandées, puis valide ta saisie. "
        "La demande va ensuite suivre le workflow de validation !"
    ),
    ("faire", "demande"): (
        "Pour faire une demande, ouvres la section « Nouvelle demande », choisis le type et la partie concernée, "
        "remplis les champs, puis valide ! La demande va être traitée selon le workflow 😊 !"
    ),
    ("créer", "demande"): (
        "Pour créer une demande, vas dans « Nouvelle demande », sélectionne le type et la partie concernée, "
        "remplis les informations, puis valide ! La demande va suivre le circuit de validation !"
    ),
}

GENERIC_GUIDE_FALLBACK = (
    "Je peux t'expliquer comment utiliser l'application : ajouter, modifier, supprimer ou valider "
    "une agence, un produit, un utilisateur, une opération, une spécialité ou une demande. "
    "Essaie par exemple : « comment ajouter une agence ? »"
)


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


def tokenize(text: str):
    text = strip_accents(text.lower())
    words = re.findall(r"[a-z0-9]+", text)
    return [w for w in words if w not in STOPWORDS and len(w) > 1]


def singularize(word: str) -> str:
    if word.endswith("aux"):
        return word[:-3] + "al"
    if word.endswith("s") and len(word) > 3:
        return word[:-1]
    return word


class ChatbotEngine:
    """Encapsule les données + toute la logique de compréhension/exécution/réponse."""

    def __init__(self, xlsx_path: str):
        self.data = load_data(xlsx_path)
        self.data = enrich_demande(self.data)
        self.value_index = self._build_value_index()
        self.categorical_cols_by_table = {}
        for key, matches in self.value_index.items():
            for table, col, val in matches:
                self.categorical_cols_by_table.setdefault(table, set()).add(col)

    # ---- construction de l'index de valeurs ------------------------------------------
    def _build_value_index(self, max_unique=40, min_len=4):
        index = {}
        for table, df in self.data.items():
            for col in df.columns:
                if is_numeric_dtype(df[col]) or is_datetime64_any_dtype(df[col]) or is_bool_dtype(df[col]):
                    continue
                try:
                    nun = df[col].nunique(dropna=True)
                except Exception:
                    continue
                if not (1 < nun <= max_unique):
                    continue
                for v in df[col].dropna().unique():
                    sval = str(v)
                    if len(sval) < min_len:
                        continue
                    key = normalize(sval)
                    index.setdefault(key, []).append((table, col, sval))
        return index

    # ---- détection table / filtres / agrégation ---------------------------------------
    def detect_table(self, q):
        q_norm = normalize(q)
        matches = []
        for table, keywords in TABLE_KEYWORDS.items():
            for kw in keywords:
                idx = q_norm.find(normalize(kw))
                if idx != -1:
                    matches.append((idx, -len(kw), table))
        table = None
        if matches:
            matches.sort()
            table = matches[0][2]

        hinted_select = None
        for hint, (hint_table, select_cols) in FIELD_HINTS.items():
            if normalize(hint) in q_norm:
                if table is None:
                    table = hint_table
                if table == hint_table:
                    hinted_select = select_cols
                break

        return table, hinted_select

    def detect_value_filter(self, q):
        best = None
        for key, matches in self.value_index.items():
            if fuzzy_contains(key, q):
                if best is None or len(key) > len(best[0]):
                    best = (key, matches)
        if best is None:
            return None
        table, field, value = best[1][0]
        return {"table": table, "field": field, "value": value}

    def detect_enum_filters(self, q, table_cols):
        q_upper = strip_accents(q).upper().replace("_", " ")
        filters = []
        for val, field in ENUM_VALUES.items():
            if val.replace("_", " ") in q_upper and field in table_cols:
                filters.append({"field": field, "op": "=", "value": val})
        cp_match = re.search(r"\b(\d{4})\b", q)
        if cp_match and "villecp" in table_cols:
            filters.append({"field": "villecp", "op": "=", "value": int(cp_match.group(1))})
        return filters

    def resolve_reference_filters(self, q, target_cols):
        q_norm = normalize(q)
        filters = []
        for cfg in REF_ENTITIES.values():
            if cfg["id_field"] not in target_cols:
                continue
            for trig in cfg["triggers"]:
                trig_norm = normalize(trig)
                idx = q_norm.find(trig_norm)
                if idx == -1:
                    continue
                remainder = q[idx + len(trig):].strip(" :.,'\"")
                tokens = tokenize(remainder)
                if not tokens:
                    continue
                ref_df = self.data[cfg["table"]]
                cols = [c for c in cfg["text_fields"] if c in ref_df.columns]
                if not cols:
                    continue
                blob = ref_df[cols].astype(str).agg(" ".join, axis=1).map(lambda s: normalize(s))
                mask = blob.apply(lambda b: all(t in b for t in tokens))
                matched_ids = ref_df.loc[mask, "id"].tolist()
                if matched_ids:
                    filters.append({"field": cfg["id_field"], "op": "in", "value": matched_ids})
                break
        return filters

    def detect_aggregate(self, q):
        q_norm = normalize(q)
        if "pourcentage" in q_norm or "%" in q or "taux" in q_norm:
            return {"type": "percentage"}
        if "moyenne" in q_norm or "moyen" in q_norm:
            return {"type": "mean"}
        if "somme" in q_norm or ("total" in q_norm and "au total" not in q_norm):
            return {"type": "sum"}
        if "maximum" in q_norm or "le plus grand" in q_norm or re.search(r"\bmax\b", q_norm):
            return {"type": "max"}
        if "minimum" in q_norm or "le plus petit" in q_norm or re.search(r"\bmin\b", q_norm):
            return {"type": "min"}
        if any(w in q_norm for w in ["combien", "nombre de", "nombre d'", "total de", "compte"]):
            return {"type": "count"}
        return None

    def detect_groupby(self, q, table_cols):
        q_norm = normalize(q)
        patterns = [r"par ([a-z0-9_\-]+)", r"combien de ([a-z0-9_\-]+)", r"nombre de ([a-z0-9_\-]+)",
                    r"repartition (?:des|de|par) ([a-z0-9_\-]+)"]
        for pat in patterns:
            for m in re.finditer(pat, q_norm):
                word = m.group(1)
                for candidate in (word, singularize(word)):
                    if candidate in GROUPBY_SYNONYMS:
                        field = GROUPBY_SYNONYMS[candidate]
                        if field in table_cols:
                            return field
        return None

    def detect_limit(self, q):
        m = (re.search(r"top\s*(\d+)", q.lower()) or re.search(r"(\d+)\s+premi", q.lower())
             or re.search(r"meilleurs?\s+(\d+)", q.lower()))
        return int(m.group(1)) if m else None

    def parse_question(self, q):
        table, hinted_select = self.detect_table(q)
        value_filter = self.detect_value_filter(q)
        if table is None and value_filter is not None:
            table = value_filter["table"]
            hinted_select = None
        if table is None:
            return {"table": None, "chitchat": True}

        cols = list(self.data[table].columns)
        filters = self.detect_enum_filters(q, cols)
        filters += self.resolve_reference_filters(q, cols)
        if (value_filter is not None and value_filter["table"] == table and value_filter["field"] in cols
                and not any(f["field"] == value_filter["field"] for f in filters)):
            filters.append({"field": value_filter["field"], "op": "=", "value": value_filter["value"]})

        aggregate = self.detect_aggregate(q)
        group_by = self.detect_groupby(q, cols) if not filters else None
        if group_by:
            aggregate = None

        if not group_by:
            q_norm = normalize(q)
            for col in self.categorical_cols_by_table.get(table, set()):
                already_filtered = any(f["field"] == col for f in filters)
                if not already_filtered and re.search(r"\b" + re.escape(col) + r"\b", q_norm):
                    filters.append({"field": col, "op": "=", "value": "__VALEUR_INCONNUE__"})
                    break

        limit = self.detect_limit(q)
        sort = {"field": "count", "dir": "desc"} if (group_by or "top" in q.lower() or "meilleur" in q.lower()) else None

        text_search = None
        if not filters and not group_by and not aggregate:
            consumed = set()
            for kws in TABLE_KEYWORDS.values():
                for kw in kws:
                    consumed |= set(tokenize(kw))
            for hint in FIELD_HINTS:
                consumed |= set(tokenize(hint))
            leftover = [t for t in tokenize(q) if t not in consumed]
            if leftover:
                text_search = leftover

        return {
            "table": table, "filters": filters, "aggregate": aggregate,
            "group_by": group_by, "sort": sort, "limit": limit or 20,
            "select": hinted_select, "text_search": text_search,
        }

    # ---- exécution de la requête pandas -------------------------------------------------
    @staticmethod
    def _strip_technical_columns(rows):
        cleaned = []
        for r in rows:
            visible = {k: v for k, v in r.items() if k != "id" and k != "password" and not k.endswith("_id")}
            cleaned.append(visible if visible else r)
        return cleaned

    @staticmethod
    def _apply_filters(df, filters):
        for f in filters:
            if f["field"] not in df.columns:
                continue
            if f["op"] == "in":
                allowed = {str(v).lower() for v in f["value"]}
                df = df[df[f["field"]].astype(str).str.lower().isin(allowed)]
            else:
                col = df[f["field"]].astype(str).str.upper()
                df = df[col == str(f["value"]).upper()]
        return df

    @staticmethod
    def _apply_text_search(df, tokens, exclude_cols=None):
        if not tokens:
            return df
        exclude_cols = exclude_cols or set()
        text_cols = [c for c in df.columns
                     if c not in exclude_cols
                     and not (is_numeric_dtype(df[c]) or is_datetime64_any_dtype(df[c]) or is_bool_dtype(df[c]))]
        if not text_cols:
            return df.iloc[0:0]
        blob = df[text_cols].astype(str).agg(" ".join, axis=1).str.lower()
        mask = blob.apply(lambda b: all(t in b for t in tokens))
        return df[mask]

    def run_query(self, spec):
        if not spec.get("table") or spec["table"] not in self.data:
            return {"error": f"Table inconnue : {spec.get('table')}"}

        df = self.data[spec["table"]].copy()
        df = self._apply_filters(df, spec.get("filters", []))
        exclude_cols = self.categorical_cols_by_table.get(spec["table"], set())
        df = self._apply_text_search(df, spec.get("text_search"), exclude_cols)
        matched = len(df)

        if spec.get("group_by"):
            g = spec["group_by"]
            out = df.groupby(g).size().reset_index(name="count").sort_values("count", ascending=False)
            if spec.get("limit"):
                out = out.head(spec["limit"])
            return {"matched": matched, "rows": out.to_dict("records")}

        if spec.get("aggregate"):
            agg_type = spec["aggregate"]["type"]
            if agg_type == "count":
                return {"matched": matched, "rows": [{"result": matched}]}
            if agg_type == "percentage":
                # Calculer le pourcentage par rapport à l'ensemble de la table
                total_total = len(self.data[spec["table"]])
                if total_total == 0:
                    return {"matched": matched, "rows": [{"percentage": 0, "count": matched, "total": 0}]}
                percentage = (matched / total_total) * 100
                return {"matched": matched, "rows": [{"percentage": percentage, "count": matched, "total": total_total}]}
            numeric_cols = df.select_dtypes("number").columns.tolist()
            if not numeric_cols:
                return {"matched": matched, "rows": [{"result": matched}]}
            value = getattr(df[numeric_cols[0]], agg_type)()
            return {"matched": matched, "rows": [{"result": value}]}

        if spec.get("sort") and spec["sort"]["field"] in df.columns:
            df = df.sort_values(spec["sort"]["field"], ascending=(spec["sort"]["dir"] == "asc"))

        if spec.get("select"):
            keep = [c for c in spec["select"] if c in df.columns]
            if keep:
                df = df[keep]

        limit = spec.get("limit", 20)
        rows = df.head(limit).to_dict("records")
        if not spec.get("select"):
            rows = self._strip_technical_columns(rows)
        return {"matched": matched, "rows": rows}

    # ---- questions "guide applicatif" --------------------------------------------------
    @staticmethod
    def is_help_question(q):
        return any(fuzzy_contains(t, q) for t in HELP_TRIGGERS)

    @staticmethod
    def detect_action_entity(q):
        action = None
        for act, aliases in ACTION_ALIASES.items():
            if any(fuzzy_contains(a, q) for a in aliases):
                action = act
                break
        entity = None
        for ent, aliases in ENTITY_ALIASES.items():
            if any(fuzzy_contains(a, q) for a in aliases):
                entity = ent
                break
        return action, entity

    def answer_help_question(self, q):
        action, entity = self.detect_action_entity(q)
        return GUIDE_ANSWERS.get((action, entity), GENERIC_GUIDE_FALLBACK)

    # ---- pipeline complet ---------------------------------------------------------------
    def answer(self, question: str) -> dict:
        """Retourne {'reponse': str, 'table': str|None, 'matched': int|None}."""
        if self.is_help_question(question):
            return {"reponse": self.answer_help_question(question), "table": None, "matched": None}

        spec = self.parse_question(question)
        if spec.get("chitchat") or spec.get("table") is None:
            tables = ", ".join(self.data.keys())
            return {
                "reponse": (
                        "Je peux t'aider sur ces sujets : " + tables + ". "
                                                                       "Tu peux aussi me demander comment utiliser l'application, "
                                                                       "par exemple « comment ajouter une agence ? »."
                ),
                "table": None, "matched": None,
            }

        result = self.run_query(spec)
        reponse = generate_natural_answer(question, spec, result)
        return {"reponse": reponse, "table": spec.get("table"), "matched": result.get("matched")}


# --------------------------------------------------------------------------------------
# 3) Génération de réponses en français — version améliorée, plus naturelle
#    (sans dépendre d'un modèle transformers lourd ; facilement remplaçable / complétable
#    par un vrai LLM si tu veux plus tard, voir generate_with_llm() plus bas)
# --------------------------------------------------------------------------------------

INTRO_LIST = [
    "Voici ce que j'ai trouvé :",
    "Voilà les résultats :",
    "J'ai trouvé ceci :",
    "Voici le détail :",
]

INTRO_SINGLE = [
    "Voici ce que j'ai trouvé :",
    "Voilà l'information demandée :",
    "J'ai trouvé ceci :",
]

INTRO_COUNT = [
    "D'après les données, ",
    "Après vérification, ",
    "Voici la réponse : ",
]

NO_RESULT = [
    "Hmm, je n'ai pas trouvé de résultat qui correspond à ta demande 😊 Tu peux essayer de reformuler ou vérifier l'orthographe ?",
    "Désolé, je n'ai rien trouvé pour ça. Peux-tu préciser un peu plus (nom, statut, agence...) ?",
    "Je ne vois pas de données qui correspondent. Essaie une autre formulation !",
]


def _format_value(v):
    if isinstance(v, float) and v.is_integer():
        return int(v)
    return v


def generate_natural_answer(question: str, spec: dict, result: dict) -> str:
    if "error" in result:
        return result["error"]

    rows = result.get("rows", [])
    if not rows:
        return random.choice(NO_RESULT)

    # cas : pourcentage -> une seule ligne avec "percentage", "count" et "total"
    if len(rows) == 1 and "percentage" in rows[0]:
        percentage = round(rows[0]["percentage"], 1)
        count = rows[0]["count"]
        total = rows[0]["total"]
        table = spec.get("table", "")
        # Déterminer le filtre pour la phrase naturelle
        filter_type = None
        for f in spec.get("filters", []):
            if f["field"] == "type":
                filter_type = f["value"].lower()
                break
        if filter_type:
            return f"{random.choice(INTRO_COUNT)}**{percentage}%** des {table}s sont de type « {filter_type} » ({count} sur {total} au total) 😊 !"
        else:
            return f"{random.choice(INTRO_COUNT)}**{percentage}%** des {table}s correspondent à ta demande ({count} sur {total} au total) 😊 !"
    # cas : agrégat simple (count/sum/mean/max/min) -> une seule ligne avec "result"
    if len(rows) == 1 and "result" in rows[0]:
        val = _format_value(rows[0]["result"])
        agg_type = (spec.get("aggregate") or {}).get("type", "count")
        table = spec.get("table", "")
        phrase = {
            "count": f"{random.choice(INTRO_COUNT)}il y a **{val}** {table}s en tout !",
            "sum": f"{random.choice(INTRO_COUNT)}la somme demandée est de **{val}**.",
            "mean": f"{random.choice(INTRO_COUNT)}la moyenne est de **{val}** environ.",
            "max": f"{random.choice(INTRO_COUNT)}la valeur maximale est **{val}**.",
            "min": f"{random.choice(INTRO_COUNT)}la valeur minimale est **{val}**.",
        }.get(agg_type, f"Voilà le résultat : **{val}** !")
        return phrase

    # cas : regroupement (group_by) -> liste "clé : count"
    if spec.get("group_by") and rows and "count" in rows[0]:
        gcol = spec["group_by"]
        lines = []
        for r in rows[:10]:
            key = r.get(gcol, "?")
            lines.append(f"- {key} : **{r['count']}**")
        suffix = f"\n… et {len(rows) - 10} autres catégories !" if len(rows) > 10 else ""
        return f"{random.choice(INTRO_LIST)}\n" + "\n".join(lines) + suffix

    # cas : une seule ligne de détail -> phrase fluide "champ : valeur, champ : valeur"
    if len(rows) == 1:
        parts = [f"**{k}** : {v}" for k, v in rows[0].items()]
        return f"{random.choice(INTRO_SINGLE)} " + " • ".join(parts) + "."

    # cas général : plusieurs lignes -> liste à puces, limitée à 10 + total
    lines = []
    for r in rows[:10]:
        parts = [f"**{k}** : {v}" for k, v in r.items()]
        lines.append("- " + " • ".join(parts))
    suffix = f"\n… et {len(rows) - 10} autres résultats !" if len(rows) > 10 else ""
    return f"J'ai trouvé **{len(rows)}** résultats. {random.choice(INTRO_LIST)}\n" + "\n".join(lines) + suffix


# --------------------------------------------------------------------------------------
# 4) (Optionnel) génération via un vrai mini-LLM local, comme dans le notebook.
#    Désactivé par défaut car lourd à charger sur un serveur classique. Pour l'activer,
#    mets ENABLE_LOCAL_LLM=true dans l'environnement (voir app.py) — nécessite `torch`
#    et `transformers` installés, et un peu de RAM/CPU disponible.
# --------------------------------------------------------------------------------------

_generator = None


def _get_generator():
    global _generator
    if _generator is None:
        from transformers import pipeline
        import torch
        device = 0 if torch.cuda.is_available() else -1
        _generator = pipeline("text-generation", model="bigscience/bloomz-560m", device=device)
        _generator.model.generation_config.max_length = None
    return _generator


def generate_with_llm(question: str, result: dict) -> str:
    rows = result.get("rows", [])
    if not rows:
        return random.choice(NO_RESULT)
    resume = str(rows[:15])
    prompt = (
        "Tu es un assistant qui répond en français, de façon claire, chaleureuse et concise (2 à 4 phrases), "
        "à une question posée sur une base de données bancaire. "
        "Utilise uniquement les chiffres donnés, n'invente rien.\n\n"
        f"Question: {question}\n"
        f"Résultat calculé: {resume}\n"
        "Réponse en français:"
    )
    try:
        out = _get_generator()(
            prompt, max_new_tokens=120, do_sample=False, return_full_text=False,
            no_repeat_ngram_size=4, repetition_penalty=1.3,
        )[0]["generated_text"]
        reponse = out.strip()
        if len(reponse) < 8:
            raise ValueError("réponse trop courte")
        return reponse
    except Exception:
        return None  # l'appelant retombera sur generate_natural_answer