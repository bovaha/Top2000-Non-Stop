<div align="center">
  <img src="app/static/logo.png" alt="Top 2000 Non-Stop Logo" width="120" />
  <h1>Top 2000 Non-Stop</h1>
  <p><strong>Luister live naar NPO Radio 2 — en vervang elk reclameblok automatisch door jouw eigen Spotify-muziek.</strong></p>
  <p>
    <a href="https://github.com/bovaha/Top2000-Non-Stop/releases/latest"><img alt="Laatste release" src="https://img.shields.io/github/v/release/bovaha/Top2000-Non-Stop?style=flat-square&color=E30613" /></a>
    <img alt="Android" src="https://img.shields.io/badge/Android-Kotlin%20%2B%20Compose-1DB954?style=flat-square" />
    <img alt="PC Web" src="https://img.shields.io/badge/PC%20Web-FastAPI%20%2B%20HTML5-E30613?style=flat-square" />
    <img alt="Speakers" src="https://img.shields.io/badge/Output-Sonos%20%7C%20Chromecast%20%7C%20WiFi%20%7C%20Bluetooth-F9D976?style=flat-square" />
  </p>
</div>

---

## Wat is Top 2000 Non-Stop?

Tijdens de Top 2000 op NPO Radio 2 wil je ongestoord genieten van muziek — niet van 10 minuten aan reclameblokken rond elk heel uur.

**Top 2000 Non-Stop** analyseert de NPO Radio 2 livestream in realtime met lokale audio-herkenning (geen cloud, geen externe AI-sleutels nodig). Zodra het reclameblok begint, schakelt de speler met een vloeiende crossfade over naar een zelfgekozen Spotify-afspeellijst (standaard *Verdwenen uit de Top 2000 (2026)* op shuffle). Zodra de reclame weer voorbij is, keert hij automatisch terug naar NPO Radio 2.

Beschikbaar als **volledig zelfstandige Android-app** én als **PC-webspeler / Windows `.exe`**.

<p align="center">
  <img src="docs/screenshot_radio2.jpg" alt="Top 2000 Non-Stop — NPO Radio 2 speler" width="260" />
  &nbsp;&nbsp;&nbsp;
  <img src="docs/screenshot_spotify.jpg" alt="Top 2000 Non-Stop — Spotify tijdens reclame" width="260" />
</p>

---

## Hoe werkt het?

```mermaid
flowchart LR
    A["📻 NPO Radio 2<br/>Live stream"] --> B["⏱️ 4 sec vooruit-buffer<br/>& jingle-analyse"]
    B -->|"Intro-jingle herkend"| C["🎵 Vloeiende crossfade<br/>naar Spotify (shuffle)"]
    C -->|"Outro 1 rond heel uur<br/>(Nieuws skip AAN)"| D["📰 Nieuws & verkeer<br/>+ Blok 2 overslaan"]
    D -->|"Outro 2 herkend"| E["📻 Vloeiend terug<br/>naar NPO Radio 2"]
    C -->|"Outro herkend<br/>(Nieuws skip UIT)"| E
    C -.->|"Noodrem per blok<br/>(standaard 8 min)"| E
    D -.->|"Noodrem reset bij blok 2"| E
```

### 1. Vooruit-luisteren zonder een seconde reclame te horen
De app luistert live mee op de NPO Radio 2 stream en houdt een korte lokale buffer aan (standaard **4 seconden**). Doordat de detector de *intro-jingle* al herkent vóórdat het vertraagde geluid jouw speaker bereikt, wordt de reclame precies vóór het eerste reclamewoord weggeknipt.

Je kiest zelf hoe de app jingles herkent (*Instellingen → Herkenningsmeter*):

- **Geluidsgolf (nieuw, aanbevolen):** vergelijkt de radio rechtstreeks met de jingle-opname. Herkent ook jingles waar doorheen gepraat wordt, en het geluidje dat vaak vóór het eerste reclameblok klinkt.
- **Klankpatroon (oud):** vergelijkt hoe de jingle ongeveer klinkt, met instelbare gevoeligheid. Handig als Radio 2 een andere jingle gaat gebruiken.

### 2. Slim omgaan met nieuws & verkeer rond het hele uur
Rond het hele uur bestaat de reclame op Radio 2 meestal uit **twee blokken**:
1. **Blok 1** (~4 min vóór het hele uur): *intro → reclame → outro 1*
2. **Nieuws & verkeersinformatie** (~3 min rond het hele uur)
3. **Blok 2** (~3 min over het hele uur): *intro 2 → reclame → outro 2*

Met de schakelaar **Nieuws & verkeer overslaan** blijft je Spotify-muziek rond het hele uur gewoon doorspelen na *outro 1*, herkent de app blok 2 (via *intro 2* én micro-stilte spotpauzes), en schakelt pas terug naar Radio 2 bij *outro 2*.

