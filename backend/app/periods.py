"""Zeitrechnung der App in Python: Perioden der Gewohnheiten und Wiederholungen.

Muss zu HabitEngine.kt und RecurrenceEngine.kt passen.
"""
from __future__ import annotations

import os
import re
from datetime import date, datetime, time, timedelta
from zoneinfo import ZoneInfo

from dateutil.relativedelta import relativedelta
from dateutil.rrule import rrulestr

TZ = ZoneInfo(os.environ.get("API_TIMEZONE") or "Europe/Berlin")


def local(millis: int) -> datetime:
    return datetime.fromtimestamp(millis / 1000, TZ)


def millis(moment: datetime) -> int:
    if moment.tzinfo is None:
        moment = moment.replace(tzinfo=TZ)
    return int(moment.timestamp() * 1000)


def start_of(day: date) -> int:
    return millis(datetime.combine(day, time()))


def period_start(habit: dict, now: int) -> int:
    """Beginn der Periode, in der [now] liegt."""
    today = local(now).date()
    first = local(habit["startDate"]).date()
    every = max(habit["interval"] or 1, 1)
    kind = habit["cadenceType"]

    if kind in ("DAY", "NDAYS"):
        passed = max((today - first).days, 0)
        start = first + timedelta(days=passed // every * every)
    elif kind == "WEEK":
        # resetWeekday zählt wie java.util.Calendar: 1=So, 2=Mo ... 7=Sa.
        reset = ((habit["resetWeekday"] or 2) + 5) % 7  # 0=Mo
        start = today - timedelta(days=(today.weekday() - reset) % 7)
        if every > 1:
            anchor = first - timedelta(days=(first.weekday() - reset) % 7)
            weeks = (start - anchor).days // 7
            start = anchor + timedelta(weeks=weeks // every * every)
    else:
        day = min(habit["resetAnchorDay"] or 1, 28)
        step = relativedelta(months=1) if kind == "MONTH" else relativedelta(years=1)
        month = habit["resetAnchorMonth"] or 1

        def anchored(reference: date) -> date:
            candidate = date(reference.year, reference.month if kind == "MONTH" else month, day)
            return candidate - step if candidate > reference else candidate

        start = anchored(today)
        if every > 1:
            anchor = anchored(first)
            between = relativedelta(start, anchor)
            count = between.years * 12 + between.months if kind == "MONTH" else between.years
            start = anchor + step * (count // every * every)

    return max(start_of(start), habit["startDate"])


def next_occurrence(rule: str, due: int | None, now: int) -> int | None:
    """Erste Wiederholung streng nach max(Fälligkeit, jetzt); None, wenn die Regel endet."""
    base = local(due if due is not None else now).replace(tzinfo=None)
    threshold = max(base, local(now).replace(tzinfo=None))
    found = rrulestr(rule, dtstart=base.replace(microsecond=0), ignoretz=True).after(threshold)
    return millis(found) if found else None


_COUNT = re.compile(r"\bCOUNT=(\d+)", re.IGNORECASE)


def follow_up(rule: str, due: int | None, now: int) -> tuple[int, str] | None:
    """Termin und Regel der Folgeaufgabe, wie followUp in der App.

    Ein Limit (COUNT) zählt jeden Termin bis zum nächsten herunter, auch die
    vergessenen.
    """
    upcoming = next_occurrence(rule, due, now)
    if upcoming is None:
        return None
    found = _COUNT.search(rule)
    if not found:
        return upcoming, rule
    count = int(found.group(1))
    unlimited = ";".join(p for p in rule.split(";") if not p.strip().upper().startswith("COUNT="))
    base = local(due if due is not None else now).replace(tzinfo=None, microsecond=0)
    end = local(upcoming).replace(tzinfo=None)
    used = 1  # der abgehakte Termin
    for moment in rrulestr(unlimited, dtstart=base, ignoretz=True):
        if moment >= end or used >= count:
            break
        if moment > base:
            used += 1
    left = count - used
    return (upcoming, _COUNT.sub(f"COUNT={left}", rule)) if left > 0 else None


_SERIES = re.compile(r"~(\d+)$")


def follow_up_id(todo_id: str) -> str:
    """Wie followUpId in der App: dieselbe Aufgabe hat nur eine Folgeaufgabe."""
    step = _SERIES.search(todo_id)
    if not step:
        return f"{todo_id}~1"
    return f"{todo_id[:step.start()]}~{int(step.group(1)) + 1}"


def check_rule(rule: str) -> None:
    """ValueError, wenn die Regel nicht lesbar ist."""
    if "FREQ=" not in rule.upper() or "\n" in rule:
        raise ValueError("keine RRULE")
    rrulestr(rule, dtstart=datetime(2000, 1, 1), ignoretz=True)
