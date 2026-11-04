"""Static device credentials for the first beta; no client-supplied user identity."""

import secrets
from uuid import UUID

from fastapi import Depends, HTTPException, Security, WebSocket, WebSocketException
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer

from app.runtime import AppState, get_runtime

bearer = HTTPBearer(auto_error=False)


def resolve_device(token: str, state: AppState) -> UUID | None:
    for user_id, credentials in state.settings.device_tokens.items():
        for credential in credentials:
            if secrets.compare_digest(token.encode(), credential.get_secret_value().encode()):
                return user_id
    return None


def get_user_id(
    credentials: HTTPAuthorizationCredentials | None = Security(bearer),
    state: AppState = Depends(get_runtime),
) -> UUID:
    owner = resolve_device(credentials.credentials, state) if credentials else None
    if owner is None:
        raise HTTPException(401, "Требуется действующий токен устройства.", headers={"WWW-Authenticate": "Bearer"})
    return owner


def require_internal_token(
    credentials: HTTPAuthorizationCredentials | None = Security(bearer),
    state: AppState = Depends(get_runtime),
) -> None:
    expected = state.settings.internal_api_token.get_secret_value()
    if (
        not expected
        or credentials is None
        or not secrets.compare_digest(credentials.credentials.encode(), expected.encode())
    ):
        raise HTTPException(401, "Требуется служебный токен.", headers={"WWW-Authenticate": "Bearer"})


def get_ws_user_id(websocket: WebSocket, state: AppState = Depends(get_runtime)) -> UUID:
    scheme, _, token = (websocket.headers.get("authorization") or "").partition(" ")
    owner = resolve_device(token, state) if scheme.lower() == "bearer" and token else None
    if owner is None:
        raise WebSocketException(code=1008, reason="Требуется действующий токен устройства.")
    return owner
