"""
Alexa custom-skill backend that answers with your own LLM (Claude, Grok or Gemini).

No device modification: Amazon's Echo handles the wake word and speech-to-text,
and this server receives the text, calls the model API, and returns speech.

Flow:  "Alexa, ask my assistant <question>"  ->  Alexa skill  ->  HTTPS  ->  this server  ->  LLM API
"""

import base64
import json
import os
import sys
from datetime import datetime, timezone
from urllib.parse import urlparse

import requests
from cryptography import x509
from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric import padding
from cryptography.x509.oid import ExtensionOID
from flask import Flask, jsonify, request

app = Flask(__name__)

SKILL_ID = os.environ.get("ALEXA_SKILL_ID", "")
# Set ALEXA_VERIFY=0 only for local testing with hand-made requests. Keep it on for the real skill.
VERIFY = os.environ.get("ALEXA_VERIFY", "1") != "0"
PROVIDERS = [p.strip() for p in os.environ.get("PROVIDERS", "claude,grok,gemini").split(",") if p.strip()]
MAX_TURNS = int(os.environ.get("MAX_HISTORY_TURNS", "6"))
MAX_SPEECH_CHARS = 700  # keep answers short: Alexa's synchronous reply window is only a few seconds
SYSTEM_PROMPT = os.environ.get(
    "SYSTEM_PROMPT",
    "You are a voice assistant speaking through a smart speaker. Answer in one to three short "
    "sentences. No markdown, no lists, no code blocks.",
)

_history: dict[str, list[dict]] = {}
_cert_pem_cache: dict[str, bytes] = {}


def log(msg: str) -> None:
    print(msg, file=sys.stderr, flush=True)


# ---------------------------------------------------------------------------
# Request verification (Amazon's documented signature + certificate checks)
# ---------------------------------------------------------------------------

def _cert_is_current(cert: x509.Certificate) -> bool:
    now = datetime.now(timezone.utc)
    before = getattr(cert, "not_valid_before_utc", None) or cert.not_valid_before.replace(tzinfo=timezone.utc)
    after = getattr(cert, "not_valid_after_utc", None) or cert.not_valid_after.replace(tzinfo=timezone.utc)
    return before <= now <= after


def _verify_signature(raw_body: bytes, headers) -> bool:
    cert_url = headers.get("SignatureCertChainUrl", "")
    signature_b64 = headers.get("Signature-256", "")
    if not cert_url or not signature_b64:
        return False

    u = urlparse(cert_url)
    if (
        u.scheme != "https"
        or u.hostname != "s3.amazonaws.com"
        or not u.path.startswith("/echo.api/")
        or u.port not in (None, 443)
    ):
        return False

    pem = _cert_pem_cache.get(cert_url)
    if pem is None:
        resp = requests.get(cert_url, timeout=5)
        if resp.status_code != 200:
            return False
        pem = resp.content
        _cert_pem_cache[cert_url] = pem

    try:
        cert = x509.load_pem_x509_certificate(pem)
    except ValueError:
        return False

    if not _cert_is_current(cert):
        return False
    try:
        san = cert.extensions.get_extension_for_oid(ExtensionOID.SUBJECT_ALTERNATIVE_NAME).value
        if "echo-api.amazon.com" not in san.get_values_for_type(x509.DNSName):
            return False
    except x509.ExtensionNotFound:
        return False

    try:
        cert.public_key().verify(
            base64.b64decode(signature_b64),
            raw_body,
            padding.PKCS1v15(),
            hashes.SHA256(),
        )
    except (InvalidSignature, ValueError):
        return False
    return True


def _timestamp_ok(ts: str) -> bool:
    try:
        t = datetime.fromisoformat(ts.replace("Z", "+00:00"))
    except (ValueError, AttributeError):
        return False
    return abs((datetime.now(timezone.utc) - t).total_seconds()) < 150


# ---------------------------------------------------------------------------
# LLM providers. Each takes a list of {"role", "content"} turns and returns text.
# ---------------------------------------------------------------------------

def _claude(messages: list[dict]) -> str:
    key = os.environ.get("ANTHROPIC_API_KEY")
    if not key:
        raise RuntimeError("ANTHROPIC_API_KEY not set")
    resp = requests.post(
        "https://api.anthropic.com/v1/messages",
        headers={"x-api-key": key, "anthropic-version": "2023-06-01", "content-type": "application/json"},
        json={
            "model": os.environ.get("CLAUDE_MODEL", "claude-haiku-5-5"),
            "max_tokens": 300,
            "system": SYSTEM_PROMPT,
            "messages": messages,
        },
        timeout=6,
    )
    resp.raise_for_status()
    return "".join(b.get("text", "") for b in resp.json()["content"] if b.get("type") == "text").strip()


