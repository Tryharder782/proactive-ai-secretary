"""Deterministic split-utterance merge & rapid duplicate guard for task creation."""

from __future__ import annotations

import re
import time
from dataclasses import dataclass
from datetime import datetime
from typing import Literal

from app.schemas.tools import CreateTaskArgs, EscalationLevelEnum, TaskCategoryEnum

SPLIT_CONTINUATION_WINDOW_SECONDS = 45.0
NEAR_DUPLICATE_WINDOW_SECONDS = 45.0
CROSS_TURN_DUPLICATE_WINDOW_SECONDS = 25.0
SCHEDULE_PROXIMITY_SECONDS = 180.0

_FILLER_PREFIX_RE = re.compile(
    r"^(?:(?:пожалуйста|слушай|эй|ну)\s+)*"
    r"(?:напомни(?:ть)?(?:\s+мне)?|постав(?:ь|ить)\s+(?:напоминание|задачу)|созда(?:й|ть)\s+задачу|напоминание|задача)\s*[:,\-—]?\s*",
    re.I,
)
_ADDITIVE_CUE_RE = re.compile(r"^(?:а\s+)?(?:ещ[её]|кстати|также)\b", re.I)

_META_STUBS = frozenset(
    {
        "напомни",
        "напомнить",
        "напоминание",
        "задача",
        "задачу",
        "дело",
        "план",
        "надо",
        "нужно",
        "сделать",
        "выполнить",
        "reminder",
        "task",
        "todo",
    }
)

_INCOMPLETE_VERB_STUBS = frozenset(
    {
        "пойти",
        "идти",
        "сходить",
        "поехать",
        "ехать",
        "съездить",
        "выйти",
        "зайти",
        "сделать",
        "делать",
        "купить",
        "покупать",
        "взять",
        "брать",
        "забрать",
        "отдать",
        "отнести",
        "принести",
        "убрать",
        "убирать",
        "выкинуть",
        "выкидывать",
        "выбросить",
        "выбрасывать",
        "позвонить",
        "звонить",
        "написать",
        "писать",
        "отправить",
        "отправлять",
        "проверить",
        "проверять",
        "посмотреть",
        "смотреть",
        "почитать",
        "читать",
        "помыть",
        "мыть",
        "почистить",
        "приготовить",
        "готовить",
        "начать",
        "начинать",
        "закончить",
        "доделать",
        "оплатить",
        "заплатить",
        "найти",
        "открыть",
        "закрыть",
        "поставить",
        "положить",
        "включить",
        "выключить",
        "перенести",
        "подготовить",
        "собрать",
        "go",
        "make",
        "do",
        "buy",
        "call",
        "write",
        "send",
        "check",
        "take",
    }
)

_LEADING_MODAL_OR_MOTION = frozenset(
    {
        "надо",
        "нужно",
        "пора",
        "хочу",
        "буду",
        "пойти",
        "сходить",
        "поехать",
        "идти",
        "ехать",
        "начать",
    }
)

_DANGLING_TAIL_WORDS = frozenset(
    {
        "в",
        "во",
        "на",
        "к",
        "ко",
        "с",
        "со",
        "за",
        "о",
        "об",
        "обо",
        "от",
        "до",
        "по",
        "из",
        "у",
        "при",
        "про",
        "для",
        "без",
        "под",
        "над",
        "через",
        "после",
        "перед",
        "и",
        "а",
        "или",
        "чтобы",
        "чтоб",
        "to",
        "for",
        "in",
        "at",
        "with",
        "from",
    }
)

_EXPLICIT_TIME_CUE_RE = re.compile(
    r"(?:"
    r"\d{1,2}\s*[:.]\s*\d{2}"
    r"|\b\d+\s*(?:минут\w*|мин|час\w*|ч|секунд\w*|сек)\b"
    r"|\b(?:через|спустя)\s+(?:полчаса|час|минуту|\d+|одн\w*|дв\w*|тр\w*|четыр\w*|пят\w*|десят\w*|пятнадцат\w*|двадцат\w*|тридцат\w*)"
    r"|\bв\s+(?:полночь|полдень|час|два|три|четыре|пять|шесть|семь|восемь|девять|десять|одиннадцать|двенадцать|\d{1,2}(?:\s*(?:час\w*|утр\w*|вечер\w*|ноч\w*|дн\w*))?)\b"
    r"|\b(?:сегодня|завтра|послезавтра|утром|дн[её]м|вечером|ночью|понедельник|вторник|сред[ау]|четверг|пятниц[ау]|суббот[ау]|воскресенье)\b"
    r")",
    re.I,
)

_TOKEN_RE = re.compile(r"[a-zа-я0-9]+", re.I)

_ESCALATION_RANK = {
    EscalationLevelEnum.SOFT_PUSH: 0,
    EscalationLevelEnum.VOICE_NAG: 1,
    EscalationLevelEnum.FULLSCREEN_LOCK: 2,
}


