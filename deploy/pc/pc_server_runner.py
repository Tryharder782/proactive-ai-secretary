"""Self-healing PC backend supervisor: SSH DB tunnel, Uvicorn API, and Tailscale Funnel."""

from __future__ import annotations

import contextlib
import json
import logging
import os
import re
import signal
import socket
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request
from datetime import UTC, datetime
from logging.handlers import RotatingFileHandler
from pathlib import Path
from typing import Any

GCP_SSH_HOST = os.environ.get("GCP_SSH_HOST", "").strip()
GCP_SSH_USER = os.environ.get("GCP_SSH_USER", "ubuntu").strip()
LOCAL_DB_PORT = 15432
LOCAL_API_HOST = "127.0.0.1"
LOCAL_API_PORT = 8000
TAILSCALE_EXE = Path(r"C:\Program Files\Tailscale\tailscale.exe")
OPENSSH_EXE = Path(r"C:\Windows\System32\OpenSSH\ssh.exe")
CREATE_NO_WINDOW = getattr(subprocess, "CREATE_NO_WINDOW", 0)

REPO_ROOT = Path(__file__).resolve().parents[2]
BACKEND_DIR = REPO_ROOT / "backend"
VENV_PYTHON = BACKEND_DIR / ".venv" / "Scripts" / "python.exe"

DATA_DIR = Path(os.environ.get("LOCALAPPDATA", str(Path.home() / "AppData" / "Local"))) / "AssistantSecretaryPcServer"
LOG_DIR = DATA_DIR / "logs"
LOG_FILE = LOG_DIR / "server.log"
ENV_FILE = DATA_DIR / "pc.env"
STATUS_FILE = DATA_DIR / "status.json"
STOP_FLAG = DATA_DIR / "stop.flag"
SSH_KEY = Path.home() / ".ssh" / "google_compute_engine"

STOP_EVENT = threading.Event()


def setup_logger() -> logging.Logger:
    LOG_DIR.mkdir(parents=True, exist_ok=True)
    log = logging.getLogger("pc_server_runner")
    log.setLevel(logging.INFO)
    log.handlers.clear()
    formatter = logging.Formatter("%(asctime)s [%(levelname)s] %(message)s")
    file_handler = RotatingFileHandler(LOG_FILE, maxBytes=5 * 1024 * 1024, backupCount=3, encoding="utf-8")
    file_handler.setFormatter(formatter)
    log.addHandler(file_handler)
    return log


def parse_env_file(path: Path) -> dict[str, str]:
    values: dict[str, str] = {}
    if not path.is_file():
        return values
    for raw_line in path.read_text(encoding="utf-8-sig").splitlines():
        line = raw_line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, val = line.split("=", 1)
        key = key.strip()
        val = val.strip()
        if len(val) >= 2 and ((val[0] == val[-1] == '"') or (val[0] == val[-1] == "'")):
            val = val[1:-1]
        if key:
            values[key] = val
    return values


def write_status_atomic(payload: dict[str, Any]) -> None:
    DATA_DIR.mkdir(parents=True, exist_ok=True)
    tmp = DATA_DIR / "status.json.tmp"
    payload["updated_at_iso"] = datetime.now(UTC).isoformat()
    tmp.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
    os.replace(tmp, STATUS_FILE)


def is_port_open(host: str, port: int, timeout_s: float = 0.8) -> bool:
    try:
        with socket.create_connection((host, port), timeout=timeout_s):
            return True
    except OSError:
        return False


def pipe_stream(stream: Any, log: logging.Logger, prefix: str) -> None:
    try:
        for line in iter(stream.readline, ""):
            cleaned = line.rstrip("\r\n")
            if cleaned:
                log.info("[%s] %s", prefix, cleaned)
    except (OSError, ValueError):
        pass
    finally:
        with contextlib.suppress(OSError):
            stream.close()


def terminate_process(proc: subprocess.Popen[str] | None, log: logging.Logger, name: str) -> None:
    if proc is None or proc.poll() is not None:
        return
    try:
        proc.terminate()
        proc.wait(timeout=4)
    except (OSError, subprocess.SubprocessError):
        try:
            proc.kill()
            proc.wait(timeout=2)
        except (OSError, subprocess.SubprocessError) as exc:
            log.warning("Failed stopping %s: %s", name, exc)


def _ssh_target() -> tuple[str, str]:
    env_vals = parse_env_file(ENV_FILE)
    host = (os.environ.get("GCP_SSH_HOST") or env_vals.get("GCP_SSH_HOST") or GCP_SSH_HOST).strip()
    user = (os.environ.get("GCP_SSH_USER") or env_vals.get("GCP_SSH_USER") or GCP_SSH_USER).strip() or "ubuntu"
    return host, user


