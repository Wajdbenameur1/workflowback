"""
Service OpenRouter — utilisé comme LLM de fallback quand le moteur
basé sur les règles ne trouve pas de réponse satisfaisante.

Modèle par défaut : mistralai/mistral-7b-instruct (gratuit sur OpenRouter)
Remplaçable par n'importe quel modèle supporté par OpenRouter.

Configuration :
    OPENROUTER_API_KEY  (obligatoire) — clé API depuis https://openrouter.ai/keys
    OPENROUTER_MODEL    (optionnel)   — défaut: mistralai/mistral-7b-instruct:free
"""

import os
import httpx
import logging

logger = logging.getLogger(__name__)

OPENROUTER_API_KEY = os.environ.get("OPENROUTER_API_KEY", "")
OPENROUTER_MODEL   = os.environ.get("OPENROUTER_MODEL", "mistralai/mistral-7b-instruct:free")
OPENROUTER_URL     = "https://openrouter.ai/api/v1/chat/completions"

SYSTEM_PROMPT = """Tu es l'assistant intelligent de l'application Workflow Attijari Bank.
Tu aides les utilisateurs (agents, gestionnaires, administrateurs) avec :
- Les questions sur l'application (circuit des demandes, validation, rôles...)
- Les questions bancaires générales (produits, opérations, segments...)
- La navigation dans l'application

Réponds toujours en français, de façon claire, concise et professionnelle.
Si tu ne sais pas, dis-le honnêtement. Ne génère pas de données fictives.
"""


def call_openrouter(user_message: str, history: list[dict] = None) -> str:
    """
    Appelle l'API OpenRouter avec le message utilisateur et l'historique optionnel.
    Retourne la réponse texte ou un message d'erreur.
    """
    if not OPENROUTER_API_KEY:
        return None  # pas de clé configurée → fallback silencieux

    messages = [{"role": "system", "content": SYSTEM_PROMPT}]

    # Ajouter l'historique de conversation (limité aux 10 derniers échanges)
    if history:
        for h in history[-10:]:
            messages.append({"role": "user",      "content": h["question"]})
            messages.append({"role": "assistant",  "content": h["reponse"]})

    messages.append({"role": "user", "content": user_message})

    try:
        with httpx.Client(timeout=30.0) as client:
            response = client.post(
                OPENROUTER_URL,
                headers={
                    "Authorization": f"Bearer {OPENROUTER_API_KEY}",
                    "Content-Type": "application/json",
                    "HTTP-Referer": "http://localhost:4200",
                    "X-Title": "Attijari Workflow Chatbot",
                },
                json={
                    "model": OPENROUTER_MODEL,
                    "messages": messages,
                    "max_tokens": 512,
                    "temperature": 0.7,
                },
            )
            response.raise_for_status()
            data = response.json()
            return data["choices"][0]["message"]["content"].strip()

    except httpx.TimeoutException:
        logger.error("OpenRouter timeout")
        return None
    except Exception as e:
        logger.error("Erreur OpenRouter : %s", e)
        return None
