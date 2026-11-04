from uuid import UUID

from fastapi import APIRouter, Depends

from app.api.auth import require_internal_token

from app.runtime import AppState, get_runtime
from app.workers.archivist import run_nightly_archivist_consolidation

router = APIRouter(dependencies=[Depends(require_internal_token)])


# =============================================================================
# 10. INTERNAL CRON TRIGGER FOR NIGHTLY ARCHIVIST (03:00 AM)
# =============================================================================

@router.post("/internal/cron/nightly-archivist/{user_id}")
async def trigger_nightly_archivist(user_id: UUID, state: AppState = Depends(get_runtime)):
    """Manually run the latest due local day; shares deduplication with the scheduler."""
    return await run_nightly_archivist_consolidation(user_id, state=state)
