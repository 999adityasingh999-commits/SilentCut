"""
SilentCut v5.0 Backend:
- Hinglish + English AI Voice Screener (Bot / Company / Delivery Rider & Human)
- Instant Firebase Cloud Messaging (FCM) push notifications
- Privacy-First SHA-256 Crowdsourced Spam Database (SQLite WAL)
"""

from __future__ import annotations

import hashlib
import json
import os
import re
import sqlite3
import uuid
from dataclasses import dataclass
from datetime import datetime, timezone
from typing import Optional

from fastapi import Body, FastAPI, Form, Query
from fastapi.responses import PlainTextResponse

app = FastAPI(title="SilentCut v5.0 AI Backend", version="4.0.0")
DB_PATH = os.getenv("SILENTCUT_DB_PATH", "silentcut_v4.db")
CROWD_THRESHOLD = int(os.getenv("CROWD_REPORT_THRESHOLD", "1"))

NON_DIGITS_RE = re.compile(r"\D")
JSON_BLOCK_RE = re.compile(r"\{.*\}", re.DOTALL)

BOT_PATTERNS = [
    re.compile(r"press\s+(one|1|two|2|zero|0|hash|star)", re.IGNORECASE),
    re.compile(r"this\s+is\s+an\s+automated", re.IGNORECASE),
    re.compile(r"recorded\s+message", re.IGNORECASE),
    re.compile(r"to\s+speak\s+with\s+a\s+representative", re.IGNORECASE),
    re.compile(r"call\s+may\s+be\s+recorded", re.IGNORECASE),
    re.compile(r"ek\s+dabayein|do\s+dabayein|dabaaiye", re.IGNORECASE),
]

# Delivery riders / courier calls should be treated as genuine humans, NOT sales spam!
DELIVERY_OR_GENUINE_HINTS = (
    "delivery", "parcel", "order", "swiggy", "zomato", "blinkit", "zepto",
    "amazon", "flipkart", "myntra", "courier", "gate pe", "gate par",
    "niche khada", "neeche khada", "location", "address", "otp", "bhaiya",
    "cab", "uber", "ola", "rapido", "auto", "outside", "downstairs",
)

HINGLISH_AND_ENGLISH_SALES_KEYWORDS = (
    "credit card", "personal loan", "loan chahiye", "pre-approved", "pre approved",
    "insurance", "policy", "mutual fund", "demat", "trading", "stock tips",
    "bank se", "hdfc", "icici", "axis", "sbi card", "bajaj finserv",
    "offer hai", "offer", "discount", "upgrade", "broadband", "fiber",
    "real estate", "property", "flat", "investment", "warranty", "survey",
    "telemarketing", "sales", "executive", "calling from", "company se",
    "emi", "cashback", "recharge plan", "sim port", "free trial",
)

_FCM_READY = False


def init_firebase() -> None:
    global _FCM_READY
    cred_path = os.getenv("FIREBASE_CREDENTIALS_JSON", "").strip()
    if not cred_path or not os.path.exists(cred_path):
        return
    try:
        import firebase_admin  # type: ignore
        from firebase_admin import credentials  # type: ignore

        if not firebase_admin._apps:
            firebase_admin.initialize_app(credentials.Certificate(cred_path))
        _FCM_READY = True
    except Exception:
        _FCM_READY = False


def init_db() -> None:
    with sqlite3.connect(DB_PATH) as conn:
        conn.execute("PRAGMA journal_mode=WAL")
        conn.execute(
            """
            CREATE TABLE IF NOT EXISTS crowd_spam (
                number_hash TEXT PRIMARY KEY,
                category TEXT NOT NULL,
                report_count INTEGER NOT NULL DEFAULT 1,
                updated_at TEXT NOT NULL
            )
            """
        )
        conn.execute(
            """
            CREATE TABLE IF NOT EXISTS genuine_alerts (
                id TEXT PRIMARY KEY,
                phone_number TEXT NOT NULL,
                transcript TEXT NOT NULL,
                summary TEXT NOT NULL,
                created_at TEXT NOT NULL,
                delivered INTEGER NOT NULL DEFAULT 0
            )
            """
        )
        conn.execute(
            """
            CREATE TABLE IF NOT EXISTS device_tokens (
                fcm_token TEXT PRIMARY KEY,
                updated_at TEXT NOT NULL
            )
            """
        )


init_db()
init_firebase()


def normalize_and_hash(raw_number: str) -> str:
    digits = NON_DIGITS_RE.sub("", raw_number)
    if len(digits) > 10 and digits.startswith("91"):
        digits = digits[2:]
    if len(digits) > 10 and digits.startswith("0"):
        digits = digits[1:]
    return hashlib.sha256(digits.encode("utf-8")).hexdigest()