def resolve_gcp_db_ip(log: logging.Logger) -> str | None:
    ssh_host, ssh_user = _ssh_target()
    if not ssh_host:
        log.warning("GCP_SSH_HOST is not configured in %s or environment", ENV_FILE)
        return None
    ssh_bin = str(OPENSSH_EXE) if OPENSSH_EXE.is_file() else "ssh"
    cmd = [
        ssh_bin,
        "-i",
        str(SSH_KEY),
        "-o",
        "BatchMode=yes",
        "-o",
        "ConnectTimeout=8",
        "-o",
        "StrictHostKeyChecking=accept-new",
        f"{ssh_user}@{ssh_host}",
        "sudo docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' proactive_ai_db",
    ]
    try:
        res = subprocess.run(
            cmd,
            check=False,
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=15,
            creationflags=CREATE_NO_WINDOW,
        )
    except (OSError, subprocess.SubprocessError) as exc:
        log.warning("GCP DB IP lookup failed: %s", exc)
        return None
    if res.returncode != 0:
        log.warning("GCP DB IP lookup exited %s: %s", res.returncode, res.stderr.strip())
        return None
    candidate = res.stdout.strip()
    if re.fullmatch(r"\d{1,3}(?:\.\d{1,3}){3}", candidate):
        return candidate
    log.warning("Unexpected GCP DB IP output: %r", candidate)
    return None


def start_ssh_tunnel(db_ip: str, log: logging.Logger) -> subprocess.Popen[str]:
    ssh_host, ssh_user = _ssh_target()
    ssh_bin = str(OPENSSH_EXE) if OPENSSH_EXE.is_file() else "ssh"
    cmd = [
        ssh_bin,
        "-N",
        "-L",
        f"127.0.0.1:{LOCAL_DB_PORT}:{db_ip}:5432",
        "-o",
        "ExitOnForwardFailure=yes",
        "-o",
        "ServerAliveInterval=15",
        "-o",
        "ServerAliveCountMax=3",
        "-o",
        "BatchMode=yes",
        "-o",
        "StrictHostKeyChecking=accept-new",
        "-i",
        str(SSH_KEY),
        f"{ssh_user}@{ssh_host}",
    ]
    log.info("Starting SSH tunnel 127.0.0.1:%s -> %s:5432", LOCAL_DB_PORT, db_ip)
    proc = subprocess.Popen(
        cmd,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        encoding="utf-8",
        errors="replace",
        creationflags=CREATE_NO_WINDOW,
    )
    assert proc.stdout is not None
    threading.Thread(target=pipe_stream, args=(proc.stdout, log, "ssh-tunnel"), daemon=True).start()
    return proc


def start_uvicorn(child_env: dict[str, str], log: logging.Logger) -> subprocess.Popen[str]:
    py_exe = str(VENV_PYTHON) if VENV_PYTHON.is_file() else sys.executable
    cmd = [
        py_exe,
        "-m",
        "uvicorn",
        "app.main:app",
        "--host",
        LOCAL_API_HOST,
        "--port",
        str(LOCAL_API_PORT),
        "--proxy-headers",
        "--forwarded-allow-ips=127.0.0.1",
    ]
    log.info("Starting Uvicorn API on http://%s:%s", LOCAL_API_HOST, LOCAL_API_PORT)
    proc = subprocess.Popen(
        cmd,
        cwd=str(BACKEND_DIR),
        env=child_env,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        encoding="utf-8",
        errors="replace",
        creationflags=CREATE_NO_WINDOW,
    )
    assert proc.stdout is not None
    threading.Thread(target=pipe_stream, args=(proc.stdout, log, "uvicorn"), daemon=True).start()
    return proc


def probe_local_healthz() -> tuple[bool, str | None]:
    url = f"http://{LOCAL_API_HOST}:{LOCAL_API_PORT}/healthz"
    try:
        with urllib.request.urlopen(url, timeout=2.0) as resp:
            if resp.status != 200:
                return False, f"HTTP {resp.status}"
            data = json.loads(resp.read().decode("utf-8"))
            if data.get("status") == "ok" and data.get("node") == "pc":
                return True, None
            return False, f"Unexpected healthz payload: {data}"
    except urllib.error.HTTPError as exc:
        return False, f"HTTP {exc.code}"
    except (OSError, urllib.error.URLError, json.JSONDecodeError, ValueError) as exc:
        return False, str(exc)


def get_tailscale_public_url() -> str | None:
    if not TAILSCALE_EXE.is_file():
        return None
    try:
        res = subprocess.run(
            [str(TAILSCALE_EXE), "status", "--json"],
            check=False,
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=5,
            creationflags=CREATE_NO_WINDOW,
        )
        if res.returncode != 0:
            return None
        info = json.loads(res.stdout)
        dns = str((info.get("Self") or {}).get("DNSName") or "").strip().rstrip(".")
        return f"https://{dns}" if dns else None
    except (OSError, subprocess.SubprocessError, json.JSONDecodeError, ValueError):
        return None


