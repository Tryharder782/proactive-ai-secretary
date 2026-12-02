"""External info & grounding tools: Google Maps Places, Google Search web_search, and SSRF-safe webpage reader."""

from __future__ import annotations

import asyncio
import ipaddress
import json
import logging
import re
import socket
from collections.abc import Callable, Iterable
from datetime import datetime
from html.parser import HTMLParser
from typing import Any
from urllib.error import HTTPError, URLError
from urllib.parse import urljoin, urlparse
from urllib.request import HTTPRedirectHandler, Request, build_opener
from uuid import UUID
from zoneinfo import ZoneInfo

from app.runtime import AppState
from app.services.llm import create_interaction
from app.services.usage import UsageMeter

logger = logging.getLogger("proactive_ai_backend")

_DAY_NAMES_RU = (
    "понедельник",
    "вторник",
    "среда",
    "четверг",
    "пятница",
    "суббота",
    "воскресенье",
)
_USER_AGENT = "ProactiveAISecretary/2026.11 (assistant web reader)"
_MAX_WEBPAGE_BYTES = 262_144
_MAX_EXCERPT_CHARS = 3500

_PLACE_INFO_SYSTEM_PROMPT = """Ты — модуль проверки карточек мест через Google Maps.
Отвечай строго на русском языке, кратко и по фактам из инструмента Google Maps.
Обязательно укажи (если данные есть в карточке):
1. Точное название и адрес.
2. Часы работы по дням недели (отдельно обрати внимание на субботу, воскресенье и праздники).
3. Открыто ли место в интересующий день/время и особые предупреждения (запись, обеденный перерыв, спец-окна).
Ничего не выдумывай, если часы работы отсутствуют в данных."""

_WEB_SEARCH_SYSTEM_PROMPT = """Ты — модуль актуального веб-поиска через Google Search.
Отвечай строго на русском языке, кратко, точно и только на основании найденных результатов поиска.
Если спрашивают про часы работы учреждения (включая воскресные/спец-окна вроде 日曜窓口), расписание автобусов, цены, события или актуальные факты — приведи конкретные часы, ограничения и даты.
Если точных данных не найдено, честно сообщи об этом и не выдумывай."""


def _default_resolve_host_ips(hostname: str, port: int) -> list[str]:
    infos = socket.getaddrinfo(hostname, port, type=socket.SOCK_STREAM)
    ips: list[str] = []
    for info in infos:
        addr = info[4][0]
        # Strip IPv6 scope ID if present before ip_address validation.
        clean = addr.split("%", 1)[0]
        if clean not in ips:
            ips.append(clean)
    return ips


def validate_public_http_url(
    raw_url: str,
    *,
    resolver: Callable[[str, int], Iterable[str]] = _default_resolve_host_ips,
) -> str:
    """Validate HTTP(S) URL and reject private, loopback, link-local (e.g. cloud metadata), or internal targets."""
    cleaned = raw_url.strip()
    parsed = urlparse(cleaned)
    scheme = parsed.scheme.lower()
    if scheme not in {"http", "https"}:
        raise ValueError("Разрешены только публичные http/https ссылки.")
    if not parsed.netloc or not parsed.hostname or parsed.username or parsed.password:
        raise ValueError("Некорректный URL.")
    host = parsed.hostname.rstrip(".").lower()
    if not host or host == "localhost" or host.endswith((".local", ".internal", ".localhost")):
        raise ValueError("Локальные и внутренние адреса запрещены.")
    port = parsed.port or (443 if scheme == "https" else 80)

    candidate_ips: list[str]
    try:
        ipaddress.ip_address(host)
        candidate_ips = [host]
    except ValueError:
        try:
            candidate_ips = list(resolver(host, port))
        except OSError as exc:
            raise ValueError("Не удалось разрешить доменное имя.") from exc

    if not candidate_ips:
        raise ValueError("Домен не вернул IP-адрес.")
    for raw_ip in candidate_ips:
        ip_obj = ipaddress.ip_address(raw_ip.split("%", 1)[0])
        if not ip_obj.is_global:
            raise ValueError("Частные, loopback и link-local IP-адреса запрещены.")
    return cleaned


