"""
API FastAPI du chatbot référentiel bancaire, pensée pour être appelée
depuis un frontend Angular (directement, ou via un proxy Spring Boot).

Lancer en local :
    uvicorn app:app --host 0.0.0.0 --port 8000 --reload

Variables d'environnement :
    DB_HOST, DB_NAME, DB_USER, DB_PASSWORD  Paramètres de connexion PostgreSQL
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

from db_chatbot_engine import ChatbotEngine, fuzzy_contains
from db_fallback import DbFallbackService
from openrouter_service import call_openrouter
from direct_query_handler import DirectQueryHandler

# --------------------------------------------------------------------------------------
# Configuration
# --------------------------------------------------------------------------------------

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
fallback_service = DbFallbackService()


@app.on_event("startup")
def _startup():
    global engine
    engine = ChatbotEngine()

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
    "Bonjour 👋 Je suis ton assistant de l'application Workflow Attijari. Je réponds aux questions sur les écrans, "
    "les rôles, les demandes, les validations, les utilisateurs et les référentiels de l'app 😊.",
    "Salut ! Je peux t'aider sur le fonctionnement de l'application, le circuit des demandes et les données métier disponibles.",
]

THANKS_REPLIES = [
    "Avec plaisir 😊 ! Tu as d'autres questions ?",
    "De rien ! Je suis là si tu as besoin d'autre chose !",
    "Content de t'avoir aidé ! N'hésite pas !",
]

GOODBYE_REPLIES = [
    "Au revoir ! Bonne continuation ! 😊",
    "À bientôt ! Reviens si tu as d'autres questions !",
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
    reponse_html: str | None = None
    table: str | None = None
    matched: int | None = None


# --------------------------------------------------------------------------------------
# Endpoints
# --------------------------------------------------------------------------------------

@app.get("/health")
def health():
    tables = getattr(engine, "tables", []) if engine else []
    return {"status": "ok", "tables": tables, "db_connected": engine is not None and engine.connection is not None}


@app.post("/chat/start", response_model=ChatResponse)
def chat_start(session_id: str | None = None):
    """À appeler une fois, quand l'utilisateur ouvre le chat, pour obtenir le message
    de bienvenue avant qu'il n'ait tapé quoi que ce soit."""
    sid = _get_or_create_session(session_id)
    SESSIONS[sid]["greeted"] = True
    reply = random.choice(GREETING_REPLIES)
    return ChatResponse(session_id=sid, reponse=reply, reponse_html=reply)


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
        reply = random.choice(GREETING_REPLIES)
        return ChatResponse(session_id=sid, reponse=reply, reponse_html=reply)
    if _is_one_of(q, THANKS):
        reply = random.choice(THANKS_REPLIES)
        return ChatResponse(session_id=sid, reponse=reply, reponse_html=reply)
    if _is_one_of(q, GOODBYE):
        reply = random.choice(GOODBYE_REPLIES)
        return ChatResponse(session_id=sid, reponse=reply, reponse_html=reply)

    # 2) premier message "réel" de la session -> on préfixe par une salutation
    prefix = ""
    if not session["greeted"]:
        session["greeted"] = True
        prefix = random.choice(["Bonjour ! ", "Bonjour, ravi de t'aider. "])

    # 3) question métier / guide applicatif -> moteur basé base / fallback API Spring Boot
    # ── PRIORITY 0 : requêtes directes BDD (tableaux HTML, sans LLM) ────────────
    direct_handler = DirectQueryHandler(engine.connection if engine else None)
    direct_html = direct_handler.handle(q)
    if direct_html:
        session["history"].append({"question": q, "reponse": direct_html})
        session["history"] = session["history"][-20:]
        return ChatResponse(
            session_id=sid,
            reponse=prefix + direct_html,
            reponse_html=prefix + direct_html,
            table=None,
            matched=None,
        )

    result = engine.answer(q) if engine else fallback_service.ask(q)

    # 4) si le moteur ne trouve rien de satisfaisant → OpenRouter LLM
    is_chitchat = not result.get("table") and not result.get("matched")
    no_data = result.get("matched") == 0 or (
        result.get("reponse", "").startswith(("Hmm", "Désolé", "Je ne vois"))
    )

    if (is_chitchat or no_data):
        llm_reply = call_openrouter(q, session.get("history", []))
        if llm_reply:
            result = {"reponse": llm_reply, "table": None, "matched": None}

    if not result.get("reponse") and engine is not None:
        result = fallback_service.ask(q)

    session["history"].append({"question": q, "reponse": result["reponse"]})
    session["history"] = session["history"][-20:]  # on garde un historique borné

    return ChatResponse(
        session_id=sid,
        reponse=prefix + result["reponse"],
        reponse_html=prefix + result.get("reponse_html", result["reponse"]),
        table=result["table"],
        matched=result["matched"],
    )