### 3. Noodrem bij een gemiste outro
Mocht een *outro-jingle* door een uitzondering gemist worden (bijvoorbeeld doordat een dj eroverheen praat), dan schakelt de ingebouwde **noodrem** na een instelbare maximale tijd (standaard **8 minuten per reclameblok**) altijd vanzelf terug naar Radio 2. Staat *Nieuws & verkeer overslaan* aan, dan begint deze teller bij het 2e reclameblok automatisch opnieuw.

---

## Belangrijkste functies

- **Full-Bleed Ambient Speler:** de achtergrond kleurt dynamisch mee met de **HD-albumhoes** (`640×640`) van het nummer dat nu speelt.
- **Duidelijke bron-schakelaar & slim opstarten tijdens reclame:** wissel direct tussen **Radio 2** en **Spotify** met live equalizer. Start je overdag midden in een reclameblok, dan verschijnt een subtiele 1-tik suggestie (*"Hoor je nu reclame?"*) — en zowel via die knop als handmatig keert de app na de outro automatisch terug naar Radio 2.
- **Twee detectiemethodes:** kies tussen **Geluidsgolf** (nieuw, standaard — zeer nauwkeurige kruiscorrelatie, ook als een DJ erdoorheen praat) en **Klankpatroon** (klassiek, met instelbare gevoeligheid).
- **Alle Top 2000-noteringen (1999–2026) offline ingebouwd:** bij elk nummer op Radio 2 én op Spotify zie je direct de **hoogste notering ooit**, het **piekjaar** en het **aantal noteringen** (of *laatst in* bij verdwenen nummers).
- **Complete Top 2000 van 2026 gids (werkt wereldwijd):** open met 1 tik naast Play alle 2.000 nummers per uur — springt van 25 t/m 31 dec automatisch naar het **huidige Nederlandse uitzenduur (`Europe/Amsterdam`)**, ook als je vanuit het buitenland luistert. Inclusief stijgers (`▲`), dalers (`▼`), nieuwe binnenkomers (`★`), Top 10 en zoeken.
- **Flexibele audio-output (Spotify Connect-stijl speaker-kiezer):**
  - **Sonos (Wi-Fi):** stuurt Sonos-kamers rechtstreeks aan over je eigen netwerk (UPnP/SOAP) met vloeiende volume-fades, Sonos Favorieten en expliciete Wi-Fi netwerkbinding + automatische retry (blijft betrouwbaar werken met het scherm uit).
  - **Chromecast (Google Cast):** speelt Radio 2 rechtstreeks over Wi-Fi op Google Nest Audio/Mini, Nest Hub, Chromecast en Google TV, en schakelt tijdens reclame over via Spotify Connect (inclusief keuze voor een eigen Spotify Connect-apparaat zoals *Music Assistant*).
  - **WiFi-speaker (DLNA / Spotify Connect):** werkt met o.a. WiiM, HEOS, Bluesound en andere netwerkspeakers.
  - **Telefoon / Bluetooth / PC-browser:** werkt direct op oortjes, auto, Bluetooth-box of computer, inclusief 1-tik Spotify klaarzetten en slimme achtergrondcontrole.
- **Fysieke volumeknoppen (Android):** bedien het volume van Sonos, Chromecast en WiFi-speakers direct met de zijknoppen van je telefoon — zowel in de app als vanaf het vergrendelscherm.
- **Vorige & Volgende nummer + nummer hervatten:** tijdens Spotify kun je nummers skippen en bij het volgende reclameblok op precies dezelfde seconde verdergaan.
- **Automatische update-melding (Android & Windows):** controleert bij opstarten (zonder tracking) of er een nieuwere release op GitHub staat en toont dan een directe downloadknop.

---

## Aan de slag

### 1. PC-versie starten