class _SafeRedirectHandler(HTTPRedirectHandler):
    def __init__(self, *, max_redirects: int = 3, resolver: Callable[[str, int], Iterable[str]] = _default_resolve_host_ips) -> None:
        self._max_redirects = max_redirects
        self._resolver = resolver
        self._seen = 0

    def redirect_request(self, req: Request, fp: Any, code: int, msg: str, headers: Any, newurl: str) -> Request | None:
        self._seen += 1
        if self._seen > self._max_redirects:
            raise ValueError("Слишком много перенаправлений.")
        resolved = urljoin(req.full_url, newurl)
        validate_public_http_url(resolved, resolver=self._resolver)
        return super().redirect_request(req, fp, code, msg, headers, resolved)


def _fetch_url_sync(url: str, timeout_s: float) -> tuple[str, str, bytes]:
    validate_public_http_url(url)
    opener = build_opener(_SafeRedirectHandler())
    request = Request(url, headers={"User-Agent": _USER_AGENT, "Accept": "text/html,text/plain;q=0.9"})
    with opener.open(request, timeout=timeout_s) as response:
        final_url = str(response.geturl() or url)
        validate_public_http_url(final_url)
        content_type = str(response.headers.get("Content-Type") or "")
        body = response.read(_MAX_WEBPAGE_BYTES + 1)
    return final_url, content_type, body[:_MAX_WEBPAGE_BYTES]


async def fetch_url_content(url: str, timeout_s: float = 6.0) -> tuple[str, str, bytes]:
    """Injectable I/O boundary returning `(final_url, content_type, body_bytes)`."""
    return await asyncio.to_thread(_fetch_url_sync, url, timeout_s)


class _VisibleTextParser(HTMLParser):
    _SKIP_TAGS = frozenset({"script", "style", "noscript", "svg", "template"})
    _BLOCK_TAGS = frozenset({"p", "div", "section", "article", "li", "tr", "br", "h1", "h2", "h3", "h4", "h5", "h6"})

    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self._skip_depth = 0
        self._in_title = False
        self.title_parts: list[str] = []
        self.chunks: list[str] = []

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        t = tag.lower()
        if t in self._SKIP_TAGS:
            self._skip_depth += 1
            return
        if t == "title" and self._skip_depth == 0:
            self._in_title = True
        elif t in self._BLOCK_TAGS and self._skip_depth == 0:
            self.chunks.append("\n")

    def handle_endtag(self, tag: str) -> None:
        t = tag.lower()
        if t in self._SKIP_TAGS and self._skip_depth > 0:
            self._skip_depth -= 1
            return
        if t == "title":
            self._in_title = False
        elif t in self._BLOCK_TAGS and self._skip_depth == 0:
            self.chunks.append("\n")

    def handle_data(self, data: str) -> None:
        if self._skip_depth > 0:
            return
        if self._in_title:
            self.title_parts.append(data)
        else:
            self.chunks.append(data)


def _decode_bytes(raw: bytes, content_type: str) -> str:
    match = re.search(r"charset=([A-Za-z0-9._-]+)", content_type, re.I)
    candidates = [match.group(1)] if match else []
    for enc in (*candidates, "utf-8", "cp932", "euc_jp"):
        try:
            return raw.decode(enc)
        except (LookupError, UnicodeDecodeError):
            continue
    return raw.decode("utf-8", errors="replace")


def _extract_webpage_text(raw_text: str, *, is_html: bool, focus: str | None) -> tuple[str | None, str, bool]:
    if is_html:
        parser = _VisibleTextParser()
        parser.feed(raw_text)
        parser.close()
        title = " ".join("".join(parser.title_parts).split()) or None
        joined = "".join(parser.chunks)
    else:
        title = None
        joined = raw_text

    lines = [" ".join(line.split()) for line in joined.splitlines()]
    nonempty = [line for line in lines if line]
    if not nonempty:
        return title, "", False

    if focus and focus.strip():
        tokens = [tok.casefold() for tok in re.findall(r"[^\W_]{2,}", focus) if len(tok) >= 2]
        if tokens:
            matched = [line for line in nonempty if any(tok in line.casefold() for tok in tokens)]
            others = [line for line in nonempty if line not in matched]
            ordered = matched + others
        else:
            ordered = nonempty
    else:
        ordered = nonempty

    full_text = "\n".join(ordered)
    truncated = len(full_text) > _MAX_EXCERPT_CHARS
    return title, full_text[:_MAX_EXCERPT_CHARS], truncated


