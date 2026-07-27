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
    "CSP (Catégorie Socio-Pro)", "Etat Civil",
]

GENRES_VALIDES = {"M", "F"}
NATIONALITES_VALIDES = {"Tunisienne", "Marocaine", "Française", "Algerienne", "Italienne", "Libyenne"}
ETAT_CIVIL_VALIDES = {"Celibataire", "Marie", "Divorce", "Veuf"}
PLACEHOLDERS_ADRESSE = {"xxxx", "x", "n/a", "na", "-", "test", "???"}
EMAIL_REGEX = re.compile(r"^[\w\.\-]+@[\w\-]+\.[a-zA-Z]{2,}$")

COLONNES_MODELE = [
    "CIN", "Age", "Genre", "Nationalité", "Profession",
    "CSP (Catégorie Socio-Pro)", "Etat Civil", "Entré en relation",
    "Statut Arrijari Up", "Marché ID", "Segment (NMR)", "Sous-segment ID",
]


def detecter_anomalies_regles(df: pd.DataFrame) -> pd.DataFrame:
    """Applique toutes les règles métier du notebook et retourne un DataFrame d'anomalies."""
    anomalies = []

    def add_anomaly(client_id, colonne, valeur, raison):
        anomalies.append({"ID": client_id, "Colonne": colonne, "Valeur": valeur, "Raison": raison})

    # --- Champs obligatoires ---
    for col in CHAMPS_OBLIGATOIRES:
        if col not in df.columns:
            continue
        for idx, val in df[col].items():
            if pd.isna(val) or (isinstance(val, str) and val.strip() == ""):
                add_anomaly(df.loc[idx, "ID"], col, val, "Valeur manquante")

    # --- CIN ---
    if "CIN" in df.columns:
        for idx, val in df["CIN"].items():
            cid = df.loc[idx, "ID"]
            if pd.isna(val):
                continue
            if val < 0:
                add_anomaly(cid, "CIN", val, "CIN négatif (impossible)")
            elif len(str(abs(int(val)))) != 8:
                add_anomaly(cid, "CIN", val, f"CIN à {len(str(abs(int(val))))} chiffres (7 attendus)")

        doublons_cin = df[df["CIN"].duplicated(keep=False)].sort_values("CIN")
        for idx, row in doublons_cin.iterrows():
            add_anomaly(row["ID"], "CIN", row["CIN"], "CIN en doublon (partagé avec un autre client)")

    # --- Genre ---
    if "Genre" in df.columns:
        for idx, val in df["Genre"].items():
            if pd.notna(val) and str(val).strip() not in GENRES_VALIDES:
                add_anomaly(df.loc[idx, "ID"], "Genre", val, "Valeur de genre non standard (attendu : M ou F)")

    # --- Nationalité ---
    if "Nationalité" in df.columns:
        for idx, val in df["Nationalité"].items():
            if pd.notna(val) and str(val).strip() not in NATIONALITES_VALIDES:
                add_anomaly(df.loc[idx, "ID"], "Nationalité", val, "Nationalité mal orthographiée/formatée")

    # --- Email ---
    if "Email" in df.columns:
        for idx, val in df["Email"].items():
            if pd.notna(val) and not EMAIL_REGEX.match(str(val).strip()):
                add_anomaly(df.loc[idx, "ID"], "Email", val, "Format d'email invalide")

    # --- Téléphone ---
    if "Téléphone" in df.columns:
        for idx, val in df["Téléphone"].items():
            if pd.notna(val):
                chiffres = re.sub(r"\D", "", str(val))
                if len(chiffres) != 8:
                    add_anomaly(df.loc[idx, "ID"], "Téléphone", val, f"Numéro à {len(chiffres)} chiffres (8 attendus)")

    # --- Adresse ---
    if "Adresse" in df.columns:
        for idx, val in df["Adresse"].items():
            if pd.notna(val) and str(val).strip().lower() in PLACEHOLDERS_ADRESSE:
                add_anomaly(df.loc[idx, "ID"], "Adresse", val, "Adresse factice / placeholder")

    # --- Date de naissance ---
    if "Date de naissance" in df.columns:
        today = pd.Timestamp.today()
        for idx, val in df["Date de naissance"].items():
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
            if pd.notna(val) and str(val).strip() not in ETAT_CIVIL_VALIDES:
                add_anomaly(df.loc[idx, "ID"], "Etat Civil", val, "État civil mal formaté/orthographié")

    return pd.DataFrame(anomalies, columns=["ID", "Colonne", "Valeur", "Raison"])


def detecter_anomalies_ml(df: pd.DataFrame, contamination: float = 0.05) -> pd.DataFrame:
    """Applique l'Isolation Forest sur le profil global du client, comme dans le notebook."""
    features_df = df.copy()
    features_df["Age"] = (
        pd.Timestamp.today() - pd.to_datetime(features_df["Date de naissance"], errors="coerce")
    ).dt.days / 365.25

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

    anomalies_completes = pd.concat([anomalies_regles_df, anomalies_ml_df], ignore_index=True)
    anomalies_completes = anomalies_completes.merge(df[["ID", "Nom", "Prénom"]], on="ID", how="left")
    anomalies_completes = anomalies_completes[["ID", "Nom", "Prénom", "Colonne", "Valeur", "Raison"]]
    anomalies_completes = anomalies_completes.sort_values(["ID", "Colonne"]).reset_index(drop=True)

    raisons_par_client = (
        anomalies_completes.groupby("ID", dropna=False)["Raison"]
        .apply(lambda r: " | ".join(r))
        .reset_index()
        .rename(columns={"Raison": "Anomalies détectées"})
    )
    nb_anomalies_par_client = (
        anomalies_completes.groupby("ID", dropna=False).size().reset_index(name="Nombre d'anomalies")
    )
    recap_client = (
        raisons_par_client
        .merge(nb_anomalies_par_client, on="ID", how="left")
        .merge(df[["ID", "Nom", "Prénom"]], on="ID", how="left")
    )
    recap_client = recap_client[["ID", "Nom", "Prénom", "Anomalies détectées", "Nombre d'anomalies"]]
    recap_client = recap_client.sort_values("Nombre d'anomalies", ascending=False).reset_index(drop=True)

    return anomalies_completes, recap_client