def push_fcm_genuine_alert(phone_number: str, transcript: str) -> None:
    if not _FCM_READY:
        return
    try:
        from firebase_admin import messaging  # type: ignore

        with sqlite3.connect(DB_PATH) as conn:
            tokens = [row[0] for row in conn.execute("SELECT fcm_token FROM device_tokens").fetchall()]
        for token in tokens:
            msg = messaging.Message(
                data={
                    "type": "GENUINE_CALLER",
                    "phone_number": phone_number,
                    "transcript": transcript,
                },
                android=messaging.AndroidConfig(priority="high"),
                token=token,
            )
            try:
                messaging.send(msg)
            except Exception:
                pass
    except Exception:
        pass


@dataclass
class VoiceVerdict:
    classification: str  # "BOT" | "COMPANY" | "GENUINE_HUMAN"
    reason: str


def classify_hinglish_rules(transcript: str, confidence: float) -> VoiceVerdict:
    text = (transcript or "").strip()
    if len(text) < 2:
        return VoiceVerdict("BOT", "No human speech detected (robocall/auto-dialer)")

    for pat in BOT_PATTERNS:
        if pat.search(text):
            return VoiceVerdict("BOT", "Automated IVR / bot prompt detected")

    lower = text.lower()
    for hint in DELIVERY_OR_GENUINE_HINTS:
        if hint in lower:
            return VoiceVerdict("GENUINE_HUMAN", f"Delivery/personal caller ('{hint}')")

    for kw in HINGLISH_AND_ENGLISH_SALES_KEYWORDS:
        if kw in lower:
            return VoiceVerdict("COMPANY", f"Company/sales pitch ('{kw}')")

    if 0 < confidence < 0.25 and len(lower.split()) <= 2:
        return VoiceVerdict("BOT", "Low-clarity automated noise")

    return VoiceVerdict("GENUINE_HUMAN", "Genuine human response (non-company)")


def classify_voice(transcript: str, confidence: float) -> VoiceVerdict:
    api_key = os.getenv("GEMINI_API_KEY", "").strip()
    if not api_key:
        return classify_hinglish_rules(transcript, confidence)

    try:
        from google import genai  # type: ignore

        client = genai.Client(api_key=api_key)
        prompt = (
            "You screen phone calls in India (English, Hindi, Hinglish). "
            "Delivery riders (Swiggy, Zomato, Blinkit, Amazon, parcel, cab) and personal callers are GENUINE_HUMAN. "
            "Loans, credit cards, insurance, real estate, telemarketers are COMPANY. IVR/robocalls are BOT. "
            'Return JSON with keys classification (BOT, COMPANY, or GENUINE_HUMAN) and reason (short phrase). '
            f"Caller said: {transcript!r}"
        )
        resp = client.models.generate_content(model="gemini-2.5-flash", contents=prompt)
        match = JSON_BLOCK_RE.search((resp.text or "").strip())
        if match:
            data = json.loads(match.group(0))
            label = str(data.get("classification", "")).upper()
            if label in {"BOT", "COMPANY", "GENUINE_HUMAN"}:
                return VoiceVerdict(label, str(data.get("reason", "Gemini Hinglish AI")))
    except Exception:
        pass

    return classify_hinglish_rules(transcript, confidence)


@app.post("/devices/register")
def register_device(payload: dict = Body(...)):
    token = str(payload.get("fcm_token", "")).strip()
    if not token:
        return {"status": "ignored"}
    now = datetime.now(timezone.utc).isoformat()
    with sqlite3.connect(DB_PATH) as conn:
        conn.execute(
            "INSERT OR REPLACE INTO device_tokens (fcm_token, updated_at) VALUES (?, ?)",
            (token, now),
        )
    return {"status": "registered"}


@app.post("/community/report")
def report_community_spam(payload: dict = Body(...)):
    num_hash = str(payload.get("number_hash", "")).strip().lower()
    category = str(payload.get("category", "Company/Spam")).strip()[:64]
    if len(num_hash) != 64:
        return {"status": "invalid_hash"}
    now = datetime.now(timezone.utc).isoformat()
    with sqlite3.connect(DB_PATH) as conn:
        existing = conn.execute(
            "SELECT report_count FROM crowd_spam WHERE number_hash = ?", (num_hash,)
        ).fetchone()
        if existing:
            conn.execute(
                "UPDATE crowd_spam SET report_count = report_count + 1, category = ?, updated_at = ? WHERE number_hash = ?",
                (category, now, num_hash),
            )
        else:
            conn.execute(
                "INSERT INTO crowd_spam (number_hash, category, report_count, updated_at) VALUES (?, ?, 1, ?)",
                (num_hash, category, now),
            )
    return {"status": "reported"}


