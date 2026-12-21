---
"hephaestus": minor
---

Each workspace budget is now a choice: a monthly amount, or No limit. The upgrade keeps every amount. A budget that was empty becomes No limit (not chosen by a person), so no workspace stops calling models. Open each such budget on the AI usage page and choose an amount, or confirm No limit.

**API clients:** both budget operations no longer read a null or missing `monthlyBudgetUsd` as no limit. Send `{"unlimited": true}` for no limit. Any other request without an amount gets 422 `budget-choice-required`, and nothing changes.
