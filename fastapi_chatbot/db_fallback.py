import os
import json
from urllib.request import urlopen, Request


class DbFallbackService:
    def __init__(self, base_url: str | None = None):
        self.base_url = base_url or os.environ.get("SPRING_BOOT_URL", "http://localhost:8081")

    def get_json(self, path: str):
        try:
            req = Request(f"{self.base_url}{path}", headers={"Accept": "application/json"})
            with urlopen(req, timeout=5) as response:
                return json.loads(response.read().decode("utf-8"))
        except Exception:
            return None

    def ask(self, question: str):
        q = question.lower().strip()
        if "agence" in q:
            data = self.get_json("/api/referentiel/agences")
            if data:
                names = [item.get("nom") or item.get("codeAgence") or item.get("id") for item in data[:5]]
                return {"reponse": "Voici quelques agences de la base : " + ", ".join([str(x) for x in names]), "table": "agence", "matched": len(data)}
        if "demande" in q:
            data = self.get_json("/api/demandes")
            if data:
                return {"reponse": "J’ai trouvé des demandes dans l’application. Veuillez ouvrir la liste des demandes pour les consulter.", "table": "demande", "matched": len(data)}
        return {"reponse": "Je ne peux pas encore interroger directement la base depuis le chatbot, mais l’application Spring Boot expose déjà les référentiels via l’API.", "table": None, "matched": None}
