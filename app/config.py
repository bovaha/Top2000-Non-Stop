from __future__ import annotations

import json
import os
import shutil
import sys
from pathlib import Path
from typing import Any

IS_FROZEN = bool(getattr(sys, "frozen", False))
APP_VERSION = "1.7.1"
GITHUB_RELEASES_API = "https://api.github.com/repos/bovaha/Top2000-Non-Stop/releases/latest"
if IS_FROZEN:
    BUNDLE_DIR = Path(getattr(sys, "_MEIPASS", Path(sys.executable).resolve().parent))
    BASE_DIR = Path(os.environ.get("LOCALAPPDATA") or str(Path.home())) / "Top2000NonStop"
    STATIC_DIR = BUNDLE_DIR / "app" / "static"
    BUNDLED_JINGLES_DIR: Path | None = BUNDLE_DIR / "jingles"
else:
    BUNDLE_DIR = Path(__file__).resolve().parent.parent
    BASE_DIR = BUNDLE_DIR
    STATIC_DIR = Path(__file__).resolve().parent / "static"
    BUNDLED_JINGLES_DIR = None

JINGLES_DIR = BASE_DIR / "jingles"
INTRO_DIR = JINGLES_DIR / "intro"
OUTRO_DIR = JINGLES_DIR / "outro"
LOGS_DIR = BASE_DIR / "logs"
CONFIG_PATH = BASE_DIR / "config.json"

AUDIO_EXTENSIONS = {".mp4", ".mp3", ".wav", ".m4a", ".ogg", ".flac", ".aac", ".webm"}

DETECTION_METHODS = ("waveform", "classic")

DEFAULT_CONFIG: dict[str, Any] = {
    "stream_url": "https://icecast.omroep.nl/radio2-bb-mp3",
    "detection_method": "waveform",  # "waveform" (geluidsgolf) of "classic" (klankpatroon)
    "intro_threshold": 0.45,
    "outro_threshold": 0.44,
    "delay_seconds": 4.0,
    "crossfade_seconds": 2.0,
    "safety_timeout_minutes": 8.0,
    "cooldown_seconds": 12.0,
    "skip_news_and_traffic": True,
    "new_track_each_break": False,
    "spotify_client_id": "",
    "spotify_playlist_uri": "spotify:playlist:3nHt0eHClQi5TXfNTMonAu",
    "spotify_playlist_name": "Verdwenen uit de Top 2000 (2026)",
    "volume_radio": 0.85,
    "volume_spotify": 0.80,
    "output_mode": "browser",  # "browser", "sonos", or "chromecast"
    "sonos_speaker_ip": "",
    "sonos_speaker_name": "",
    "sonos_favorite_title": "Verdwenen uit de Top 2000 (2026)",
    "sonos_use_delayed_stream": True,
    "chromecast_ip": "",
    "chromecast_port": 8009,
    "chromecast_name": "",
    "chromecast_model": "",
    "chromecast_spotify_device_id": "",
    "chromecast_spotify_device_name": "",
}


def load_config() -> dict[str, Any]:
    cfg = dict(DEFAULT_CONFIG)
    if CONFIG_PATH.exists():
        try:
            with CONFIG_PATH.open("r", encoding="utf-8") as f:
                saved = json.load(f)
            if isinstance(saved, dict):
                cfg.update(saved)
        except Exception:
            pass
    return cfg


def ensure_bundled_jingles() -> None:
    """When running as a standalone .exe, copy bundled intro/outro jingles into user data dir if empty."""
    INTRO_DIR.mkdir(parents=True, exist_ok=True)
    OUTRO_DIR.mkdir(parents=True, exist_ok=True)
    if BUNDLED_JINGLES_DIR is None or not BUNDLED_JINGLES_DIR.exists():
        return
    for sub, dst in (("intro", INTRO_DIR), ("outro", OUTRO_DIR)):
        src = BUNDLED_JINGLES_DIR / sub
        if not src.exists():
            continue
        existing = [p for p in dst.iterdir() if p.is_file() and p.suffix.lower() in AUDIO_EXTENSIONS]
        if not existing:
            for item in src.iterdir():
                if item.is_file() and item.suffix.lower() in AUDIO_EXTENSIONS:
                    shutil.copy2(item, dst / item.name)


def save_config(updates: dict[str, Any]) -> dict[str, Any]:
    cfg = load_config()
    for key, val in updates.items():
        if key == "detection_method" and val not in DETECTION_METHODS:
            continue
        if key in DEFAULT_CONFIG:
            cfg[key] = val
    CONFIG_PATH.parent.mkdir(parents=True, exist_ok=True)
    with CONFIG_PATH.open("w", encoding="utf-8") as f:
        json.dump(cfg, f, indent=2, ensure_ascii=False)
    return cfg


def find_ffmpeg() -> str:
    """Locate ffmpeg executable even if winget installed it after shell startup."""
    found = shutil.which("ffmpeg")
    if found:
        return found

    candidates: list[Path] = []
    local_app = os.environ.get("LOCALAPPDATA", "")
    if local_app:
        winget_links = Path(local_app) / "Microsoft" / "WinGet" / "Links" / "ffmpeg.exe"
        candidates.append(winget_links)
        packages_dir = Path(local_app) / "Microsoft" / "WinGet" / "Packages"
        if packages_dir.exists():
            candidates.extend(packages_dir.glob("Gyan.FFmpeg*/*/bin/ffmpeg.exe"))
            candidates.extend(packages_dir.glob("Gyan.FFmpeg*/*/*/bin/ffmpeg.exe"))

    for extra in (
        Path(r"C:\ffmpeg\bin\ffmpeg.exe"),
        Path(r"C:\Program Files\ffmpeg\bin\ffmpeg.exe"),
    ):
        candidates.append(extra)

    for c in candidates:
        if c.exists():
            return str(c)

    raise FileNotFoundError(
        "FFmpeg kon niet worden gevonden. Installeer FFmpeg of voeg het toe aan PATH."
    )
