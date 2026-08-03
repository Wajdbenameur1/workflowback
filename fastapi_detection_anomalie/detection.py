"""
Logique de détection d'anomalies clients.
Reprend exactement les règles métier + le modèle Isolation Forest du notebook,
mais sous forme de fonctions réutilisables (sans upload Colab, sans plots).
"""

import re
import pandas as pd
import numpy as np
from sklearn.ensemble import IsolationForest
from sklearn.preprocessing import OrdinalEncoder

CHAMPS_OBLIGATOIRES = [
    "Nom", "Prénom", "Genre", "Nationalité", "Email",
    "Téléphone", "Adresse", "Profession",
    "CSP (Catégorie Socio-Pro)", "Etat Civil", "CIN", "Date de naissance"
]

GENRES_VALIDES = {"M", "F"}
NATIONALITES_VALIDES = {"Tunisienne", "Marocaine", "Française", "Algerienne", "Italienne", "Libyenne"}
ETAT_CIVIL_VALIDES = {"Celibataire", "Marie", "Divorce", "Veuf", "Marié"}
PLACEHOLDERS_ADRESSE = {"xxxx", "x", "n/a", "na", "-", "test", "???"}
EMAIL_REGEX = re.compile(r"^[\w\.\-]+@[\w\-]+\.[a-zA-Z]{2,}$")

# Préfixes valides en Tunisie : 2x (Ooredoo), 3x (Orange), 4x (Telecom), 5x (Ooredoo/Orange), 7x (Fixe), 9x (Telecom)
PREFIXES_TELEPHONE_TUNISIE = {"2", "3", "4", "5", "7", "9"}

SMIG_TUNISIE = 430.0
PROFESSIONS_HAUT_REVENU = {"médecin", "medecin", "ingénieur", "ingenieur", "architecte", "directeur", "consultant", "avocat", "pharmacien"}

COLONNES_MODELE = [
    "CIN", "Age", "Genre", "Nationalité", "Profession",
    "CSP (Catégorie Socio-Pro)", "Etat Civil", "Entré en relation",
    "Statut Arrijari Up", "Marché ID", "Segment (NMR)", "Sous-segment ID",
]


