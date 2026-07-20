import os
import sys

ROOT = os.path.dirname(__file__)
FASTAPI_DIR = os.path.join(ROOT, "fastapi_chatbot")
if FASTAPI_DIR not in sys.path:
    sys.path.insert(0, FASTAPI_DIR)

from fastapi_chatbot.app import app  # noqa: E402
