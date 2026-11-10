# Orchestrator input-budget baseline (B-17)

Measured on 2026-11-05 through the installed google-genai 2.34.0 Interactions API using the configured
Orchestrator model, a default persona, ten synthetic compact tasks and a short Russian diagnostic voice
input. All requests use fresh sessions, low thinking, a 256-token output cap and tool_choice=none.
No tool is executed; no user database state or private transcript is sent by this probe.

| Request | Input tokens | Cached tokens | Output tokens |
|---|---:|---:|---:|
| System + persona + ten tasks, no declarations | 2404 | 0 | 4 |
| Same prompt + all six declarations | 4435 | 0 | 3 |
| Identical full request repeated | 4435 | 0 | 3 |

All responses completed. In this sample declaration overhead was 2031 input tokens, about 46% of
the full input. `initial_input_tokens` was 2402 for all three requests; it is not a substitute for
`total_input_tokens`, which includes the observed declaration overhead. This comparison is a measured
sample, not a guarantee that service token accounting or cache decisions stay identical forever.

The deterministic fixture has 6206 prompt characters and 7056 tool characters. Character/4 estimates
1552 prompt tokens and 3316 full tokens, both below the actual provider readings. These are labeled
size heuristics/regression guards, not conservative token bounds. The fixture currently guards prompt
char/4 <=1700 and full char/4 <=3500 to reveal unreviewed growth.

Repeat did not produce a cache hit. Keep the deterministic prefix layout, but infer savings only from
reported cached counters; zero cached tokens means the requested cache benefit was not demonstrated.
The three probes do not establish cache eligibility thresholds, future hit rates or billing discounts.

Owner decision: "4435 норм. Оставляй как есть". Retain current prompts and all six declarations. The
original 300–600 target includes the full request as an optimization ambition, not an enforced beta
ceiling; cached declarations must not be silently excluded to claim compliance. No router/model or
tool-selection change was made. A logical REST turn may contain several model requests, so its total
can exceed 4435; UsageMeter aggregates the returned counters over that whole turn. Worker/TTS/tutor
sessions are separate. Missing/failed-request usage remains unknown.

P-15 remeasurement (2026-11-10), after adding concise device-confirmation and unsupported-cancellation
rules: prompt-only 2550 input / 0 cached / 3 output; full cold 4581 / 0 / 4; identical repeat
4581 / 0 / 3. All completed with tool execution disabled. The six declarations remain unchanged
(7056 characters); prompt characters=6728, prompt char/4=1682, full char/4=3446. Existing size
regression limits were retained. This is a new measurement, not a claim of cached savings or the
cost of an entire multi-round Live conversation.

P-10a remeasurement (2026-11-10), with explicit countdown fields and concise descriptions:
prompt-only 2569 input / 0 cached / 3 output; full cold 4617 / 0 / 3; identical repeat
4617 / 0 / 3. Six declarations remain; prompt characters=6789, tool characters=7205,
prompt char/4=1698, full char/4=3499. Existing regression bounds were not relaxed. The
fixture contains ten ordinary study tasks; real timer rows add timer_s and retain second precision.

Reproduce from backend (the second command incurs API usage):

```powershell
.\.venv\Scripts\python -m scripts.check_token_budget
.\.venv\Scripts\python -m scripts.check_token_budget --probe
```
