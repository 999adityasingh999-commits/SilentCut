# SilentCut v5.0 Backend (Hinglish Voice AI + FCM Push + Privacy Crowd DB)

## Features
- **Hinglish Voice Screener (`POST /voice/incoming` & `/voice/analyze`)**: Greets in Hinglish (*"Hello, kaun bol raha hai?"*), cuts bots and Hindi/English sales pitches, and recognizes Indian delivery riders (Swiggy, Zomato, Blinkit, Amazon, Flipkart, parcel/gate) as genuine humans.
- **Instant Firebase Push Alerts (`POST /devices/register`)**: Sends an instant lock-screen push to your iQOO Z10R as soon as a genuine human is verified.
- **Privacy-First Crowdsourcing (`POST /community/report` & `GET /screen/lookup`)**: Stores only **SHA-256 hashes** of reported spam numbers—never raw user contact lists.

## Run
```bash
pip install -r requirements.txt
uvicorn main:app --host 0.0.0.0 --port 8000
```