**Optie A — Direct starten op Windows (`.exe`, aanbevolen)**
1. Download `Top2000-Non-Stop.exe` via de [Releases-pagina](https://github.com/bovaha/Top2000-Non-Stop/releases/latest).
2. Dubbelklik op `Top2000-Non-Stop.exe` — Python installeren is niet nodig. De webinterface opent automatisch op `http://127.0.0.1:8000`.

**Optie B — Starten vanuit Python (Windows / macOS / Linux)**
```bash
python -m venv .venv
# Windows:
.venv\Scripts\activate
pip install -r requirements.txt
python launcher.py
```
De webinterface opent automatisch op `http://127.0.0.1:8000` (op Windows kun je daarna gewoon dubbelklikken op `Start_Radio2_Tool.bat`).

### 2. Android-app installeren
Download de nieuwste `.apk` (`Top2000-Non-Stop-v*.apk`) via de [Releases-pagina](https://github.com/bovaha/Top2000-Non-Stop/releases/latest) en installeer deze direct op je Android-telefoon.

### 3. Spotify koppelen (eigen gratis Client ID)
Voor de **PC-browser**, **Chromecast** of **WiFi-speaker (Spotify Connect)** maak je in ~1 minuut een eigen gratis app aan op [developer.spotify.com/dashboard](https://developer.spotify.com/dashboard):
- Redirect URI voor PC-web: `http://127.0.0.1:8000/callback`
- Redirect URI voor Android: `top2000nonstop://callback`
- Plak je eigen **Client ID** in de app — er worden nooit sleutels gedeeld tussen gebruikers.
- *(Gebruik je **Sonos** of **Telefoon / Bluetooth** zonder Spotify Connect? Dan heb je géén Spotify Developer Client ID nodig!)*

> **Let op bij Chromecast / Google TV (fout `addUserError 202`):** Spotify staat externe apps met de officiële Web API op veel Chromecasts (o.a. Chromecast Ultra & Google TV) niet toe om de Spotify Cast-app automatisch in te loggen. Twee betrouwbare workarounds zonder onveilige cookie-hacks:
> 1. **Kies een Spotify Connect-apparaat voor reclame** in de Chromecast-instellingen (bijv. via *Music Assistant* in Home Assistant gekoppeld aan je Chromecast — zodra dat apparaat zichtbaar is in Spotify Connect, slaat de app de Cast-login automatisch over).
> 2. **Google Home → Audio casten:** kies *Telefoon / Bluetooth* in deze app en cast je telefoonaudio via Google Home naar je Chromecast/TV (of op pc: gebruik *Deze pc (Browser)* + Chrome *Tabblad casten*).

---

## Projectstructuur

```text
├── app/                       # Python FastAPI backend + webinterface
│   ├── detector.py            # Klankpatroon-herkenning (8 kHz spectrale correlatie + spotpauzes)
│   ├── wave_detector.py       # Geluidsgolf-herkenning (kruiscorrelatie op golfvorm)
│   ├── stream_manager.py      # Icecast ingest, 4s ringbuffer, state machine & WebSockets
│   ├── sonos_controller.py    # Lokale Sonos UPnP/SoCo bediening
│   ├── chromecast_controller.py # Native Google Cast (CASTV2) controller
│   ├── top2000_history.py     # Offline 1999-2026 pieknoteringen & 2026 uurgids
│   └── static/                # Full-Bleed Ambient webspeler, Instellingen & Setup
├── android-app/               # Zelfstandige Android-app (Kotlin + Jetpack Compose + Media3)
│   └── app/src/main/kotlin/nl/top2000/radio2skipper/
│       ├── audio/             # Live MP3->PCM decoder, Geluidsgolf- & Klankpatroon-detectors, delay-server
│       ├── service/           # Radio2Engine, SwitchStateMachine & Foreground MediaSession service
│       ├── net/               # Wi-Fi netwerkbinding (WifiNetworkBinder) & GitHub UpdateChecker
│       ├── sonos/             # Native UPnP/SOAP Sonos-controller
│       ├── cast/              # Native Google Cast (CASTV2) Chromecast-controller
│       ├── dlna/              # Native DLNA / WiFi-speaker controller
│       ├── spotify/           # Spotify PKCE OAuth & Connect API controller
│       ├── data/              # Offline Top 2000 (1999-2026) databases & HD albumhoezen
│       └── ui/                # Ambient speler, Top 2000 2026 lijst, Instellingen & Setup
├── tests/                     # Python unit tests voor de golfvorm-detector
├── launcher.py                # Entrypoint voor standalone Windows executable
├── Bouw_Nieuwe_Versie.bat     # Bouwscript voor Android APK + Windows .exe
└── config.example.json        # Voorbeeldconfiguratie zonder persoonlijke gegevens
```

---

## Privacy & Disclaimer

- Dit is een onafhankelijk hobbyproject voor persoonlijk gebruik en is op geen enkele manier gelieerd aan of goedgekeurd door NPO Radio 2, STER, Spotify, Sonos of Google.
- **100% lokaal & geen eigen server:** alle audio-analyse draait volledig op je eigen telefoon of pc; er is geen backend, database of tracking.
- **Geen wachtwoorden:** de app ziet je Spotify-e-mailadres of wachtwoord nooit. Wanneer Spotify Connect nodig is, log je in via Spotify's officiële OAuth 2.0 (PKCE) pagina met je eigen Client ID; het toegangstoken blijft uitsluitend lokaal op je apparaat en kun je altijd intrekken op [spotify.com/account/apps](https://www.spotify.com/account/apps/).
- Persoonlijke configuratie (`config.json`), logs en Android-signeersleutels staan standaard in `.gitignore`.

---

## Contributors

- **[@bovaha](https://github.com/bovaha)** — idee, ontwerp & regie
- **Gemini** *(Google Antigravity)* & **Claude** — AI mede-ontwikkelaars (code, audio-detectie, Android- & webinterface)