@dataclass(slots=True)
class RecentTaskCandidate:
    """Recent active task metadata used to merge split utterances or drop rapid duplicates."""

    task_id: str
    title: str
    category: str
    scheduled_dt: datetime
    duration_min: int
    escalation_level: str
    delegatable_to_ai: bool = False
    fallback_action: str | None = None
    recurrence_rule: str | None = None
    recognized_text: str = ""
    age_seconds: float = 0.0
    created_monotonic: float | None = None

    def current_age_seconds(self, now_monotonic: float) -> float:
        if self.created_monotonic is not None:
            return max(0.0, now_monotonic - self.created_monotonic)
        return max(0.0, self.age_seconds)


@dataclass(slots=True)
class TaskMergeDecision:
    """Resolved merge/deduplication plan for a `create_task` call."""

    candidate: RecentTaskCandidate
    reason: Literal["merged_fragment", "deduplicated"]
    title: str
    category: TaskCategoryEnum
    scheduled_dt: datetime
    duration_min: int
    escalation_level: EscalationLevelEnum
    fallback_action: str | None
    recurrence_rule: str | None


def _normalize_text(text: str) -> str:
    lowered = " ".join(text.strip().lower().replace("ё", "е").split())
    return _FILLER_PREFIX_RE.sub("", lowered).strip(" .,!?;:\"'«»—-")


def _tokens(text: str) -> list[str]:
    return [m.group(0).lower().replace("ё", "е") for m in _TOKEN_RE.finditer(text)]


def _stem(token: str) -> str:
    return token[:4] if len(token) >= 5 else token


def has_explicit_time_cue(text: str) -> bool:
    """Returns True when an utterance explicitly mentions a clock/relative time."""
    return bool(text.strip() and _EXPLICIT_TIME_CUE_RE.search(text))


def is_incomplete_stub(title: str, *, recognized_text: str = "") -> bool:
    """Detects incomplete lead-in titles left by mid-sentence pauses (e.g. 'Пойти', 'Напомнить')."""
    cleaned = _normalize_text(title)
    toks = _tokens(cleaned)
    if not toks:
        return True
    if " ".join(toks) in _META_STUBS:
        return True
    if not _EXPLICIT_TIME_CUE_RE.sub("", cleaned).strip(" .,!?;:\"'«»—-"):
        return True
    if len(toks) == 1 and toks[0] in (_META_STUBS | _INCOMPLETE_VERB_STUBS):
        return True
    if toks[-1] in _DANGLING_TAIL_WORDS:
        return True
    if len(toks) == 2 and toks[0] in _LEADING_MODAL_OR_MOTION and toks[1] in (_META_STUBS | _INCOMPLETE_VERB_STUBS):
        return True
    if recognized_text.strip():
        rec_toks = _tokens(_normalize_text(recognized_text))
        if rec_toks and len(rec_toks) <= 2 and rec_toks[-1] in (_DANGLING_TAIL_WORDS | _INCOMPLETE_VERB_STUBS):
            if len(toks) <= 2:
                return True
    return False


def titles_near_duplicate(prev_title: str, new_title: str) -> bool:
    """Detects identical or morphologically similar task titles created back-to-back."""
    a_norm = _normalize_text(prev_title)
    b_norm = _normalize_text(new_title)
    if not a_norm or not b_norm:
        return False
    if a_norm == b_norm:
        return True
    a_toks = _tokens(a_norm)
    b_toks = _tokens(b_norm)
    a_nums = {tok for tok in a_toks if tok.isdigit()}
    b_nums = {tok for tok in b_toks if tok.isdigit()}
    if a_nums and b_nums and a_nums != b_nums:
        return False
    a_stems = {_stem(tok) for tok in a_toks}
    b_stems = {_stem(tok) for tok in b_toks}
    if not a_stems or not b_stems:
        return False
    if a_stems == b_stems:
        return True
    intersection = a_stems & b_stems
    if len(intersection) >= 2 and (a_stems <= b_stems or b_stems <= a_stems):
        return True
    overlap = len(intersection) / max(len(a_stems), len(b_stems))
    return overlap >= 0.6 and (len(intersection) >= 2 or (len(a_stems) == 1 and len(b_stems) == 1))


def merge_stub_title(prev_title: str, new_title: str) -> str:
    """Combines an incomplete stub title with its continuation without duplicating words."""
    prev_clean = " ".join(prev_title.split())
    new_clean = " ".join(new_title.split())
    prev_norm = _normalize_text(prev_clean)
    new_norm = _normalize_text(new_clean)
    if not prev_norm or prev_norm in _META_STUBS or not _EXPLICIT_TIME_CUE_RE.sub("", prev_norm).strip():
        return new_clean[:255]
    if not new_norm or new_norm in _META_STUBS:
        return prev_clean[:255]
    if new_norm == prev_norm:
        return new_clean[:255]
    if new_norm.startswith(prev_norm + " "):
        return new_clean[:255]
    if prev_norm.startswith(new_norm + " "):
        return prev_clean[:255]

    prev_toks = prev_clean.split()
    new_toks = new_clean.split()
    if prev_toks and new_toks and prev_toks[-1].lower().replace("ё", "е") == new_toks[0].lower().replace("ё", "е"):
        new_toks = new_toks[1:]
        new_clean = " ".join(new_toks)
        if not new_clean:
            return prev_clean[:255]

    first_word = new_toks[0] if new_toks else ""
    preserve_case = len(first_word) >= 2 and first_word.isupper()
    tail = new_clean if preserve_case else (new_clean[0].lower() + new_clean[1:])
    return f"{prev_clean} {tail}".strip()[:255]


