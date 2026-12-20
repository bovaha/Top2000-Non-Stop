"""Break logic on synthetic 1 Hz score streams: the news window per station (A)."""

from datetime import datetime, timedelta

import pytest

from app import config
from app.stream_manager import RadioStreamManager
from tests.replay import feed, station_config

BACKGROUND = {
    "intro": 0.05,
    "intro_full": 0.05,
    "intro_core": 0.0,
    "outro": 0.05,
    "audio": 0.5,
    "min_rms": 0.05,
    "silence_ms": 0,
    "flux": 8.0,
    "crest": 3.0,
}
BLOCK_INTRO = {"intro": 0.6, "intro_full": 0.6}


def at(hms: str) -> datetime:
    return datetime.fromisoformat(f"2026-12-20T{hms}+01:00")


def run_stream(station: str, start: str, end: str, spikes: dict[str, dict], **cfg) -> tuple[RadioStreamManager, list]:
    """Feed a 1 Hz background stream with score spikes at the given local times."""
    config.STORE.apply({**station_config(station), **cfg})
    manager = RadioStreamManager()
    lines = []
    dt = at(start)
    while dt <= at(end):
        lines.append({**BACKGROUND, "ts": dt.isoformat(), **spikes.get(dt.strftime("%H:%M:%S"), {})})
        dt += timedelta(seconds=1)
    # The origin lies a minute before the stream, so the first line is past the intro cooldown.
    events = feed(manager, lines, origin=at(start) - timedelta(minutes=1))
    return manager, events


@pytest.mark.parametrize(
    ("station", "cfg", "outro_at", "expected_state"),
    [
        ("3fm", {}, "14:03:30", ("commercial", "news_traffic")),
        ("radio2", {}, "14:03:30", ("radio", "")),
        ("3fm", {"news_window_end_minute": 3}, "14:03:30", ("commercial", "news_traffic")),
        ("3fm", {"news_window_end_minute": 3}, "14:04:01", ("radio", "")),
    ],
)
def test_news_window_end_follows_profile_or_config(station, cfg, outro_at, expected_state):
    manager, events = run_stream(
        station, "13:56:30", "14:04:10", {"13:57:00": BLOCK_INTRO, outro_at: {"outro": 0.6}}, **cfg
    )

    assert (manager.mode, manager._news_stage) == expected_state
    assert (events[-1]["ts"], events[-1]["event"]) == (at(outro_at), "outro")


@pytest.mark.parametrize(
    ("station", "expected_state"),
    [("radio2", ("commercial", "news_traffic")), ("3fm", ("radio", ""))],
)
def test_news_window_start_follows_profile(station, expected_state):
    # Radio 2's news window opens at :57, 3FM's at :58.
    manager, events = run_stream(station, "13:54:30", "13:57:40", {"13:55:00": BLOCK_INTRO, "13:57:30": {"outro": 0.6}})

    assert (manager.mode, manager._news_stage) == expected_state
    assert (events[-1]["ts"], events[-1]["event"]) == (at("13:57:30"), "outro")


def test_outro_outside_the_window_names_the_effective_window_end():
    manager, events = run_stream("3fm", "13:56:30", "14:05:10", {"13:57:00": BLOCK_INTRO, "14:05:00": {"outro": 0.6}})

    assert manager.mode == "radio"
    assert "buiten nieuws-venster (:58-:04)" in events[-1]["message"]


def test_intro_tail_in_second_block_is_blocked_by_the_refreshed_intro_cooldown():
    # Upstream's Android test of v1.6.0: an intro at 14:03 starts block 2 directly, Intro 2 at 14:07:00
    # (48.5%) refreshes the intro cooldown, its tail scores 50.1% on the outro a second later.
    spikes = {
        "14:03:00": BLOCK_INTRO,
        "14:07:00": {"intro": 0.485, "intro_full": 0.485},
        "14:07:01": {"outro": 0.501},
        "14:09:00": {"outro": 0.83},
    }
    _, events = run_stream("radio2", "14:02:30", "14:09:10", spikes)

    assert [(ev["ts"], ev["event"], ev["mode_after"], ev["news_stage_after"]) for ev in events] == [
        (at("14:03:00"), "intro", "commercial", "second_block"),
        (at("14:09:00"), "outro", "radio", ""),
    ]