def detecter_anomalies_regles(df: pd.DataFrame) -> pd.DataFrame:
    """Applique toutes les règles métier strictes et retourne un DataFrame d'anomalies."""
    anomalies = []

    def add_anomaly(client_id, colonne, valeur, raison):
        anomalies.append({"ID": client_id, "Colonne": colonne, "Valeur": valeur, "Raison": raison})

    # --- 1. Champs obligatoires (L'absence d'une information est une anomalie) ---
    for col in CHAMPS_OBLIGATOIRES:
        if col not in df.columns:
            for idx in df.index:
                add_anomaly(df.loc[idx, "ID"], col, None, f"Champ '{col}' absent du dossier (Information obligatoire)")
            continue

        for idx, val in df[col].items():
            cid = df.loc[idx, "ID"]
            if pd.isna(val) or (isinstance(val, str) and val.strip() == ""):
                add_anomaly(cid, col, val, f"Information obligatoire manquante ({col})")

    # --- 2. CIN (8 chiffres obligatoire) ---
    if "CIN" in df.columns:
        for idx, val in df["CIN"].items():
            cid = df.loc[idx, "ID"]
            if pd.isna(val):
                continue
            try:
                num_cin = int(val)
                if num_cin <= 0:
                    add_anomaly(cid, "CIN", val, "CIN négatif ou nul (impossible)")
                elif len(str(abs(num_cin))) != 8:
                    add_anomaly(cid, "CIN", val, f"CIN à {len(str(abs(num_cin)))} chiffres (exactement 8 attendus)")
            except (ValueError, TypeError):
                add_anomaly(cid, "CIN", val, "Format de CIN invalide (chiffres attendus)")

        doublons_cin = df[df["CIN"].duplicated(keep=False) & df["CIN"].notna()].sort_values("CIN")
        for idx, row in doublons_cin.iterrows():
            add_anomaly(row["ID"], "CIN", row["CIN"], "CIN en doublon (partagé avec un autre client)")

    # --- 3. Téléphone (8 chiffres, conforme aux opérateurs Tunisie : TT / Ooredoo / Orange / Fixe) ---
    if "Téléphone" in df.columns:
        for idx, val in df["Téléphone"].items():
            cid = df.loc[idx, "ID"]
            if pd.isna(val) or str(val).strip() == "":
                continue
            chiffres = re.sub(r"\D", "", str(val))
            if len(chiffres) != 8:
                add_anomaly(cid, "Téléphone", val, f"Numéro à {len(chiffres)} chiffres (exactement 8 attendus)")
            elif chiffres[0] not in PREFIXES_TELEPHONE_TUNISIE:
                add_anomaly(cid, "Téléphone", val, "Numéro non conforme aux lignes Tunisie (Télécom / Ooredoo / Orange / Fixe)")

    # --- 4. Règle Etat Civil & Entré en relation ---
    # Si le client est Marié(e), 'Entré en relation' doit obligatoirement être True
    if "Etat Civil" in df.columns and "Entré en relation" in df.columns:
        for idx, row in df.iterrows():
            cid = row["ID"]
            etat_civ = str(row.get("Etat Civil", "")).strip().lower()
            entre_rel = row.get("Entré en relation")
            if etat_civ in ["marie", "marié"]:
                if pd.isna(entre_rel) or entre_rel is False or str(entre_rel).strip().lower() in ["false", "0", "non"]:
                    add_anomaly(cid, "Entré en relation", entre_rel, "Client marié(e) : 'Entré en relation' doit être obligatoirement activé (True)")

    # --- 5. CSP / Salaire (SMIG minimum 430 DT et cohérence selon profession) ---
    if "CSP (Catégorie Socio-Pro)" in df.columns:
        for idx, row in df.iterrows():
            cid = row["ID"]
            val_csp = row.get("CSP (Catégorie Socio-Pro)")
            val_prof = str(row.get("Profession", "")).strip().lower()

            if pd.notna(val_csp):
                try:
                    csp_float = float(val_csp)
                    # Si la valeur stockée représente directement le revenu en DT (ex: 400 DT < 430 DT)
                    if 0 < csp_float < SMIG_TUNISIE and csp_float > 10.0:
                        add_anomaly(cid, "CSP (Catégorie Socio-Pro)", val_csp, f"Salaire inférieur au SMIG légal en Tunisie ({SMIG_TUNISIE:.0f} DT)")
                    elif csp_float < 1.0 and csp_float > 0:
                        add_anomaly(cid, "CSP (Catégorie Socio-Pro)", val_csp, "Indice CSP irréaliste (< 1.0)")
                    
                    # Cohérence profession et CSP
                    if val_prof in PROFESSIONS_HAUT_REVENU and csp_float < 2.0:
                        add_anomaly(cid, "CSP (Catégorie Socio-Pro)", val_csp, f"CSP/Revenu anormalement bas pour la profession de {row.get('Profession')}")
                except (ValueError, TypeError):
                    pass

    # --- Genre ---
    if "Genre" in df.columns:
        for idx, val in df["Genre"].items():
            if pd.notna(val) and str(val).strip() not in GENRES_VALIDES:
                add_anomaly(df.loc[idx, "ID"], "Genre", val, "Valeur de genre non standard (attendu : M ou F)")

    # --- Nationalité ---
    if "Nationalité" in df.columns:
        for idx, val in df["Nationalité"].items():
            if pd.notna(val) and str(val).strip() not in NATIONALITES_VALIDES:
                add_anomaly(df.loc[idx, "ID"], "Nationalité", val, "Nationalité non valide ou mal orthographiée")

    # --- Email ---
    if "Email" in df.columns:
        for idx, val in df["Email"].items():
            if pd.notna(val) and str(val).strip() != "" and not EMAIL_REGEX.match(str(val).strip()):
                add_anomaly(df.loc[idx, "ID"], "Email", val, "Format d'email invalide")

    # --- Adresse ---
    if "Adresse" in df.columns:
        for idx, val in df["Adresse"].items():
            if pd.notna(val) and str(val).strip().lower() in PLACEHOLDERS_ADRESSE:
                add_anomaly(df.loc[idx, "ID"], "Adresse", val, "Adresse factice / placeholder")

    # --- Date de naissance ---
    if "Date de naissance" in df.columns:
        today = pd.Timestamp.today()
        for idx, val in df["Date de naissance"].items():
            if pd.isna(val) or str(val).strip() == "":
                continue
            try:
                date_val = pd.to_datetime(val)
                age = (today - date_val).days / 365.25
                if date_val > today:
                    add_anomaly(df.loc[idx, "ID"], "Date de naissance", val, "Date de naissance dans le futur")
                elif age > 100:
                    add_anomaly(df.loc[idx, "ID"], "Date de naissance", val, f"Âge irréaliste ({age:.0f} ans)")
                elif age < 18:
                    add_anomaly(df.loc[idx, "ID"], "Date de naissance", val, f"Âge trop jeune pour un client ({age:.0f} ans)")
            except Exception:
                add_anomaly(df.loc[idx, "ID"], "Date de naissance", val, "Date invalide / non reconnue")

    # --- Etat civil ---
    if "Etat Civil" in df.columns:
        for idx, val in df["Etat Civil"].items():
            if pd.notna(val) and str(val).strip() != "" and str(val).strip() not in ETAT_CIVIL_VALIDES:
                add_anomaly(df.loc[idx, "ID"], "Etat Civil", val, "État civil mal formaté/orthographié")

    return pd.DataFrame(anomalies, columns=["ID", "Colonne", "Valeur", "Raison"])