def _pick_more_informative_title(prev_title: str, new_title: str) -> str:
    prev_clean = " ".join(prev_title.split())
    new_clean = " ".join(new_title.split())
    if len(_normalize_text(new_clean)) > len(_normalize_text(prev_clean)):
        return new_clean[:255]
    return prev_clean[:255]


def _merge_metadata(cand: RecentTaskCandidate, parsed: CreateTaskArgs) -> tuple[
    TaskCategoryEnum, int, EscalationLevelEnum, str | None, str | None
]:
    cand_cat = TaskCategoryEnum(cand.category)
    category = parsed.category if cand_cat == TaskCategoryEnum.LIFE and parsed.category != TaskCategoryEnum.LIFE else cand_cat
    cand_esc = EscalationLevelEnum(cand.escalation_level)
    escalation = (
        parsed.escalation_level
        if _ESCALATION_RANK[parsed.escalation_level] > _ESCALATION_RANK[cand_esc]
        else cand_esc
    )
    duration_min = parsed.duration_min if (cand.duration_min == 45 and parsed.duration_min != 45) else cand.duration_min
    fallback_action = parsed.fallback_action or cand.fallback_action
    recurrence_rule = parsed.recurrence_rule or cand.recurrence_rule
    return category, duration_min, escalation, fallback_action, recurrence_rule


def decide_task_merge(
    *,
    parsed: CreateTaskArgs,
    scheduled_dt: datetime,
    candidates: list[RecentTaskCandidate],
    recognized_text: str = "",
    now_monotonic: float | None = None,
) -> TaskMergeDecision | None:
    """Determines if an incoming `create_task` continues an incomplete stub or duplicates a recent task."""
    if parsed.kind != "task":
        return None
    if _ADDITIVE_CUE_RE.match(recognized_text.strip()):
        return None

    now_mono = time.monotonic() if now_monotonic is None else now_monotonic
    has_time_cue = has_explicit_time_cue(recognized_text)
    unanchored_followup = bool(recognized_text.strip()) and not has_time_cue

    for cand in candidates:
        if cand.delegatable_to_ai:
            continue
        age = cand.current_age_seconds(now_mono)
        time_diff = abs((scheduled_dt - cand.scheduled_dt).total_seconds())

        if age <= SPLIT_CONTINUATION_WINDOW_SECONDS and is_incomplete_stub(
            cand.title, recognized_text=cand.recognized_text
        ):
            empty_asr_fast_followup = not recognized_text.strip() and age <= 15.0 and time_diff <= 3600.0
            if time_diff <= SCHEDULE_PROXIMITY_SECONDS or unanchored_followup or has_time_cue or empty_asr_fast_followup:
                merged_title = merge_stub_title(cand.title, parsed.title)
                effective_dt = scheduled_dt if has_time_cue else cand.scheduled_dt
                category, duration_min, escalation, fallback_action, recurrence_rule = _merge_metadata(cand, parsed)
                return TaskMergeDecision(
                    candidate=cand,
                    reason="merged_fragment",
                    title=merged_title,
                    category=category,
                    scheduled_dt=effective_dt,
                    duration_min=duration_min,
                    escalation_level=escalation,
                    fallback_action=fallback_action,
                    recurrence_rule=recurrence_rule,
                )

        if age <= NEAR_DUPLICATE_WINDOW_SECONDS and titles_near_duplicate(cand.title, parsed.title):
            if time_diff <= SCHEDULE_PROXIMITY_SECONDS or (
                age <= CROSS_TURN_DUPLICATE_WINDOW_SECONDS and unanchored_followup
            ):
                merged_title = _pick_more_informative_title(cand.title, parsed.title)
                effective_dt = (
                    scheduled_dt if (has_time_cue and time_diff > SCHEDULE_PROXIMITY_SECONDS) else cand.scheduled_dt
                )
                category, duration_min, escalation, fallback_action, recurrence_rule = _merge_metadata(cand, parsed)
                return TaskMergeDecision(
                    candidate=cand,
                    reason="deduplicated",
                    title=merged_title,
                    category=category,
                    scheduled_dt=effective_dt,
                    duration_min=duration_min,
                    escalation_level=escalation,
                    fallback_action=fallback_action,
                    recurrence_rule=recurrence_rule,
                )

    return None