async def read_webpage(
    url: str,
    *,
    focus: str | None = None,
    timeout_s: float = 6.0,
) -> dict[str, Any]:
    """Safely fetches a public HTTP(S) page without LLM calls and returns a bounded readable text excerpt."""
    try:
        validate_public_http_url(url)
    except ValueError as exc:
        return {"status": "blocked", "url": url.strip(), "message": str(exc)}

    try:
        async with asyncio.timeout(timeout_s + 1.0):
            final_url, content_type, body = await fetch_url_content(url.strip(), timeout_s=timeout_s)
    except ValueError as exc:
        return {"status": "blocked", "url": url.strip(), "message": str(exc)}
    except (OSError, TimeoutError, HTTPError, URLError) as exc:
        logger.warning("read_webpage_failed %s", json.dumps({"error_type": type(exc).__name__}))
        return {"status": "unavailable", "url": url.strip(), "message": "Не удалось загрузить страницу."}

    ct_low = content_type.lower()
    if ct_low and not any(allowed in ct_low for allowed in ("text/", "html", "json", "xml", "xhtml")):
        return {
            "status": "unsupported_content",
            "url": final_url,
            "content_type": content_type.split(";", 1)[0].strip(),
            "message": "Ссылка указывает не на текстовую или HTML-страницу.",
        }

    decoded = _decode_bytes(body, content_type)
    is_html = "html" in ct_low or "<html" in decoded[:512].lower() or "<!doctype html" in decoded[:512].lower()
    title, excerpt, truncated = _extract_webpage_text(decoded, is_html=is_html, focus=focus)
    if not excerpt:
        return {"status": "empty", "url": final_url, "title": title, "message": "На странице не найден читаемый текст."}
    return {
        "status": "ok",
        "source": "webpage",
        "url": final_url,
        "title": title,
        "content_excerpt": excerpt,
        "truncated": truncated,
    }


def _extract_maps_places(interaction: Any) -> list[dict[str, str]]:
    places: list[dict[str, str]] = []
    seen_ids: set[str] = set()
    for step in getattr(interaction, "steps", None) or []:
        if getattr(step, "type", None) != "google_maps_result":
            continue
        for res in getattr(step, "result", None) or []:
            for place in getattr(res, "places", None) or []:
                name = str(getattr(place, "name", "") or "").strip()
                url = str(getattr(place, "url", "") or "").strip()
                place_id = str(getattr(place, "place_id", "") or "").strip()
                dedupe_key = place_id or url or name
                if dedupe_key and dedupe_key not in seen_ids:
                    seen_ids.add(dedupe_key)
                    entry: dict[str, str] = {}
                    if name:
                        entry["name"] = name
                    if url:
                        entry["url"] = url
                    if place_id:
                        entry["place_id"] = place_id
                    if entry:
                        places.append(entry)
                if len(places) >= 5:
                    return places
    return places


def _extract_search_sources(interaction: Any) -> list[dict[str, str]]:
    sources: list[dict[str, str]] = []
    seen_urls: set[str] = set()
    for step in getattr(interaction, "steps", None) or []:
        stype = getattr(step, "type", None)
        if stype == "google_search_result":
            for item in getattr(step, "result", None) or []:
                url = str(getattr(item, "url", "") or (item.get("url") if isinstance(item, dict) else "") or "").strip()
                title = str(
                    getattr(item, "title", "") or (item.get("title") if isinstance(item, dict) else "") or ""
                ).strip()
                if url and url not in seen_urls:
                    seen_urls.add(url)
                    sources.append({"url": url, **({"title": title} if title else {})})
        elif stype == "model_output":
            for block in getattr(step, "content", None) or []:
                for ann in getattr(block, "annotations", None) or []:
                    url = str(getattr(ann, "url", "") or "").strip()
                    title = str(getattr(ann, "title", "") or "").strip()
                    if url and url not in seen_urls:
                        seen_urls.add(url)
                        sources.append({"url": url, **({"title": title} if title else {})})
        if len(sources) >= 5:
            break
    return sources[:5]