@app.get("/screen/lookup")
def lookup_number(
    number_hash: Optional[str] = Query(default=None),
    number: Optional[str] = Query(default=None),
):
    target_hash = (number_hash or "").strip().lower()
    if not target_hash and number:
        target_hash = normalize_and_hash(number)
    if not target_hash:
        return {"is_company_or_spam": False, "confidence": 0, "label": "Unknown"}

    with sqlite3.connect(DB_PATH) as conn:
        row = conn.execute(
            "SELECT category, report_count FROM crowd_spam WHERE number_hash = ?",
            (target_hash,),
        ).fetchone()
    if row and row[1] >= CROWD_THRESHOLD:
        confidence = min(99, 75 + row[1] * 10)
        return {
            "is_company_or_spam": True,
            "confidence": confidence,
            "label": f"{row[0]} ({row[1]} reports)",
        }
    return {"is_company_or_spam": False, "confidence": 0, "label": "Unknown"}


@app.post("/voice/incoming", response_class=PlainTextResponse)
def voice_incoming(From: str = Form(default="Unknown")):
    twiml = """<?xml version="1.0" encoding="UTF-8"?>
<Response>
    <Gather input="speech" action="/voice/analyze" method="POST" speechTimeout="auto" timeout="5" language="en-IN">
        <Say voice="Polly.Aditi">Hello, kaun bol raha hai? Please tell me your name and why you are calling.</Say>
    </Gather>
    <Hangup/>
</Response>"""
    return PlainTextResponse(content=twiml, media_type="application/xml")


@app.post("/voice/analyze", response_class=PlainTextResponse)
def voice_analyze(
    From: str = Form(default="Unknown"),
    SpeechResult: str = Form(default=""),
    Confidence: Optional[str] = Form(default="0.0"),
):
    try:
        conf = float(Confidence or 0.0)
    except ValueError:
        conf = 0.0

    verdict = classify_voice(SpeechResult, conf)
    now = datetime.now(timezone.utc).isoformat()

    if verdict.classification in {"BOT", "COMPANY"}:
        num_hash = normalize_and_hash(From)
        with sqlite3.connect(DB_PATH) as conn:
            conn.execute(
                "INSERT OR REPLACE INTO crowd_spam (number_hash, category, report_count, updated_at) VALUES (?, ?, 3, ?)",
                (num_hash, f"{verdict.classification}: {verdict.reason}", now),
            )
        return PlainTextResponse(
            content='<?xml version="1.0" encoding="UTF-8"?><Response><Hangup/></Response>',
            media_type="application/xml",
        )

    transcript = SpeechResult.strip()
    with sqlite3.connect(DB_PATH) as conn:
        conn.execute(
            "INSERT INTO genuine_alerts (id, phone_number, transcript, summary, created_at, delivered) VALUES (?, ?, ?, ?, ?, 0)",
            (str(uuid.uuid4()), From, transcript, verdict.reason, now),
        )

    # Instant Firebase Push Notification (< 1s)
    push_fcm_genuine_alert(From, transcript)

    twiml = """<?xml version="1.0" encoding="UTF-8"?>
<Response>
    <Say voice="Polly.Aditi">Thank you. Maine unhe bata diya hai, woh aapko turant call back karenge.</Say>
    <Hangup/>
</Response>"""
    return PlainTextResponse(content=twiml, media_type="application/xml")


@app.get("/alerts/pending")
def get_pending_alerts():
    with sqlite3.connect(DB_PATH) as conn:
        rows = conn.execute(
            "SELECT id, phone_number, transcript, summary, created_at FROM genuine_alerts WHERE delivered = 0 ORDER BY created_at DESC LIMIT 20"
        ).fetchall()
        if rows:
            conn.executemany(
                "UPDATE genuine_alerts SET delivered = 1 WHERE id = ?",
                [(r[0],) for r in rows],
            )
    return [
        {
            "id": r[0],
            "phone_number": r[1],
            "transcript": r[2],
            "summary": r[3],
            "timestamp": r[4],
        }
        for r in rows
    ]


@app.get("/health")
def health_check():
    return {"status": "ok", "version": "5.0.0", "fcm_ready": _FCM_READY}


@app.post("/test/simulate-voice")
def simulate_voice_screening(
    transcript: str = Query(..., description="What the caller said in English or Hinglish"),
    confidence: float = Query(default=0.9),
):
    """Test Hinglish Bot / Company / Delivery Rider / Human classification directly in /docs."""
    verdict = classify_voice(transcript, confidence)
    return {
        "classification": verdict.classification,
        "reason": verdict.reason,
        "action": "HANGUP_SILENTLY" if verdict.classification in {"BOT", "COMPANY"} else "NOTIFY_GENUINE_CALLER",
    }
