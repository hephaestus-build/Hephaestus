---
"hephaestus": patch
---

Automatic reviews of GitHub pull requests and GitLab merge requests wait longer so fewer reviews start on a version that the next push replaces.
Their quiet window defaults to 30 minutes after the newest event, with a cap of 60 minutes after the first event.
After the final push, the review can start about 28 minutes later than before.
Set `ITEM_EVENT_LEDGER_PULL_REQUEST_QUIET_WINDOW` and `ITEM_EVENT_LEDGER_PULL_REQUEST_QUIET_WINDOW_CAP` to change these defaults.
For other items, `ITEM_EVENT_LEDGER_QUIET_WINDOW` and `ITEM_EVENT_LEDGER_QUIET_WINDOW_CAP` still default to 2 minutes and 10 minutes.
