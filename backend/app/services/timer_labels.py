"""Conservative label grounding from one utterance; no spelling repair or fuzzy matching."""

import re
from dataclasses import dataclass

_QUOTED = r'[«"\']([^»"\'\n]{1,255})[»"\']'
_NUMBER = r"(?:\d|од(?:ин|ну|на)|дв[ае]|три|четыре|пять|шесть|семь|восемь|девять|десять|двадцать|тридцать|сорок|сто|пол|минуту|час|секунду)"
_BEFORE_DURATION = re.compile(
    rf"\bтаймер\s+(?:(?:под|с)\s+(?:названием|именем)\s+)?(.{{1,255}}?)\s+(?:ровно\s+)?на\s+{_NUMBER}", re.I
)
_EXPLICIT = re.compile(r"(?:\bназови(?:\s+его)?|\b(?:под|с)\s+(?:названием|именем))\s+(.{1,255})", re.I)
_CANCEL = re.compile(r"\b(?:отмени|отменить|останови|выключи|убери|удали)\s+(?:этот\s+)?таймер\b\s*(.*)", re.I)


def clean_label(value: str) -> str:
    value = value.strip().rstrip(".!?,; ")
    quoted = re.fullmatch(_QUOTED, value)
    if quoted:
        return quoted[1].strip()
    value = re.sub(r"\s+(?:пожалуйста|сейчас)$", "", value, flags=re.I)
    return value.strip().strip("«»\"'").strip()


def creation_labels(text: str, *, complete: bool = True) -> set[str]:
    """Use only explicit timer-name grammar; leave unrecognized forms to the model."""
    labels: set[str] = set()

    def add(raw: str) -> None:
        label = clean_label(raw)
        quoted = re.fullmatch(_QUOTED, raw.strip())
        if not quoted and re.search(r"[.!?;,]|\bтаймер\b", raw, re.I):
            return
        if label and len(label) <= 255 and (quoted or not re.match(r"^(?:на|для|пожалуйста)\b", label, re.I)):
            labels.add(label)

    for match in _BEFORE_DURATION.finditer(text):
        add(match[1])
    for match in _EXPLICIT.finditer(text):
        candidate = match[1]
        quoted = re.match(_QUOTED, candidate)
        if quoted:
            candidate = quoted[0]
        else:
            if not complete:
                continue
            candidate = re.split(r"[,;.!?]|\s+(?:ровно\s+)?на\s+" + _NUMBER, candidate, maxsplit=1, flags=re.I)[0]
        add(candidate)
    return labels


def cancellation_label(text: str, *, complete: bool = True) -> str | None:
    match = _CANCEL.search(text)
    if not match or len(_CANCEL.findall(text)) != 1:
        return None
    value = re.sub(r"^(?:под|с)\s+(?:названием|именем)\s+", "", match[1], flags=re.I)
    value = value.strip().rstrip(".!?")
    quoted = re.match(_QUOTED, value)
    if quoted:
        suffix = value[quoted.end():].strip()
        return quoted[1].strip() if re.fullmatch(r"(?:[.!?,;]|пожалуйста|сейчас|\s)*", suffix, re.I) else None
    if not complete:
        return None
    # Multiple commands, durations and ordinals require model clarification/explicit UUIDs.
    if re.search(r"[,;.!?]|\s+и\s+", value) or re.match(r"^(?:на|который|первый|второй|последний|пожалуйста|сейчас)\b", value, re.I):
        return None
    label = clean_label(value)
    return label if label and len(label) <= 255 else None


@dataclass
class CurrentRecognition:
    """One bounded ephemeral utterance; queued tool batches capture independent snapshots."""

    text: str = ""
    finished: bool = False
    overflow: bool = False

    def append(self, text: str | None, finished: bool | None) -> None:
        if text:
            if self.finished:
                self.text, self.overflow = "", False
            self.finished = False
            if len(self.text) + len(text) > 2048:
                self.overflow = True
            self.text = (self.text + text)[-2048:]
        if finished:
            self.finished = True

    def snapshot(self) -> str:
        return self.text if not self.overflow else ""

    def complete_phrase(self) -> bool:
        # Live may omit finished even after punctuating an entire utterance.
        return self.finished or bool(re.search(r"[.!?…][»\"']?\s*$", self.text))

    def complete_turn(self) -> None:
        self.text, self.finished, self.overflow = "", False, False


_NOISE_TAGS = re.compile(r"<[^>]{1,40}>|\[[^\]]{1,40}\]|\([^)]{1,40}\)")
_WORD_TOKENS = re.compile(r"[0-9A-Za-zА-Яа-яЁё]+")


def has_intelligible_words(text: str | None) -> bool:
    """True only when recognized text includes real words or digits, not noise tags or single breath sounds."""
    if not text:
        return False
    cleaned = _NOISE_TAGS.sub(" ", text).strip()
    if not cleaned:
        return False
    tokens = _WORD_TOKENS.findall(cleaned)
    return any(len(token) >= 2 or any(ch.isdigit() for ch in token) for token in tokens)