def detecter_anomalies_ml(df: pd.DataFrame, contamination: float = 0.05) -> pd.DataFrame:
    """Applique l'Isolation Forest sur le profil global du client, comme dans le notebook."""
    features_df = df.copy()
    if "Date de naissance" in features_df.columns:
        features_df["Age"] = (
            pd.Timestamp.today() - pd.to_datetime(features_df["Date de naissance"], errors="coerce")
        ).dt.days / 365.25
    else:
        features_df["Age"] = 35.0


    colonnes_dispo = [c for c in COLONNES_MODELE if c in features_df.columns]
    X = features_df[colonnes_dispo].copy()

    # Toute colonne non purement numérique (object, datetime, etc.) est traitée comme catégorielle
    colonnes_cat = [c for c in colonnes_dispo if not pd.api.types.is_numeric_dtype(X[c])]
    if "Genre" in colonnes_dispo and "Genre" not in colonnes_cat:
        colonnes_cat.append("Genre")
    colonnes_cat = list(dict.fromkeys(colonnes_cat))

    for c in colonnes_cat:
        X[c] = X[c].astype(str)

    encoder = OrdinalEncoder(handle_unknown="use_encoded_value", unknown_value=-1)
    if colonnes_cat:
        X[colonnes_cat] = encoder.fit_transform(X[colonnes_cat])

    X = X.fillna(X.median(numeric_only=True))

    model = IsolationForest(n_estimators=300, contamination=contamination, random_state=42)
    model.fit(X)

    features_df["anomaly_score"] = model.decision_function(X)
    features_df["is_anomaly_ml"] = model.predict(X) == -1

    anomalies_ml = features_df[features_df["is_anomaly_ml"]][["ID", "anomaly_score"]].copy()
    anomalies_ml["Colonne"] = "Profil global"
    anomalies_ml["Valeur"] = "-"
    anomalies_ml["Raison"] = (
        "Profil client atypique détecté par le modèle (Isolation Forest), score = "
        + anomalies_ml["anomaly_score"].round(3).astype(str)
    )
    return anomalies_ml[["ID", "Colonne", "Valeur", "Raison"]]


def analyser_dataframe(df: pd.DataFrame, contamination: float = 0.05):
    """
    Pipeline complet : règles métier + ML, puis fusion et récap par client.
    Retourne (anomalies_completes_df, recap_client_df).
    """
    anomalies_regles_df = detecter_anomalies_regles(df)
    anomalies_ml_df = detecter_anomalies_ml(df, contamination=contamination)

    cols_extra = [c for c in ["Email", "Téléphone", "CIN", "Adresse", "Genre", "Date de naissance", "Profession"] if c in df.columns]

    anomalies_completes = pd.concat([anomalies_regles_df, anomalies_ml_df], ignore_index=True)
    cols_to_merge = ["ID", "Nom", "Prénom"] + [c for c in cols_extra if c not in ["Nom", "Prénom"]]
    cols_to_merge = list(dict.fromkeys(cols_to_merge))
    
    anomalies_completes = anomalies_completes.merge(df[cols_to_merge], on="ID", how="left")
    anomalies_completes = anomalies_completes.sort_values(["ID", "Colonne"]).reset_index(drop=True)

    raisons_par_client = (
        anomalies_completes.groupby("ID", dropna=False)["Raison"]
        .apply(lambda r: list(r))
        .reset_index()
        .rename(columns={"Raison": "anomalies_liste"})
    )
    nb_anomalies_par_client = (
        anomalies_completes.groupby("ID", dropna=False).size().reset_index(name="nb_anomalies")
    )
    recap_client = (
        raisons_par_client
        .merge(nb_anomalies_par_client, on="ID", how="left")
        .merge(df[cols_to_merge], on="ID", how="left")
    )
    recap_client = recap_client.sort_values("nb_anomalies", ascending=False).reset_index(drop=True)

    return anomalies_completes, recap_client


