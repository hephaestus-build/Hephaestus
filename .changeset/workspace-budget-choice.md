---
"hephaestus": minor
---

Each workspace budget is now a choice: a monthly amount, or No limit.

**API clients:** both budget operations no longer read a null or missing `monthlyBudgetUsd` as no limit. Send `{"unlimited": true}` for no limit. Any other request without an amount gets 422 `budget-choice-required`, and nothing changes.
