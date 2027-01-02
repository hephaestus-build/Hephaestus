---
"hephaestus": patch
---

The API description now uses `withheldReason`, the name the server sends, instead of `withholdingReason`. It also lists `keepUntil`, `versionsShortened` and `versionsEndedNow` for a shorter retention period.

If you generate a client, its public error type no longer includes `by`, `connectionId`, `field`, `jobId`, `state`, `workspaceByteBudget` or `workspaceBytes`. The public API did not send these fields.