def generer_donnees_demo() -> pd.DataFrame:
    """Génère un jeu de données de test avec des anomalies réalistes."""
    data = [
        {
            "ID": 101, "Nom": "Ben Ali", "Prénom": "Mohamed", "CIN": 12345678,
            "Genre": "M", "Nationalité": "Tunisienne", "Email": "mohamed.benali@gmail.com",
            "Téléphone": "98123456", "Adresse": "Avenue Habib Bourguiba, Tunis",
            "Profession": "Ingénieur", "CSP (Catégorie Socio-Pro)": 2.5,
            "Etat Civil": "Marie", "Date de naissance": "1985-06-15",
            "Statut Arrijari Up": True, "Entré en relation": True,
            "Marché ID": 1, "Segment (NMR)": "PARTICULIERS", "Sous-segment ID": 10
        },
        {
            "ID": 102, "Nom": "Gharbi", "Prénom": "Sarra", "CIN": -99,
            "Genre": "F", "Nationalité": "Tunisienne", "Email": "sarra.gharbi-invalid-mail",
            "Téléphone": "55123", "Adresse": "xxxx",
            "Profession": "Architecte", "CSP (Catégorie Socio-Pro)": 1.0,
            "Etat Civil": "Single", "Date de naissance": "2030-01-01",
            "Statut Arrijari Up": False, "Entré en relation": True,
            "Marché ID": 1, "Segment (NMR)": "PARTICULIERS", "Sous-segment ID": 11
        },
        {
            "ID": 103, "Nom": "Trabelsi", "Prénom": "Ahmed", "CIN": 87654321,
            "Genre": "X", "Nationalité": "Inconnue", "Email": "ahmed.trabelsi@yahoo.fr",
            "Téléphone": "71987654", "Adresse": "n/a",
            "Profession": "", "CSP (Catégorie Socio-Pro)": 8.0,
            "Etat Civil": "Divorce", "Date de naissance": "1940-11-20",
            "Statut Arrijari Up": True, "Entré en relation": False,
            "Marché ID": 2, "Segment (NMR)": "PROFESSIONNELS", "Sous-segment ID": 20
        },
        {
            "ID": 104, "Nom": "Meskini", "Prénom": "Amira", "CIN": 12345678,
            "Genre": "F", "Nationalité": "Tunisienne", "Email": "amira.m@outlook.com",
            "Téléphone": "22446688", "Adresse": "Rue du Lac, Les Berges du Lac, Tunis",
            "Profession": "Médecin", "CSP (Catégorie Socio-Pro)": 3.0,
            "Etat Civil": "Celibataire", "Date de naissance": "1992-04-12",
            "Statut Arrijari Up": True, "Entré en relation": True,
            "Marché ID": 1, "Segment (NMR)": "PARTICULIERS", "Sous-segment ID": 12
        },
        {
            "ID": 105, "Nom": "Jlassi", "Prénom": "Youssef", "CIN": 55443322,
            "Genre": "M", "Nationalité": "Tunisienne", "Email": "",
            "Téléphone": "99000111", "Adresse": "Avenue Hédi Chaker, Sfax",
            "Profession": "Commerçant", "CSP (Catégorie Socio-Pro)": 15.0,
            "Etat Civil": "Veuf", "Date de naissance": "1978-09-05",
            "Statut Arrijari Up": False, "Entré en relation": True,
            "Marché ID": 3, "Segment (NMR)": "ENTREPRISES", "Sous-segment ID": 30
        },
        {
            "ID": 106, "Nom": "Karray", "Prénom": "Leila", "CIN": 99887766,
            "Genre": "F", "Nationalité": "Française", "Email": "leila.karray@gmail.com",
            "Téléphone": "50112233", "Adresse": "Route de la Marsa, Tunis",
            "Profession": "Consultante", "CSP (Catégorie Socio-Pro)": 2.0,
            "Etat Civil": "Marie", "Date de naissance": "1988-12-30",
            "Statut Arrijari Up": True, "Entré en relation": True,
            "Marché ID": 1, "Segment (NMR)": "PARTICULIERS", "Sous-segment ID": 10
        }
    ]
    return pd.DataFrame(data)

