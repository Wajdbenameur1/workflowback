"""
API FastAPI pour la détection d'anomalies clients.

Endpoints :
- POST /analyser            -> upload un .xlsx, retourne le résumé en JSON
- POST /export/detail        -> upload un .xlsx, retourne anomalies_detail.xlsx
- POST /export/par-client     -> upload un .xlsx, retourne anomalies_par_client.xlsx
- POST /export/zip            -> upload un .xlsx, retourne un zip avec les 2 fichiers

Lancer avec : uvicorn main:app --reload --port 8000
Doc interactive : http://localhost:8000/docs
"""

import io
import zipfile
from typing import Optional, List, Dict, Any

import pandas as pd
from fastapi import FastAPI, UploadFile, File, HTTPException, Query, Body
from fastapi.responses import StreamingResponse, JSONResponse
from fastapi.middleware.cors import CORSMiddleware

from detection import analyser_dataframe, generer_donnees_demo

app = FastAPI(
    title="API de détection d'anomalies clients",
    description="Détecte les anomalies dans un fichier clients (.xlsx ou JSON BDD) via règles métier + Isolation Forest.",
    version="1.0.0",
)


@app.post("/analyser-json")
async def analyser_json(
    clients_json: List[Dict[str, Any]] = Body(..., description="Liste d'objets clients JSON"),
    contamination: float = Query(0.05, ge=0.001, le=0.5, description="Taux de contamination pour Isolation Forest"),
):
    """Analyse directement une liste de clients au format JSON (depuis la base de données Spring Boot)."""
    if not clients_json:
        raise HTTPException(status_code=400, detail="La liste de clients ne peut pas être vide")
    
    df = pd.DataFrame(clients_json)
    if "ID" not in df.columns:
        raise HTTPException(status_code=400, detail="Chaque objet client doit au moins avoir la clé 'ID'")

    anomalies_completes, recap_client = analyser_dataframe(df, contamination=contamination)

    # Filtrer pour ne garder que les clients qui ont des anomalies
    clients_avec_anomalies = recap_client[recap_client["nb_anomalies"] > 0].to_dict(orient="records")
    for client in clients_avec_anomalies:
        cid = client["ID"]
        df_client_anomalies = anomalies_completes[anomalies_completes["ID"] == cid]
        client["anomalies_detail"] = df_client_anomalies[["Colonne", "Valeur", "Raison"]].to_dict(orient="records")

    return JSONResponse({
        "nb_clients": int(df["ID"].nunique()),
        "nb_clients_avec_anomalie": int(anomalies_completes["ID"].nunique()),
        "nb_anomalies_total": int(len(anomalies_completes)),
        "anomalies_par_colonne": anomalies_completes.groupby("Colonne").size().to_dict(),
        "clients": clients_avec_anomalies,
    })


# Autoriser les appels depuis un front (React, Angular, etc.)
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)


def _lire_excel(fichier: UploadFile) -> pd.DataFrame:
    if not fichier.filename.lower().endswith((".xlsx", ".xls")):
        raise HTTPException(status_code=400, detail="Le fichier doit être un .xlsx ou .xls")
    contenu = fichier.file.read()
    try:
        df = pd.read_excel(io.BytesIO(contenu))
    except Exception as e:
        raise HTTPException(status_code=400, detail=f"Impossible de lire le fichier Excel : {e}")
    if "ID" not in df.columns:
        raise HTTPException(status_code=400, detail="Le fichier doit contenir une colonne 'ID'")
    return df


def _df_vers_xlsx_bytes(df: pd.DataFrame) -> bytes:
    buffer = io.BytesIO()
    with pd.ExcelWriter(buffer, engine="openpyxl") as writer:
        df.to_excel(writer, index=False)
    buffer.seek(0)
    return buffer.getvalue()


@app.get("/")
def health_check():
    return {"status": "ok", "message": "API de détection d'anomalies clients opérationnelle"}


