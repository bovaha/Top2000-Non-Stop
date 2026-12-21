from datetime import datetime

import pytest

from app import config
from app.stream_manager import RadioStreamManager
from tests.replay import FIXTURES, block_events, proef_events, replay, replay_config

FAILED_BLOCK = "3fm-2026-12-20-1357"
GOOD_BLOCKS = sorted(p.stem for p in FIXTURES.glob("*.jsonl") if p.stem != FAILED_BLOCK)
MERGED_PEAKS = "radio2-2026-12-20-1059"
TOLERANCE_S = 2.0

# Upstream v1.6.0 changes this hour against the proef (recorded under v1.5.x), so it is pinned here:
# (a) 14:07:08: the proef's Outro 2/2 was the tail of Intro 2, a false return to the radio during the
#     second ad block. Here the manager has just switched over from the radio at 14:07:07, so since_switch
#     ignores the tail; upstream's cooldown refresh inside a block is guarded in test_break_logic.py.
# (b) 14:04:21: the 37% blip no longer counts as Intro 2, so the 86% Outro 1 at 14:04:22 falls after :02
#     and about 2:45 of news and traffic plays on the radio until Intro 2 at 14:07:07.
V160_EVENTS = {
    "radio2-2026-12-20-1400": [
        ("14:00:43", ("intro", "commercial", "")),
        ("14:04:22", ("outro", "radio", "")),
        ("14:07:07", ("intro", "commercial", "second_block")),
    ],
}


def _good_block_params() -> list:
    reason = "1 Hz replay merges intro and outro peaks of different chunks at 10:59:12; live the intro switched"
    return [
        pytest.param(stem, marks=pytest.mark.xfail(strict=True, reason=reason)) if stem == MERGED_PEAKS else stem
        for stem in GOOD_BLOCKS
    ]


def _replay(stem: str, **cfg) -> list[dict]:
    fixture = FIXTURES / f"{stem}.jsonl"
    config.STORE.apply({**replay_config(fixture), **cfg})
    return replay(RadioStreamManager(), fixture)


def _shape(events: list[dict]) -> list[tuple]:
    return [(ev["event"], ev["mode_after"], ev["news_stage_after"]) for ev in events]


def _assert_times(actual: list[dict], expected_ts: list[datetime]) -> None:
    for ev, ts in zip(actual, expected_ts, strict=True):
        assert abs((ev["ts"] - ts).total_seconds()) <= TOLERANCE_S, (ev, ts)


def _assert_events(actual: list[dict], expected: list[tuple[str, tuple]]) -> None:
    """All replay events, each as (local hh:mm:ss, (event, mode after, news stage after))."""
    assert _shape(actual) == [shape for _, shape in expected]
    _assert_times(actual, [datetime.fromisoformat(f"2026-12-20T{hms}+01:00") for hms, _ in expected])


def test_good_blocks_are_seven():
    assert len(GOOD_BLOCKS) == 7


@pytest.mark.parametrize("stem", _good_block_params())
def test_good_blocks_match_proef(stem):
    if stem in V160_EVENTS:
        _assert_events(_replay(stem), V160_EVENTS[stem])
        return
    expected = proef_events(FIXTURES / f"{stem}.jsonl")
    actual = block_events(_replay(stem))

    assert _shape(actual) == _shape(expected)
    _assert_times(actual, [ev["ts"] for ev in expected])


def test_3fm_1400_block_ends_on_final_outro():
    # 3FM's news window runs to :04, so 14:03:11 is outro 1 and the block ends on the end tune.
    expected = [
        ("13:57:21", ("intro", "commercial", "")),
        ("14:03:11", ("outro", "commercial", "news_traffic")),
        ("14:05:51", ("intro", "commercial", "second_block")),
        ("14:09:59", ("outro", "radio", "")),
    ]
    _assert_events(_replay(FAILED_BLOCK), expected)


def test_radio2_1400_with_window_end_04_skips_news_and_block_2():
    # With the window to :04, Outro 1 at 14:04:22 starts the news on Spotify and Intro 2 holds block 2.
    expected = [
        ("14:00:43", ("intro", "commercial", "")),
        ("14:04:22", ("outro", "commercial", "news_traffic")),
        ("14:07:07", ("intro", "commercial", "second_block")),
    ]
    _assert_events(_replay("radio2-2026-12-20-1400", news_window_end_minute=4), expected)
