---
"hephaestus": minor
---

Restarting the server no longer tests AI models or reads limits from providers. Use the saved connection test to read model limits. Select **Test tool choice** to retry an unfinished model test. The tool-choice test logs no longer contain the `llm.model.tool_choice_test.skipped` event or `trigger=start`.

Usage with no saved catalog reference stays unpriced. If a row in the current month has only a model name and no cost upper bound, a capped budget stays paused. The pause ends when the month ends or an admin removes the cap.

The connection row no longer shows model purposes. You can still see them in the model assignments.

**API clients:** Connection and available-model responses no longer include a `purposes` field. Both model purposes use the supported protocols.
