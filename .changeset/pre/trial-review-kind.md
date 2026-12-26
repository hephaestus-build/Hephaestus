---
"hephaestus": minor
---

The reviews API and the `list_reviews` MCP tool now identify practice trials as `TRIAL`.
The `ITEM` filter leaves out your trials, including those from before the upgrade.
A completed trial no longer counts as the first review in workspace setup.

**Operators:** Stop every role for the upgrade. Run the migration before you start the new release. The previous server cannot read the new review kind.