def ensure_tailscale_funnel(log: logging.Logger) -> tuple[bool, str | None, str | None]:
    """Return (funnel_ok, enable_url, error_message)."""
    if not TAILSCALE_EXE.is_file():
        return False, None, "Tailscale CLI не найден"
    try:
        st = subprocess.run(
            [str(TAILSCALE_EXE), "funnel", "status"],
            check=False,
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=6,
            creationflags=CREATE_NO_WINDOW,
        )
        status_text = (st.stdout or "") + "\n" + (st.stderr or "")
        if st.returncode == 0 and "Funnel on" in status_text and str(LOCAL_API_PORT) in status_text:
            return True, None, None
    except (OSError, subprocess.SubprocessError) as exc:
        return False, None, f"Tailscale status error: {exc}"

    try:
        en = subprocess.Popen(
            [str(TAILSCALE_EXE), "funnel", "--bg", str(LOCAL_API_PORT)],
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
            encoding="utf-8",
            errors="replace",
            creationflags=CREATE_NO_WINDOW,
        )
        try:
            out, _ = en.communicate(timeout=4)
            rc = en.returncode
        except subprocess.TimeoutExpired as exc:
            terminate_process(en, log, "tailscale-funnel")
            tail, _ = en.communicate()
            out = (exc.stdout or "") + "\n" + (tail or "")
            rc = 1
        url_match = re.search(r"https://login\.tailscale\.com/\S+", out)
        if rc == 0 and not url_match:
            log.info("Tailscale Funnel enabled on port %s", LOCAL_API_PORT)
            return True, None, None
        enable_url = url_match.group(0).rstrip(".,)") if url_match else None
        msg = "Требуется 1-клик активация Funnel в Tailscale" if enable_url else (out.strip()[:240] or "Tailscale Funnel timeout")
        if enable_url:
            log.warning("Tailscale Funnel requires owner ACL activation: %s", enable_url)
        else:
            log.warning("Tailscale funnel --bg failed: %s", msg)
        return False, enable_url, msg
    except (OSError, subprocess.SubprocessError) as exc:
        log.warning("Tailscale funnel --bg error: %s", exc)
        return False, None, str(exc)


def _handle_signal(_signum: int, _frame: Any) -> None:
    STOP_EVENT.set()


