"""
API FastAPI du chatbot référentiel bancaire, pensée pour être appelée
depuis un frontend Angular (directement, ou via un proxy Spring Boot).

Lancer en local :
    uvicorn app:app --host 0.0.0.0 --port 8000 --reload

Variables d'environnement :
    DATASET_PATH       chemin vers le fichier xlsx (défaut: ./data/dataset_referentiel_1000_par_table.xlsx)
    ALLOWED_ORIGINS     origines CORS autorisées, séparées par des virgules
                         (défaut: http://localhost:4200 -> Angular en dev)
"""

import os
import random
import uuid
from datetime import datetime, timedelta

from fastapi import FastAPI, HTTPException
from fastapi.middleware.cors import CORSMiddleware
from pydantic import BaseModel

from chatbot_engine import ChatbotEngine, fuzzy_contains, generate_natural_answer

# --------------------------------------------------------------------------------------
# Configuration
# --------------------------------------------------------------------------------------

DATASET_PATH = os.environ.get(
    "DATASET_PATH", os.path.join(os.path.dirname(__file__), "data", "dataset_referentiel_1000_par_table.xlsx")
)
ALLOWED_ORIGINS = os.environ.get("ALLOWED_ORIGINS", "http://localhost:4200").split(",")
SESSION_TTL_MINUTES = 60

app = FastAPI(title="Chatbot Référentiel Bancaire", version="1.0.0")

app.add_middleware(
    CORSMiddleware,
    allow_origins=ALLOWED_ORIGINS,
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

engine: ChatbotEngine | None = None


@app.on_event("startup")
def _startup():
    global engine
    if not os.path.exists(DATASET_PATH):
        raise RuntimeError(
            f"Fichier de données introuvable : {DATASET_PATH}. "
            "Place le fichier dataset_referentiel_1000_par_table.xlsx dans le dossier data/, "
            "ou règle la variable d'environnement DATASET_PATH."
        )
    engine = ChatbotEngine(DATASET_PATH)


# --------------------------------------------------------------------------------------
# Sessions en mémoire : chaque utilisateur/onglet a un session_id.
# Sert à savoir si on doit saluer (1er message) et à garder un mini historique.
# En production, remplace ce dict par Redis ou une table en base si tu as plusieurs
# instances du service.
# --------------------------------------------------------------------------------------

SESSIONS: dict[str, dict] = {}


def _get_or_create_session(session_id: str | None) -> str:
    now = datetime.utcnow()
    # nettoyage des sessions expirées
    expired = [sid for sid, s in SESSIONS.items() if now - s["last_seen"] > timedelta(minutes=SESSION_TTL_MINUTES)]
    for sid in expired:
        SESSIONS.pop(sid, None)

    if not session_id or session_id not in SESSIONS:
        session_id = session_id or str(uuid.uuid4())
        SESSIONS[session_id] = {"greeted": False, "history": [], "last_seen": now}
    else:
        SESSIONS[session_id]["last_seen"] = now
    return session_id


GREETINGS = ["bonjour", "salut", "bonsoir", "hello", "coucou", "cc"]
THANKS = ["merci", "merci beaucoup", "thanks"]
GOODBYE = ["au revoir", "bye", "a bientot", "à bientôt", "stop", "exit", "quit"]

GREETING_REPLIES = [
    "Bonjour 👋 Je suis l'assistant référentiel bancaire. Pose-moi une question sur les agences, "
    "produits, opérations, utilisateurs, demandes... ou demande-moi comment utiliser l'application.",
    "Bonjour ! Ravi de t'aider aujourd'hui. Que veux-tu savoir sur le référentiel (agences, produits, "
    "demandes, utilisateurs...) ?",
]

THANKS_REPLIES = [
    "Avec plaisir 😊 Autre chose ?",
    "De rien, je suis là si tu as d'autres questions.",
    "Content d'avoir pu aider ! N'hésite pas si tu as besoin d'autre chose.",
]

GOODBYE_REPLIES = [
    "Au revoir, bonne continuation !",
    "À bientôt, n'hésite pas à revenir si tu as d'autres questions !",
]


def _is_one_of(q: str, phrases: list[str]) -> bool:
    q_stripped = q.strip().lower()
    return any(fuzzy_contains(p, q_stripped) for p in phrases) and len(q_stripped.split()) <= 4


# --------------------------------------------------------------------------------------
# Schémas
# --------------------------------------------------------------------------------------

class ChatRequest(BaseModel):
    message: str
    session_id: str | None = None


class ChatResponse(BaseModel):
    session_id: str
    reponse: str
    table: str | None = None
    matched: int | None = None


# --------------------------------------------------------------------------------------
# Endpoints
# --------------------------------------------------------------------------------------

@app.get("/health")
def health():
    return {"status": "ok", "tables": list(engine.data.keys()) if engine else []}


@app.post("/chat/start", response_model=ChatResponse)
def chat_start(session_id: str | None = None):
    """À appeler une fois, quand l'utilisateur ouvre le chat, pour obtenir le message
    de bienvenue avant qu'il n'ait tapé quoi que ce soit."""
    sid = _get_or_create_session(session_id)
    SESSIONS[sid]["greeted"] = True
    return ChatResponse(session_id=sid, reponse=random.choice(GREETING_REPLIES))


@app.post("/chat", response_model=ChatResponse)
def chat(req: ChatRequest):
    if engine is None:
        raise HTTPException(status_code=503, detail="Le chatbot n'est pas encore initialisé.")
    if not req.message or not req.message.strip():
        raise HTTPException(status_code=400, detail="Le message ne peut pas être vide.")

    sid = _get_or_create_session(req.session_id)
    session = SESSIONS[sid]
    q = req.message.strip()

    # 1) petite conversation : salutations / remerciements / au revoir
    if _is_one_of(q, GREETINGS):
        session["greeted"] = True
        return ChatResponse(session_id=sid, reponse=random.choice(GREETING_REPLIES))
    if _is_one_of(q, THANKS):
        return ChatResponse(session_id=sid, reponse=random.choice(THANKS_REPLIES))
    if _is_one_of(q, GOODBYE):
        return ChatResponse(session_id=sid, reponse=random.choice(GOODBYE_REPLIES))

    # 2) premier message "réel" de la session -> on préfixe par une salutation
    prefix = ""
    if not session["greeted"]:
        session["greeted"] = True
        prefix = random.choice(["Bonjour ! ", "Bonjour, ravi de t'aider. "])

    # 3) question métier / guide applicatif -> moteur du notebook
    result = engine.answer(q)
    session["history"].append({"question": q, "reponse": result["reponse"]})
    session["history"] = session["history"][-20:]  # on garde un historique borné

    return ChatResponse(
        session_id=sid,
        reponse=prefix + result["reponse"],
        table=result["table"],
        matched=result["matched"],
    )