async def lookup_place_info(
    query: str,
    state: AppState,
    *,
    latitude: float = 35.664,
    longitude: float = 138.575,
    location_hint: str = "Кофу, Яманаси",
    now_local: datetime | None = None,
    parent_meter: UsageMeter | None = None,
    user_id: UUID | None = None,
    request_id: str | None = None,
) -> dict[str, Any]:
    """Lookup opening hours, status, and address via Interactions built-in `google_maps` grounding."""
    clean_query = " ".join(query.split())
    if not clean_query:
        return {"status": "invalid_query", "message": "Укажите название места для проверки."}
    now_payload: dict[str, str] = {}
    if now_local is not None:
        now_payload = {"now": now_local.isoformat(timespec="minutes"), "day_of_week_ru": _DAY_NAMES_RU[now_local.weekday()]}
    with UsageMeter(scope="assistant", parent=parent_meter) as meter:
        try:
            interaction = await create_interaction(
                state.genai_client,
                usage_meter=meter,
                usage_context=(
                    {
                        "state": state,
                        "user_id": user_id,
                        "purpose": "place_lookup",
                        "endpoint": "tool:lookup_place_info",
                        "modality": "text",
                        "request_id": request_id,
                        "tools_override": ["google_maps"],
                        "input_preview": f"Maps: {clean_query}",
                    }
                    if user_id is not None
                    else None
                ),
                model=state.settings.model_orchestrator,
                system_instruction=_PLACE_INFO_SYSTEM_PROMPT,
                input=json.dumps({"query": clean_query, "near": location_hint, **now_payload}, ensure_ascii=False),
                previous_interaction_id=None,
                tools=[{"type": "google_maps", "latitude": float(latitude), "longitude": float(longitude)}],
                generation_config={"thinking_level": "low", "temperature": 0.1, "max_output_tokens": 768},
            )
        except Exception as exc:
            logger.warning("lookup_place_info_failed %s", json.dumps({"error_type": type(exc).__name__}))
            return {
                "status": "unavailable",
                "source": "google_maps",
                "message": "Карточка Google Maps сейчас недоступна.",
            }

    summary = (getattr(interaction, "output_text", None) or "").strip()[:2500]
    places = _extract_maps_places(interaction)
    if not summary:
        return {
            "status": "unavailable",
            "source": "google_maps",
            "places": places,
            "message": "Не удалось получить часы работы из Google Maps; попробуйте search_web.",
        }
    return {
        "status": "ok",
        "source": "google_maps",
        "query": clean_query,
        "summary": summary,
        "places": places,
    }


async def search_web(
    query: str,
    state: AppState,
    user_timezone: ZoneInfo,
    *,
    now_local: datetime | None = None,
    parent_meter: UsageMeter | None = None,
    user_id: UUID | None = None,
    request_id: str | None = None,
) -> dict[str, Any]:
    """Run live web search via Interactions built-in `google_search` (`web_search`) grounding."""
    clean_query = " ".join(query.split())
    if not clean_query:
        return {"status": "invalid_query", "message": "Укажите поисковый запрос."}
    current = (now_local or datetime.now(user_timezone)).astimezone(user_timezone)
    with UsageMeter(scope="assistant", parent=parent_meter) as meter:
        try:
            interaction = await create_interaction(
                state.genai_client,
                usage_meter=meter,
                usage_context=(
                    {
                        "state": state,
                        "user_id": user_id,
                        "purpose": "web_search",
                        "endpoint": "tool:search_web",
                        "modality": "text",
                        "request_id": request_id,
                        "tools_override": ["google_search"],
                        "input_preview": f"Поиск: {clean_query}",
                    }
                    if user_id is not None
                    else None
                ),
                model=state.settings.model_orchestrator,
                system_instruction=_WEB_SEARCH_SYSTEM_PROMPT,
                input=json.dumps(
                    {
                        "now": current.isoformat(timespec="minutes"),
                        "day_of_week_ru": _DAY_NAMES_RU[current.weekday()],
                        "timezone": user_timezone.key,
                        "query": clean_query,
                    },
                    ensure_ascii=False,
                ),
                previous_interaction_id=None,
                tools=[{"type": "google_search", "search_types": ["web_search"]}],
                generation_config={"thinking_level": "medium", "temperature": 0.1, "max_output_tokens": 1024},
            )
        except Exception as exc:
            logger.warning("search_web_failed %s", json.dumps({"error_type": type(exc).__name__}))
            return {
                "status": "unavailable",
                "source": "google_search",
                "message": "Веб-поиск сейчас недоступен.",
            }

    summary = (getattr(interaction, "output_text", None) or "").strip()[:3000]
    if not summary or summary.startswith("google:search{"):
        return {
            "status": "unavailable",
            "source": "google_search",
            "message": "Поиск не вернул готового ответа; уточните запрос или проверьте ссылку напрямую.",
        }
    return {
        "status": "ok",
        "source": "google_search",
        "query": clean_query,
        "summary": summary,
        "sources": _extract_search_sources(interaction),
    }