@app.get("/demo")
def demo_anomalies(contamination: float = Query(0.05, ge=0.001, le=0.5)):
    """Génère un jeu de données de test et retourne les anomalies détectées."""
    df = generer_donnees_demo()
    anomalies_completes, recap_client = analyser_dataframe(df, contamination=contamination)

    # Filtrer pour ne garder que les clients qui ont des anomalies
    clients_avec_anomalies = recap_client[recap_client["nb_anomalies"] > 0].to_dict(orient="records")
    for client in clients_avec_anomalies:
        cid = client["ID"]
        df_client_anomalies = anomalies_completes[anomalies_completes["ID"] == cid]
        client["anomalies_detail"] = df_client_anomalies[["Colonne", "Valeur", "Raison"]].to_dict(orient="records")

    return JSONResponse({
        "nb_clients": int(df["ID"].nunique()),
        "nb_clients_avec_anomalie": int(anomalies_completes["ID"].nunique()),
        "nb_anomalies_total": int(len(anomalies_completes)),
        "anomalies_par_colonne": anomalies_completes.groupby("Colonne").size().to_dict(),
        "clients": clients_avec_anomalies,
    })


@app.post("/analyser")
async def analyser(
    fichier: UploadFile = File(..., description="Fichier clients .xlsx"),
    contamination: float = Query(0.05, ge=0.001, le=0.5, description="Taux de contamination pour Isolation Forest"),
):
    """Analyse le fichier et retourne un résumé JSON avec détails par client."""
    df = _lire_excel(fichier)
    anomalies_completes, recap_client = analyser_dataframe(df, contamination=contamination)

    # Filtrer pour ne garder que les clients qui ont des anomalies
    clients_avec_anomalies = recap_client[recap_client["nb_anomalies"] > 0].to_dict(orient="records")
    for client in clients_avec_anomalies:
        cid = client["ID"]
        df_client_anomalies = anomalies_completes[anomalies_completes["ID"] == cid]
        client["anomalies_detail"] = df_client_anomalies[["Colonne", "Valeur", "Raison"]].to_dict(orient="records")

    return JSONResponse({
        "nb_clients": int(df["ID"].nunique()),
        "nb_clients_avec_anomalie": int(anomalies_completes["ID"].nunique()),
        "nb_anomalies_total": int(len(anomalies_completes)),
        "anomalies_par_colonne": anomalies_completes.groupby("Colonne").size().to_dict(),
        "clients": clients_avec_anomalies,
    })



@app.post("/export/detail")
async def export_detail(
    fichier: UploadFile = File(...),
    contamination: float = Query(0.05, ge=0.001, le=0.5),
):
    """Retourne anomalies_detail.xlsx (une ligne par anomalie)."""
    df = _lire_excel(fichier)
    anomalies_completes, _ = analyser_dataframe(df, contamination=contamination)
    contenu = _df_vers_xlsx_bytes(anomalies_completes)

    return StreamingResponse(
        io.BytesIO(contenu),
        media_type="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        headers={"Content-Disposition": "attachment; filename=anomalies_detail.xlsx"},
    )


@app.post("/export/par-client")
async def export_par_client(
    fichier: UploadFile = File(...),
    contamination: float = Query(0.05, ge=0.001, le=0.5),
):
    """Retourne anomalies_par_client.xlsx (une ligne par client)."""
    df = _lire_excel(fichier)
    _, recap_client = analyser_dataframe(df, contamination=contamination)
    contenu = _df_vers_xlsx_bytes(recap_client)

    return StreamingResponse(
        io.BytesIO(contenu),
        media_type="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        headers={"Content-Disposition": "attachment; filename=anomalies_par_client.xlsx"},
    )


@app.post("/export/zip")
async def export_zip(
    fichier: UploadFile = File(...),
    contamination: float = Query(0.05, ge=0.001, le=0.5),
):
    """Retourne un zip contenant les 2 fichiers (comme le notebook qui les téléchargeait tous les deux)."""
    df = _lire_excel(fichier)
    anomalies_completes, recap_client = analyser_dataframe(df, contamination=contamination)

    zip_buffer = io.BytesIO()
    with zipfile.ZipFile(zip_buffer, "w", zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("anomalies_detail.xlsx", _df_vers_xlsx_bytes(anomalies_completes))
        zf.writestr("anomalies_par_client.xlsx", _df_vers_xlsx_bytes(recap_client))
    zip_buffer.seek(0)

    return StreamingResponse(
        zip_buffer,
        media_type="application/zip",
        headers={"Content-Disposition": "attachment; filename=anomalies_export.zip"},
    )
