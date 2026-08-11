"""
Gestionnaire de requêtes directes sur la base de données.
Répond avec des tableaux HTML sans passer par un LLM.
Même logique que ChatService.java côté Spring Boot.
"""

import re
import unicodedata
from datetime import datetime
from typing import Optional


def strip_accents(s: str) -> str:
    return "".join(c for c in unicodedata.normalize("NFD", s) if unicodedata.category(c) != "Mn")


def norm(text: str) -> str:
    return strip_accents(text.lower().strip())


def matches(q: str, *keywords: str) -> bool:
    return all(kw in q for kw in keywords)


# ── Couleurs Attijari ──────────────────────────────────────────────────────────
RED   = "#E63020"
GOLD  = "#F5A800"
GREEN = "#22c55e"
GRAY  = "#6b7280"


def status_badge(status: str) -> str:
    if status == "ATTENTE":
        color = GOLD
    elif status == "REJETE":
        color = RED
    elif status.startswith("VALIDE"):
        color = GREEN
    else:
        color = GRAY
    return f"<span style='background:{color};color:#fff;padding:2px 6px;border-radius:4px;font-size:11px;white-space:nowrap'>{status}</span>"


def table_header(*cols: str) -> str:
    ths = "".join(f"<th style='padding:6px 8px;white-space:nowrap'>{c}</th>" for c in cols)
    return f"<thead><tr style='background:{RED};color:#fff'>{ths}</tr></thead>"


def td(val) -> str:
    return f"<td style='padding:5px 8px;border-bottom:1px solid #f0f0ec'>{val if val is not None else '-'}</td>"


def row_style(i: int) -> str:
    return "#fff" if i % 2 == 0 else "#fff8f7"


# ══════════════════════════════════════════════════════════════════════════════
# Extracteurs
# ══════════════════════════════════════════════════════════════════════════════

STOP = {
    "liste","des","les","de","la","le","du","demande","demandes","pour","par",
    "tous","toutes","voir","affiche","montre","statut","attente","rejet","valid",
    "approuv","type","agence","utilisateur","en","avec","au","rdv","rendez","client",
    "user","valide","valides","creees","créées","crees","creee","créee"
}

def extract_name(q: str) -> Optional[str]:
    """Extrait un prénom/nom après 'de', 'par', 'pour'."""
    m = re.search(
        r"(?:de|pour|par|d')\s+([a-zàâäéèêëîïôöùûüç][a-zàâäéèêëîïôöùûüç\s]{1,25}?)(?:\s*$|\s+(?:en|avec|statut|type|le|du|au|le|la))",
        q, re.IGNORECASE
    )
    if m:
        candidate = m.group(1).strip()
        if candidate.lower() not in STOP and len(candidate) >= 3:
            return candidate

    # Fallback mot par mot
    words = q.split()
    next_is_name = False
    for w in words:
        if w in ("de", "par", "pour", "d"):
            next_is_name = True
            continue
        if next_is_name and w.lower() not in STOP and len(w) >= 3:
            return w
        next_is_name = False
    return None


MONTHS = {
    "janvier":"01","février":"02","fevrier":"02","mars":"03","avril":"04",
    "mai":"05","juin":"06","juillet":"07","août":"08","aout":"08",
    "septembre":"09","octobre":"10","novembre":"11","décembre":"12","decembre":"12"
}

def extract_date(q: str) -> Optional[str]:
    """Retourne 'dd/MM' ou 'dd/MM/yyyy' pour filtrer avec startsWith."""
    m = re.search(r"(\d{1,2})[/\-](\d{1,2})(?:[/\-](\d{4}))?", q)
    if m:
        day = m.group(1).zfill(2)
        mon = m.group(2).zfill(2)
        return f"{day}/{mon}/{m.group(3)}" if m.group(3) else f"{day}/{mon}"

    pattern = r"(\d{1,2})\s+(" + "|".join(MONTHS) + r")(?:\s+(\d{4}))?"
    m2 = re.search(pattern, q, re.IGNORECASE)
    if m2:
        day = m2.group(1).zfill(2)
        mon = MONTHS[m2.group(2).lower()]
        return f"{day}/{mon}/{m2.group(3)}" if m2.group(3) else f"{day}/{mon}"
    return None