def main() -> int:
    log = setup_logger()
    signal.signal(signal.SIGINT, _handle_signal)
    signal.signal(signal.SIGTERM, _handle_signal)

    if STOP_FLAG.is_file():
        with contextlib.suppress(OSError):
            STOP_FLAG.unlink()

    if not ENV_FILE.is_file():
        msg = f"Файл конфигурации не найден: {ENV_FILE}. Запустите deploy\\pc\\sync_env_from_gcp.ps1."
        log.error(msg)
        write_status_atomic(
            {
                "state": "error",
                "tunnel_ok": False,
                "api_ok": False,
                "funnel_ok": False,
                "public_url": None,
                "funnel_enable_url": None,
                "local_url": f"http://{LOCAL_API_HOST}:{LOCAL_API_PORT}",
                "db_ip": None,
                "uptime_sec": 0,
                "restart_count": 0,
                "last_error": msg,
            }
        )
        return 1

    env_overrides = parse_env_file(ENV_FILE)
    child_env = {**os.environ, **env_overrides}
    artifacts_dir = child_env.get("ARTIFACT_DIRECTORY")
    if artifacts_dir:
        Path(artifacts_dir).mkdir(parents=True, exist_ok=True)

    started_at = time.monotonic()
    public_url = get_tailscale_public_url()
    tunnel_proc: subprocess.Popen[str] | None = None
    api_proc: subprocess.Popen[str] | None = None
    db_ip: str | None = None
    tunnel_ok = False
    api_ok = False
    funnel_ok = False
    funnel_enable_url: str | None = None
    last_funnel_check = 0.0
    restart_count = 0
    backoff_sec = 2.0
    last_error: str | None = None

    write_status_atomic(
        {
            "state": "starting",
            "tunnel_ok": False,
            "api_ok": False,
            "funnel_ok": False,
            "public_url": public_url,
            "funnel_enable_url": None,
            "local_url": f"http://{LOCAL_API_HOST}:{LOCAL_API_PORT}",
            "db_ip": None,
            "uptime_sec": 0,
            "restart_count": 0,
            "last_error": None,
        }
    )

    try:
        while not STOP_EVENT.is_set() and not STOP_FLAG.is_file():
            now = time.monotonic()

            tunnel_alive = (
                tunnel_proc is not None
                and tunnel_proc.poll() is None
                and is_port_open("127.0.0.1", LOCAL_DB_PORT)
            )
            if not tunnel_alive:
                tunnel_ok = False
                api_ok = False
                if tunnel_proc is not None:
                    terminate_process(api_proc, log, "uvicorn")
                    terminate_process(tunnel_proc, log, "ssh-tunnel")
                    api_proc = None
                    tunnel_proc = None
                db_ip = resolve_gcp_db_ip(log) or db_ip
                if db_ip:
                    tunnel_proc = start_ssh_tunnel(db_ip, log)
                    deadline = time.monotonic() + 10.0
                    while time.monotonic() < deadline and not STOP_EVENT.is_set() and not STOP_FLAG.is_file():
                        if tunnel_proc.poll() is not None:
                            break
                        if is_port_open("127.0.0.1", LOCAL_DB_PORT, timeout_s=0.5):
                            tunnel_ok = True
                            break
                        time.sleep(0.3)
                    if not tunnel_ok:
                        last_error = f"SSH-туннель к {db_ip}:5432 не поднялся"
                        terminate_process(tunnel_proc, log, "ssh-tunnel")
                        tunnel_proc = None
                        restart_count += 1
                else:
                    last_error = "Не удалось узнать IP PostgreSQL на GCP по SSH"
                    restart_count += 1
            else:
                tunnel_ok = True

            if tunnel_ok:
                if api_proc is None or api_proc.poll() is not None:
                    if api_proc is not None:
                        log.warning("Uvicorn exited with code %s; restarting", api_proc.returncode)
                        restart_count += 1
                    api_proc = start_uvicorn(child_env, log)
                    deadline = time.monotonic() + 12.0
                    while time.monotonic() < deadline and not STOP_EVENT.is_set() and not STOP_FLAG.is_file():
                        if api_proc.poll() is not None:
                            break
                        ok, _err = probe_local_healthz()
                        if ok:
                            api_ok = True
                            break
                        time.sleep(0.5)
                else:
                    api_ok, health_err = probe_local_healthz()
                    if not api_ok and health_err:
                        last_error = f"Локальный API: {health_err}"

            if now - last_funnel_check >= (30.0 if funnel_ok else 15.0) or last_funnel_check == 0.0:
                last_funnel_check = now
                if not public_url:
                    public_url = get_tailscale_public_url()
                if api_ok or not funnel_ok:
                    f_ok, f_url, f_err = ensure_tailscale_funnel(log)
                    funnel_ok = f_ok
                    funnel_enable_url = f_url
                    if f_ok and tunnel_ok and api_ok:
                        last_error = None
                        backoff_sec = 2.0
                    elif f_err and tunnel_ok and api_ok:
                        last_error = f_err

            if tunnel_ok and api_ok and funnel_ok:
                state_name = "running"
                last_error = None
                backoff_sec = 2.0
            elif tunnel_ok and api_ok:
                state_name = "degraded"
            elif not tunnel_ok and not api_ok and restart_count >= 2:
                state_name = "error"
            else:
                state_name = "starting"

            write_status_atomic(
                {
                    "state": state_name,
                    "tunnel_ok": tunnel_ok,
                    "api_ok": api_ok,
                    "funnel_ok": funnel_ok,
                    "public_url": public_url,
                    "funnel_enable_url": funnel_enable_url,
                    "local_url": f"http://{LOCAL_API_HOST}:{LOCAL_API_PORT}",
                    "db_ip": db_ip,
                    "uptime_sec": round(time.monotonic() - started_at),
                    "restart_count": restart_count,
                    "last_error": last_error,
                }
            )

            sleep_for = 3.0 if tunnel_ok and api_ok else min(backoff_sec, 20.0)
            if not tunnel_ok:
                backoff_sec = min(backoff_sec * 1.5, 20.0)
            deadline_sleep = time.monotonic() + sleep_for
            while time.monotonic() < deadline_sleep:
                if STOP_EVENT.is_set() or STOP_FLAG.is_file():
                    break
                time.sleep(0.4)
    finally:
        log.info("Shutting down PC server supervisor...")
        terminate_process(api_proc, log, "uvicorn")
        terminate_process(tunnel_proc, log, "ssh-tunnel")
        if STOP_FLAG.is_file():
            with contextlib.suppress(OSError):
                STOP_FLAG.unlink()
        write_status_atomic(
            {
                "state": "stopped",
                "tunnel_ok": False,
                "api_ok": False,
                "funnel_ok": False,
                "public_url": public_url,
                "funnel_enable_url": funnel_enable_url,
                "local_url": f"http://{LOCAL_API_HOST}:{LOCAL_API_PORT}",
                "db_ip": db_ip,
                "uptime_sec": round(time.monotonic() - started_at),
                "restart_count": restart_count,
                "last_error": None,
            }
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
