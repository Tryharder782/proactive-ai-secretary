"""Authenticated, connection-local device receipts; external intents are never completion receipts."""

from typing import Literal

from pydantic import BaseModel, ConfigDict, Field


class DeviceReceipt(BaseModel):
    model_config = ConfigDict(extra="forbid")

    type: Literal["device_result"]
    call_id: str = Field(min_length=1, max_length=256)
    reminder_status: Literal["armed", "cancelled", "failed", "not_requested"]
    clock_status: Literal["request_sent", "failed", "not_requested"]

    def result(self) -> dict[str, str]:
        status = (
            "failed"
            if self.reminder_status == "failed" or self.clock_status == "failed"
            else "partial"
            if self.clock_status == "request_sent"
            else "confirmed"
            if self.reminder_status in {"armed", "cancelled"}
            else "not_requested"
        )
        return {
            "status": status,
            "reminder_status": self.reminder_status,
            "clock_status": self.clock_status,
        }