def _grok(messages: list[dict]) -> str:
    key = os.environ.get("XAI_API_KEY")
    if not key:
        raise RuntimeError("XAI_API_KEY not set")
    resp = requests.post(
        "https://api.x.ai/v1/chat/completions",
        headers={"Authorization": f"Bearer {key}", "content-type": "application/json"},
        json={
            "model": os.environ.get("GROK_MODEL", "grok-4-fast"),
            "max_tokens": 300,
            "messages": [{"role": "system", "content": SYSTEM_PROMPT}] + messages,
        },
        timeout=6,
    )
    resp.raise_for_status()
    return resp.json()["choices"][0]["message"]["content"].strip()


def _gemini(messages: list[dict]) -> str:
    key = os.environ.get("GEMINI_API_KEY")
    if not key:
        raise RuntimeError("GEMINI_API_KEY not set")
    model = os.environ.get("GEMINI_MODEL", "gemini-2.5-flash")
    contents = [
        {"role": "model" if m["role"] == "assistant" else "user", "parts": [{"text": m["content"]}]}
        for m in messages
    ]
    resp = requests.post(
        f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent",
        headers={"x-goog-api-key": key, "content-type": "application/json"},
        json={
            "systemInstruction": {"parts": [{"text": SYSTEM_PROMPT}]},
            "contents": contents,
            "generationConfig": {"maxOutputTokens": 300},
        },
        timeout=6,
    )
    resp.raise_for_status()
    return resp.json()["candidates"][0]["content"]["parts"][0]["text"].strip()


PROVIDER_FUNCS = {"claude": _claude, "grok": _grok, "gemini": _gemini}


def ask_llm(messages: list[dict]) -> str | None:
    """Try providers in PROVIDERS order; fall through to the next one on any error."""
    for name in PROVIDERS:
        fn = PROVIDER_FUNCS.get(name)
        if fn is None:
            continue
        try:
            text = fn(messages)
            if text:
                return text
        except Exception as exc:  # noqa: BLE001 - log and fall through; never log keys
            log(f"[provider {name} failed: {type(exc).__name__}]")
    return None


# ---------------------------------------------------------------------------
# Alexa response helpers
# ---------------------------------------------------------------------------

def speak(text: str, end_session: bool = False):
    text = text.replace("\n", " ").strip()[:MAX_SPEECH_CHARS] or "Sorry, I have nothing to say."
    return jsonify(
        {
            "version": "1.0",
            "response": {
                "outputSpeech": {"type": "PlainText", "text": text},
                "shouldEndSession": end_session,
            },
        }
    )


def _remember(session_id: str, user_text: str, answer: str) -> None:
    if len(_history) > 500:  # crude bound on memory use
        _history.clear()
    hist = _history.setdefault(session_id, [])
    hist.extend([{"role": "user", "content": user_text}, {"role": "assistant", "content": answer}])
    del hist[: max(0, len(hist) - MAX_TURNS * 2)]


# ---------------------------------------------------------------------------
# Endpoint
# ---------------------------------------------------------------------------

@app.post("/alexa")
def alexa():
    raw = request.get_data()
    if VERIFY and not _verify_signature(raw, request.headers):
        log("[rejected: signature check failed]")
        return ("invalid signature", 400)

    body = json.loads(raw)

    app_id = body.get("context", {}).get("System", {}).get("application", {}).get("applicationId", "")
    if SKILL_ID and app_id != SKILL_ID:
        log("[rejected: applicationId mismatch]")
        return ("wrong skill", 403)

    if VERIFY and not _timestamp_ok(body.get("request", {}).get("timestamp", "")):
        log("[rejected: stale or missing timestamp]")
        return ("stale request", 400)

    req = body.get("request", {})
    rtype = req.get("type")
    session_id = body.get("session", {}).get("sessionId", "default")

    if rtype == "LaunchRequest":
        return speak("Ready. What would you like to ask?")

    if rtype == "SessionEndedRequest":
        _history.pop(session_id, None)
        return ("", 200)

    if rtype != "IntentRequest":
        return speak("Sorry, I did not understand that.")

    intent = req.get("intent", {}).get("name", "")

    if intent == "AskIntent":
        slots = req.get("intent", {}).get("slots", {})
        query = (slots.get("query", {}) or {}).get("value", "").strip()
        if not query:
            return speak("What would you like to ask?")
        messages = list(_history.get(session_id, [])) + [{"role": "user", "content": query}]
        answer = ask_llm(messages)
        if answer is None:
            return speak("Sorry, I could not reach a language model right now. Try again in a moment.")
        _remember(session_id, query, answer)
        return speak(answer)

    if intent in ("AMAZON.StopIntent", "AMAZON.CancelIntent"):
        _history.pop(session_id, None)
        return speak("Okay, goodbye.", end_session=True)

    if intent == "AMAZON.HelpIntent":
        return speak("Say, ask my assistant, followed by your question.")

    return speak("Try saying, ask my assistant, followed by your question.")


@app.get("/healthz")
def healthz():
    return jsonify({"ok": True, "providers": PROVIDERS, "verify": VERIFY})


if __name__ == "__main__":
    port = int(os.environ.get("PORT", "8000"))
    app.run(host="127.0.0.1", port=port)
