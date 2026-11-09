"""Device effects must resolve before the model can describe them as successful."""

import asyncio
from types import SimpleNamespace

import pytest
from google.genai import types

from app.api import live
from app.services.device_feedback import DeviceReceipt
from app.services.tools import ToolOutcome
from tests.test_live import FakeLiveSession, FakePhone, run_bridge, setup_live as setup_live
from tests.test_interactions import state as state, persona as persona
from tests.test_tools import ARGS


@pytest.mark.parametrize(
    ("reminder", "clock", "status"),
    [("armed", "not_requested", "confirmed"), ("armed", "request_sent", "partial"),
     ("armed", "failed", "failed"), ("failed", "not_requested", "failed"),
     ("not_requested", "not_requested", "not_requested")],
)
def test_clock_intent_is_never_a_completion_receipt(reminder, clock, status):
    receipt = DeviceReceipt(type="device_result", call_id="call-1", reminder_status=reminder, clock_status=clock)
    assert receipt.result()["status"] == status


async def test_no_device_receipt_is_reported_as_unconfirmed(setup_live, monkeypatch):
    monkeypatch.setattr(live, "DEVICE_RECEIPT_TIMEOUT_SECONDS", 0.01)
    _, phone, _, _ = setup_live
    phone.receipt_enabled = False
    session = await run_bridge(setup_live, [[{
        "tool_call": {"function_calls": [{"name": "reschedule_task", "id": "call-1", "args": ARGS["reschedule_task"]}]}
    }], []])
    assert session.responses[0][0].response["device_execution"]["status"] == "unconfirmed"


async def test_only_valid_matching_receipts_resolve_and_shutdown_cleans_pending():
    phone = FakePhone([])
    phone.receipt_enabled = False
    queue = live.LiveToolQueue(FakeLiveSession([], []), phone, SimpleNamespace(), [])
    queue.receipts_supported = True
    call = types.FunctionCall(id="call-1", name="reschedule_task")
    pending = asyncio.create_task(queue.notify_device(call, ToolOutcome({"status": "rescheduled"})))
    await asyncio.sleep(0)
    assert not pending.done()
    assert phone.json[0]["call_id"] == "call-1"
    receipt = {"type": "device_result", "call_id": "other-call", "reminder_status": "armed", "clock_status": "not_requested"}
    queue.receive_receipt(receipt)
    queue.receive_receipt({**receipt, "call_id": "call-1", "clock_status": "confirmed"})
    assert not pending.done()
    queue.receive_receipt({**receipt, "call_id": "call-1", "clock_status": "request_sent"})
    queue.receive_receipt({**receipt, "call_id": "call-1", "clock_status": "failed"})
    assert (await pending)["status"] == "partial"
    assert queue.pending_receipts == {}
    # A late/replayed receipt has no effect on another invocation.
    queue.receive_receipt({**receipt, "call_id": "call-1"})
    next_call = types.FunctionCall(id="call-2", name="reschedule_task")
    shutdown = asyncio.create_task(queue.notify_device(next_call, ToolOutcome({})))
    await asyncio.sleep(0)
    shutdown.cancel()
    with pytest.raises(asyncio.CancelledError):
        await shutdown
    assert queue.pending_receipts == {}


async def test_legacy_clients_get_unknown_without_a_receipt_delay():
    phone = FakePhone([])
    phone.receipt_enabled = False
    queue = live.LiveToolQueue(FakeLiveSession([], []), phone, SimpleNamespace(), [])
    result = await asyncio.wait_for(queue.notify_device(
        types.FunctionCall(id="old-call", name="reschedule_task"), ToolOutcome({"status": "rescheduled"})
    ), timeout=0.1)
    assert result["status"] == "unconfirmed"
    assert queue.pending_receipts == {}