def format_date(iso_date) -> str:
    if iso_date is None:
        return "-"
    try:
        if hasattr(iso_date, "strftime"):
            return iso_date.strftime("%d/%m/%Y")
        return str(iso_date)[:10].replace("-", "/")
    except Exception:
        return str(iso_date)


# ══════════════════════════════════════════════════════════════════════════════
# Handler principal
# ══════════════════════════════════════════════════════════════════════════════

class DirectQueryHandler:

    def __init__(self, connection):
        self.conn = connection

    def handle(self, question: str) -> Optional[str]:
        """Retourne du HTML ou None si pas de correspondance directe."""
        if not self.conn:
            return None
        q = norm(question)

        # ── DEMANDES ──────────────────────────────────────────────────────────
        if "demande" in q and not any(k in q for k in ("comment", "faire", "créer", "creer")):

            if any(k in q for k in ("combien", "nombre", "stats", "statistique")):
                return self._demandes_stats()

            status_filter = None
            if "attente"           in q: status_filter = "ATTENTE"
            elif "rejet" in q or "refus" in q: status_filter = "REJETE"
            elif "valid" in q or "approuv" in q: status_filter = "VALIDE"

            name       = extract_name(q)
            date_str   = extract_date(q)
            date_field = "date_approbation" if ("approuv" in q or "approbation" in q) else "date_demande"

            # "validées/approuvées par X" → filtre sur validateurStructure
            validated_by = (
                name is not None and
                ("valid" in q or "approuv" in q) and
                f"par {norm(name)}" in q
            )

            return self._demandes_table(status_filter, name, validated_by, date_str, date_field)

        # ── UTILISATEURS ──────────────────────────────────────────────────────
        if "utilisateur" in q or "user" in q:
            if "combien" in q or "nombre" in q:
                return self._simple_stat("utilisateurs", "users")
            if any(k in q for k in ("liste", "tous", "voir")):
                return self._users_table()

        # ── AGENCES ───────────────────────────────────────────────────────────
        if "agence" in q:
            if "combien" in q or "nombre" in q:
                return self._simple_stat("agences", "agence")
            name = extract_name(q)
            if name and any(k in q for k in ("par", "cre", "créé", "de")):
                return self._agences_by_user(name)
            if any(k in q for k in ("liste", "toutes", "voir", "donner")):
                return self._agences_table()

        # ── CLIENTS ───────────────────────────────────────────────────────────
        if "client" in q:
            if "combien" in q or "nombre" in q:
                return self._simple_stat("clients", "client")
            if any(k in q for k in ("liste", "tous", "voir")):
                return self._clients_table()

        # ── RENDEZ-VOUS ───────────────────────────────────────────────────────
        if "rendez" in q or "rdv" in q:
            if "combien" in q or "nombre" in q:
                return self._simple_stat("rendez-vous", "rendez_vous")
            if any(k in q for k in ("liste", "tous", "voir")):
                return self._rdv_table()

        # ── SEGMENTS ──────────────────────────────────────────────────────────
        if "segment" in q and "sous" not in q:
            if "combien" in q or "nombre" in q:
                return self._simple_stat("segments", "segment")
            if any(k in q for k in ("liste", "tous", "voir", "donner")):
                return self._ref_table("segment", ["code", "libelle"], ["Code", "Libellé"], "Segments")

        # ── SOUS-SEGMENTS ─────────────────────────────────────────────────────
        if "sous" in q and "segment" in q:
            if "combien" in q or "nombre" in q:
                return self._simple_stat("sous-segments", "sous_segment")
            if any(k in q for k in ("liste", "tous", "voir", "donner")):
                return self._ref_table("sous_segment", ["code", "libelle"], ["Code", "Libellé"], "Sous-segments")

        # ── MARCHÉS ───────────────────────────────────────────────────────────
        if "march" in q:
            if "combien" in q or "nombre" in q:
                return self._simple_stat("marchés", "marche")
            if any(k in q for k in ("liste", "tous", "voir", "donner")):
                return self._ref_table("marche", ["libelle"], ["Libellé"], "Marchés")

        # ── PRODUITS ──────────────────────────────────────────────────────────
        if "produit" in q:
            if "combien" in q or "nombre" in q:
                return self._simple_stat("produits", "produit")
            if any(k in q for k in ("liste", "tous", "voir", "donner")):
                return self._ref_table("produit", ["libelle", "sous_categorie", "condition_de_vente"],
                                       ["Libellé", "Sous-catégorie", "Condition de vente"], "Produits")

        # ── OPÉRATIONS ────────────────────────────────────────────────────────
        if "operat" in q or "operat" in q:
            if "combien" in q or "nombre" in q:
                return self._simple_stat("opérations", "operation")
            if any(k in q for k in ("liste", "tous", "voir", "donner")):
                return self._ref_table("operation", ["libelle", "categorie", "cannaux"],
                                       ["Libellé", "Catégorie", "Canaux"], "Opérations")

        # ── SPÉCIALITÉS ───────────────────────────────────────────────────────
        if "special" in q:
            if "combien" in q or "nombre" in q:
                return self._simple_stat("spécialités", "specialite")
            if any(k in q for k in ("liste", "tous", "voir", "donner")):
                return self._ref_table("specialite", ["code_specialite", "libelle"],
                                       ["Code", "Libellé"], "Spécialités")

        return None  # pas de correspondance → laisser le moteur existant traiter

    # ── DEMANDES ──────────────────────────────────────────────────────────────

    def _demandes_table(self, status_filter, name, validated_by, date_str, date_field) -> str:
        try:
            # Requête principale avec jointures
            sql = """
                SELECT
                    d.id,
                    d.type,
                    d.status,
                    d.date_demande,
                    d.date_approbation,
                    u.prenom  AS creator_prenom,
                    u.nom     AS creator_nom,
                    v.prenom  AS validator_prenom,
                    v.nom     AS validator_nom,
                    COALESCE(ag.nom, pr.libelle, op.libelle, sp.libelle, ma.libelle, sg.libelle) AS partie
                FROM demande d
                LEFT JOIN users u  ON u.id  = d.user_id
                LEFT JOIN users v  ON v.id  = d.validateur_structure_id
                LEFT JOIN agence ag ON ag.id = d.agence_id
                LEFT JOIN produit pr ON pr.id = d.produit_id
                LEFT JOIN operation op ON op.id = d.operation_id
                LEFT JOIN specialite sp ON sp.id = d.specialite_id
                LEFT JOIN marche ma ON ma.id = d.marche_id
                LEFT JOIN segment sg ON sg.id = d.segment_id
                WHERE 1=1
            """
            params = []

            if status_filter:
                sql += " AND d.status LIKE %s"
                params.append(f"%{status_filter}%")

            if name:
                n = f"%{name.lower()}%"
                if validated_by:
                    sql += " AND (LOWER(v.prenom) LIKE %s OR LOWER(v.nom) LIKE %s)"
                    params += [n, n]
                else:
                    sql += " AND (LOWER(u.prenom) LIKE %s OR LOWER(u.nom) LIKE %s)"
                    params += [n, n]

            if date_str:
                # Convertir dd/MM[/yyyy] en format SQL
                parts = date_str.split("/")
                if len(parts) == 3:
                    sql_date = f"{parts[2]}-{parts[1]}-{parts[0]}"
                    sql += f" AND DATE({date_field}) = %s"
                    params.append(sql_date)
                else:
                    sql += f" AND TO_CHAR({date_field}, 'DD/MM') = %s"
                    params.append(f"{parts[0]}/{parts[1]}")

            sql += " ORDER BY d.id DESC"

            with self.conn.cursor() as cur:
                cur.execute(sql, params)
                rows = cur.fetchall()

            if not rows:
                return "<p>Aucune demande trouvée pour ces critères.</p>"

            # Titre
            person_label = f"validées par {name}" if validated_by else (f"de {name}" if name else None)
            status_label = {"ATTENTE": "En attente", "REJETE": "Rejetées", "VALIDE": "Validées/Approuvées"}.get(status_filter or "", status_filter)
            date_label = (("approuvées le " if date_field == "date_approbation" else "créées le ") + date_str) if date_str else None

            parts_title = []
            if person_label: parts_title.append(f"Demandes {person_label}")
            else: parts_title.append("Toutes les demandes")
            if status_label: parts_title.append(status_label)
            if date_label:   parts_title.append(date_label)
            title = " — ".join(parts_title) + f" ({len(rows)})"

            html = [f"<p><strong>{title}</strong></p>"]
            html.append("<div style='overflow-x:auto'>")
            html.append("<table style='width:100%;border-collapse:collapse;font-size:12px'>")
            html.append(table_header("ID","Type","Statut","Partie","Créé par","Validé par","Date demande","Date approbation"))
            html.append("<tbody>")
            for i, r in enumerate(rows):
                bg = row_style(i)
                creator = f"{r[5] or ''} {r[6] or ''}".strip() or "-"
                validator = f"{r[7] or ''} {r[8] or ''}".strip() or "-"
                html.append(f"<tr style='background:{bg}'>")
                html.append(td(r[0]))
                html.append(td(r[1] or "-"))
                html.append(td(status_badge(r[2] or "-")))
                html.append(td(r[9] or "-"))
                html.append(td(creator))
                html.append(td(validator))
                html.append(td(format_date(r[3])))
                html.append(td(format_date(r[4])))
                html.append("</tr>")
            html.append("</tbody></table></div>")
            return "".join(html)
        except Exception as e:
            return f"<p>Erreur lors de la récupération des demandes : {e}</p>"

    def _demandes_stats(self) -> str:
        try:
            with self.conn.cursor() as cur:
                cur.execute("SELECT status, COUNT(*) FROM demande GROUP BY status ORDER BY COUNT(*) DESC")
                by_status = cur.fetchall()
                cur.execute("SELECT type, COUNT(*) FROM demande GROUP BY type ORDER BY COUNT(*) DESC")
                by_type = cur.fetchall()
                cur.execute("SELECT COUNT(*) FROM demande")
                total = cur.fetchone()[0]

            html = [f"<p><strong>Statistiques des demandes ({total} au total)</strong></p>"]
            html.append("<div style='display:flex;gap:16px;flex-wrap:wrap'>")
            html.append("<div><p style='font-weight:600;margin-bottom:6px'>Par statut</p>")
            html.append("<table style='border-collapse:collapse;font-size:12px'>")
            for s, c in by_status:
                html.append(f"<tr>{td(status_badge(s or '?'))}{td(f'<strong>{c}</strong>')}</tr>")
            html.append("</table></div>")
            html.append("<div><p style='font-weight:600;margin-bottom:6px'>Par type</p>")
            html.append("<table style='border-collapse:collapse;font-size:12px'>")
            for t, c in by_type:
                html.append(f"<tr>{td(t or '?')}{td(f'<strong>{c}</strong>')}</tr>")
            html.append("</table></div></div>")
            return "".join(html)
        except Exception as e:
            return f"<p>Erreur statistiques : {e}</p>"

    # ── UTILISATEURS ──────────────────────────────────────────────────────────

    def _users_table(self) -> str:
        try:
            with self.conn.cursor() as cur:
                cur.execute("SELECT prenom, nom, email, role FROM users ORDER BY nom")
                rows = cur.fetchall()
            if not rows:
                return "<p>Aucun utilisateur trouvé.</p>"
            html = [f"<p><strong>Utilisateurs ({len(rows)})</strong></p>"]
            html.append("<div style='overflow-x:auto'><table style='width:100%;border-collapse:collapse;font-size:12px'>")
            html.append(table_header("Prénom","Nom","Email","Rôle"))
            html.append("<tbody>")
            for i, r in enumerate(rows):
                bg = row_style(i)
                html.append(f"<tr style='background:{bg}'>{''.join(td(c) for c in r)}</tr>")
            html.append("</tbody></table></div>")
            return "".join(html)
        except Exception as e:
            return f"<p>Erreur utilisateurs : {e}</p>"

    # ── AGENCES ───────────────────────────────────────────────────────────────

    def _agences_table(self) -> str:
        try:
            with self.conn.cursor() as cur:
                cur.execute("SELECT code_agence, nom, direction, status FROM agence ORDER BY nom")
                rows = cur.fetchall()
            if not rows:
                return "<p>Aucune agence trouvée.</p>"
            html = [f"<p><strong>Agences ({len(rows)})</strong></p>"]
            html.append("<div style='overflow-x:auto'><table style='width:100%;border-collapse:collapse;font-size:12px'>")
            html.append(table_header("Code","Nom","Direction","Statut"))
            html.append("<tbody>")
            for i, r in enumerate(rows):
                bg = row_style(i)
                html.append(f"<tr style='background:{bg}'>{''.join(td(c) for c in r)}</tr>")
            html.append("</tbody></table></div>")
            return "".join(html)
        except Exception as e:
            return f"<p>Erreur agences : {e}</p>"

    def _agences_by_user(self, name: str) -> str:
        """Agences liées aux demandes créées par un utilisateur donné."""
        try:
            n = f"%{name.lower()}%"
            with self.conn.cursor() as cur:
                cur.execute("""
                    SELECT DISTINCT ag.code_agence, ag.nom, ag.direction, ag.status
                    FROM agence ag
                    JOIN demande d ON d.agence_id = ag.id
                    JOIN users u   ON u.id = d.user_id
                    WHERE LOWER(u.prenom) LIKE %s OR LOWER(u.nom) LIKE %s
                    ORDER BY ag.nom
                """, (n, n))
                rows = cur.fetchall()
            if not rows:
                return f"<p>Aucune agence trouvée pour les demandes créées par <strong>{name}</strong>.</p>"
            html = [f"<p><strong>Agences des demandes de {name} ({len(rows)})</strong></p>"]
            html.append("<div style='overflow-x:auto'><table style='width:100%;border-collapse:collapse;font-size:12px'>")
            html.append(table_header("Code", "Nom", "Direction", "Statut"))
            html.append("<tbody>")
            for i, r in enumerate(rows):
                bg = row_style(i)
                html.append(f"<tr style='background:{bg}'>{''.join(td(c) for c in r)}</tr>")
            html.append("</tbody></table></div>")
            return "".join(html)
        except Exception as e:
            return f"<p>Erreur : {e}</p>"

    def _clients_table(self) -> str:
        try:
            with self.conn.cursor() as cur:
                # Récupérer les vraies colonnes disponibles
                cur.execute("""
                    SELECT column_name FROM information_schema.columns
                    WHERE table_schema = 'public' AND table_name = 'client'
                    ORDER BY ordinal_position
                """)
                cols = [r[0] for r in cur.fetchall()]
                cur.execute("SELECT COUNT(*) FROM client")
                total = cur.fetchone()[0]

                # Colonnes préférées selon ce qui existe
                wanted = ["nom", "prenom", "email", "telephone", "profession",
                          "genre", "nationalite", "adresse", "cin", "etat"]
                display = [c for c in wanted if c in cols]
                if not display:
                    display = cols[:6]

                cols_sql = ", ".join(f'"{c}"' for c in display)
                cur.execute(f"SELECT {cols_sql} FROM client ORDER BY id LIMIT 20")
                rows = cur.fetchall()

            if not rows:
                return "<p>Aucun client trouvé.</p>"

            headers = {
                "nom": "Nom", "prenom": "Prénom", "email": "Email",
                "telephone": "Téléphone", "profession": "Profession",
                "genre": "Genre", "nationalite": "Nationalité",
                "adresse": "Adresse", "cin": "CIN", "etat": "État"
            }
            display_headers = [headers.get(c, c) for c in display]

            html = [f"<p><strong>Clients ({total} au total — {len(rows)} affichés)</strong></p>"]
            html.append("<div style='overflow-x:auto'><table style='width:100%;border-collapse:collapse;font-size:12px'>")
            html.append(table_header(*display_headers))
            html.append("<tbody>")
            for i, r in enumerate(rows):
                bg = row_style(i)
                html.append(f"<tr style='background:{bg}'>{''.join(td(c) for c in r)}</tr>")
            html.append("</tbody></table></div>")
            return "".join(html)
        except Exception as e:
            return f"<p>Erreur clients : {e}</p>"

    # ── RENDEZ-VOUS ───────────────────────────────────────────────────────────

    def _rdv_table(self) -> str:
        try:
            with self.conn.cursor() as cur:
                cur.execute("""
                    SELECT client_nom, client_prenom, date_rendez_vous, heure_rendez_vous, type_rendez_vous, status
                    FROM rendez_vous ORDER BY date_rendez_vous DESC
                """)
                rows = cur.fetchall()
            if not rows:
                return "<p>Aucun rendez-vous trouvé.</p>"
            html = [f"<p><strong>Rendez-vous ({len(rows)})</strong></p>"]
            html.append("<div style='overflow-x:auto'><table style='width:100%;border-collapse:collapse;font-size:12px'>")
            html.append(table_header("Client","Prénom","Date","Heure","Type","Statut"))
            html.append("<tbody>")
            for i, r in enumerate(rows):
                bg = row_style(i)
                html.append(f"<tr style='background:{bg}'>{''.join(td(c) for c in r)}</tr>")
            html.append("</tbody></table></div>")
            return "".join(html)
        except Exception as e:
            return f"<p>Erreur rendez-vous : {e}</p>"

    # ── STATS SIMPLE ──────────────────────────────────────────────────────────

    def _simple_stat(self, label: str, table: str) -> str:
        try:
            with self.conn.cursor() as cur:
                cur.execute(f'SELECT COUNT(*) FROM "{table}"')
                count = cur.fetchone()[0]
            return f"<p>Il y a actuellement <strong>{count} {label}</strong> dans la base de données.</p>"
        except Exception as e:
            return f"<p>Erreur : {e}</p>"

    def _ref_table(self, table: str, columns: list, headers: list, title: str) -> str:
        """Tableau générique pour les entités référentielles."""
        try:
            cols_sql = ", ".join(f'"{c}"' for c in columns)
            with self.conn.cursor() as cur:
                cur.execute(f'SELECT {cols_sql} FROM "{table}" ORDER BY {columns[-1]}')
                rows = cur.fetchall()
            if not rows:
                return f"<p>Aucun(e) {title.lower()} trouvé(e).</p>"
            html = [f"<p><strong>{title} ({len(rows)})</strong></p>"]
            html.append("<div style='overflow-x:auto'>")
            html.append("<table style='width:100%;border-collapse:collapse;font-size:12px'>")
            html.append(table_header(*headers))
            html.append("<tbody>")
            for i, r in enumerate(rows):
                bg = row_style(i)
                html.append(f"<tr style='background:{bg}'>")
                html.extend(td(v) for v in r)
                html.append("</tr>")
            html.append("</tbody></table></div>")
            return "".join(html)
        except Exception as e:
            return f"<p>Erreur lors de la récupération de {title.lower()} : {e}</p>"
